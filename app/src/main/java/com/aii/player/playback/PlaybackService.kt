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
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionResult
import com.aii.player.MainActivity
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture

/**
 * Foreground MediaSessionService for POCO F7 / HyperOS 4 / Android 17 (API 37):
 * - Zero app-side audio processing (AudioProcessor = 0, Gain = 1.0f, Speed = 1.0x)
 * - Gapless dual-player handoff for paired Audio <-> Video switching:
 *   pre-decodes the target stream in a standby ExoPlayer while the active player keeps playing
 *   uninterrupted, then atomically swaps MediaSession.setPlayer() at the exact synced timestamp.
 * - Never disables/re-enables tracks across foreground/background transitions -> 0ms audio dropouts.
 */
@OptIn(UnstableApi::class)
class PlaybackService : MediaSessionService() {

    private val mainHandler = Handler(Looper.getMainLooper())

    private var mediaSession: MediaSession? = null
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
        activePlayer = initialPlayer

        val launchIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val sessionActivityPendingIntent = PendingIntent.getActivity(
            this,
            0,
            launchIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        mediaSession = MediaSession.Builder(this, initialPlayer)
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
     * Zero-gap handoff between paired Audio and Video files:
     * 1. Keeps [activePlayer] playing uninterrupted while [standbyPlayer] pre-decodes target file
     *    at (currentPosition + leadTimeMs) with offset applied.
     * 2. Once [standbyPlayer] reaches STATE_READY, waits for the exact millisecond alignment
     *    and atomically hands off playback + MediaSession with unity gain (1.0f).
     */
    private fun performSeamlessModeSwitch(args: Bundle) {
        val current = activePlayer ?: return
        val session = mediaSession ?: return

        val targetUri = args.getString(EXTRA_TARGET_URI) ?: return
        val targetMediaId = args.getString(EXTRA_TARGET_MEDIA_ID) ?: return
        val targetTitle = args.getString(EXTRA_TARGET_TITLE).orEmpty()
        val targetSubtitle = args.getString(EXTRA_TARGET_SUBTITLE).orEmpty()
        val targetMode = args.getString(EXTRA_TARGET_MODE) ?: "AUDIO"
        val targetTrackKind = args.getString(EXTRA_TARGET_TRACK_KIND).orEmpty()
        val videoOffsetMs = args.getLong(EXTRA_OFFSET_MS, 0L)
        val switchingToVideo = args.getBoolean(EXTRA_TO_VIDEO, false)
        val targetDurationMs = args.getLong(EXTRA_TARGET_DURATION_MS, 0L)

        cancelPendingStandby()

        val currentIndex = current.currentMediaItemIndex
        val itemCount = current.mediaItemCount
        if (currentIndex !in 0 until itemCount) return

        val wasPlaying = current.playWhenReady && current.playbackState != Player.STATE_ENDED
        val currentPos = current.currentPosition.coerceAtLeast(0L)
        val leadMs = if (wasPlaying) HANDOFF_LEAD_MS else 0L
        val anchorOldPosMs = currentPos + leadMs

        val preSeekTargetPosMs = if (switchingToVideo) {
            SyncPositionCalculator.audioToVideoPositionMs(anchorOldPosMs, videoOffsetMs, targetDurationMs)
        } else {
            SyncPositionCalculator.videoToAudioPositionMs(anchorOldPosMs, videoOffsetMs, targetDurationMs)
        }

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

        // Prepare standby player silently without stealing AudioFocus from activePlayer
        val nextPlayer = buildLosslessExoPlayer(handleAudioFocus = false).apply {
            volume = 0f
            repeatMode = current.repeatMode
            shuffleModeEnabled = current.shuffleModeEnabled
            playWhenReady = false
            setMediaItems(queueCopy, currentIndex, preSeekTargetPosMs)
        }
        standbyPlayer = nextPlayer

        val readyStartElapsed = SystemClock.elapsedRealtime()

        val readyListener = object : Player.Listener {
            private var handedOff = false

            override fun onPlaybackStateChanged(playbackState: Int) {
                if (handedOff || standbyPlayer !== nextPlayer) return
                if (playbackState == Player.STATE_READY) {
                    handedOff = true
                    nextPlayer.removeListener(this)

                    val elapsed = SystemClock.elapsedRealtime() - readyStartElapsed
                    val remainingWaitMs = if (wasPlaying) {
                        (leadMs - elapsed).coerceIn(0L, HANDOFF_LEAD_MS)
                    } else {
                        0L
                    }

                    val swapTask = Runnable {
                        executeAtomicSwap(
                            oldPlayer = current,
                            newPlayer = nextPlayer,
                            session = session,
                            wasPlaying = wasPlaying
                        )
                    }
                    pendingSwapRunnable = swapTask
                    if (remainingWaitMs > 4L) {
                        mainHandler.postDelayed(swapTask, remainingWaitMs)
                    } else {
                        swapTask.run()
                    }
                }
            }

            override fun onPlayerError(error: PlaybackException) {
                if (standbyPlayer === nextPlayer) {
                    cancelPendingStandby()
                }
            }
        }

        nextPlayer.addListener(readyListener)
        nextPlayer.prepare()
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

        // Transfer unity gain, audio focus, and MediaSession atomically
        newPlayer.volume = LosslessRenderersFactory.ENFORCED_UNITY_GAIN
        newPlayer.playbackParameters = PlaybackParameters.DEFAULT
        if (wasPlaying) {
            newPlayer.playWhenReady = true
            newPlayer.play()
        }
        oldPlayer.volume = 0f
        oldPlayer.pause()

        detachActiveListeners(oldPlayer)
        newPlayer.setAudioAttributes(mediaAudioAttributes, /* handleAudioFocus = */ true)
        attachActiveListeners(newPlayer)
        activePlayer = newPlayer
        session.setPlayer(newPlayer)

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

        activePlayer?.let { detachActiveListeners(it) }
        mediaSession?.run {
            player.release()
            release()
        }
        mediaSession = null
        activePlayer = null
        super.onDestroy()
    }

    companion object {
        private const val HANDOFF_LEAD_MS = 140L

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
