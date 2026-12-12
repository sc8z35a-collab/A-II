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
import androidx.media3.common.util.Util
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.SeekParameters
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionError
import androidx.media3.session.SessionResult
import com.aii.player.MainActivity
import com.aii.player.verification.SystemAudioInspector
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.SettableFuture

/**
 * Forwarding wrapper that remembers the active video Surface / TextureView / SurfaceHolder
 * attached by MediaController so PlaybackService can transfer it atomically onto the newly
 * swapped ExoPlayer during paired Audio <-> Video handoffs.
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

    val hasTrackedSurface: Boolean
        get() = trackedTextureView != null ||
            trackedSurfaceView != null ||
            trackedSurfaceHolder != null ||
            (trackedSurface != null && trackedSurface?.isValid == true)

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

    fun applyTrackedSurfaceTo(target: ExoPlayer): Boolean {
        return when {
            trackedTextureView != null -> {
                target.setVideoTextureView(trackedTextureView)
                true
            }
            trackedSurfaceView != null -> {
                target.setVideoSurfaceView(trackedSurfaceView)
                true
            }
            trackedSurfaceHolder != null -> {
                target.setVideoSurfaceHolder(trackedSurfaceHolder)
                true
            }
            trackedSurface != null && trackedSurface?.isValid == true -> {
                target.setVideoSurface(trackedSurface)
                true
            }
            else -> false
        }
    }
}

/**
 * Foreground MediaSessionService for background audio/video playback (API 29-37):
 * - Zero app-side AudioProcessors, unity gain (1.0f), and 1.0x speed/pitch
 * - Unconstrained native resolution video selection
 * - Offset-aware closed-loop dual-player handoff for paired Audio <-> Video switching:
 *   honors the pair's saved [EXTRA_OFFSET_MS] in both Audio->Video and Video->Audio directions
 *   and reports actual convergence / measured drift in the SessionResult bundle.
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
    private var pendingSwitchFuture: SettableFuture<SessionResult>? = null

    private var audioManager: AudioManager? = null
    private var deviceCallback: AudioDeviceCallback? = null

    private val mediaAudioAttributes: AudioAttributes =
        LosslessRenderersFactory.LOSSLESS_AUDIO_ATTRIBUTES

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
                val future = SettableFuture.create<SessionResult>()
                performSeamlessModeSwitch(args, future)
                return future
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
                LosslessRenderersFactory.applyUnconstrainedLosslessParameters(this, unityVolume = true)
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

    private fun mapPositionWithOffset(
        sourcePositionMs: Long,
        videoOffsetMs: Long,
        isToVideo: Boolean,
        targetDurationMs: Long
    ): Long = if (isToVideo) {
        SyncPositionCalculator.audioToVideoPositionMs(
            audioPositionMs = sourcePositionMs,
            videoOffsetMs = videoOffsetMs,
            videoDurationMs = targetDurationMs
        )
    } else {
        SyncPositionCalculator.videoToAudioPositionMs(
            videoPositionMs = sourcePositionMs,
            videoOffsetMs = videoOffsetMs,
            audioDurationMs = targetDurationMs
        )
    }

    /**
     * Offset-aware closed-loop handoff between paired Audio and Video files:
     * 1. Starts [standbyPlayer] muted while [activePlayer] continues at unity gain (1.0f).
     * 2. Maps source -> target position using [EXTRA_OFFSET_MS] via [SyncPositionCalculator].
     * 3. Measures drift between expected mapped position and standby position, recalibrating up to
     *    [MAX_CALIBRATION_ATTEMPTS] before swapping and reporting real convergence in SessionResult.
     */
    private fun performSeamlessModeSwitch(
        args: Bundle,
        resultFuture: SettableFuture<SessionResult>
    ) {
        val current = activePlayer
        val session = mediaSession
        if (current == null || session == null) {
            resultFuture.set(SessionResult(SessionError.ERROR_INVALID_STATE))
            return
        }

        val targetUri = args.getString(EXTRA_TARGET_URI)
        val targetMediaId = args.getString(EXTRA_TARGET_MEDIA_ID)
        if (targetUri == null || targetMediaId == null) {
            resultFuture.set(SessionResult(SessionError.ERROR_BAD_VALUE))
            return
        }

        val targetTitle = args.getString(EXTRA_TARGET_TITLE).orEmpty()
        val targetSubtitle = args.getString(EXTRA_TARGET_SUBTITLE).orEmpty()
        val targetMode = args.getString(EXTRA_TARGET_MODE) ?: "AUDIO"
        val isToVideo = args.getBoolean(EXTRA_TO_VIDEO, targetMode == "VIDEO")
        val videoOffsetMs = args.getLong(EXTRA_OFFSET_MS, 0L)
        val targetDurationMs = args.getLong(EXTRA_TARGET_DURATION_MS, 0L)

        cancelPendingStandby()
        pendingSwitchFuture = resultFuture

        val currentIndex = current.currentMediaItemIndex
        val itemCount = current.mediaItemCount
        if (currentIndex !in 0 until itemCount) {
            completePendingFuture(SessionError.ERROR_INVALID_STATE)
            return
        }

        val wasPlaying = current.playWhenReady && current.playbackState != Player.STATE_ENDED
        val currentPos = current.currentPosition.coerceAtLeast(0L)
        val initialColdLeadMs = if (!wasPlaying) {
            0L
        } else if (isToVideo) {
            INITIAL_COLD_VIDEO_LEAD_MS
        } else {
            INITIAL_COLD_AUDIO_LEAD_MS
        }

        val initialTargetPosMs = mapPositionWithOffset(
            sourcePositionMs = currentPos + initialColdLeadMs,
            videoOffsetMs = videoOffsetMs,
            isToVideo = isToVideo,
            targetDurationMs = targetDurationMs
        )

        val extras = Bundle().apply {
            putString(EXTRA_MODE_META, targetMode)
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

        val nextPlayer = buildLosslessExoPlayer(handleAudioFocus = false).apply {
            setSeekParameters(SeekParameters.EXACT)
            volume = 0f
            repeatMode = current.repeatMode
            shuffleModeEnabled = current.shuffleModeEnabled
            playWhenReady = wasPlaying
            setMediaItems(queueCopy, currentIndex, initialTargetPosMs)
        }
        standbyPlayer = nextPlayer

        val errorListener = object : Player.Listener {
            override fun onPlayerError(error: PlaybackException) {
                Log.w(TAG, "Standby switch error (${error.errorCodeName}); falling back to direct replace", error)
                if (standbyPlayer === nextPlayer) {
                    val active = activePlayer
                    val fallbackExtras = Bundle().apply {
                        putBoolean(EXTRA_HANDOFF_CONVERGED, false)
                        putLong(EXTRA_HANDOFF_DRIFT_MS, Long.MAX_VALUE)
                        putBoolean(EXTRA_SURFACE_TRANSFERRED, false)
                    }
                    cancelPendingStandby(
                        resolveCode = SessionResult.RESULT_SUCCESS,
                        extras = fallbackExtras
                    )
                    if (active != null) {
                        val fallbackPos = mapPositionWithOffset(
                            sourcePositionMs = active.currentPosition.coerceAtLeast(0L),
                            videoOffsetMs = videoOffsetMs,
                            isToVideo = isToVideo,
                            targetDurationMs = targetDurationMs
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
        }
        nextPlayer.addListener(errorListener)
        nextPlayer.prepare()

        if (!wasPlaying) {
            val pausedListener = object : Player.Listener {
                override fun onPlaybackStateChanged(playbackState: Int) {
                    if (standbyPlayer !== nextPlayer || activePlayer !== current) return
                    if (playbackState == Player.STATE_READY) {
                        nextPlayer.removeListener(this)
                        nextPlayer.removeListener(errorListener)
                        executeAtomicSwap(
                            oldPlayer = current,
                            newPlayer = nextPlayer,
                            session = session,
                            wasPlaying = false,
                            measuredDriftMs = 0L,
                            converged = true
                        )
                    }
                }
            }
            nextPlayer.addListener(pausedListener)
            return
        }

        startPhaseLockedCalibration(
            oldPlayer = current,
            newPlayer = nextPlayer,
            errorListener = errorListener,
            session = session,
            currentIndex = currentIndex,
            videoOffsetMs = videoOffsetMs,
            targetDurationMs = targetDurationMs,
            isToVideo = isToVideo
        )
    }

    private fun startPhaseLockedCalibration(
        oldPlayer: ExoPlayer,
        newPlayer: ExoPlayer,
        errorListener: Player.Listener,
        session: MediaSession,
        currentIndex: Int,
        videoOffsetMs: Long,
        targetDurationMs: Long,
        isToVideo: Boolean
    ) {
        val startElapsedMs = SystemClock.elapsedRealtime()
        var calibrationAttempt = 0
        var appliedWarmLeadMs = if (isToVideo) INITIAL_WARM_VIDEO_LEAD_MS else INITIAL_WARM_AUDIO_LEAD_MS
        var settleStartElapsedMs = -1L
        var settleStartNewPosMs = -1L

        val calibrationTick = object : Runnable {
            override fun run() {
                if (standbyPlayer !== newPlayer || activePlayer !== oldPlayer) {
                    runCatching { newPlayer.release() }
                    return
                }

                val nowElapsed = SystemClock.elapsedRealtime()
                val totalElapsed = nowElapsed - startElapsedMs

                if (newPlayer.volume != 0f) newPlayer.volume = 0f
                if (!newPlayer.playWhenReady) {
                    newPlayer.playWhenReady = true
                    newPlayer.play()
                }

                if (newPlayer.playbackState != Player.STATE_READY || !newPlayer.isPlaying) {
                    settleStartElapsedMs = -1L
                    settleStartNewPosMs = -1L
                    if (totalElapsed >= MAX_TOTAL_HANDOFF_MS && newPlayer.playbackState == Player.STATE_READY) {
                        val expectedPos = mapPositionWithOffset(
                            sourcePositionMs = oldPlayer.currentPosition.coerceAtLeast(0L),
                            videoOffsetMs = videoOffsetMs,
                            isToVideo = isToVideo,
                            targetDurationMs = targetDurationMs
                        )
                        val finalDrift = expectedPos - newPlayer.currentPosition.coerceAtLeast(0L)
                        Log.w(TAG, "Handoff timed out before playback lock; swapping with drift=${finalDrift}ms")
                        newPlayer.removeListener(errorListener)
                        executeAtomicSwap(
                            oldPlayer = oldPlayer,
                            newPlayer = newPlayer,
                            session = session,
                            wasPlaying = true,
                            measuredDriftMs = finalDrift,
                            converged = false
                        )
                        return
                    }
                    pendingSwapRunnable = this
                    mainHandler.postDelayed(this, CALIBRATION_POLL_MS)
                    return
                }

                val liveOldPos = oldPlayer.currentPosition.coerceAtLeast(0L)
                val liveNewPos = newPlayer.currentPosition.coerceAtLeast(0L)

                if (settleStartElapsedMs < 0L) {
                    settleStartElapsedMs = nowElapsed
                    settleStartNewPosMs = liveNewPos
                    pendingSwapRunnable = this
                    mainHandler.postDelayed(this, CALIBRATION_POLL_MS)
                    return
                }

                val settledElapsed = nowElapsed - settleStartElapsedMs
                val newAdvanced = liveNewPos - settleStartNewPosMs

                val hasSettled = settledElapsed >= AUDIO_CLOCK_SETTLE_MS && newAdvanced >= MIN_SETTLE_ADVANCE_MS
                if (!hasSettled && totalElapsed < MAX_TOTAL_HANDOFF_MS) {
                    pendingSwapRunnable = this
                    mainHandler.postDelayed(this, CALIBRATION_POLL_MS)
                    return
                }

                val expectedNewPos = mapPositionWithOffset(
                    sourcePositionMs = liveOldPos,
                    videoOffsetMs = videoOffsetMs,
                    isToVideo = isToVideo,
                    targetDurationMs = targetDurationMs
                )
                val driftMs = expectedNewPos - liveNewPos
                val isLocked = SyncPositionCalculator.isDriftWithinTolerance(driftMs)

                if (isLocked || calibrationAttempt >= MAX_CALIBRATION_ATTEMPTS || totalElapsed >= MAX_TOTAL_HANDOFF_MS) {
                    if (!isLocked) {
                        Log.w(
                            TAG,
                            "Handoff did not converge within ${SyncPositionCalculator.MAX_ACCEPTABLE_HANDOFF_DRIFT_MS}ms " +
                                "(final drift=${driftMs}ms, attempts=$calibrationAttempt, elapsed=${totalElapsed}ms)"
                        )
                    }
                    newPlayer.removeListener(errorListener)
                    executeAtomicSwap(
                        oldPlayer = oldPlayer,
                        newPlayer = newPlayer,
                        session = session,
                        wasPlaying = true,
                        measuredDriftMs = driftMs,
                        converged = isLocked
                    )
                    return
                }

                if (calibrationAttempt >= 1) {
                    appliedWarmLeadMs = SyncPositionCalculator.nextCalibrationLeadMs(
                        previousLeadMs = appliedWarmLeadMs,
                        driftMs = driftMs
                    )
                }
                calibrationAttempt++
                settleStartElapsedMs = -1L
                settleStartNewPosMs = -1L

                val exactSeekTarget = mapPositionWithOffset(
                    sourcePositionMs = liveOldPos + appliedWarmLeadMs,
                    videoOffsetMs = videoOffsetMs,
                    isToVideo = isToVideo,
                    targetDurationMs = targetDurationMs
                )
                newPlayer.seekTo(currentIndex, exactSeekTarget)
                pendingSwapRunnable = this
                mainHandler.postDelayed(this, CALIBRATION_POLL_MS)
            }
        }

        pendingSwapRunnable = calibrationTick
        mainHandler.postDelayed(calibrationTick, CALIBRATION_POLL_MS)
    }

    private fun executeAtomicSwap(
        oldPlayer: ExoPlayer,
        newPlayer: ExoPlayer,
        session: MediaSession,
        wasPlaying: Boolean,
        measuredDriftMs: Long,
        converged: Boolean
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

        oldWrapper?.isDetached = true
        oldPlayer.clearVideoSurface()

        val newWrapper = SurfaceTrackingForwardingPlayer(
            underlying = newPlayer,
            trackedSurface = savedSurface,
            trackedTextureView = savedTextureView,
            trackedSurfaceHolder = savedSurfaceHolder,
            trackedSurfaceView = savedSurfaceView
        )

        val surfaceTransferred = newWrapper.applyTrackedSurfaceTo(newPlayer)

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

        val transferredAfterSwap = surfaceTransferred || newWrapper.applyTrackedSurfaceTo(newPlayer)
        val resultExtras = Bundle().apply {
            putLong(EXTRA_HANDOFF_DRIFT_MS, measuredDriftMs)
            putBoolean(EXTRA_HANDOFF_CONVERGED, converged)
            putBoolean(EXTRA_SURFACE_TRANSFERRED, transferredAfterSwap)
        }
        completePendingFuture(SessionResult.RESULT_SUCCESS, resultExtras)

        mainHandler.post {
            runCatching {
                oldPlayer.stop()
                oldPlayer.release()
            }
        }
    }

    private fun completePendingFuture(resultCode: Int, extras: Bundle = Bundle.EMPTY) {
        val future = pendingSwitchFuture ?: return
        pendingSwitchFuture = null
        if (!future.isDone) {
            future.set(SessionResult(resultCode, extras))
        }
    }

    private fun cancelPendingStandby(
        resolveCode: Int = SessionError.ERROR_UNKNOWN,
        extras: Bundle = Bundle.EMPTY
    ) {
        pendingSwapRunnable?.let { mainHandler.removeCallbacks(it) }
        pendingSwapRunnable = null
        standbyPlayer?.let { p ->
            runCatching {
                p.stop()
                p.release()
            }
        }
        standbyPlayer = null
        completePendingFuture(resolveCode, extras)
    }

    private fun registerAudioDeviceMonitor() {
        val manager = getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
        val callback = object : AudioDeviceCallback() {
            override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>?) {
                activePlayer?.audioFormat?.let { format ->
                    if (format.sampleRate > 0) {
                        val targetEncoding =
                            LosslessRenderersFactory.resolveNativeAndroidPcmEncoding(format.pcmEncoding)
                        val result = SystemAudioInspector.tryConfigureUsbBitPerfect(
                            context = this@PlaybackService,
                            sampleRateHz = format.sampleRate,
                            encoding = targetEncoding,
                            channelMask = Util.getAudioTrackChannelConfig(format).coerceAtLeast(0)
                        )
                        AudioDiagnosticsMonitor.recordUsbBitPerfectResult(result)
                    }
                }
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
        private const val INITIAL_COLD_VIDEO_LEAD_MS = 280L
        private const val INITIAL_COLD_AUDIO_LEAD_MS = 160L
        private const val INITIAL_WARM_VIDEO_LEAD_MS = 130L
        private const val INITIAL_WARM_AUDIO_LEAD_MS = 70L
        private const val AUDIO_CLOCK_SETTLE_MS = 140L
        private const val MIN_SETTLE_ADVANCE_MS = 80L
        private const val CALIBRATION_POLL_MS = 8L
        private const val MAX_CALIBRATION_ATTEMPTS = 4
        private const val MAX_TOTAL_HANDOFF_MS = 2_400L

        const val ACTION_SEAMLESS_SWITCH = "com.aii.player.action.SEAMLESS_SWITCH"
        const val EXTRA_TARGET_URI = "target_uri"
        const val EXTRA_TARGET_MEDIA_ID = "target_media_id"
        const val EXTRA_TARGET_TITLE = "target_title"
        const val EXTRA_TARGET_SUBTITLE = "target_subtitle"
        const val EXTRA_TARGET_MODE = "target_mode"
        const val EXTRA_OFFSET_MS = "offset_ms"
        const val EXTRA_TO_VIDEO = "to_video"
        const val EXTRA_TARGET_DURATION_MS = "target_duration_ms"

        const val EXTRA_HANDOFF_DRIFT_MS = "handoff_drift_ms"
        const val EXTRA_HANDOFF_CONVERGED = "handoff_converged"
        const val EXTRA_SURFACE_TRANSFERRED = "surface_transferred"

        const val EXTRA_MODE_META = "aii_playback_mode"
    }
}
