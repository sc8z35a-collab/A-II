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
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.Tracks
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.session.MediaController
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionToken
import com.aii.player.data.model.LibraryTrack
import com.aii.player.data.model.MediaQualityBadges
import com.aii.player.data.model.MediaQualityClassifier
import com.aii.player.data.model.PlaybackMode
import com.aii.player.data.model.TrackKind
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
 * - Zero audio dropouts on foreground <-> background transitions
 * - Closed-loop phase-locked paired Audio <-> Video handoff with instant post-swap surface rebind
 * - Chronological playback history stack so Previous always returns to the actually previously played
 *   video/song while Next always advances to the next video/song in the active queue
 * - Resilient self-healing service binding + direct lossless ExoPlayer fallback
 * - Low-power 1Hz anchor sync + zero-idle suspension when paused or backgrounded
 */
@OptIn(UnstableApi::class)
class PlaybackCoordinator(private val context: Context) {

    private data class PendingPlayRequest(
        val tracks: List<LibraryTrack>,
        val startIndex: Int,
        val initialMode: PlaybackMode?,
        val queueDefaultMode: PlaybackMode?,
        val startPositionMs: Long = 0L
    )

    private data class PlaybackHistoryEntry(
        val queue: List<LibraryTrack>,
        val index: Int,
        val track: LibraryTrack,
        val mode: PlaybackMode,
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
    private var activeQueueDefaultMode: PlaybackMode? = null
    private var currentQueueIndex: Int = -1
    private val trackModeOverrides = HashMap<String, PlaybackMode>()
    private val playHistoryStack = ArrayDeque<PlaybackHistoryEntry>()
    private var suppressNextTransitionHistoryPush: Boolean = false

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

    private val _qualityBadges = MutableStateFlow(MediaQualityBadges())
    val qualityBadges: StateFlow<MediaQualityBadges> = _qualityBadges.asStateFlow()

    private val _videoSurfaceRebindNonce = MutableStateFlow(0)
    val videoSurfaceRebindNonce: StateFlow<Int> = _videoSurfaceRebindNonce.asStateFlow()

    private val _repeatMode = MutableStateFlow(Player.REPEAT_MODE_OFF)
    val repeatMode: StateFlow<Int> = _repeatMode.asStateFlow()

    private val _shuffleEnabled = MutableStateFlow(false)
    val shuffleEnabled: StateFlow<Boolean> = _shuffleEnabled.asStateFlow()

    private var isAppInForeground: Boolean = true
    private var audioBitrateProbeJob: Job? = null
    private var lastQualityTrackUri: String? = null
    var onMediaPlaybackError: ((failedUri: String) -> Unit)? = null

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
            val failedUri = activePlayer?.currentMediaItem?.localConfiguration?.uri?.toString()
                ?: _currentTrack.value?.uriForMode(_currentMode.value)
            if (!failedUri.isNullOrBlank()) {
                onMediaPlaybackError?.invoke(failedUri)
            }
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
                val hiRes = MediaQualityClassifier.isHiResResolution(videoSize.width, videoSize.height)
                if (_qualityBadges.value.isHiRes != hiRes) {
                    _qualityBadges.value = _qualityBadges.value.copy(isHiRes = hiRes)
                }
            }
        }

        override fun onTracksChanged(tracks: Tracks) {
            evaluateQualityFromTracks(tracks)
        }

        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            val trackId = mediaItem?.mediaId ?: return
            val matchedIndex = activeQueue.indexOfFirst { it.trackId == trackId }
            val matched = if (matchedIndex >= 0) activeQueue[matchedIndex] else null
            if (matched != null) {
                if (!suppressNextTransitionHistoryPush && _currentTrack.value?.trackId != matched.trackId) {
                    pushCurrentToHistory(nextTrackId = matched.trackId)
                }
                suppressNextTransitionHistoryPush = false

                val modeFromExtras = mediaItem.mediaMetadata.extras
                    ?.getString(PlaybackService.EXTRA_MODE_META)
                    ?.let { runCatching { PlaybackMode.valueOf(it) }.getOrNull() }
                    ?: trackModeOverrides[trackId]
                    ?: activeQueueDefaultMode?.let { resolveAllowedMode(matched, it) }
                    ?: defaultModeFor(matched)

                currentQueueIndex = matchedIndex
                _currentTrack.value = matched
                _currentMode.value = modeFromExtras
                seedInitialQualityBadges(matched, modeFromExtras)
                updateDiagnosticsMetadata(matched, modeFromExtras)
            } else {
                suppressNextTransitionHistoryPush = false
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

    private fun seedInitialQualityBadges(track: LibraryTrack, mode: PlaybackMode) {
        val uri = track.uriForMode(mode)
        if (lastQualityTrackUri != uri) {
            audioBitrateProbeJob?.cancel()
            audioBitrateProbeJob = null
            lastQualityTrackUri = uri
            val v = track.videoItem
            val initialHiRes = if (mode == PlaybackMode.VIDEO && v != null) {
                MediaQualityClassifier.isHiResResolution(v.width, v.height)
            } else {
                false
            }
            _qualityBadges.value = MediaQualityBadges(isHiRes = initialHiRes, isHiAudio = false)
        }
    }

    private fun evaluateQualityFromTracks(tracks: Tracks) {
        val track = _currentTrack.value
        val mode = _currentMode.value
        val v = track?.videoItem
        val fallbackW = if (mode == PlaybackMode.VIDEO && v != null) v.width else 0
        val fallbackH = if (mode == PlaybackMode.VIDEO && v != null) v.height else 0
        val inspection = MediaQualityClassifier.inspectTracks(tracks)
        val badges = inspection.toBadges(fallbackWidth = fallbackW, fallbackHeight = fallbackH)
        _qualityBadges.value = badges

        if (!inspection.hasAudioBitrateInfo && track != null) {
            val uri = track.uriForMode(mode)
            audioBitrateProbeJob?.cancel()
            audioBitrateProbeJob = scope.launch {
                val probedBps = MediaQualityClassifier.probeAudioBitrateBps(context, uri)
                if (_currentTrack.value?.uriForMode(_currentMode.value) == uri && probedBps > 0) {
                    val hiAudio = MediaQualityClassifier.isHiAudioBitrate(probedBps)
                    if (_qualityBadges.value.isHiAudio != hiAudio) {
                        _qualityBadges.value = _qualityBadges.value.copy(isHiAudio = hiAudio)
                    }
                }
            }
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
        queueDefaultMode: PlaybackMode? = null,
        startPositionMs: Long = 0L
    ) {
        playQueueInternal(
            tracks = tracks,
            startIndex = startIndex,
            initialMode = initialMode,
            queueDefaultMode = queueDefaultMode,
            startPositionMs = startPositionMs,
            recordPreviousInHistory = true
        )
    }

    private fun playQueueInternal(
        tracks: List<LibraryTrack>,
        startIndex: Int,
        initialMode: PlaybackMode?,
        queueDefaultMode: PlaybackMode?,
        startPositionMs: Long = 0L,
        recordPreviousInHistory: Boolean
    ) {
        if (tracks.isEmpty()) return

        val safeIndex = startIndex.coerceIn(0, tracks.lastIndex)
        val targetTrack = tracks[safeIndex]

        if (recordPreviousInHistory) {
            pushCurrentToHistory(nextTrackId = targetTrack.trackId)
        }
        suppressNextTransitionHistoryPush = true

        activeQueue = tracks
        activeQueueDefaultMode = queueDefaultMode
        currentQueueIndex = safeIndex

        val resolvedMode = resolveAllowedMode(
            track = targetTrack,
            requested = initialMode ?: queueDefaultMode ?: defaultModeFor(targetTrack)
        )
        trackModeOverrides[targetTrack.trackId] = resolvedMode

        targetTrack.videoItem?.let { v ->
            if (v.width > 0 && v.height > 0) {
                _videoAspectRatio.value = (v.width.toFloat() / v.height.toFloat()).coerceIn(0.25f, 4.0f)
            }
        }

        _currentTrack.value = targetTrack
        _currentMode.value = resolvedMode
        seedInitialQualityBadges(targetTrack, resolvedMode)
        updateAdjacentTracks(explicitIndex = safeIndex)
        updateDiagnosticsMetadata(targetTrack, resolvedMode)

        val request = PendingPlayRequest(
            tracks = tracks,
            startIndex = safeIndex,
            initialMode = resolvedMode,
            queueDefaultMode = queueDefaultMode,
            startPositionMs = startPositionMs.coerceAtLeast(0L)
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

        val existingFallback = fallbackPlayer
        if (existingFallback != null) {
            pendingPlayRequest = null
            _player.value = existingFallback
            executeQueueOnPlayer(existingFallback, request)
            connect(forceReconnect = (controllerFuture == null))
            return
        }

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
        currentQueueIndex = safeIndex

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

        val dur = targetTrack.durationForMode(resolvedMode)
        val safeStartPos = if (dur > 0L) {
            request.startPositionMs.coerceIn(0L, (dur - 500L).coerceAtLeast(0L))
        } else {
            request.startPositionMs.coerceAtLeast(0L)
        }

        suppressNextTransitionHistoryPush = true
        enforceLosslessParameters(player)
        player.setMediaItems(mediaItems, safeIndex, safeStartPos)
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

    private fun pushCurrentToHistory(nextTrackId: String?) {
        val current = _currentTrack.value ?: return
        if (current.trackId == nextTrackId) return
        if (activeQueue.isEmpty()) return
        if (playHistoryStack.lastOrNull()?.track?.trackId == current.trackId) return
        val safeIdx = currentQueueIndex.takeIf { it in activeQueue.indices }
            ?: activeQueue.indexOfFirst { it.trackId == current.trackId }.coerceAtLeast(0)
        playHistoryStack.addLast(
            PlaybackHistoryEntry(
                queue = activeQueue,
                index = safeIdx,
                track = current,
                mode = _currentMode.value,
                queueDefaultMode = activeQueueDefaultMode
            )
        )
        while (playHistoryStack.size > MAX_PLAY_HISTORY_SIZE) {
            playHistoryStack.removeFirst()
        }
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
        val exo = ExoPlayer.Builder(context, renderersFactory)
            .setLoadControl(loadControl)
            .setAudioAttributes(LosslessRenderersFactory.LOSSLESS_AUDIO_ATTRIBUTES, true)
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_LOCAL)
            .setVideoChangeFrameRateStrategy(C.VIDEO_CHANGE_FRAME_RATE_STRATEGY_OFF)
            .build()
            .apply {
                LosslessRenderersFactory.applyUnconstrainedLosslessParameters(this, unityVolume = true)
                repeatMode = _repeatMode.value
                shuffleModeEnabled = _shuffleEnabled.value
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
            suppressNextTransitionHistoryPush = true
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
     * Seamless zero-dropout, zero-rewind switch between Audio and Video:
     * - Paired track: delegates to PlaybackService closed-loop phase-locked handoff, and triggers
     *   exact post-swap TextureView rebind the instant the service resolves its SessionResult future.
     * - Standalone labeled video: merely attaches/detaches TextureView surface in UI while leaving
     *   AudioTrack 100% untouched (0ms gap, 0ms drift).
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
                val future = p.sendCustomCommand(
                    SessionCommand(PlaybackService.ACTION_SEAMLESS_SWITCH, Bundle.EMPTY),
                    args
                )
                // Rebind TextureView at the EXACT moment PlaybackService completes the phase-locked swap
                future.addListener(
                    {
                        if (_currentMode.value == PlaybackMode.VIDEO) {
                            _videoSurfaceRebindNonce.value = _videoSurfaceRebindNonce.value + 1
                        }
                        syncAnchorNow()
                    },
                    ContextCompat.getMainExecutor(context)
                )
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
                    suppressNextTransitionHistoryPush = true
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

        seedInitialQualityBadges(track, resolvedTarget)
        if (!track.isPaired) {
            runCatching { evaluateQualityFromTracks(p.currentTracks) }
        }
        updateDiagnosticsMetadata(track, resolvedTarget)
        syncAnchorNow()
    }

    fun syncUpdatedTracks(updatedTracks: List<LibraryTrack>) {
        syncMediaLibrary(
            updatedTracks = updatedTracks,
            existingAudioUris = null,
            existingVideoUris = null,
            purgedUris = emptySet()
        )
    }

    /**
     * Reconciles active queue, playback history stack, and currently playing track against the
     * latest device media scan & link state:
     * - Purges any deleted video/audio completely from activeQueue, playHistoryStack, and overrides
     * - If a paired track's linked video was deleted while its audio still exists, immediately
     *   reverts that track to AUDIO_ONLY (and switches active playback from VIDEO -> AUDIO)
     * - If the currently playing media itself was deleted, stops & clears playback cleanly
     */
    fun syncMediaLibrary(
        updatedTracks: List<LibraryTrack>,
        existingAudioUris: Set<String>?,
        existingVideoUris: Set<String>?,
        purgedUris: Set<String> = emptySet()
    ) {
        val byId = updatedTracks.associateBy { it.trackId }
        val byAudioUri = updatedTracks.mapNotNull { t -> t.audioItem?.uriString?.let { it to t } }.toMap()
        val byVideoUri = updatedTracks.mapNotNull { t -> t.videoItem?.uriString?.let { it to t } }.toMap()

        fun isAudioAlive(uri: String): Boolean {
            if (uri in purgedUris) return false
            return existingAudioUris == null || uri in existingAudioUris
        }

        fun isVideoAlive(uri: String): Boolean {
            if (uri in purgedUris) return false
            return existingVideoUris == null || uri in existingVideoUris
        }

        fun reconcileTrack(old: LibraryTrack): LibraryTrack? {
            val audio = old.audioItem
            val video = old.videoItem
            val audioAlive = audio != null && isAudioAlive(audio.uriString)
            val videoAlive = video != null && isVideoAlive(video.uriString)

            if (!audioAlive && !videoAlive) return null

            if (audio != null && audioAlive && video != null && !videoAlive) {
                // Paired video was deleted -> force-unlink back to pure AUDIO_ONLY
                return byAudioUri[audio.uriString]?.takeIf { !it.hasVideo || isVideoAlive(it.videoItem!!.uriString) }
                    ?: LibraryTrack(
                        trackId = "audio:${audio.uriString}",
                        title = audio.title,
                        subtitle = audio.artist.ifBlank { audio.album },
                        kind = TrackKind.AUDIO_ONLY,
                        audioItem = audio,
                        videoItem = null,
                        videoOffsetMs = 0L,
                        durationMs = audio.durationMs,
                        dateAddedSec = audio.dateAddedSec
                    )
            }

            if (audio != null && !audioAlive && video != null && videoAlive) {
                return byVideoUri[video.uriString]
                    ?: LibraryTrack(
                        trackId = "video:${video.uriString}",
                        title = video.title,
                        subtitle = video.artist,
                        kind = TrackKind.VIDEO_LABELED,
                        audioItem = null,
                        videoItem = video,
                        videoOffsetMs = 0L,
                        durationMs = video.durationMs,
                        dateAddedSec = video.dateAddedSec
                    )
            }

            val candidate = byId[old.trackId]
                ?: audio?.uriString?.let { byAudioUri[it] }
                ?: video?.uriString?.let { byVideoUri[it] }
                ?: old
            val candAudioAlive = candidate.audioItem == null || isAudioAlive(candidate.audioItem.uriString)
            val candVideoAlive = candidate.videoItem == null || isVideoAlive(candidate.videoItem.uriString)
            return if (candAudioAlive && candVideoAlive) candidate else old
        }

        activeQueue = activeQueue.mapNotNull(::reconcileTrack)

        // Purge deleted entries from playHistoryStack as well
        if (playHistoryStack.isNotEmpty()) {
            val reconciledHistory = ArrayList<PlaybackHistoryEntry>(playHistoryStack.size)
            for (entry in playHistoryStack) {
                val reconciledTrack = reconcileTrack(entry.track) ?: continue
                val reconciledQueue = entry.queue.mapNotNull(::reconcileTrack)
                if (reconciledQueue.isEmpty()) continue
                val newIdx = reconciledQueue.indexOfFirst { it.trackId == reconciledTrack.trackId }
                    .takeIf { it >= 0 } ?: continue
                val newMode = resolveAllowedMode(reconciledTrack, entry.mode)
                reconciledHistory.add(
                    entry.copy(
                        queue = reconciledQueue,
                        index = newIdx,
                        track = reconciledTrack,
                        mode = newMode
                    )
                )
            }
            playHistoryStack.clear()
            playHistoryStack.addAll(reconciledHistory)
        }

        if (purgedUris.isNotEmpty()) {
            trackModeOverrides.keys.removeAll { key -> purgedUris.any { key.contains(it) } }
        }

        val current = _currentTrack.value
        if (current != null) {
            val refreshed = reconcileTrack(current)
            if (refreshed == null) {
                // Currently active track was deleted from device -> stop & clear completely
                activePlayer?.let { p ->
                    runCatching {
                        p.stop()
                        p.clearMediaItems()
                    }
                }
                currentQueueIndex = -1
                _currentTrack.value = null
                _isPlaying.value = false
                _playbackAnchor.value = PlaybackAnchor()
                updatePositionTickerState()
            } else {
                val wasVideoMode = _currentMode.value == PlaybackMode.VIDEO
                val lostVideo = wasVideoMode && !refreshed.hasVideo
                _currentTrack.value = refreshed
                currentQueueIndex = activeQueue.indexOfFirst { it.trackId == refreshed.trackId }
                    .takeIf { it >= 0 } ?: currentQueueIndex.coerceIn(-1, activeQueue.lastIndex)

                if (lostVideo) {
                    _currentMode.value = PlaybackMode.AUDIO
                    trackModeOverrides[refreshed.trackId] = PlaybackMode.AUDIO
                    // If the player was streaming the deleted video URI, seamlessly re-bind to surviving audio URI
                    val p = activePlayer
                    if (p != null) {
                        val pos = p.currentPosition.coerceAtLeast(0L)
                        val shouldPlay = p.playWhenReady && p.playbackState != Player.STATE_ENDED
                        val item = buildMediaItem(refreshed, PlaybackMode.AUDIO)
                        suppressNextTransitionHistoryPush = true
                        enforceLosslessParameters(p)
                        p.setMediaItems(listOf(item), 0, pos)
                        p.prepare()
                        if (shouldPlay) p.play() else p.pause()
                    }
                    updateDiagnosticsMetadata(refreshed, PlaybackMode.AUDIO)
                }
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
     * Advances to the NEXT track/video in the active queue and automatically resumes playback
     * even when paused, recording the departed track in the playback history stack.
     */
    fun skipNext() {
        val p = activePlayer ?: return
        val nextIdx = resolveNextQueueIndex(p)
        if (nextIdx == null || nextIdx !in activeQueue.indices) return

        val nextTrack = activeQueue[nextIdx]
        pushCurrentToHistory(nextTrackId = nextTrack.trackId)
        suppressNextTransitionHistoryPush = true

        enforceLosslessParameters(p)
        if (nextIdx < p.mediaItemCount) {
            p.seekTo(nextIdx, 0L)
            p.prepare()
            p.play()
            applyOptimisticIndex(nextIdx)
            syncAnchorNow()
        } else {
            playQueueInternal(
                tracks = activeQueue,
                startIndex = nextIdx,
                initialMode = activeQueueDefaultMode,
                queueDefaultMode = activeQueueDefaultMode,
                recordPreviousInHistory = false
            )
        }
    }

    /**
     * Returns to the ACTUALLY PREVIOUSLY PLAYED video/song from the playback history stack
     * (never merely resetting the current track to 0:00 when a previous item exists),
     * falling back to queue index - 1 only if history is empty, and automatically resumes playback.
     */
    fun skipPrevious() {
        val prevEntry = if (playHistoryStack.isNotEmpty()) playHistoryStack.removeLast() else null
        if (prevEntry != null) {
            val p = activePlayer
            val sameQueue = prevEntry.queue === activeQueue &&
                prevEntry.index in activeQueue.indices &&
                p != null &&
                p.mediaItemCount == activeQueue.size &&
                prevEntry.mode == resolveAllowedMode(
                    prevEntry.track,
                    trackModeOverrides[prevEntry.track.trackId] ?: activeQueueDefaultMode ?: defaultModeFor(prevEntry.track)
                )

            if (sameQueue) {
                suppressNextTransitionHistoryPush = true
                enforceLosslessParameters(p!!)
                p.seekTo(prevEntry.index, 0L)
                p.prepare()
                p.play()
                applyOptimisticIndex(prevEntry.index, forcedMode = prevEntry.mode)
                syncAnchorNow()
            } else {
                playQueueInternal(
                    tracks = prevEntry.queue,
                    startIndex = prevEntry.index,
                    initialMode = prevEntry.mode,
                    queueDefaultMode = prevEntry.queueDefaultMode,
                    recordPreviousInHistory = false
                )
            }
            return
        }

        val p = activePlayer ?: return
        enforceLosslessParameters(p)
        val fallbackPrevIdx = resolveQueuePreviousIndex(p)
        if (fallbackPrevIdx != null && fallbackPrevIdx in activeQueue.indices && fallbackPrevIdx < p.mediaItemCount) {
            suppressNextTransitionHistoryPush = true
            p.seekTo(fallbackPrevIdx, 0L)
            p.prepare()
            p.play()
            applyOptimisticIndex(fallbackPrevIdx)
            syncAnchorNow()
        } else {
            seekTo(0L)
            p.prepare()
            p.play()
            syncAnchorNow()
        }
    }

    fun pausePlayback() {
        activePlayer?.pause()
    }

    fun currentPositionMs(): Long {
        return activePlayer?.currentPosition?.coerceAtLeast(0L) ?: _playbackAnchor.value.positionMs
    }

    fun setRepeatMode(mode: Int) {
        _repeatMode.value = mode
        activePlayer?.repeatMode = mode
    }

    private fun resolveNextQueueIndex(p: Player?): Int? {
        if (activeQueue.size <= 1) return null
        val curIdx = currentQueueIndex.takeIf { it in activeQueue.indices }
            ?: p?.currentMediaItemIndex?.takeIf { it in activeQueue.indices }
            ?: return null
        return when {
            curIdx < activeQueue.lastIndex -> curIdx + 1
            (p?.repeatMode ?: _repeatMode.value) == Player.REPEAT_MODE_ALL -> 0
            else -> null
        }
    }

    private fun resolveQueuePreviousIndex(p: Player?): Int? {
        if (activeQueue.size <= 1) return null
        val curIdx = currentQueueIndex.takeIf { it in activeQueue.indices }
            ?: p?.currentMediaItemIndex?.takeIf { it in activeQueue.indices }
            ?: return null
        return when {
            curIdx > 0 -> curIdx - 1
            (p?.repeatMode ?: _repeatMode.value) == Player.REPEAT_MODE_ALL -> activeQueue.lastIndex
            else -> null
        }
    }

    private fun applyOptimisticIndex(targetIdx: Int, forcedMode: PlaybackMode? = null) {
        if (targetIdx != C.INDEX_UNSET && targetIdx in activeQueue.indices) {
            val next = activeQueue[targetIdx]
            val resolvedMode = resolveAllowedMode(
                track = next,
                requested = forcedMode ?: trackModeOverrides[next.trackId] ?: activeQueueDefaultMode ?: defaultModeFor(next)
            )
            currentQueueIndex = targetIdx
            _currentTrack.value = next
            _currentMode.value = resolvedMode
            if (resolvedMode == PlaybackMode.VIDEO) {
                _videoSurfaceRebindNonce.value = _videoSurfaceRebindNonce.value + 1
            }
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
        val p = activePlayer
        val curIdx = explicitIndex
            ?: currentQueueIndex.takeIf { it in queue.indices }
            ?: p?.currentMediaItemIndex?.takeIf { it in queue.indices }
            ?: -1

        val repeatAll = (p?.repeatMode ?: _repeatMode.value) == Player.REPEAT_MODE_ALL
        val queuePrev = if (queue.size > 1 && curIdx in queue.indices) {
            val prevIdx = if (curIdx > 0) curIdx - 1 else if (repeatAll) queue.lastIndex else -1
            queue.getOrNull(prevIdx)
        } else {
            null
        }
        val queueNext = if (queue.size > 1 && curIdx in queue.indices) {
            val nextIdx = if (curIdx < queue.lastIndex) curIdx + 1 else if (repeatAll) 0 else -1
            queue.getOrNull(nextIdx)
        } else {
            null
        }

        // Previous carousel slot previews the ACTUALLY previously played video/song first!
        _previousTrack.value = playHistoryStack.lastOrNull()?.track ?: queuePrev
        _nextTrack.value = queueNext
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
        audioBitrateProbeJob?.cancel()
        audioBitrateProbeJob = null
        lastQualityTrackUri = null
        _qualityBadges.value = MediaQualityBadges()
        pendingPlayRequest = null
        positionTickerJob?.cancel()
        positionTickerJob = null
        playHistoryStack.clear()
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
        private const val MAX_PLAY_HISTORY_SIZE = 100
    }
}
