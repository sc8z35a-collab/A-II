package com.aii.player.playback

import android.content.Context
import android.media.AudioAttributes as PlatformAudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.net.Uri
import android.os.SystemClock
import android.util.Log
import android.view.TextureView
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.Tracks
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.analytics.AnalyticsListener
import com.aii.player.data.model.MediaQualityBadges
import com.aii.player.data.model.MediaQualityClassifier
import com.aii.player.data.model.PlaybackMode
import com.aii.player.data.model.VideoItem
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
 * 3-slot pre-warmed ExoPlayer pool dedicated to fullscreen vertical Shorts:
 * - Pre-warms [activeIndex - 1], [activeIndex], and [activeIndex + 1] onto dedicated TextureViews
 * - Feeds live audio telemetry for the active Short slot into [AudioDiagnosticsMonitor]
 * - Honors saved resume positions when returning to previously watched Shorts
 * - Releases all hardware decoders immediately upon leaving Shorts
 */
@OptIn(UnstableApi::class)
class ShortsPlayerPool(context: Context) {

    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val audioManager = appContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
    private var audioFocusRequest: AudioFocusRequest? = null
    private var focusListener: AudioManager.OnAudioFocusChangeListener? = null
    private var hasAudioFocus = false
    private var transientFocusLoss = false
    private var backgroundPaused = false
    private val mayPlay: Boolean
        get() = isPoolActive && !backgroundPaused && !_isUserPaused.value && hasAudioFocus
    private var activeDiagnosticsSlot: PoolSlot? = null
    private var activeDiagnosticsListener: AnalyticsListener? = null

    private val mediaAudioAttributes: AudioAttributes =
        LosslessRenderersFactory.LOSSLESS_AUDIO_ATTRIBUTES

    private inner class PoolSlot(val id: Int) {
        val player: ExoPlayer = buildShortExoPlayer()
        var boundUri: String? = null
        var boundTitle: String = ""
        var attachedTextureView: TextureView? = null
        var renderedFirstFrameUri: String? = null
        var aspectRatio: Float = 9f / 16f
        var knownDurationMs: Long = 0L
        var knownWidth: Int = 0
        var knownHeight: Int = 0
        var qualityBadges: MediaQualityBadges = MediaQualityBadges()
        var audioProbeJob: Job? = null

        val listener = object : Player.Listener {
            override fun onRenderedFirstFrame() {
                val uri = boundUri ?: return
                if (renderedFirstFrameUri != uri) {
                    renderedFirstFrameUri = uri
                    publishRenderedUris()
                }
            }

            override fun onVideoSizeChanged(videoSize: VideoSize) {
                if (videoSize.width > 0 && videoSize.height > 0) {
                    val ratio = (videoSize.width.toFloat() * videoSize.pixelWidthHeightRatio) /
                        videoSize.height.toFloat()
                    if (ratio in 0.25f..1.5f) {
                        aspectRatio = ratio
                        if (boundUri != null && boundUri == _activeUri.value) {
                            _activeAspectRatio.value = ratio
                        }
                    }
                    val hiRes = MediaQualityClassifier.isHiResResolution(videoSize.width, videoSize.height)
                    if (qualityBadges.isHiRes != hiRes) {
                        qualityBadges = qualityBadges.copy(isHiRes = hiRes)
                        publishActiveQualityBadges()
                    }
                }
            }

            override fun onTracksChanged(tracks: Tracks) {
                val uri = boundUri ?: return
                val inspection = MediaQualityClassifier.inspectTracks(tracks)
                qualityBadges = inspection.toBadges(fallbackWidth = knownWidth, fallbackHeight = knownHeight)
                publishActiveQualityBadges()

                if (!inspection.hasAudioBitrateInfo) {
                    audioProbeJob?.cancel()
                    audioProbeJob = scope.launch {
                        val probedBps = MediaQualityClassifier.probeAudioBitrateBps(appContext, uri)
                        if (boundUri == uri && probedBps > 0) {
                            val hiAudio = MediaQualityClassifier.isHiAudioBitrate(probedBps)
                            if (qualityBadges.isHiAudio != hiAudio) {
                                qualityBadges = qualityBadges.copy(isHiAudio = hiAudio)
                                publishActiveQualityBadges()
                            }
                        }
                    }
                }
            }

            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                if (boundUri == _activeUri.value && boundUri != null &&
                    reason == Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_BECOMING_NOISY
                ) {
                    _isUserPaused.value = true
                    abandonAudioFocus()
                }
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                if (boundUri != null && boundUri == _activeUri.value) {
                    _isActivePlaying.value = isPlaying
                    syncAnchorNow()
                    updateAnchorTicker()
                }
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                if (boundUri != null && boundUri == _activeUri.value) {
                    syncAnchorNow()
                    updateAnchorTicker()
                }
            }

            override fun onPositionDiscontinuity(
                oldPosition: Player.PositionInfo,
                newPosition: Player.PositionInfo,
                reason: Int
            ) {
                if (boundUri != null && boundUri == _activeUri.value) {
                    syncAnchorNow()
                }
            }

            override fun onPlayerError(error: PlaybackException) {
                val failedUri = boundUri
                Log.e(TAG, "Short playback error on $failedUri (${error.errorCodeName}): ${error.message}", error)
                if (!failedUri.isNullOrBlank()) {
                    onShortPlaybackError?.invoke(failedUri)
                }
            }
        }

        init {
            player.addListener(listener)
        }

        fun attachSurface(tv: TextureView) {
            if (attachedTextureView === tv) return
            attachedTextureView?.let { old ->
                runCatching { player.clearVideoTextureView(old) }
            }
            attachedTextureView = tv
            runCatching { player.setVideoTextureView(tv) }
        }

        fun clearSurface() {
            val old = attachedTextureView ?: return
            attachedTextureView = null
            runCatching { player.clearVideoTextureView(old) }
        }

        fun resetForUnbind() {
            audioProbeJob?.cancel()
            audioProbeJob = null
            clearSurface()
            boundUri = null
            boundTitle = ""
            renderedFirstFrameUri = null
            knownDurationMs = 0L
            knownWidth = 0
            knownHeight = 0
            qualityBadges = MediaQualityBadges()
            runCatching {
                player.playWhenReady = false
                player.volume = 0f
                player.stop()
                player.clearMediaItems()
            }
        }

        fun release() {
            audioProbeJob?.cancel()
            audioProbeJob = null
            clearSurface()
            player.removeListener(listener)
            runCatching {
                player.stop()
                player.release()
            }
        }
    }

    private val slots = ArrayList<PoolSlot>(MAX_POOL_SIZE)
    private val registeredSurfaces = HashMap<String, TextureView>()
    private var anchorTickerJob: Job? = null
    private var isPoolActive: Boolean = false

    var onShortPlaybackError: ((failedUri: String) -> Unit)? = null

    private val _activeUri = MutableStateFlow<String?>(null)
    val activeUri: StateFlow<String?> = _activeUri.asStateFlow()

    private val _isUserPaused = MutableStateFlow(false)
    val isUserPaused: StateFlow<Boolean> = _isUserPaused.asStateFlow()

    private val _isActivePlaying = MutableStateFlow(false)
    val isActivePlaying: StateFlow<Boolean> = _isActivePlaying.asStateFlow()

    private val _activeAspectRatio = MutableStateFlow(9f / 16f)
    val activeAspectRatio: StateFlow<Float> = _activeAspectRatio.asStateFlow()

    private val _activeQualityBadges = MutableStateFlow(MediaQualityBadges())
    val activeQualityBadges: StateFlow<MediaQualityBadges> = _activeQualityBadges.asStateFlow()

    private val _playbackAnchor = MutableStateFlow(PlaybackAnchor())
    val playbackAnchor: StateFlow<PlaybackAnchor> = _playbackAnchor.asStateFlow()

    private val _renderedUris = MutableStateFlow<Set<String>>(emptySet())
    val renderedUris: StateFlow<Set<String>> = _renderedUris.asStateFlow()

    // A queued loss from an abandoned request must not interrupt a later request.
    private fun newFocusListener() = object : AudioManager.OnAudioFocusChangeListener {
        override fun onAudioFocusChange(focusChange: Int) {
            if (focusListener !== this) return
            when (focusChange) {
                AudioManager.AUDIOFOCUS_LOSS,
                AudioManager.AUDIOFOCUS_LOSS_TRANSIENT,
                AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> {
                    hasAudioFocus = false
                    transientFocusLoss = focusChange != AudioManager.AUDIOFOCUS_LOSS
                    if (!transientFocusLoss) {
                        _isUserPaused.value = true
                        abandonAudioFocus()
                    }
                    activeSlot()?.player?.pause()
                    _isActivePlaying.value = false
                }
                AudioManager.AUDIOFOCUS_GAIN -> {
                    hasAudioFocus = true
                    transientFocusLoss = false
                    if (mayPlay) {
                        activeSlot()?.player?.let { player ->
                            player.volume = LosslessRenderersFactory.ENFORCED_UNITY_GAIN
                            player.play()
                        }
                    }
                }
            }
        }
    }

    private fun buildShortExoPlayer(): ExoPlayer {
        val renderersFactory = LosslessRenderersFactory(appContext)
        val loadControl = DefaultLoadControl.Builder()
            .setBufferDurationsMs(
                /* minBufferMs = */ 1_500,
                /* maxBufferMs = */ 6_000,
                /* bufferForPlaybackMs = */ 0,
                /* bufferForPlaybackAfterRebufferMs = */ 0
            )
            .setBackBuffer(0, false)
            .build()

        return ExoPlayer.Builder(appContext, renderersFactory)
            .setLoadControl(loadControl)
            .setAudioAttributes(mediaAudioAttributes, /* handleAudioFocus = */ false)
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_LOCAL)
            .setVideoChangeFrameRateStrategy(C.VIDEO_CHANGE_FRAME_RATE_STRATEGY_OFF)
            .build()
            .apply {
                volume = 0f
                LosslessRenderersFactory.applyUnconstrainedLosslessParameters(this, unityVolume = false)
                repeatMode = Player.REPEAT_MODE_ONE
            }
    }

    /**
     * Activates Shorts playback and pre-warms [activeIndex], [activeIndex + 1], and [activeIndex - 1].
     * Applies [initialStartPositionMs] whenever resuming a previously watched Short.
     */
    fun syncWindow(
        videos: List<VideoItem>,
        activeIndex: Int,
        initialStartPositionMs: Long? = null,
        resetUserPaused: Boolean = true
    ) {
        if (videos.isEmpty()) {
            releaseAll()
            return
        }

        isPoolActive = true
        if (resetUserPaused) {
            _isUserPaused.value = false
        }
        requestAudioFocusIfNeeded()

        val safeIndex = activeIndex.coerceIn(0, videos.lastIndex)
        val activeVideo = videos[safeIndex]
        val previousActiveUri = _activeUri.value
        _activeUri.value = activeVideo.uriString

        if (previousActiveUri != null && previousActiveUri != activeVideo.uriString) {
            slots.firstOrNull { it.boundUri == previousActiveUri }?.let { prev ->
                prev.player.volume = 0f
                prev.player.playWhenReady = false
                prev.player.pause()
            }
        }

        val desiredVideos = ArrayList<VideoItem>(MAX_POOL_SIZE)
        val desiredUriSet = LinkedHashSet<String>(MAX_POOL_SIZE)
        for (idx in listOf(safeIndex, safeIndex + 1, safeIndex - 1)) {
            if (idx in videos.indices) {
                val v = videos[idx]
                if (desiredUriSet.add(v.uriString)) {
                    desiredVideos.add(v)
                }
            }
        }

        while (slots.size < desiredVideos.size) {
            slots.add(PoolSlot(slots.size))
        }

        for (slot in slots) {
            val uri = slot.boundUri
            if (uri != null && uri !in desiredUriSet) {
                if (slot === activeDiagnosticsSlot) {
                    detachActiveDiagnostics()
                }
                slot.resetForUnbind()
            }
        }

        for (video in desiredVideos) {
            val existing = slots.firstOrNull { it.boundUri == video.uriString }
            val isTargetActive = video.uriString == activeVideo.uriString

            if (existing == null) {
                val freeSlot = slots.firstOrNull { it.boundUri == null } ?: continue
                freeSlot.boundUri = video.uriString
                freeSlot.boundTitle = video.title
                freeSlot.renderedFirstFrameUri = null
                freeSlot.knownDurationMs = video.durationMs.coerceAtLeast(0L)
                freeSlot.knownWidth = video.width
                freeSlot.knownHeight = video.height
                freeSlot.qualityBadges = MediaQualityBadges(
                    isHiRes = MediaQualityClassifier.isHiResResolution(video.width, video.height),
                    isHiAudio = false
                )
                freeSlot.aspectRatio = if (video.width > 0 && video.height > 0) {
                    (video.width.toFloat() / video.height.toFloat()).coerceIn(0.35f, 1.0f)
                } else {
                    9f / 16f
                }

                registeredSurfaces[video.uriString]?.let { tv ->
                    freeSlot.attachSurface(tv)
                }

                val startPos = if (isTargetActive && initialStartPositionMs != null && initialStartPositionMs > 0L) {
                    val dur = video.durationMs
                    if (dur > 0L) initialStartPositionMs.coerceIn(0L, (dur - 400L).coerceAtLeast(0L))
                    else initialStartPositionMs.coerceAtLeast(0L)
                } else {
                    0L
                }

                val shouldPlayNow = isTargetActive && mayPlay
                freeSlot.player.apply {
                    repeatMode = Player.REPEAT_MODE_ONE
                    playbackParameters = PlaybackParameters.DEFAULT
                    volume = if (shouldPlayNow) LosslessRenderersFactory.ENFORCED_UNITY_GAIN else 0f
                    playWhenReady = shouldPlayNow
                    setMediaItem(MediaItem.fromUri(Uri.parse(video.uriString)), startPos)
                    prepare()
                }
            } else {
                existing.boundTitle = video.title
                registeredSurfaces[video.uriString]?.let { tv ->
                    existing.attachSurface(tv)
                }
                if (isTargetActive) {
                    val shouldPlayNow = mayPlay
                    existing.player.apply {
                        repeatMode = Player.REPEAT_MODE_ONE
                        playbackParameters = PlaybackParameters.DEFAULT
                        if (initialStartPositionMs != null && initialStartPositionMs > 0L &&
                            (previousActiveUri == null || previousActiveUri != video.uriString)
                        ) {
                            val dur = video.durationMs
                            val clamped = if (dur > 0L) {
                                initialStartPositionMs.coerceIn(0L, (dur - 400L).coerceAtLeast(0L))
                            } else {
                                initialStartPositionMs.coerceAtLeast(0L)
                            }
                            if (kotlin.math.abs(currentPosition - clamped) > 400L) {
                                seekTo(clamped)
                            }
                        }
                        volume = if (shouldPlayNow) LosslessRenderersFactory.ENFORCED_UNITY_GAIN else 0f
                        if (playbackState == Player.STATE_IDLE) prepare()
                        playWhenReady = shouldPlayNow
                        if (shouldPlayNow) play() else pause()
                    }
                } else {
                    existing.player.volume = 0f
                    existing.player.playWhenReady = false
                    existing.player.pause()
                }
            }
        }

        val currentActiveSlot = activeSlot()
        attachDiagnosticsToActiveSlot(currentActiveSlot)
        if (currentActiveSlot != null) {
            _activeAspectRatio.value = currentActiveSlot.aspectRatio
            _isActivePlaying.value = currentActiveSlot.player.isPlaying ||
                (currentActiveSlot.player.playWhenReady && mayPlay)
        } else {
            _isActivePlaying.value = false
        }

        publishActiveQualityBadges()
        publishRenderedUris()
        syncAnchorNow()
        updateAnchorTicker()
    }

    private fun attachDiagnosticsToActiveSlot(slot: PoolSlot?) {
        if (slot === activeDiagnosticsSlot) {
            if (slot != null) {
                AudioDiagnosticsMonitor.updateActiveSource(
                    title = slot.boundTitle,
                    mode = PlaybackMode.VIDEO,
                    sourceKindLabel = "SHORT"
                )
            }
            return
        }
        detachActiveDiagnostics()
        if (slot == null) return
        val listener = AudioDiagnosticsMonitor.createAnalyticsListener(appContext)
        slot.player.addAnalyticsListener(listener)
        activeDiagnosticsSlot = slot
        activeDiagnosticsListener = listener
        AudioDiagnosticsMonitor.updateActiveSource(
            title = slot.boundTitle,
            mode = PlaybackMode.VIDEO,
            sourceKindLabel = "SHORT"
        )
        AudioDiagnosticsMonitor.refreshSystemOutput(appContext)
    }

    private fun detachActiveDiagnostics() {
        val slot = activeDiagnosticsSlot
        val listener = activeDiagnosticsListener
        if (slot != null && listener != null) {
            runCatching { slot.player.removeAnalyticsListener(listener) }
        }
        activeDiagnosticsSlot = null
        activeDiagnosticsListener = null
    }

    fun registerTextureView(uri: String, textureView: TextureView) {
        registeredSurfaces[uri] = textureView
        val slot = slots.firstOrNull { it.boundUri == uri } ?: return
        slot.attachSurface(textureView)
    }

    fun unregisterTextureView(uri: String, textureView: TextureView) {
        if (registeredSurfaces[uri] === textureView) {
            registeredSurfaces.remove(uri)
        }
        for (slot in slots) {
            if (slot.attachedTextureView === textureView) {
                slot.clearSurface()
            }
        }
    }

    fun togglePlayPause() {
        val slot = activeSlot() ?: return
        val nextPaused = !_isUserPaused.value
        _isUserPaused.value = nextPaused
        if (nextPaused) {
            slot.player.playWhenReady = false
            slot.player.pause()
            _isActivePlaying.value = false
            abandonAudioFocus()
        } else {
            requestAudioFocusIfNeeded()
            if (!mayPlay) return
            slot.player.volume = LosslessRenderersFactory.ENFORCED_UNITY_GAIN
            slot.player.playbackParameters = PlaybackParameters.DEFAULT
            if (slot.player.playbackState == Player.STATE_IDLE) {
                slot.player.prepare()
            }
            slot.player.playWhenReady = true
            slot.player.play()
            _isActivePlaying.value = true
        }
        syncAnchorNow()
        updateAnchorTicker()
    }

    fun seekTo(positionMs: Long) {
        val slot = activeSlot() ?: return
        val clamped = positionMs.coerceAtLeast(0L)
        slot.player.seekTo(clamped)
        _playbackAnchor.value = _playbackAnchor.value.copy(
            positionMs = clamped,
            anchorElapsedMs = SystemClock.elapsedRealtime()
        )
    }

    fun currentPositionMs(): Long {
        return activeSlot()?.player?.currentPosition?.coerceAtLeast(0L)
            ?: _playbackAnchor.value.positionMs
    }

    fun positionForUri(uri: String): Long? {
        return slots.firstOrNull { it.boundUri == uri }?.player?.currentPosition?.coerceAtLeast(0L)
    }

    fun pauseForBackground() {
        backgroundPaused = true
        val slot = activeSlot()
        if (slot != null) {
            slot.player.playWhenReady = false
            slot.player.pause()
            _isActivePlaying.value = false
        }
        abandonAudioFocus()
        syncAnchorNow()
        updateAnchorTicker()
    }

    fun resumeFromForeground() {
        backgroundPaused = false
        if (!isPoolActive || _isUserPaused.value) return
        val slot = activeSlot() ?: return
        requestAudioFocusIfNeeded()
        if (!mayPlay) return
        slot.player.volume = LosslessRenderersFactory.ENFORCED_UNITY_GAIN
        if (slot.player.playbackState == Player.STATE_IDLE) {
            slot.player.prepare()
        }
        slot.player.playWhenReady = true
        slot.player.play()
        _isActivePlaying.value = true
        syncAnchorNow()
        updateAnchorTicker()
    }

    fun releaseAll() {
        isPoolActive = false
        anchorTickerJob?.cancel()
        anchorTickerJob = null
        detachActiveDiagnostics()
        abandonAudioFocus()

        for (slot in slots) {
            slot.release()
        }
        slots.clear()
        registeredSurfaces.clear()

        _activeUri.value = null
        _isUserPaused.value = false
        _isActivePlaying.value = false
        _activeQualityBadges.value = MediaQualityBadges()
        _renderedUris.value = emptySet()
        _playbackAnchor.value = PlaybackAnchor()
    }

    private fun activeSlot(): PoolSlot? {
        val uri = _activeUri.value ?: return null
        return slots.firstOrNull { it.boundUri == uri }
    }

    private fun publishActiveQualityBadges() {
        _activeQualityBadges.value = activeSlot()?.qualityBadges ?: MediaQualityBadges()
    }

    private fun publishRenderedUris() {
        val ready = HashSet<String>(slots.size)
        for (slot in slots) {
            val uri = slot.renderedFirstFrameUri
            if (uri != null && uri == slot.boundUri) {
                ready.add(uri)
            }
        }
        _renderedUris.value = ready
    }

    private fun updateAnchorTicker() {
        val slot = activeSlot()
        val shouldRun = isPoolActive && slot != null && slot.player.isPlaying
        if (!shouldRun) {
            anchorTickerJob?.cancel()
            anchorTickerJob = null
            return
        }
        if (anchorTickerJob?.isActive == true) return
        anchorTickerJob = scope.launch {
            while (isActive) {
                syncAnchorNow()
                delay(1_000L)
            }
        }
    }

    private fun syncAnchorNow() {
        val slot = activeSlot()
        if (slot == null) {
            _playbackAnchor.value = PlaybackAnchor()
            return
        }
        val p = slot.player
        val pos = p.currentPosition.coerceAtLeast(0L)
        val dur = p.duration.takeIf { it != C.TIME_UNSET && it > 0L } ?: slot.knownDurationMs
        _playbackAnchor.value = PlaybackAnchor(
            positionMs = pos,
            durationMs = dur,
            anchorElapsedMs = SystemClock.elapsedRealtime(),
            isPlaying = p.isPlaying
        )
    }

    private fun requestAudioFocusIfNeeded() {
        if (hasAudioFocus || transientFocusLoss || backgroundPaused || _isUserPaused.value) return
        val manager = audioManager ?: return
        val request = audioFocusRequest ?: AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
            .setAudioAttributes(
                PlatformAudioAttributes.Builder()
                    .setUsage(PlatformAudioAttributes.USAGE_MEDIA)
                    .setContentType(PlatformAudioAttributes.CONTENT_TYPE_MUSIC)
                    .build()
            )
            .setWillPauseWhenDucked(true)
            .setOnAudioFocusChangeListener(newFocusListener().also { focusListener = it })
            .build()
            .also { audioFocusRequest = it }
        val result = runCatching { manager.requestAudioFocus(request) }.getOrDefault(AudioManager.AUDIOFOCUS_REQUEST_FAILED)
        hasAudioFocus = result == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        if (!hasAudioFocus) {
            audioFocusRequest = null
            focusListener = null
            _isUserPaused.value = true
        }
    }

    private fun abandonAudioFocus() {
        val req = audioFocusRequest
        audioFocusRequest = null
        focusListener = null
        hasAudioFocus = false
        transientFocusLoss = false
        if (req != null) runCatching { audioManager?.abandonAudioFocusRequest(req) }
    }

    companion object {
        private const val TAG = "AiiShortsPool"
        private const val MAX_POOL_SIZE = 3
    }
}
