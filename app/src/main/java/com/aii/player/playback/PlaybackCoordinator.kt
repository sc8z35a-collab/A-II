package com.aii.player.playback

import android.content.ComponentName
import android.content.Context
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import android.util.Log
import androidx.annotation.OptIn
import androidx.compose.runtime.Immutable
import androidx.core.content.ContextCompat
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.session.MediaController
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionToken
import com.aii.player.data.model.LibraryTrack
import com.aii.player.data.model.PlaybackMode
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Timestamp anchor for zero-IPC 120FPS smooth client-side progress bar interpolation.
 */
@Immutable
data class PlaybackAnchor(
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val anchorElapsedMs: Long = 0L,
    val isPlaying: Boolean = false
)

/**
 * Coordinates MediaController <-> PlaybackService with:
 * - Zero audio dropouts on foreground <-> background transitions (never disables/re-enables video tracks)
 * - Gapless paired Audio <-> Video handoff via PlaybackService's standby pre-decoding swap
 * - Video aspect ratio tracking for true edge-to-edge unstretched portrait & fullscreen landscape playback
 * - Resilient self-healing service binding + direct lossless ExoPlayer fallback if service bind is delayed/blocked
 * - Low-power 1Hz anchor sync + zero-idle suspension when paused or backgrounded
 */
@OptIn(UnstableApi::class)
class PlaybackCoordinator(private val context: Context) {

    private data class PendingPlayRequest(
        val tracks: List<LibraryTrack>,
        val startIndex: Int,
        val initialMode: PlaybackMode?,
        val queueDefaultMode: PlaybackMode?
    )

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private var controllerFuture: ListenableFuture<MediaController>? = null
    private var controller: MediaController? = null
    private var fallbackPlayer: ExoPlayer? = null
    private var fallbackAnalyticsListener: AnalyticsListener? = null
    private var pendingPlayRequest: PendingPlayRequest? = null
    private var fallbackConnectJob: Job? = null
    private var positionTickerJob: Job? = null

    private var activeQueue: List<LibraryTrack> = emptyList()
    private val trackModeOverrides = HashMap<String, PlaybackMode>()

    private val _player = MutableStateFlow<Player?>(null)
    val player: StateFlow<Player?> = _player.asStateFlow()

    private val _currentTrack = MutableStateFlow<LibraryTrack?>(null)
    val currentTrack: StateFlow<LibraryTrack?> = _currentTrack.asStateFlow()

    private val _previousTrack = MutableStateFlow<LibraryTrack?>(null)
    val previousTrack: StateFlow<LibraryTrack?> = _previousTrack.asStateFlow()

    private val _nextTrack = MutableStateFlow<LibraryTrack?>(null)
    val nextTrack: StateFlow<LibraryTrack?> = _nextTrack.asStateFlow()

    private val _currentMode = MutableStateFlow(PlaybackMode.AUDIO)
    val currentMode: StateFlow<PlaybackMode> = _currentMode.asStateFlow()

    private val _isPlaying = MutableStateFlow(false)
    val isPlaying: StateFlow<Boolean> = _isPlaying.asStateFlow()

    private val _playbackAnchor = MutableStateFlow(PlaybackAnchor())
    val playbackAnchor: StateFlow<PlaybackAnchor> = _playbackAnchor.asStateFlow()

    private val _videoAspectRatio = MutableStateFlow(16f / 9f)
    val videoAspectRatio: StateFlow<Float> = _videoAspectRatio.asStateFlow()

    private val _videoSurfaceRebindNonce = MutableStateFlow(0)
    val videoSurfaceRebindNonce: StateFlow<Int> = _videoSurfaceRebindNonce.asStateFlow()

    private val _repeatMode = MutableStateFlow(Player.REPEAT_MODE_OFF)
    val repeatMode: StateFlow<Int> = _repeatMode.asStateFlow()

    private val _shuffleEnabled = MutableStateFlow(false)
    val shuffleEnabled: StateFlow<Boolean> = _shuffleEnabled.asStateFlow()

    private var isAppInForeground: Boolean = true

    private val activePlayer: Player?
        get() = controller?.takeIf { it.isConnected } ?: fallbackPlayer

    private val controllerListener = object : MediaController.Listener {
        override fun onDisconnected(disconnectedController: MediaController) {
            Log.w(TAG, "MediaController disconnected; clearing stale handle")
            disconnectedController.removeListener(playerListener)
            if (controller === disconnectedController) {
                controller = null
                controllerFuture = null
                _player.value = fallbackPlayer
                if (fallbackPlayer == null) {
                    _isPlaying.value = false
                    updatePositionTickerState()
                }
            }
        }
    }

    private val playerListener = object : Player.Listener {
        override fun onIsPlayingChanged(isPlaying: Boolean) {
            _isPlaying.value = isPlaying
            syncAnchorNow()
            updatePositionTickerState()
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            syncAnchorNow()
            updatePositionTickerState()
        }

        override fun onPlayerError(error: PlaybackException) {
            Log.e(TAG, "Playback error (${error.errorCodeName}): ${error.message}", error)
            syncAnchorNow()
            updatePositionTickerState()
        }

        override fun onPositionDiscontinuity(
            oldPosition: Player.PositionInfo,
            newPosition: Player.PositionInfo,
            reason: Int
        ) {
            syncAnchorNow()
        }

        override fun onVideoSizeChanged(videoSize: VideoSize) {
            if (videoSize.width > 0 && videoSize.height > 0) {
                val ratio = (videoSize.width.toFloat() * videoSize.pixelWidthHeightRatio) /
                    videoSize.height.toFloat()
                if (ratio in 0.25f..4.0f) {
                    _videoAspectRatio.value = ratio
                }
            }
        }

        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            val trackId = mediaItem?.mediaId ?: return
            val matched = activeQueue.firstOrNull { it.trackId == trackId }
            if (matched != null) {
                val modeFromExtras = mediaItem.mediaMetadata.extras
                    ?.getString(PlaybackService.EXTRA_MODE_META)
                    ?.let { runCatching { PlaybackMode.valueOf(it) }.getOrNull() }
                    ?: trackModeOverrides[trackId]
                    ?: defaultModeFor(matched)

                _currentTrack.value = matched
                _currentMode.value = modeFromExtras
                updateDiagnosticsMetadata(matched, modeFromExtras)
            }
            updateAdjacentTracks()
            syncAnchorNow()
        }

        override fun onRepeatModeChanged(repeatMode: Int) {
            _repeatMode.value = repeatMode
            updateAdjacentTracks()
        }

        override fun onShuffleModeEnabledChanged(shuffleModeEnabled: Boolean) {
            _shuffleEnabled.value = shuffleModeEnabled
            updateAdjacentTracks()
        }
    }

    fun connect(forceReconnect: Boolean = false) {
        if (controller?.isConnected == true) return
        if (controllerFuture != null && !forceReconnect) return

        if (forceReconnect) {
            controller?.removeListener(playerListener)
            controller = null
            controllerFuture?.let { old -> runCatching { MediaController.releaseFuture(old) } }
            controllerFuture = null
        }

        val sessionToken = SessionToken(
            context,
            ComponentName(context, PlaybackService::class.java)
        )
        val future = try {
            MediaController.Builder(context, sessionToken)
                .setListener(controllerListener)
                .buildAsync()
        } catch (t: Throwable) {
            Log.e(TAG, "MediaController.buildAsync failed synchronously", t)
            activateFallbackForPendingRequest()
            return
        }

        controllerFuture = future
        future.addListener(
            {
                if (controllerFuture !== future) return@addListener
                val mediaController = try {
                    future.get()
                } catch (t: Throwable) {
                    Log.e(TAG, "MediaController connection failed", t)
                    controllerFuture = null
                    controller = null
                    activateFallbackForPendingRequest()
                    return@addListener
                }

                fallbackConnectJob?.cancel()
                fallbackConnectJob = null

                controller = mediaController
                mediaController.addListener(playerListener)
                enforceLosslessParameters(mediaController)

                val queued = pendingPlayRequest
                if (queued != null) {
                    pendingPlayRequest = null
                    releaseFallbackPlayer()
                    _player.value = mediaController
                    executeQueueOnPlayer(mediaController, queued)
                } else {
                    val fb = fallbackPlayer
                    if (fb != null) {
                        handoffFallbackToController(fb, mediaController)
                    } else {
                        _player.value = mediaController
                        _isPlaying.value = mediaController.isPlaying
                        _repeatMode.value = mediaController.repeatMode
                        _shuffleEnabled.value = mediaController.shuffleModeEnabled
                    }
                }

                updateAdjacentTracks()
                syncAnchorNow()
                updatePositionTickerState()
            },
            ContextCompat.getMainExecutor(context)
        )
    }

    fun playQueue(
        tracks: List<LibraryTrack>,
        startIndex: Int,
        initialMode: PlaybackMode? = null,
        queueDefaultMode: PlaybackMode? = null
    ) {
        if (tracks.isEmpty()) return

        val safeIndex = startIndex.coerceIn(0, tracks.lastIndex)
        activeQueue = tracks
        val targetTrack = tracks[safeIndex]
        val resolvedMode = resolveAllowedMode(
            track = targetTrack,
            requested = initialMode ?: queueDefaultMode ?: defaultModeFor(targetTrack)
        )
        trackModeOverrides[targetTrack.trackId] = resolvedMode

        // Update video aspect ratio hint from MediaStore metadata if available
        targetTrack.videoItem?.let { v ->
            if (v.width > 0 && v.height > 0) {
                _videoAspectRatio.value = (v.width.toFloat() / v.height.toFloat()).coerceIn(0.25f, 4.0f)
            }
        }

        // Update UI state immediately so player bar/sheet responds on frame 0
        _currentTrack.value = targetTrack
        _currentMode.value = resolvedMode
        updateAdjacentTracks(explicitIndex = safeIndex)
        updateDiagnosticsMetadata(targetTrack, resolvedMode)

        val request = PendingPlayRequest(
            tracks = tracks,
            startIndex = safeIndex,
            initialMode = resolvedMode,
            queueDefaultMode = queueDefaultMode
        )

        val connectedController = controller?.takeIf { it.isConnected }
        if (connectedController != null) {
            pendingPlayRequest = null
            fallbackConnectJob?.cancel()
            fallbackConnectJob = null
            releaseFallbackPlayer()
            _player.value = connectedController
            executeQueueOnPlayer(connectedController, request)
            return
        }

        // If fallback player is already live, start immediately with zero wait while reconnecting service
        val existingFallback = fallbackPlayer
        if (existingFallback != null) {
            pendingPlayRequest = null
            _player.value = existingFallback
            executeQueueOnPlayer(existingFallback, request)
            connect(forceReconnect = (controllerFuture == null))
            return
        }

        // Otherwise hold request briefly for MediaSessionService bind, with guaranteed fallback watchdog
        pendingPlayRequest = request
        connect(forceReconnect = (controllerFuture == null || controller?.isConnected == false))
        fallbackConnectJob?.cancel()
        fallbackConnectJob = scope.launch {
            delay(SERVICE_CONNECT_FALLBACK_MS)
            if (controller?.isConnected != true && pendingPlayRequest != null) {
                Log.w(TAG, "MediaController connect exceeded ${SERVICE_CONNECT_FALLBACK_MS}ms; activating local lossless fallback")
                activateFallbackForPendingRequest()
            }
        }
    }

    private fun executeQueueOnPlayer(player: Player, request: PendingPlayRequest) {
        val tracks = request.tracks
        if (tracks.isEmpty()) return
        val safeIndex = request.startIndex.coerceIn(0, tracks.lastIndex)
        val targetTrack = tracks[safeIndex]
        val resolvedMode = resolveAllowedMode(
            track = targetTrack,
            requested = request.initialMode ?: request.queueDefaultMode ?: defaultModeFor(targetTrack)
        )
        trackModeOverrides[targetTrack.trackId] = resolvedMode

        val mediaItems = tracks.mapIndexed { index, track ->
            val mode = if (index == safeIndex) {
                resolvedMode
            } else {
                resolveAllowedMode(track, request.queueDefaultMode ?: defaultModeFor(track))
            }
            if (request.queueDefaultMode != null) {
                trackModeOverrides[track.trackId] = mode
            }
            buildMediaItem(track, mode)
        }

        enforceLosslessParameters(player)
        player.setMediaItems(mediaItems, safeIndex, 0L)
        player.prepare()
        player.play()

        _currentTrack.value = targetTrack
        _currentMode.value = resolvedMode
        if (resolvedMode == PlaybackMode.VIDEO) {
            _videoSurfaceRebindNonce.value = _videoSurfaceRebindNonce.value + 1
        }
        updateAdjacentTracks(explicitIndex = safeIndex)
        updateDiagnosticsMetadata(targetTrack, resolvedMode)
        syncAnchorNow()
        updatePositionTickerState()
    }

    private fun activateFallbackForPendingRequest() {
        val req = pendingPlayRequest ?: return
        pendingPlayRequest = null
        val fb = ensureFallbackPlayer()
        _player.value = fb
        executeQueueOnPlayer(fb, req)
    }

    private fun ensureFallbackPlayer(): ExoPlayer {
        fallbackPlayer?.let { return it }
        val renderersFactory = LosslessRenderersFactory(context)
        val loadControl = DefaultLoadControl.Builder()
            .setBufferDurationsMs(15_000, 30_000, 500, 1_000)
            .setBackBuffer(0, false)
            .build()
        val audioAttributes = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
            .build()

        val exo = ExoPlayer.Builder(context, renderersFactory)
            .setLoadControl(loadControl)
            .setAudioAttributes(audioAttributes, true)
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_LOCAL)
            .setVideoChangeFrameRateStrategy(C.VIDEO_CHANGE_FRAME_RATE_STRATEGY_OFF)
            .build()
            .apply {
                volume = LosslessRenderersFactory.ENFORCED_UNITY_GAIN
                playbackParameters = PlaybackParameters.DEFAULT
                repeatMode = _repeatMode.value
                shuffleModeEnabled = _shuffleEnabled.value
                trackSelectionParameters = trackSelectionParameters.buildUpon()
                    .clearVideoSizeConstraints()
                    .setViewportSize(Int.MAX_VALUE, Int.MAX_VALUE, true)
                    .setForceHighestSupportedBitrate(true)
                    .build()
            }

        val analytics = AudioDiagnosticsMonitor.createAnalyticsListener(context)
        fallbackAnalyticsListener = analytics
        exo.addListener(playerListener)
        exo.addAnalyticsListener(analytics)
        fallbackPlayer = exo
        return exo
    }

    private fun handoffFallbackToController(fb: ExoPlayer, mediaController: MediaController) {
        val count = fb.mediaItemCount
        val idx = fb.currentMediaItemIndex
        val pos = fb.currentPosition.coerceAtLeast(0L)
        val shouldPlay = fb.playWhenReady && fb.playbackState != Player.STATE_ENDED
        val repeat = fb.repeatMode
        val shuffle = fb.shuffleModeEnabled
        val items = if (count > 0) {
            List(count) { i -> fb.getMediaItemAt(i) }
        } else {
            emptyList()
        }

        releaseFallbackPlayer()
        _player.value = mediaController

        mediaController.repeatMode = repeat
        mediaController.shuffleModeEnabled = shuffle
        if (items.isNotEmpty() && idx in items.indices) {
            enforceLosslessParameters(mediaController)
            mediaController.setMediaItems(items, idx, pos)
            mediaController.prepare()
            if (shouldPlay) {
                mediaController.play()
            } else {
                mediaController.pause()
            }
        }
        _isPlaying.value = mediaController.isPlaying
        _repeatMode.value = mediaController.repeatMode
        _shuffleEnabled.value = mediaController.shuffleModeEnabled
    }

    private fun releaseFallbackPlayer() {
        val fb = fallbackPlayer ?: return
        fallbackPlayer = null
        fb.removeListener(playerListener)
        fallbackAnalyticsListener?.let { fb.removeAnalyticsListener(it) }
        fallbackAnalyticsListener = null
        runCatching {
            fb.stop()
            fb.release()
        }
    }

    /**
     * Seamless zero-dropout switch between Audio and Video:
     * - Paired track: delegates to PlaybackService dual-player pre-decode handoff with atomic Surface transfer.
     * - Standalone labeled video: merely attaches/detaches TextureView surface in UI while
     *   leaving the active MediaCodecAudioRenderer & AudioTrack completely untouched (0ms gap).
     */
    fun switchMode(targetMode: PlaybackMode) {
        val p = activePlayer ?: return
        val track = _currentTrack.value ?: return
        val currentModeValue = _currentMode.value

        val resolvedTarget = resolveAllowedMode(track, targetMode)
        if (resolvedTarget == currentModeValue) return

        trackModeOverrides[track.trackId] = resolvedTarget
        _currentMode.value = resolvedTarget
        if (resolvedTarget == PlaybackMode.VIDEO) {
            track.videoItem?.let { v ->
                if (v.width > 0 && v.height > 0) {
                    _videoAspectRatio.value = (v.width.toFloat() / v.height.toFloat()).coerceIn(0.25f, 4.0f)
                }
            }
        }

        if (track.isPaired) {
            if (p is MediaController && p.isConnected) {
                val args = Bundle().apply {
                    putString(PlaybackService.EXTRA_TARGET_URI, track.uriForMode(resolvedTarget))
                    putString(PlaybackService.EXTRA_TARGET_MEDIA_ID, track.trackId)
                    putString(PlaybackService.EXTRA_TARGET_TITLE, track.title)
                    putString(PlaybackService.EXTRA_TARGET_SUBTITLE, track.subtitle)
                    putString(PlaybackService.EXTRA_TARGET_MODE, resolvedTarget.name)
                    putString(PlaybackService.EXTRA_TARGET_TRACK_KIND, track.kind.name)
                    putLong(PlaybackService.EXTRA_OFFSET_MS, 0L)
                    putBoolean(PlaybackService.EXTRA_TO_VIDEO, resolvedTarget == PlaybackMode.VIDEO)
                    putLong(PlaybackService.EXTRA_TARGET_DURATION_MS, track.durationForMode(resolvedTarget))
                }
                p.sendCustomCommand(
                    SessionCommand(PlaybackService.ACTION_SEAMLESS_SWITCH, Bundle.EMPTY),
                    args
                )
                // Re-trigger surface sync once the standby swap window completes
                if (resolvedTarget == PlaybackMode.VIDEO) {
                    scope.launch {
                        delay(220L)
                        if (_currentMode.value == PlaybackMode.VIDEO) {
                            _videoSurfaceRebindNonce.value = _videoSurfaceRebindNonce.value + 1
                        }
                    }
                }
            } else {
                val currentIdx = p.currentMediaItemIndex
                val count = p.mediaItemCount
                if (currentIdx in 0 until count) {
                    val wasPlaying = p.playWhenReady && p.playbackState != Player.STATE_ENDED
                    val curPos = p.currentPosition.coerceAtLeast(0L)
                    val targetDur = track.durationForMode(resolvedTarget)
                    val targetPos = SyncPositionCalculator.audioToVideoPositionMs(curPos, 0L, targetDur)
                    val replacement = buildMediaItem(track, resolvedTarget)
                    val queueCopy = List(count) { i ->
                        if (i == currentIdx) replacement else p.getMediaItemAt(i)
                    }
                    enforceLosslessParameters(p)
                    p.setMediaItems(queueCopy, currentIdx, targetPos)
                    p.prepare()
                    if (wasPlaying) p.play() else p.pause()
                    if (resolvedTarget == PlaybackMode.VIDEO) {
                        _videoSurfaceRebindNonce.value = _videoSurfaceRebindNonce.value + 1
                    }
                }
            }
        }
        // Standalone video needs ZERO player/track mutation — UI surface detach/attach alone switches cleanly.

        updateDiagnosticsMetadata(track, resolvedTarget)
        syncAnchorNow()
    }

    fun syncUpdatedTracks(updatedTracks: List<LibraryTrack>) {
        if (updatedTracks.isEmpty()) return
        val byId = updatedTracks.associateBy { it.trackId }
        val byAudioUri = updatedTracks.mapNotNull { t -> t.audioItem?.uriString?.let { it to t } }.toMap()
        val byVideoUri = updatedTracks.mapNotNull { t -> t.videoItem?.uriString?.let { it to t } }.toMap()

        activeQueue = activeQueue.map { old ->
            byId[old.trackId]
                ?: old.audioItem?.uriString?.let { byAudioUri[it] }
                ?: old.videoItem?.uriString?.let { byVideoUri[it] }
                ?: old
        }

        val current = _currentTrack.value ?: return
        val refreshed = byId[current.trackId]
            ?: current.audioItem?.uriString?.let { byAudioUri[it] }
            ?: current.videoItem?.uriString?.let { byVideoUri[it] }
        if (refreshed != null) {
            _currentTrack.value = refreshed
            if (!refreshed.hasVideo && _currentMode.value == PlaybackMode.VIDEO) {
                _currentMode.value = PlaybackMode.AUDIO
            }
        }
        updateAdjacentTracks()
    }

    fun togglePlayPause() {
        val p = activePlayer ?: return
        if (p.isPlaying) {
            p.pause()
        } else {
            enforceLosslessParameters(p)
            if (p.playbackState == Player.STATE_IDLE) {
                p.prepare()
            }
            p.play()
        }
    }

    fun seekTo(positionMs: Long) {
        val clamped = positionMs.coerceAtLeast(0L)
        activePlayer?.seekTo(clamped)
        _playbackAnchor.value = _playbackAnchor.value.copy(
            positionMs = clamped,
            anchorElapsedMs = SystemClock.elapsedRealtime()
        )
    }

    /**
     * Advances to the next track/video and automatically resumes playback even when paused.
     */
    fun skipNext() {
        val p = activePlayer ?: return
        if (p.hasNextMediaItem()) {
            val targetIdx = p.nextMediaItemIndex
            enforceLosslessParameters(p)
            p.seekToNextMediaItem()
            p.prepare()
            p.play()
            applyOptimisticIndex(targetIdx)
            syncAnchorNow()
        } else if (activeQueue.size > 1 && p.repeatMode == Player.REPEAT_MODE_ALL) {
            enforceLosslessParameters(p)
            p.seekTo(0, 0L)
            p.prepare()
            p.play()
            applyOptimisticIndex(0)
            syncAnchorNow()
        }
    }

    /**
     * Moves directly to the previous track/video (or restarts if at index 0) and automatically
     * resumes playback even when paused.
     */
    fun skipPrevious() {
        val p = activePlayer ?: return
        enforceLosslessParameters(p)
        if (p.hasPreviousMediaItem()) {
            val targetIdx = p.previousMediaItemIndex
            p.seekToPreviousMediaItem()
            p.prepare()
            p.play()
            applyOptimisticIndex(targetIdx)
            syncAnchorNow()
        } else {
            seekTo(0L)
            p.prepare()
            p.play()
            syncAnchorNow()
        }
    }

    private fun applyOptimisticIndex(targetIdx: Int) {
        if (targetIdx != C.INDEX_UNSET && targetIdx in activeQueue.indices) {
            val next = activeQueue[targetIdx]
            val resolvedMode = resolveAllowedMode(
                track = next,
                requested = trackModeOverrides[next.trackId] ?: defaultModeFor(next)
            )
            _currentTrack.value = next
            _currentMode.value = resolvedMode
            next.videoItem?.let { v ->
                if (v.width > 0 && v.height > 0) {
                    _videoAspectRatio.value = (v.width.toFloat() / v.height.toFloat()).coerceIn(0.25f, 4.0f)
                }
            }
            updateAdjacentTracks(explicitIndex = targetIdx)
        } else {
            updateAdjacentTracks()
        }
    }

    private fun updateAdjacentTracks(explicitIndex: Int? = null) {
        val queue = activeQueue
        if (queue.size <= 1) {
            _previousTrack.value = null
            _nextTrack.value = null
            return
        }
        val p = activePlayer
        if (explicitIndex != null) {
            val repeatAll = (p?.repeatMode ?: _repeatMode.value) == Player.REPEAT_MODE_ALL
            val prevIdx = if (explicitIndex > 0) explicitIndex - 1 else if (repeatAll) queue.lastIndex else -1
            val nextIdx = if (explicitIndex < queue.lastIndex) explicitIndex + 1 else if (repeatAll) 0 else -1
            _previousTrack.value = queue.getOrNull(prevIdx)
            _nextTrack.value = queue.getOrNull(nextIdx)
            return
        }
        val prevIdx = p?.previousMediaItemIndex ?: C.INDEX_UNSET
        val nextIdx = p?.nextMediaItemIndex ?: C.INDEX_UNSET
        _previousTrack.value = if (prevIdx != C.INDEX_UNSET) queue.getOrNull(prevIdx) else null
        _nextTrack.value = if (nextIdx != C.INDEX_UNSET) queue.getOrNull(nextIdx) else null
    }

    fun cycleRepeatMode() {
        val p = activePlayer ?: return
        val next = when (p.repeatMode) {
            Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ALL
            Player.REPEAT_MODE_ALL -> Player.REPEAT_MODE_ONE
            else -> Player.REPEAT_MODE_OFF
        }
        p.repeatMode = next
    }

    fun toggleShuffle() {
        val p = activePlayer ?: return
        p.shuffleModeEnabled = !p.shuffleModeEnabled
    }

    /**
     * Intentionally does NOT disable video tracks or mutate player state on backgrounding:
     * Android's surface lifecycle detaches the visual TextureView cleanly while AudioTrack
     * keeps streaming with strictly 0ms dropouts.
     */
    fun onAppBackgrounded() {
        isAppInForeground = false
        updatePositionTickerState()
    }

    fun onAppForegrounded() {
        isAppInForeground = true
        if (controller?.isConnected != true) {
            connect(forceReconnect = (controllerFuture == null))
        }
        syncAnchorNow()
        updatePositionTickerState()
    }

    fun release() {
        fallbackConnectJob?.cancel()
        fallbackConnectJob = null
        pendingPlayRequest = null
        positionTickerJob?.cancel()
        positionTickerJob = null
        releaseFallbackPlayer()
        controller?.removeListener(playerListener)
        controllerFuture?.let { MediaController.releaseFuture(it) }
        controllerFuture = null
        controller = null
        _player.value = null
    }

    private fun updatePositionTickerState() {
        val shouldRun = isAppInForeground && _isPlaying.value && activePlayer != null
        if (!shouldRun) {
            positionTickerJob?.cancel()
            positionTickerJob = null
            return
        }
        if (positionTickerJob?.isActive == true) return
        positionTickerJob = scope.launch {
            while (isActive) {
                syncAnchorNow()
                delay(1000L)
            }
        }
    }

    private fun syncAnchorNow() {
        val p = activePlayer ?: return
        val pos = p.currentPosition.coerceAtLeast(0L)
        val dur = p.duration.takeIf { it != C.TIME_UNSET && it > 0L }
            ?: _currentTrack.value?.durationForMode(_currentMode.value)
            ?: 0L
        _playbackAnchor.value = PlaybackAnchor(
            positionMs = pos,
            durationMs = dur,
            anchorElapsedMs = SystemClock.elapsedRealtime(),
            isPlaying = p.isPlaying
        )
    }

    private fun enforceLosslessParameters(player: Player) {
        if (player.volume != LosslessRenderersFactory.ENFORCED_UNITY_GAIN) {
            player.volume = LosslessRenderersFactory.ENFORCED_UNITY_GAIN
        }
        if (player.playbackParameters.speed != LosslessRenderersFactory.ENFORCED_SPEED ||
            player.playbackParameters.pitch != LosslessRenderersFactory.ENFORCED_PITCH
        ) {
            player.playbackParameters = PlaybackParameters.DEFAULT
        }
    }

    private fun defaultModeFor(track: LibraryTrack): PlaybackMode = PlaybackMode.AUDIO

    private fun resolveAllowedMode(track: LibraryTrack, requested: PlaybackMode): PlaybackMode =
        when (requested) {
            PlaybackMode.VIDEO -> if (track.hasVideo) PlaybackMode.VIDEO else PlaybackMode.AUDIO
            PlaybackMode.AUDIO -> PlaybackMode.AUDIO
        }

    private fun buildMediaItem(track: LibraryTrack, mode: PlaybackMode): MediaItem {
        val uri = Uri.parse(track.uriForMode(mode))
        val extras = Bundle().apply {
            putString(PlaybackService.EXTRA_MODE_META, mode.name)
            putString(PlaybackService.EXTRA_TRACK_KIND_META, track.kind.name)
        }
        val metadata = MediaMetadata.Builder()
            .setTitle(track.title)
            .setArtist(track.subtitle)
            .setExtras(extras)
            .build()

        return MediaItem.Builder()
            .setMediaId(track.trackId)
            .setUri(uri)
            .setMediaMetadata(metadata)
            .build()
    }

    private fun updateDiagnosticsMetadata(track: LibraryTrack, mode: PlaybackMode) {
        val sourceKind = if (mode == PlaybackMode.VIDEO) "VIDEO" else "AUDIO"
        AudioDiagnosticsMonitor.updateActiveSource(
            title = track.title,
            mode = mode,
            sourceKindLabel = sourceKind
        )
    }

    companion object {
        private const val TAG = "AiiPlayback"
        private const val SERVICE_CONNECT_FALLBACK_MS = 1_200L
    }
}
