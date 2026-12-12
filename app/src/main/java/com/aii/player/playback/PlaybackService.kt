package com.aii.player.playback

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.Surface
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.TextureView
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.SeekParameters
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionResult
import com.aii.player.MainActivity
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture

/**
 * Forwarding wrapper that remembers the active video Surface / TextureView / SurfaceHolder
 * attached by MediaController so PlaybackService can transfer it atomically onto the newly
 * swapped ExoPlayer during paired Audio <-> Video handoffs (preventing black video / audio-only).
 */
@OptIn(UnstableApi::class)
private class SurfaceTrackingForwardingPlayer(
    val underlying: ExoPlayer,
    var trackedSurface: Surface? = null,
    var trackedTextureView: TextureView? = null,
    var trackedSurfaceHolder: SurfaceHolder? = null,
    var trackedSurfaceView: SurfaceView? = null
) : ForwardingPlayer(underlying) {

    var isDetached: Boolean = false

    override fun setVideoSurface(surface: Surface?) {
        if (isDetached) return
        trackedSurface = surface
        if (surface != null) {
            trackedTextureView = null
            trackedSurfaceHolder = null
            trackedSurfaceView = null
        }
        super.setVideoSurface(surface)
    }

    override fun clearVideoSurface() {
        if (isDetached) return
        trackedSurface = null
        trackedTextureView = null
        trackedSurfaceHolder = null
        trackedSurfaceView = null
        super.clearVideoSurface()
    }

    override fun clearVideoSurface(surface: Surface?) {
        if (isDetached) return
        if (trackedSurface === surface) trackedSurface = null
        super.clearVideoSurface(surface)
    }

    override fun setVideoTextureView(textureView: TextureView?) {
        if (isDetached) return
        trackedTextureView = textureView
        if (textureView != null) {
            trackedSurface = null
            trackedSurfaceHolder = null
            trackedSurfaceView = null
        }
        super.setVideoTextureView(textureView)
    }

    override fun clearVideoTextureView(textureView: TextureView?) {
        if (isDetached) return
        if (trackedTextureView === textureView) trackedTextureView = null
        super.clearVideoTextureView(textureView)
    }

    override fun setVideoSurfaceHolder(surfaceHolder: SurfaceHolder?) {
        if (isDetached) return
        trackedSurfaceHolder = surfaceHolder
        if (surfaceHolder != null) {
            trackedSurface = null
            trackedTextureView = null
            trackedSurfaceView = null
        }
        super.setVideoSurfaceHolder(surfaceHolder)
    }

    override fun clearVideoSurfaceHolder(surfaceHolder: SurfaceHolder?) {
        if (isDetached) return
        if (trackedSurfaceHolder === surfaceHolder) trackedSurfaceHolder = null
        super.clearVideoSurfaceHolder(surfaceHolder)
    }

    override fun setVideoSurfaceView(surfaceView: SurfaceView?) {
        if (isDetached) return
        trackedSurfaceView = surfaceView
        if (surfaceView != null) {
            trackedSurface = null
            trackedTextureView = null
            trackedSurfaceHolder = null
        }
        super.setVideoSurfaceView(surfaceView)
    }

    override fun clearVideoSurfaceView(surfaceView: SurfaceView?) {
        if (isDetached) return
        if (trackedSurfaceView === surfaceView) trackedSurfaceView = null
        super.clearVideoSurfaceView(surfaceView)
    }

    fun applyTrackedSurfaceTo(target: ExoPlayer) {
        when {
            trackedTextureView != null -> target.setVideoTextureView(trackedTextureView)
            trackedSurfaceView != null -> target.setVideoSurfaceView(trackedSurfaceView)
            trackedSurfaceHolder != null -> target.setVideoSurfaceHolder(trackedSurfaceHolder)
            trackedSurface != null && trackedSurface?.isValid == true -> target.setVideoSurface(trackedSurface)
        }
    }
}

/**
 * Foreground MediaSessionService for POCO F7 / HyperOS 4 / Android 17 (API 37):
 * - Zero app-side audio processing (AudioProcessor = 0, Gain = 1.0f, Speed = 1.0x)
 * - Unconstrained full native resolution video playback (clearVideoSizeConstraints + highest bitrate)
 * - Gapless dual-player handoff for paired Audio <-> Video switching with atomic video Surface transfer
 * - Never disables/re-enables tracks across foreground/background transitions -> 0ms audio dropouts.
 */
@OptIn(UnstableApi::class)
class PlaybackService : MediaSessionService() {

    private val mainHandler = Handler(Looper.getMainLooper())

    private var mediaSession: MediaSession? = null
    private var activeWrapper: SurfaceTrackingForwardingPlayer? = null
    private var activePlayer: ExoPlayer? = null
    private var activeAnalyticsListener: AnalyticsListener? = null

    private var standbyPlayer: ExoPlayer? = null
    private var pendingSwapRunnable: Runnable? = null

    private var audioManager: AudioManager? = null
    private var deviceCallback: AudioDeviceCallback? = null

    private val mediaAudioAttributes = AudioAttributes.Builder()
        .setUsage(C.USAGE_MEDIA)
        .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
        .build()

    private val errorRecoveryListener = object : Player.Listener {
        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            val currentPlayer = activePlayer ?: return
            if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_SEEK && mediaItem != null) {
                currentPlayer.volume = LosslessRenderersFactory.ENFORCED_UNITY_GAIN
                currentPlayer.playbackParameters = PlaybackParameters.DEFAULT
                if (!currentPlayer.playWhenReady) {
                    currentPlayer.prepare()
                    currentPlayer.play()
                }
            }
        }

        override fun onPlayerError(error: PlaybackException) {
            Log.e(TAG, "Active player error (${error.errorCodeName}): ${error.message}", error)
            val currentPlayer = activePlayer ?: return
            if (currentPlayer.hasNextMediaItem()) {
                currentPlayer.seekToNextMediaItem()
                currentPlayer.prepare()
                currentPlayer.play()
            } else {
                currentPlayer.stop()
            }
        }
    }

    private val sessionCallback = object : MediaSession.Callback {
        override fun onConnectAsync(
            session: MediaSession,
            controller: MediaSession.ControllerInfo
        ): ListenableFuture<MediaSession.ConnectionResult> {
            val isOwnOrTrusted = controller.isTrusted || controller.packageName == packageName
            val baseSessionCommands = if (isOwnOrTrusted) {
                MediaSession.ConnectionResult.DEFAULT_SESSION_COMMANDS
            } else {
                MediaSession.ConnectionResult.DEFAULT_UNTRUSTED_SESSION_COMMANDS
            }
            val sessionCommands = if (isOwnOrTrusted) {
                baseSessionCommands.buildUpon()
                    .add(SessionCommand(ACTION_SEAMLESS_SWITCH, Bundle.EMPTY))
                    .build()
            } else {
                baseSessionCommands
            }
            val playerCommands = if (isOwnOrTrusted) {
                MediaSession.ConnectionResult.DEFAULT_PLAYER_COMMANDS
            } else {
                MediaSession.ConnectionResult.DEFAULT_UNTRUSTED_PLAYER_COMMANDS
            }
            val result = MediaSession.ConnectionResult.AcceptedResultBuilder(session, controller)
                .setAvailableSessionCommands(sessionCommands)
                .setAvailablePlayerCommands(playerCommands)
                .build()
            return Futures.immediateFuture(result)
        }

        override fun onCustomCommand(
            session: MediaSession,
            controller: MediaSession.ControllerInfo,
            customCommand: SessionCommand,
            args: Bundle
        ): ListenableFuture<SessionResult> {
            if (customCommand.customAction == ACTION_SEAMLESS_SWITCH) {
                performSeamlessModeSwitch(args)
                return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
            }
            return super.onCustomCommand(session, controller, customCommand, args)
        }
    }

    override fun onCreate() {
        super.onCreate()

        val initialPlayer = buildLosslessExoPlayer(handleAudioFocus = true)
        attachActiveListeners(initialPlayer)
        val initialWrapper = SurfaceTrackingForwardingPlayer(initialPlayer)
        activePlayer = initialPlayer
        activeWrapper = initialWrapper

        val launchIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val sessionActivityPendingIntent = PendingIntent.getActivity(
            this,
            0,
            launchIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        mediaSession = MediaSession.Builder(this, initialWrapper)
            .setSessionActivity(sessionActivityPendingIntent)
            .setCallback(sessionCallback)
            .build()

        registerAudioDeviceMonitor()
        AudioDiagnosticsMonitor.refreshSystemOutput(this)
    }

    private fun buildLosslessExoPlayer(handleAudioFocus: Boolean): ExoPlayer {
        val renderersFactory = LosslessRenderersFactory(this)
        val loadControl = DefaultLoadControl.Builder()
            .setBufferDurationsMs(
                /* minBufferMs = */ 15_000,
                /* maxBufferMs = */ 30_000,
                /* bufferForPlaybackMs = */ 500,
                /* bufferForPlaybackAfterRebufferMs = */ 1_000
            )
            .setBackBuffer(
                /* backBufferDurationMs = */ 0,
                /* retainBackBufferFromKeyframe = */ false
            )
            .build()

        return ExoPlayer.Builder(this, renderersFactory)
            .setLoadControl(loadControl)
            .setAudioAttributes(mediaAudioAttributes, handleAudioFocus)
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_LOCAL)
            .setVideoChangeFrameRateStrategy(C.VIDEO_CHANGE_FRAME_RATE_STRATEGY_OFF)
            .build()
            .apply {
                volume = LosslessRenderersFactory.ENFORCED_UNITY_GAIN
                playbackParameters = PlaybackParameters(
                    LosslessRenderersFactory.ENFORCED_SPEED,
                    LosslessRenderersFactory.ENFORCED_PITCH
                )
                // Always select full native video resolution & highest bitrate without viewport downscaling
                trackSelectionParameters = trackSelectionParameters.buildUpon()
                    .clearVideoSizeConstraints()
                    .setViewportSize(Int.MAX_VALUE, Int.MAX_VALUE, true)
                    .setForceHighestSupportedBitrate(true)
                    .build()
            }
    }

    private fun attachActiveListeners(player: ExoPlayer) {
        val analytics = AudioDiagnosticsMonitor.createAnalyticsListener(this)
        activeAnalyticsListener = analytics
        player.addListener(errorRecoveryListener)
        player.addAnalyticsListener(analytics)
    }

    private fun detachActiveListeners(player: ExoPlayer) {
        player.removeListener(errorRecoveryListener)
        activeAnalyticsListener?.let { player.removeAnalyticsListener(it) }
        activeAnalyticsListener = null
    }

    /**
     * Sample-accurate zero-gap handoff between paired Audio and Video files:
     * 1. Pre-decodes [standbyPlayer] with SeekParameters.EXACT ahead of [activePlayer] (600ms lead).
     * 2. Once [standbyPlayer] hits STATE_READY, checks [activePlayer]'s LIVE clock:
     *    - If prepare overran the lead window, performs one fast already-warmed exact re-seek (+260ms).
     *    - Polls live clock until [activePlayer] approaches targetPos - AUDIO_PREROLL_MS, then
     *      starts [standbyPlayer] silently (volume = 0f) so its AudioTrack opens & fills buffers
     *      WHILE [activePlayer] continues uninterrupted at unity gain (1.0f).
     *    - As soon as [standbyPlayer] is actively clocking at the exact timestamp, atomically flips
     *      volume (0f <-> 1.0f), transfers the video Surface, and swaps MediaSession -> 0ms gap & 0ms drift.
     */
    private fun performSeamlessModeSwitch(args: Bundle) {
        val current = activePlayer ?: return
        val session = mediaSession ?: return

        val targetUri = args.getString(EXTRA_TARGET_URI) ?: return
        val targetMediaId = args.getString(EXTRA_TARGET_MEDIA_ID) ?: return
        val targetTitle = args.getString(EXTRA_TARGET_TITLE).orEmpty()
        val targetSubtitle = args.getString(EXTRA_TARGET_SUBTITLE).orEmpty()
        val targetMode = args.getString(EXTRA_TARGET_MODE) ?: "AUDIO"
        val targetTrackKind = args.getString(EXTRA_TRACK_KIND_META).orEmpty()
            .ifBlank { args.getString(EXTRA_TARGET_TRACK_KIND).orEmpty() }
        val targetDurationMs = args.getLong(EXTRA_TARGET_DURATION_MS, 0L)

        cancelPendingStandby()

        val currentIndex = current.currentMediaItemIndex
        val itemCount = current.mediaItemCount
        if (currentIndex !in 0 until itemCount) return

        val wasPlaying = current.playWhenReady && current.playbackState != Player.STATE_ENDED
        val currentPos = current.currentPosition.coerceAtLeast(0L)
        val initialLeadMs = if (wasPlaying) HANDOFF_LEAD_MS else 0L
        var targetPosMs = SyncPositionCalculator.audioToVideoPositionMs(
            audioPositionMs = currentPos + initialLeadMs,
            videoOffsetMs = 0L,
            videoDurationMs = targetDurationMs
        )

        val extras = Bundle().apply {
            putString(EXTRA_MODE_META, targetMode)
            putString(EXTRA_TRACK_KIND_META, targetTrackKind)
        }
        val replacementItem = MediaItem.Builder()
            .setMediaId(targetMediaId)
            .setUri(Uri.parse(targetUri))
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle(targetTitle)
                    .setArtist(targetSubtitle)
                    .setExtras(extras)
                    .build()
            )
            .build()

        val queueCopy = ArrayList<MediaItem>(itemCount)
        for (i in 0 until itemCount) {
            queueCopy.add(if (i == currentIndex) replacementItem else current.getMediaItemAt(i))
        }

        // Prepare standby player silently with SeekParameters.EXACT (never snaps back to keyframe!)
        val nextPlayer = buildLosslessExoPlayer(handleAudioFocus = false).apply {
            setSeekParameters(SeekParameters.EXACT)
            volume = 0f
            repeatMode = current.repeatMode
            shuffleModeEnabled = current.shuffleModeEnabled
            playWhenReady = false
            setMediaItems(queueCopy, currentIndex, targetPosMs)
        }
        standbyPlayer = nextPlayer

        var reseekAttempted = false

        val readyListener = object : Player.Listener {
            private var stageStarted = false

            override fun onPlaybackStateChanged(playbackState: Int) {
                if (standbyPlayer !== nextPlayer || activePlayer !== current) return
                if (playbackState != Player.STATE_READY) return

                if (!wasPlaying) {
                    if (stageStarted) return
                    stageStarted = true
                    nextPlayer.removeListener(this)
                    executeAtomicSwap(
                        oldPlayer = current,
                        newPlayer = nextPlayer,
                        session = session,
                        wasPlaying = false
                    )
                    return
                }

                val livePos = current.currentPosition.coerceAtLeast(0L)
                val remainingMs = targetPosMs - livePos

                // If initial decoder warmup took longer than HANDOFF_LEAD_MS, do ONE fast warm re-seek
                // so we NEVER jump backward by 0.15s!
                if (remainingMs < AUDIO_PREROLL_MS && !reseekAttempted) {
                    reseekAttempted = true
                    targetPosMs = SyncPositionCalculator.audioToVideoPositionMs(
                        audioPositionMs = livePos + WARM_RESEEK_LEAD_MS,
                        videoOffsetMs = 0L,
                        videoDurationMs = targetDurationMs
                    )
                    nextPlayer.seekTo(currentIndex, targetPosMs)
                    return
                }

                if (stageStarted) return
                stageStarted = true
                nextPlayer.removeListener(this)

                // Wait against activePlayer's live clock until exact pre-roll trigger point
                scheduleClockAlignedPrerollAndSwap(
                    oldPlayer = current,
                    newPlayer = nextPlayer,
                    session = session,
                    targetPosMs = targetPosMs
                )
            }

            override fun onPlayerError(error: PlaybackException) {
                Log.w(TAG, "Standby switch error (${error.errorCodeName}); falling back to direct replace", error)
                if (standbyPlayer === nextPlayer) {
                    cancelPendingStandby()
                    val active = activePlayer ?: return
                    val fallbackPos = SyncPositionCalculator.audioToVideoPositionMs(
                        audioPositionMs = active.currentPosition.coerceAtLeast(0L),
                        videoOffsetMs = 0L,
                        videoDurationMs = targetDurationMs
                    )
                    active.setSeekParameters(SeekParameters.EXACT)
                    active.volume = LosslessRenderersFactory.ENFORCED_UNITY_GAIN
                    active.playbackParameters = PlaybackParameters.DEFAULT
                    active.setMediaItems(queueCopy, currentIndex, fallbackPos)
                    active.prepare()
                    if (wasPlaying) active.play() else active.pause()
                }
            }
        }

        nextPlayer.addListener(readyListener)
        nextPlayer.prepare()
    }

    /**
     * Synchronizes [newPlayer]'s silent AudioTrack spinup against [oldPlayer]'s live playback clock,
     * then executes the zero-gap volume + Surface + MediaSession swap the instant [newPlayer] is
     * actively clocking PCM frames at the exact matching position.
     */
    private fun scheduleClockAlignedPrerollAndSwap(
        oldPlayer: ExoPlayer,
        newPlayer: ExoPlayer,
        session: MediaSession,
        targetPosMs: Long
    ) {
        var prerollStarted = false
        var prerollStartElapsedMs = 0L

        val pollTask = object : Runnable {
            override fun run() {
                if (standbyPlayer !== newPlayer || activePlayer !== oldPlayer) {
                    runCatching { newPlayer.release() }
                    return
                }
                val liveOldPos = oldPlayer.currentPosition.coerceAtLeast(0L)

                if (!prerollStarted) {
                    val msUntilTarget = targetPosMs - liveOldPos
                    if (msUntilTarget > AUDIO_PREROLL_MS + 12L) {
                        val waitMs = ((msUntilTarget - AUDIO_PREROLL_MS) / 2L).coerceIn(6L, 60L)
                        pendingSwapRunnable = this
                        mainHandler.postDelayed(this, waitMs)
                        return
                    }
                    // Start newPlayer SILENTLY (volume = 0f) so AudioTrack initializes while oldPlayer plays uninterrupted
                    prerollStarted = true
                    prerollStartElapsedMs = SystemClock.elapsedRealtime()
                    newPlayer.volume = 0f
                    newPlayer.playWhenReady = true
                    newPlayer.play()
                    pendingSwapRunnable = this
                    mainHandler.postDelayed(this, 8L)
                    return
                }

                // Wait until newPlayer's AudioTrack is genuinely running and aligned (bounded by max 180ms)
                val newPos = newPlayer.currentPosition.coerceAtLeast(0L)
                val prerollElapsed = SystemClock.elapsedRealtime() - prerollStartElapsedMs
                val newIsAdvancing = newPlayer.isPlaying && newPos > targetPosMs + 4L
                val alignedOrReady = newIsAdvancing && liveOldPos >= targetPosMs

                if (!alignedOrReady && prerollElapsed < MAX_PREROLL_WAIT_MS) {
                    pendingSwapRunnable = this
                    mainHandler.postDelayed(this, 6L)
                    return
                }

                executeAtomicSwap(
                    oldPlayer = oldPlayer,
                    newPlayer = newPlayer,
                    session = session,
                    wasPlaying = true
                )
            }
        }
        pendingSwapRunnable = pollTask
        pollTask.run()
    }

    private fun executeAtomicSwap(
        oldPlayer: ExoPlayer,
        newPlayer: ExoPlayer,
        session: MediaSession,
        wasPlaying: Boolean
    ) {
        if (standbyPlayer !== newPlayer || activePlayer !== oldPlayer) {
            runCatching { newPlayer.release() }
            return
        }
        pendingSwapRunnable = null
        standbyPlayer = null

        val oldWrapper = activeWrapper
        val savedSurface = oldWrapper?.trackedSurface
        val savedTextureView = oldWrapper?.trackedTextureView
        val savedSurfaceHolder = oldWrapper?.trackedSurfaceHolder
        val savedSurfaceView = oldWrapper?.trackedSurfaceView

        // Prevent MediaSession.setPlayer() teardown of oldWrapper from clearing our transferred surface
        oldWrapper?.isDetached = true

        // Release video surface from oldPlayer FIRST so MediaCodec cleanly hands off the Surface
        oldPlayer.clearVideoSurface()

        val newWrapper = SurfaceTrackingForwardingPlayer(
            underlying = newPlayer,
            trackedSurface = savedSurface,
            trackedTextureView = savedTextureView,
            trackedSurfaceHolder = savedSurfaceHolder,
            trackedSurfaceView = savedSurfaceView
        )

        // Attach the live video surface onto newPlayer BEFORE atomic volume flip
        newWrapper.applyTrackedSurfaceTo(newPlayer)

        // Atomic gain flip: newPlayer (already clocking PCM) -> 1.0f, oldPlayer -> 0f in the same frame
        newPlayer.playbackParameters = PlaybackParameters.DEFAULT
        if (wasPlaying && !newPlayer.playWhenReady) {
            newPlayer.playWhenReady = true
            newPlayer.play()
        }
        newPlayer.volume = LosslessRenderersFactory.ENFORCED_UNITY_GAIN
        oldPlayer.volume = 0f
        oldPlayer.pause()

        detachActiveListeners(oldPlayer)
        newPlayer.setAudioAttributes(mediaAudioAttributes, /* handleAudioFocus = */ true)
        attachActiveListeners(newPlayer)
        activePlayer = newPlayer
        activeWrapper = newWrapper
        session.setPlayer(newWrapper)

        // Re-assert tracked video surface after session swap to guarantee immediate video frame output
        newWrapper.applyTrackedSurfaceTo(newPlayer)

        // Release previous player immediately on next frame so RAM & power return to single-player baseline
        mainHandler.post {
            runCatching {
                oldPlayer.stop()
                oldPlayer.release()
            }
        }
    }

    private fun cancelPendingStandby() {
        pendingSwapRunnable?.let { mainHandler.removeCallbacks(it) }
        pendingSwapRunnable = null
        standbyPlayer?.let { p ->
            runCatching {
                p.stop()
                p.release()
            }
        }
        standbyPlayer = null
    }

    private fun registerAudioDeviceMonitor() {
        val manager = getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
        val callback = object : AudioDeviceCallback() {
            override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>?) {
                AudioDiagnosticsMonitor.refreshSystemOutput(this@PlaybackService)
            }

            override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>?) {
                AudioDiagnosticsMonitor.refreshSystemOutput(this@PlaybackService)
            }
        }
        manager.registerAudioDeviceCallback(callback, mainHandler)
        audioManager = manager
        deviceCallback = callback
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? {
        return mediaSession
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        val currentPlayer = mediaSession?.player
        if (currentPlayer == null || !currentPlayer.playWhenReady || currentPlayer.mediaItemCount == 0 ||
            currentPlayer.playbackState == Player.STATE_ENDED
        ) {
            stopSelf()
        }
    }

    override fun onDestroy() {
        cancelPendingStandby()
        deviceCallback?.let { cb ->
            runCatching { audioManager?.unregisterAudioDeviceCallback(cb) }
        }
        deviceCallback = null
        audioManager = null

        activeWrapper?.isDetached = true
        activePlayer?.let { detachActiveListeners(it) }
        mediaSession?.release()
        activePlayer?.release()
        mediaSession = null
        activeWrapper = null
        activePlayer = null
        super.onDestroy()
    }

    companion object {
        private const val TAG = "AiiPlaybackService"
        private const val HANDOFF_LEAD_MS = 600L
        private const val WARM_RESEEK_LEAD_MS = 260L
        private const val AUDIO_PREROLL_MS = 45L
        private const val MAX_PREROLL_WAIT_MS = 180L

        const val ACTION_SEAMLESS_SWITCH = "com.aii.player.action.SEAMLESS_SWITCH"
        const val EXTRA_TARGET_URI = "target_uri"
        const val EXTRA_TARGET_MEDIA_ID = "target_media_id"
        const val EXTRA_TARGET_TITLE = "target_title"
        const val EXTRA_TARGET_SUBTITLE = "target_subtitle"
        const val EXTRA_TARGET_MODE = "target_mode"
        const val EXTRA_TARGET_TRACK_KIND = "target_track_kind"
        const val EXTRA_OFFSET_MS = "offset_ms"
        const val EXTRA_TO_VIDEO = "to_video"
        const val EXTRA_TARGET_DURATION_MS = "target_duration_ms"

        const val EXTRA_MODE_META = "aii_playback_mode"
        const val EXTRA_TRACK_KIND_META = "aii_track_kind"
    }
}
