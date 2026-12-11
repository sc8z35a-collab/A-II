package com.aii.player.playback

import android.content.ComponentName
import android.content.Context
import android.net.Uri
import android.os.Bundle
import androidx.core.content.ContextCompat
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.aii.player.data.model.LibraryTrack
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
 * Coordinates MediaController <-> PlaybackService with:
 * - Unified track queue management
 * - Instant YouTube-Music-style [Audio <-> Video] switching with offset compensation
 * - Video track disabling when listening in Audio mode for zero-waste screen-off playback
 * - Guaranteed unity gain (1.0f) and 1.0x playback speed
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

    private val _currentMode = MutableStateFlow(PlaybackMode.AUDIO)
    val currentMode: StateFlow<PlaybackMode> = _currentMode.asStateFlow()

    private val _isPlaying = MutableStateFlow(false)
    val isPlaying: StateFlow<Boolean> = _isPlaying.asStateFlow()

    private val _currentPositionMs = MutableStateFlow(0L)
    val currentPositionMs: StateFlow<Long> = _currentPositionMs.asStateFlow()

    private val _durationMs = MutableStateFlow(0L)
    val durationMs: StateFlow<Long> = _durationMs.asStateFlow()

    private val _repeatMode = MutableStateFlow(Player.REPEAT_MODE_OFF)
    val repeatMode: StateFlow<Int> = _repeatMode.asStateFlow()

    private val _shuffleEnabled = MutableStateFlow(false)
    val shuffleEnabled: StateFlow<Boolean> = _shuffleEnabled.asStateFlow()

    private var isAppInForeground: Boolean = true

    private val playerListener = object : Player.Listener {
        override fun onIsPlayingChanged(isPlaying: Boolean) {
            _isPlaying.value = isPlaying
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            syncProgressNow()
        }

        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            val trackId = mediaItem?.mediaId ?: return
            val matched = activeQueue.firstOrNull { it.trackId == trackId }
            if (matched != null) {
                val modeFromExtras = mediaItem.mediaMetadata.extras
                    ?.getString(EXTRA_MODE)
                    ?.let { runCatching { PlaybackMode.valueOf(it) }.getOrNull() }
                    ?: trackModeOverrides[trackId]
                    ?: defaultModeFor(matched)

                _currentTrack.value = matched
                _currentMode.value = modeFromExtras
                applyVideoTrackPolicy(modeFromExtras, isAppInForeground)
                updateDiagnosticsMetadata(matched, modeFromExtras)
            }
            syncProgressNow()
        }

        override fun onRepeatModeChanged(repeatMode: Int) {
            _repeatMode.value = repeatMode
        }

        override fun onShuffleModeEnabledChanged(shuffleModeEnabled: Boolean) {
            _shuffleEnabled.value = shuffleModeEnabled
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
                    startPositionTicker()
                }
            },
            ContextCompat.getMainExecutor(context)
        )
    }

    fun playQueue(
        tracks: List<LibraryTrack>,
        startIndex: Int,
        initialMode: PlaybackMode? = null
    ) {
        val mediaController = controller ?: return
        if (tracks.isEmpty()) return

        val safeIndex = startIndex.coerceIn(0, tracks.lastIndex)
        activeQueue = tracks
        val targetTrack = tracks[safeIndex]
        val resolvedMode = resolveAllowedMode(
            track = targetTrack,
            requested = initialMode ?: defaultModeFor(targetTrack)
        )
        trackModeOverrides[targetTrack.trackId] = resolvedMode

        val mediaItems = tracks.mapIndexed { index, track ->
            val mode = if (index == safeIndex) resolvedMode else defaultModeFor(track)
            buildMediaItem(track, mode)
        }

        enforceLosslessParameters(mediaController)
        applyVideoTrackPolicy(resolvedMode, isAppInForeground)
        mediaController.setMediaItems(mediaItems, safeIndex, 0L)
        mediaController.prepare()
        mediaController.play()

        _currentTrack.value = targetTrack
        _currentMode.value = resolvedMode
        updateDiagnosticsMetadata(targetTrack, resolvedMode)
        syncProgressNow()
    }

    /**
     * Switches instantaneously between Audio (Song) and Video for the currently playing track
     * while preserving queue position and converting playback timestamp using the pair's offset.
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
            val currentPos = mediaController.currentPosition.coerceAtLeast(0L)
            val wasPlaying = mediaController.playWhenReady
            val currentIndex = mediaController.currentMediaItemIndex

            val targetPos = when (resolvedTarget) {
                PlaybackMode.VIDEO -> SyncPositionCalculator.audioToVideoPositionMs(
                    audioPositionMs = currentPos,
                    videoOffsetMs = track.videoOffsetMs,
                    videoDurationMs = track.durationForMode(PlaybackMode.VIDEO)
                )
                PlaybackMode.AUDIO -> SyncPositionCalculator.videoToAudioPositionMs(
                    videoPositionMs = currentPos,
                    videoOffsetMs = track.videoOffsetMs,
                    audioDurationMs = track.durationForMode(PlaybackMode.AUDIO)
                )
            }

            val replacement = buildMediaItem(track, resolvedTarget)
            applyVideoTrackPolicy(resolvedTarget, isAppInForeground)

            if (currentIndex in 0 until mediaController.mediaItemCount) {
                mediaController.replaceMediaItem(currentIndex, replacement)
                mediaController.seekTo(currentIndex, targetPos)
            } else {
                mediaController.setMediaItem(replacement, targetPos)
                mediaController.prepare()
            }
            enforceLosslessParameters(mediaController)
            mediaController.playWhenReady = wasPlaying
            if (wasPlaying) {
                mediaController.play()
            }
        } else {
            // Standalone labeled video: same file, simply toggle video track decoding/rendering
            applyVideoTrackPolicy(resolvedTarget, isAppInForeground)
        }

        updateDiagnosticsMetadata(track, resolvedTarget)
        syncProgressNow()
    }

    /**
     * Keeps active queue & current track metadata fresh when the user links/unlinks pairs
     * or changes sync offset without interrupting current playback.
     */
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
        controller?.seekTo(positionMs.coerceAtLeast(0L))
        _currentPositionMs.value = positionMs.coerceAtLeast(0L)
    }

    fun seekRelative(deltaMs: Long) {
        val mediaController = controller ?: return
        val target = (mediaController.currentPosition + deltaMs).coerceAtLeast(0L)
        val dur = mediaController.duration
        val clamped = if (dur > 0L) target.coerceAtMost(dur) else target
        mediaController.seekTo(clamped)
        _currentPositionMs.value = clamped
    }

    fun skipNext() {
        val mediaController = controller ?: return
        if (mediaController.hasNextMediaItem()) {
            mediaController.seekToNextMediaItem()
        }
    }

    fun skipPrevious() {
        val mediaController = controller ?: return
        if (mediaController.currentPosition > 3000L) {
            mediaController.seekTo(0L)
        } else if (mediaController.hasPreviousMediaItem()) {
            mediaController.seekToPreviousMediaItem()
        } else {
            mediaController.seekTo(0L)
        }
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
     * Called when Activity enters background / screen turns off.
     * Detaches video surface safely while keeping audio track playing uninterrupted.
     */
    fun onAppBackgrounded() {
        isAppInForeground = false
        controller?.clearVideoSurface()
        applyVideoTrackPolicy(_currentMode.value, isForeground = false)
    }

    /**
     * Called when Activity returns to foreground / screen turns on.
     */
    fun onAppForegrounded() {
        isAppInForeground = true
        applyVideoTrackPolicy(_currentMode.value, isForeground = true)
    }

    fun release() {
        positionTickerJob?.cancel()
        controller?.removeListener(playerListener)
        controllerFuture?.let { MediaController.releaseFuture(it) }
        controllerFuture = null
        controller = null
        _player.value = null
    }

    private fun startPositionTicker() {
        positionTickerJob?.cancel()
        positionTickerJob = scope.launch {
            while (isActive) {
                syncProgressNow()
                delay(250L)
            }
        }
    }

    private fun syncProgressNow() {
        val mediaController = controller ?: return
        val pos = mediaController.currentPosition.coerceAtLeast(0L)
        val dur = mediaController.duration.takeIf { it != C.TIME_UNSET && it > 0L }
            ?: _currentTrack.value?.durationForMode(_currentMode.value)
            ?: 0L
        _currentPositionMs.value = pos
        _durationMs.value = dur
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

    private fun applyVideoTrackPolicy(mode: PlaybackMode, isForeground: Boolean) {
        val mediaController = controller ?: return
        // Disable video decoding when in AUDIO mode or when screen is off / app is backgrounded
        // to save battery while keeping the original audio track playing smoothly without interruption.
        val disableVideo = (mode == PlaybackMode.AUDIO) || !isForeground
        val updatedParams = mediaController.trackSelectionParameters
            .buildUpon()
            .setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, disableVideo)
            .build()
        mediaController.trackSelectionParameters = updatedParams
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
            putString(EXTRA_MODE, mode.name)
            putString(EXTRA_TRACK_KIND, track.kind.name)
        }
        val subtitle = when {
            track.isPaired && mode == PlaybackMode.VIDEO -> "${track.subtitle} • 動画"
            track.isPaired && mode == PlaybackMode.AUDIO -> "${track.subtitle} • 曲"
            track.kind == TrackKind.VIDEO_LABELED && mode == PlaybackMode.VIDEO -> "曲ラベル動画 • 映像"
            track.kind == TrackKind.VIDEO_LABELED -> "曲ラベル動画 • 音声のみ"
            else -> track.subtitle
        }
        val metadata = MediaMetadata.Builder()
            .setTitle(track.title)
            .setArtist(subtitle)
            .setExtras(extras)
            .build()

        return MediaItem.Builder()
            .setMediaId(track.trackId)
            .setUri(uri)
            .setMediaMetadata(metadata)
            .build()
    }

    private fun updateDiagnosticsMetadata(track: LibraryTrack, mode: PlaybackMode) {
        val sourceKind = when {
            track.isPaired && mode == PlaybackMode.AUDIO -> "ペア音楽ファイル（原音素通し）"
            track.isPaired && mode == PlaybackMode.VIDEO -> "ペア動画ファイル（動画内音声トラック）"
            track.kind == TrackKind.VIDEO_LABELED && mode == PlaybackMode.VIDEO -> "曲ラベル動画（映像＋原音トラック）"
            track.kind == TrackKind.VIDEO_LABELED -> "曲ラベル動画（音声トラック直接再生・無変換）"
            else -> "ローカル音楽ファイル（原音素通し）"
        }
        AudioDiagnosticsMonitor.updateActiveSource(
            title = track.title,
            mode = mode,
            sourceKindLabel = sourceKind
        )
    }

    companion object {
        private const val EXTRA_MODE = "aii_playback_mode"
        private const val EXTRA_TRACK_KIND = "aii_track_kind"
    }
}
