package com.aii.player.playback

import android.content.ComponentName
import android.content.Context
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import androidx.compose.runtime.Immutable
import androidx.core.content.ContextCompat
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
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
 * - Low-power 1Hz anchor sync + zero-idle suspension when paused or backgrounded
 */
class PlaybackCoordinator(private val context: Context) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private var controllerFuture: ListenableFuture<MediaController>? = null
    private var controller: MediaController? = null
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

    private val _repeatMode = MutableStateFlow(Player.REPEAT_MODE_OFF)
    val repeatMode: StateFlow<Int> = _repeatMode.asStateFlow()

    private val _shuffleEnabled = MutableStateFlow(false)
    val shuffleEnabled: StateFlow<Boolean> = _shuffleEnabled.asStateFlow()

    private var isAppInForeground: Boolean = true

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

    fun connect() {
        if (controllerFuture != null) return
        val sessionToken = SessionToken(
            context,
            ComponentName(context, PlaybackService::class.java)
        )
        val future = MediaController.Builder(context, sessionToken).buildAsync()
        controllerFuture = future
        future.addListener(
            {
                runCatching {
                    val mediaController = future.get()
                    controller = mediaController
                    _player.value = mediaController
                    mediaController.addListener(playerListener)
                    _isPlaying.value = mediaController.isPlaying
                    _repeatMode.value = mediaController.repeatMode
                    _shuffleEnabled.value = mediaController.shuffleModeEnabled
                    enforceLosslessParameters(mediaController)
                    updateAdjacentTracks()
                    syncAnchorNow()
                    updatePositionTickerState()
                }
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
        val mediaController = controller ?: return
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

        val mediaItems = tracks.mapIndexed { index, track ->
            val mode = if (index == safeIndex) {
                resolvedMode
            } else {
                resolveAllowedMode(track, queueDefaultMode ?: defaultModeFor(track))
            }
            if (queueDefaultMode != null) {
                trackModeOverrides[track.trackId] = mode
            }
            buildMediaItem(track, mode)
        }

        enforceLosslessParameters(mediaController)
        mediaController.setMediaItems(mediaItems, safeIndex, 0L)
        mediaController.prepare()
        mediaController.play()

        _currentTrack.value = targetTrack
        _currentMode.value = resolvedMode
        updateAdjacentTracks(explicitIndex = safeIndex)
        updateDiagnosticsMetadata(targetTrack, resolvedMode)
        syncAnchorNow()
    }

    /**
     * Seamless zero-dropout switch between Audio and Video:
     * - Paired track: delegates to PlaybackService dual-player pre-decode handoff (0ms gap).
     * - Standalone labeled video: merely attaches/detaches TextureView surface in UI while
     *   leaving the active MediaCodecAudioRenderer & AudioTrack completely untouched (0ms gap).
     */
    fun switchMode(targetMode: PlaybackMode) {
        val mediaController = controller ?: return
        val track = _currentTrack.value ?: return
        val currentModeValue = _currentMode.value

        val resolvedTarget = resolveAllowedMode(track, targetMode)
        if (resolvedTarget == currentModeValue) return

        trackModeOverrides[track.trackId] = resolvedTarget
        _currentMode.value = resolvedTarget

        if (track.isPaired) {
            val args = Bundle().apply {
                putString(PlaybackService.EXTRA_TARGET_URI, track.uriForMode(resolvedTarget))
                putString(PlaybackService.EXTRA_TARGET_MEDIA_ID, track.trackId)
                putString(PlaybackService.EXTRA_TARGET_TITLE, track.title)
                putString(PlaybackService.EXTRA_TARGET_SUBTITLE, track.subtitle)
                putString(PlaybackService.EXTRA_TARGET_MODE, resolvedTarget.name)
                putString(PlaybackService.EXTRA_TARGET_TRACK_KIND, track.kind.name)
                putLong(PlaybackService.EXTRA_OFFSET_MS, track.videoOffsetMs)
                putBoolean(PlaybackService.EXTRA_TO_VIDEO, resolvedTarget == PlaybackMode.VIDEO)
                putLong(PlaybackService.EXTRA_TARGET_DURATION_MS, track.durationForMode(resolvedTarget))
            }
            mediaController.sendCustomCommand(
                SessionCommand(PlaybackService.ACTION_SEAMLESS_SWITCH, Bundle.EMPTY),
                args
            )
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
        val mediaController = controller ?: return
        if (mediaController.isPlaying) {
            mediaController.pause()
        } else {
            enforceLosslessParameters(mediaController)
            mediaController.play()
        }
    }

    fun seekTo(positionMs: Long) {
        val clamped = positionMs.coerceAtLeast(0L)
        controller?.seekTo(clamped)
        _playbackAnchor.value = _playbackAnchor.value.copy(
            positionMs = clamped,
            anchorElapsedMs = SystemClock.elapsedRealtime()
        )
    }

    /**
     * Advances to the next track/video and automatically resumes playback even when paused.
     */
    fun skipNext() {
        val mediaController = controller ?: return
        if (mediaController.hasNextMediaItem()) {
            val targetIdx = mediaController.nextMediaItemIndex
            enforceLosslessParameters(mediaController)
            mediaController.seekToNextMediaItem()
            mediaController.prepare()
            mediaController.play()
            applyOptimisticIndex(targetIdx)
            syncAnchorNow()
        } else if (activeQueue.size > 1 && mediaController.repeatMode == Player.REPEAT_MODE_ALL) {
            enforceLosslessParameters(mediaController)
            mediaController.seekTo(0, 0L)
            mediaController.prepare()
            mediaController.play()
            applyOptimisticIndex(0)
            syncAnchorNow()
        }
    }

    /**
     * Moves directly to the previous track/video (or restarts if at index 0) and automatically
     * resumes playback even when paused.
     */
    fun skipPrevious() {
        val mediaController = controller ?: return
        enforceLosslessParameters(mediaController)
        if (mediaController.hasPreviousMediaItem()) {
            val targetIdx = mediaController.previousMediaItemIndex
            mediaController.seekToPreviousMediaItem()
            mediaController.prepare()
            mediaController.play()
            applyOptimisticIndex(targetIdx)
            syncAnchorNow()
        } else {
            seekTo(0L)
            mediaController.prepare()
            mediaController.play()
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
        val mediaController = controller
        if (explicitIndex != null) {
            val repeatAll = (mediaController?.repeatMode ?: _repeatMode.value) == Player.REPEAT_MODE_ALL
            val prevIdx = if (explicitIndex > 0) explicitIndex - 1 else if (repeatAll) queue.lastIndex else -1
            val nextIdx = if (explicitIndex < queue.lastIndex) explicitIndex + 1 else if (repeatAll) 0 else -1
            _previousTrack.value = queue.getOrNull(prevIdx)
            _nextTrack.value = queue.getOrNull(nextIdx)
            return
        }
        val prevIdx = mediaController?.previousMediaItemIndex ?: C.INDEX_UNSET
        val nextIdx = mediaController?.nextMediaItemIndex ?: C.INDEX_UNSET
        _previousTrack.value = if (prevIdx != C.INDEX_UNSET) queue.getOrNull(prevIdx) else null
        _nextTrack.value = if (nextIdx != C.INDEX_UNSET) queue.getOrNull(nextIdx) else null
    }

    fun cycleRepeatMode() {
        val mediaController = controller ?: return
        val next = when (mediaController.repeatMode) {
            Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ALL
            Player.REPEAT_MODE_ALL -> Player.REPEAT_MODE_ONE
            else -> Player.REPEAT_MODE_OFF
        }
        mediaController.repeatMode = next
    }

    fun toggleShuffle() {
        val mediaController = controller ?: return
        mediaController.shuffleModeEnabled = !mediaController.shuffleModeEnabled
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
        syncAnchorNow()
        updatePositionTickerState()
    }

    fun release() {
        positionTickerJob?.cancel()
        positionTickerJob = null
        controller?.removeListener(playerListener)
        controllerFuture?.let { MediaController.releaseFuture(it) }
        controllerFuture = null
        controller = null
        _player.value = null
    }

    private fun updatePositionTickerState() {
        val shouldRun = isAppInForeground && _isPlaying.value && controller != null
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
        val mediaController = controller ?: return
        val pos = mediaController.currentPosition.coerceAtLeast(0L)
        val dur = mediaController.duration.takeIf { it != C.TIME_UNSET && it > 0L }
            ?: _currentTrack.value?.durationForMode(_currentMode.value)
            ?: 0L
        _playbackAnchor.value = PlaybackAnchor(
            positionMs = pos,
            durationMs = dur,
            anchorElapsedMs = SystemClock.elapsedRealtime(),
            isPlaying = mediaController.isPlaying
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
}
