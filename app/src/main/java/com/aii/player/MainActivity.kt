package com.aii.player

import android.Manifest
import android.app.Activity
import android.app.PendingIntent
import android.app.PictureInPictureParams
import android.app.RemoteAction
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Color as AndroidColor
import android.graphics.Rect
import android.graphics.drawable.Icon as AndroidIcon
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.util.Rational
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material.icons.rounded.VideoLibrary
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.aii.player.data.model.AudioItem
import com.aii.player.data.model.LibraryTrack
import com.aii.player.data.model.PlaybackMode
import com.aii.player.data.model.TrackKind
import com.aii.player.data.model.VideoItem
import com.aii.player.ui.MainTab
import com.aii.player.ui.MainViewModel
import com.aii.player.ui.MediaLibraryMode
import com.aii.player.ui.ShuffleMediaKind
import com.aii.player.ui.components.MiniPlayerBar
import com.aii.player.ui.components.PairLinkDialog
import com.aii.player.ui.components.SlimTopSearchBar
import com.aii.player.ui.components.UnlinkConfirmDialog
import com.aii.player.ui.components.rememberScrollChromeState
import com.aii.player.ui.screens.HiddenItemsScreen
import com.aii.player.ui.screens.LibraryScreen
import com.aii.player.ui.screens.NowPlayingScreen
import com.aii.player.ui.screens.SearchOverlayScreen
import com.aii.player.ui.screens.ShortsScreen
import com.aii.player.ui.screens.ShuffleScreen
import com.aii.player.ui.screens.VerificationScreen
import com.aii.player.ui.screens.VideosScreen
import com.aii.player.ui.theme.AccentBlue
import com.aii.player.ui.theme.AiiPlayerTheme
import com.aii.player.ui.theme.BgDark
import com.aii.player.ui.theme.SongBlue
import com.aii.player.ui.theme.SurfaceHairline
import com.aii.player.ui.theme.TextSecondary
import com.aii.player.ui.theme.VideoRed
import kotlin.math.roundToInt
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {

    private val viewModel: MainViewModel by viewModels()
    private var pipReceiverRegistered: Boolean = false

    private val pipActionReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            val action = intent?.action ?: return
            val inShorts = viewModel.selectedTab.value == MainTab.SHORTS
            when (action) {
                ACTION_PIP_PLAY_PAUSE -> {
                    if (inShorts) viewModel.toggleShortPlayPause()
                    else viewModel.coordinator.togglePlayPause()
                }
                ACTION_PIP_NEXT -> {
                    if (inShorts) viewModel.stepShortPage(+1)
                    else viewModel.coordinator.skipNext()
                }
                ACTION_PIP_PREV -> {
                    if (inShorts) viewModel.stepShortPage(-1)
                    else viewModel.coordinator.skipPrevious()
                }
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(AndroidColor.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(AndroidColor.TRANSPARENT)
        )
        configureHdrAndHighRefreshRate()
        registerPipActionReceiver()
        setContent {
            AiiPlayerTheme {
                AiiPlayerAppRoot(viewModel = viewModel)
            }
        }
    }

    override fun onDestroy() {
        if (pipReceiverRegistered) {
            runCatching { unregisterReceiver(pipActionReceiver) }
            pipReceiverRegistered = false
        }
        super.onDestroy()
    }

    override fun onStart() {
        super.onStart()
        viewModel.onAppForegrounded()
    }

    override fun onStop() {
        super.onStop()
        viewModel.onAppBackgrounded()
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        // Android 12+ already handles this via setAutoEnterEnabled.
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S && canEnterVideoPipNow()) {
            val isShorts = viewModel.selectedTab.value == MainTab.SHORTS
            val aspect = if (isShorts) {
                viewModel.shortsVideoAspectRatio.value
            } else {
                viewModel.videoAspectRatio.value
            }
            val playingNow = if (isShorts) viewModel.isShortsPlaying.value else viewModel.isPlaying.value
            runCatching {
                enterPictureInPictureMode(
                    buildVideoPipParams(
                        aspectRatio = aspect,
                        autoEnter = true,
                        isPlayingNow = playingNow
                    )
                )
            }
        }
    }

    override fun onPictureInPictureModeChanged(
        isInPictureInPictureMode: Boolean,
        newConfig: Configuration
    ) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        viewModel.setInPipMode(isInPictureInPictureMode)
    }

    private fun configureHdrAndHighRefreshRate() {
        runCatching {
            window.colorMode = ActivityInfo.COLOR_MODE_HDR
        }
        runCatching {
            val activeDisplay = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                display
            } else {
                @Suppress("DEPRECATION")
                windowManager.defaultDisplay
            } ?: return@runCatching
            val currentMode = activeDisplay.mode
            val bestMode = activeDisplay.supportedModes
                .filter {
                    it.physicalWidth == currentMode.physicalWidth &&
                        it.physicalHeight == currentMode.physicalHeight
                }
                .maxByOrNull { it.refreshRate }
            if (bestMode != null && bestMode.modeId != currentMode.modeId) {
                val attrs = window.attributes
                attrs.preferredDisplayModeId = bestMode.modeId
                window.attributes = attrs
            }
        }
    }

    private fun registerPipActionReceiver() {
        val filter = IntentFilter().apply {
            addAction(ACTION_PIP_PLAY_PAUSE)
            addAction(ACTION_PIP_NEXT)
            addAction(ACTION_PIP_PREV)
        }
        runCatching {
            ContextCompat.registerReceiver(
                this,
                pipActionReceiver,
                filter,
                ContextCompat.RECEIVER_NOT_EXPORTED
            )
            pipReceiverRegistered = true
        }
    }

    internal fun canEnterVideoPipNow(): Boolean {
        if (!viewModel.pipEnabled.value) return false
        if (viewModel.selectedTab.value == MainTab.SHORTS) {
            return viewModel.isShortsPlaying.value && viewModel.shortFeedVideos.value.isNotEmpty()
        }
        val track = viewModel.currentTrack.value ?: return false
        return viewModel.isNowPlayingExpanded.value &&
            viewModel.isPlaying.value &&
            viewModel.currentMode.value == PlaybackMode.VIDEO &&
            track.hasVideo
    }

    internal fun updatePipConfiguration(
        autoEnter: Boolean,
        aspectRatio: Float,
        isPlayingNow: Boolean
    ) {
        if (!packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)) return
        runCatching {
            setPictureInPictureParams(buildVideoPipParams(aspectRatio, autoEnter, isPlayingNow))
        }
    }

    private fun buildPipPendingIntent(action: String, requestCode: Int): PendingIntent {
        val intent = Intent(action).setPackage(packageName)
        return PendingIntent.getBroadcast(
            this,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun buildVideoPipParams(
        aspectRatio: Float,
        autoEnter: Boolean,
        isPlayingNow: Boolean
    ): PictureInPictureParams {
        val clamped = aspectRatio.coerceIn(0.42f, 2.39f)
        val rational = Rational((clamped * 1000f).roundToInt().coerceAtLeast(420), 1000)

        val prevAction = RemoteAction(
            AndroidIcon.createWithResource(this, android.R.drawable.ic_media_previous),
            "前へ",
            "前へ",
            buildPipPendingIntent(ACTION_PIP_PREV, REQ_PIP_PREV)
        )
        val playPauseAction = RemoteAction(
            AndroidIcon.createWithResource(
                this,
                if (isPlayingNow) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play
            ),
            if (isPlayingNow) "一時停止" else "再生",
            if (isPlayingNow) "一時停止" else "再生",
            buildPipPendingIntent(ACTION_PIP_PLAY_PAUSE, REQ_PIP_PLAY_PAUSE)
        )
        val nextAction = RemoteAction(
            AndroidIcon.createWithResource(this, android.R.drawable.ic_media_next),
            "次へ",
            "次へ",
            buildPipPendingIntent(ACTION_PIP_NEXT, REQ_PIP_NEXT)
        )

        val builder = PictureInPictureParams.Builder()
            .setAspectRatio(rational)
            .setActions(listOf(prevAction, playPauseAction, nextAction))
        val bounds = Rect()
        if (window.decorView.getGlobalVisibleRect(bounds) && !bounds.isEmpty) {
            val w = minOf(bounds.width(), (bounds.height() * clamped).roundToInt())
            val h = minOf(bounds.height(), (bounds.width() / clamped).roundToInt())
            val left = bounds.centerX() - w / 2
            val top = bounds.centerY() - h / 2
            if (w > 0 && h > 0) builder.setSourceRectHint(Rect(left, top, left + w, top + h))
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            builder.setAutoEnterEnabled(autoEnter)
            builder.setSeamlessResizeEnabled(true)
        }
        return builder.build()
    }

    companion object {
        private const val ACTION_PIP_PLAY_PAUSE = "com.aii.player.action.PIP_PLAY_PAUSE"
        private const val ACTION_PIP_PREV = "com.aii.player.action.PIP_PREV"
        private const val ACTION_PIP_NEXT = "com.aii.player.action.PIP_NEXT"
        private const val REQ_PIP_PREV = 1001
        private const val REQ_PIP_PLAY_PAUSE = 1002
        private const val REQ_PIP_NEXT = 1003
    }
}

private data class PairDialogRequest(
    val initialAudio: AudioItem? = null,
    val initialVideo: VideoItem? = null,
    val initialOffsetMs: Long = 0L,
    val initialCustomTitle: String? = null,
    val favoriteKey: String? = null
)

private data class UnlinkConfirmRequest(
    val audioUri: String,
    val title: String,
    val isVideoSource: Boolean,
    val currentOffsetMs: Long,
    val customTitle: String?,
    val favoriteKey: String,
    val reopenAudio: AudioItem?,
    val reopenVideo: VideoItem?
)

private val SlimTabPillShape = RoundedCornerShape(999.dp)
private const val DOUBLE_BACK_EXIT_WINDOW_MS = 2_000L

@Composable
private fun AiiPlayerAppRoot(viewModel: MainViewModel) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()

    val requiredPermissions = remember {
        buildList {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                add(Manifest.permission.READ_MEDIA_AUDIO)
                add(Manifest.permission.READ_MEDIA_VIDEO)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                    add(Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED)
                }
                add(Manifest.permission.POST_NOTIFICATIONS)
            } else {
                add(Manifest.permission.READ_EXTERNAL_STORAGE)
            }
        }.toTypedArray()
    }

    val repository = viewModel.repository
    var canReadAudio by remember { mutableStateOf(repository.hasAudioPermission()) }
    var canReadVideo by remember { mutableStateOf(repository.hasVideoPermission()) }
    var fullVideo by remember { mutableStateOf(repository.hasFullVideoPermission()) }

    fun checkPermissions() {
        canReadAudio = repository.hasAudioPermission()
        canReadVideo = repository.hasVideoPermission()
        fullVideo = repository.hasFullVideoPermission()
    }
    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) {
        checkPermissions()
        viewModel.refreshMedia()
    }
    LifecycleResumeEffect(Unit) {
        checkPermissions()
        onPauseOrDispose { }
    }
    LaunchedEffect(Unit) {
        if (!canReadAudio && !canReadVideo) permissionLauncher.launch(requiredPermissions)
    }

    LaunchedEffect(Unit) {
        viewModel.captureFeedback.collect { message ->
            Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
        }
    }

    val selectedTab by viewModel.selectedTab.collectAsStateWithLifecycle()
    val mediaLibraryMode by viewModel.mediaLibraryMode.collectAsStateWithLifecycle()
    val shortFeedVideos by viewModel.shortFeedVideos.collectAsStateWithLifecycle()
    val activeShortUri by viewModel.activeShortUri.collectAsStateWithLifecycle()
    val shortJumpNonce by viewModel.shortJumpNonce.collectAsStateWithLifecycle()
    val isShortRandomMode by viewModel.isShortRandomMode.collectAsStateWithLifecycle()
    val isShortsPlaying by viewModel.isShortsPlaying.collectAsStateWithLifecycle()
    val shortsVideoAspectRatio by viewModel.shortsVideoAspectRatio.collectAsStateWithLifecycle()
    val shuffleMediaKind by viewModel.shuffleMediaKind.collectAsStateWithLifecycle()
    val shuffledSongs by viewModel.shuffledSongs.collectAsStateWithLifecycle()
    val shuffledVideos by viewModel.shuffledVideos.collectAsStateWithLifecycle()
    val isDenseGridMode by viewModel.isDenseGridMode.collectAsStateWithLifecycle()
    val isHiddenManagerOpen by viewModel.isHiddenManagerOpen.collectAsStateWithLifecycle()
    val isSettingsOpen by viewModel.isSettingsOpen.collectAsStateWithLifecycle()
    val isSearchOpen by viewModel.isSearchOpen.collectAsStateWithLifecycle()
    val searchQuery by viewModel.searchQuery.collectAsStateWithLifecycle()
    val searchHistory by viewModel.searchHistory.collectAsStateWithLifecycle()
    val savedFavoriteKeys by viewModel.favoriteKeys.collectAsStateWithLifecycle()
    val showArtistName by viewModel.showArtistName.collectAsStateWithLifecycle()
    val showVideoThumbnails by viewModel.showVideoThumbnails.collectAsStateWithLifecycle()
    val pipEnabled by viewModel.pipEnabled.collectAsStateWithLifecycle()
    val autoHidePlayerUi by viewModel.autoHidePlayerUi.collectAsStateWithLifecycle()
    val isInPipMode by viewModel.isInPipMode.collectAsStateWithLifecycle()

    val audioSignalPath by viewModel.audioSignalPath.collectAsStateWithLifecycle()
    val verificationReport by viewModel.verificationReport.collectAsStateWithLifecycle()
    val isRunningVerification by viewModel.isRunningVerification.collectAsStateWithLifecycle()

    val tracks by viewModel.libraryTracks.collectAsStateWithLifecycle()
    val audios by viewModel.audioItems.collectAsStateWithLifecycle()
    val videos by viewModel.videoItems.collectAsStateWithLifecycle()
    val hiddenAudios by viewModel.hiddenAudioItems.collectAsStateWithLifecycle()
    val hiddenVideos by viewModel.hiddenVideoItems.collectAsStateWithLifecycle()
    val hiddenUris by viewModel.hiddenUris.collectAsStateWithLifecycle()
    val labeledVideoUris by viewModel.labeledVideoUris.collectAsStateWithLifecycle()
    val pairs by viewModel.pairs.collectAsStateWithLifecycle()
    val isScanning by viewModel.isScanning.collectAsStateWithLifecycle()

    val player by viewModel.player.collectAsStateWithLifecycle()
    val currentTrack by viewModel.currentTrack.collectAsStateWithLifecycle()
    val previousTrack by viewModel.previousTrack.collectAsStateWithLifecycle()
    val nextTrack by viewModel.nextTrack.collectAsStateWithLifecycle()
    val currentMode by viewModel.currentMode.collectAsStateWithLifecycle()
    val isPlaying by viewModel.isPlaying.collectAsStateWithLifecycle()
    val videoAspectRatio by viewModel.videoAspectRatio.collectAsStateWithLifecycle()
    val repeatMode by viewModel.repeatMode.collectAsStateWithLifecycle()
    val shuffleEnabled by viewModel.shuffleEnabled.collectAsStateWithLifecycle()
    val isNowPlayingExpanded by viewModel.isNowPlayingExpanded.collectAsStateWithLifecycle()

    var pairDialogRequest by remember { mutableStateOf<PairDialogRequest?>(null) }
    var unlinkConfirmRequest by remember { mutableStateOf<UnlinkConfirmRequest?>(null) }
    var lastBackPressElapsedMs by remember { mutableLongStateOf(0L) }

    val isShortsTab = selectedTab == MainTab.SHORTS

    // Synchronize Android Picture-in-Picture params + RemoteAction Play/Pause icon
    LaunchedEffect(
        pipEnabled,
        currentMode,
        currentTrack?.hasVideo,
        isNowPlayingExpanded,
        isShortsTab,
        isPlaying,
        isShortsPlaying,
        shortFeedVideos.size,
        videoAspectRatio,
        shortsVideoAspectRatio
    ) {
        val autoEnter = if (isShortsTab) {
            pipEnabled && isShortsPlaying && shortFeedVideos.isNotEmpty()
        } else {
            pipEnabled &&
                isPlaying &&
                isNowPlayingExpanded &&
                currentMode == PlaybackMode.VIDEO &&
                currentTrack?.hasVideo == true
        }
        val activeAspect = if (isShortsTab) shortsVideoAspectRatio else videoAspectRatio
        val playingNow = if (isShortsTab) isShortsPlaying else isPlaying
        (context as? MainActivity)?.updatePipConfiguration(autoEnter, activeAspect, playingNow)
    }

    val favoriteKeys = remember(savedFavoriteKeys, tracks) {
        buildSet {
            addAll(savedFavoriteKeys)
            for (track in tracks) {
                val video = track.videoItem?.uriString ?: continue
                if (track.favoriteKey in savedFavoriteKeys || video in savedFavoriteKeys) {
                    add(track.favoriteKey)
                    add(video)
                }
            }
        }
    }
    val favoriteTracks = remember(tracks, videos, favoriteKeys) {
        if (favoriteKeys.isEmpty()) {
            emptyList()
        } else {
            val result = ArrayList<LibraryTrack>()
            val representedVideoUris = HashSet<String>()
            for (t in tracks) {
                val isFav = t.favoriteKey in favoriteKeys ||
                    (t.videoItem?.uriString?.let { it in favoriteKeys } == true)
                if (isFav) {
                    result += t
                    t.videoItem?.uriString?.let { representedVideoUris.add(it) }
                }
            }
            for (v in videos) {
                if (v.uriString in favoriteKeys && v.uriString !in representedVideoUris) {
                    result += LibraryTrack(
                        trackId = "fav_video:${v.uriString}",
                        title = v.title,
                        subtitle = v.artist,
                        kind = TrackKind.VIDEO_LABELED,
                        audioItem = null,
                        videoItem = v,
                        videoOffsetMs = 0L,
                        durationMs = v.durationMs,
                        dateAddedSec = v.dateAddedSec
                    )
                }
            }
            result
        }
    }

    fun handleTrackLongPress(track: LibraryTrack) {
        val pairedAudioUri = if (track.isPaired) track.audioItem?.uriString else null
        if (pairedAudioUri != null) {
            val existingPair = pairs.firstOrNull { it.audioUri == pairedAudioUri }
            unlinkConfirmRequest = UnlinkConfirmRequest(
                audioUri = pairedAudioUri,
                title = track.title,
                isVideoSource = false,
                currentOffsetMs = existingPair?.videoOffsetMs ?: track.videoOffsetMs,
                customTitle = existingPair?.customTitle,
                favoriteKey = track.favoriteKey,
                reopenAudio = track.audioItem,
                reopenVideo = track.videoItem
            )
        } else {
            pairDialogRequest = PairDialogRequest(
                initialAudio = track.audioItem,
                initialVideo = track.videoItem,
                favoriteKey = track.favoriteKey
            )
        }
    }

    fun handleVideoLongPress(video: VideoItem) {
        val existingPair = pairs.firstOrNull { it.videoUri == video.uriString }
        if (existingPair != null) {
            val pairedAudio = audios.firstOrNull { it.uriString == existingPair.audioUri }
            unlinkConfirmRequest = UnlinkConfirmRequest(
                audioUri = existingPair.audioUri,
                title = video.title,
                isVideoSource = true,
                currentOffsetMs = existingPair.videoOffsetMs,
                customTitle = existingPair.customTitle,
                favoriteKey = existingPair.audioUri,
                reopenAudio = pairedAudio,
                reopenVideo = video
            )
        } else {
            pairDialogRequest = PairDialogRequest(
                initialAudio = null,
                initialVideo = video,
                favoriteKey = video.uriString
            )
        }
    }

    val chromeState = rememberScrollChromeState()
    LaunchedEffect(selectedTab, mediaLibraryMode, isDenseGridMode) {
        chromeState.revealAll()
    }

    var rootHeightPx by remember { mutableFloatStateOf(1f) }
    var playerExpandProgress by remember { mutableFloatStateOf(0f) }
    var playerDismissUpPx by remember { mutableFloatStateOf(0f) }
    var isDraggingSheet by remember { mutableStateOf(false) }
    var sheetAnimJob by remember { mutableStateOf<Job?>(null) }

    fun animatePlayerSheetTo(expanded: Boolean, velocityProgressPerSec: Float = 0f) {
        viewModel.setNowPlayingExpanded(expanded)
        sheetAnimJob?.cancel()
        val target = if (expanded && currentTrack != null) 1f else 0f
        sheetAnimJob = scope.launch {
            launch {
                if (playerDismissUpPx != 0f) {
                    animate(
                        initialValue = playerDismissUpPx,
                        targetValue = 0f,
                        animationSpec = spring(dampingRatio = 0.88f, stiffness = 380f)
                    ) { v, _ -> playerDismissUpPx = v }
                }
            }
            animate(
                initialValue = playerExpandProgress,
                targetValue = target,
                initialVelocity = velocityProgressPerSec,
                animationSpec = spring(dampingRatio = 0.88f, stiffness = 360f)
            ) { v, _ -> playerExpandProgress = v.coerceIn(0f, 1f) }
        }
    }

    LaunchedEffect(isNowPlayingExpanded, currentTrack != null) {
        if (!isDraggingSheet) {
            val target = if (isNowPlayingExpanded && currentTrack != null) 1f else 0f
            if (kotlin.math.abs(playerExpandProgress - target) > 0.002f) {
                sheetAnimJob?.cancel()
                sheetAnimJob = scope.launch {
                    playerDismissUpPx = 0f
                    animate(
                        initialValue = playerExpandProgress,
                        targetValue = target,
                        animationSpec = spring(dampingRatio = 0.88f, stiffness = 360f)
                    ) { v, _ -> playerExpandProgress = v.coerceIn(0f, 1f) }
                }
            }
        }
    }

    BackHandler(enabled = pairDialogRequest == null) {
        when {
            unlinkConfirmRequest != null -> unlinkConfirmRequest = null
            isNowPlayingExpanded || playerExpandProgress > 0.05f -> animatePlayerSheetTo(false)
            isSearchOpen -> viewModel.setSearchOpen(false)
            isHiddenManagerOpen -> viewModel.setHiddenManagerOpen(false)
            isSettingsOpen -> viewModel.setSettingsOpen(false)
            isShortsTab -> viewModel.exitShortsToNormal()
            selectedTab == MainTab.FAVORITES -> viewModel.exitFavoritesToPreviousTab()
            else -> {
                val now = SystemClock.elapsedRealtime()
                if (now - lastBackPressElapsedMs <= DOUBLE_BACK_EXIT_WINDOW_MS) {
                    (context as? Activity)?.finish()
                } else {
                    lastBackPressElapsedMs = now
                    Toast.makeText(context, "もう一度押すと終了", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    val statusBarTopDp = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val navBarBottomDp = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val topBarHeightDp = with(density) { chromeState.topBarHeightPx.toDp() }.coerceAtLeast(statusBarTopDp + 44.dp)
    val tabBarHeightDp = 38.dp
    val tabBarHeightPx = with(density) { tabBarHeightDp.toPx() }
    val showMiniPlayer = currentTrack != null && !isShortsTab
    val miniPlayerAllowanceDp = if (showMiniPlayer) 64.dp else 0.dp
    val listBottomPaddingDp = navBarBottomDp + tabBarHeightDp + miniPlayerAllowanceDp

    fun computeEffectiveSheetVisibility(): Float {
        val h = rootHeightPx.coerceAtLeast(1f)
        return (playerExpandProgress * (1f - (kotlin.math.abs(playerDismissUpPx) / h))).coerceIn(0f, 1f)
    }

    val isBottomBarInteractive by remember {
        derivedStateOf { chromeState.bottomBarHidden < 0.92f }
    }
    val showScrim by remember {
        derivedStateOf { computeEffectiveSheetVisibility() > 0.002f && !isInPipMode }
    }
    val showPlayerSheet by remember {
        derivedStateOf {
            playerExpandProgress > 0.001f ||
                isNowPlayingExpanded ||
                (isInPipMode && !isShortsTab)
        }
    }
    val isPlayerFullyExpanded by remember {
        derivedStateOf {
            (!isDraggingSheet && playerExpandProgress >= 0.995f && playerDismissUpPx == 0f) ||
                (isInPipMode && !isShortsTab)
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(BgDark)
            .clipToBounds()
            .onSizeChanged { rootHeightPx = it.height.toFloat().coerceAtLeast(1f) }
    ) {
        if (!isInPipMode || isShortsTab) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        val vis = if (isInPipMode) 0f else computeEffectiveSheetVisibility()
                        val scale = 1f - 0.032f * vis
                        scaleX = scale
                        scaleY = scale
                    }
            ) {
                AnimatedContent(
                    targetState = Pair(selectedTab, mediaLibraryMode),
                    transitionSpec = {
                        if (targetState.first == MainTab.SHORTS || initialState.first == MainTab.SHORTS) {
                            EnterTransition.None togetherWith ExitTransition.None
                        } else {
                            fadeIn(tween(140)) togetherWith fadeOut(tween(100))
                        }
                    },
                    label = "mainTabTransition"
                ) { (tab, mode) ->
                    when (tab) {
                        MainTab.MEDIA -> when (mode) {
                            MediaLibraryMode.SONGS -> LibraryScreen(
                                tracks = tracks,
                                currentTrackId = currentTrack?.trackId,
                                isScanning = isScanning,
                                hasPermission = canReadAudio || tracks.isNotEmpty(),
                                isDenseGridMode = isDenseGridMode,
                                showArtistName = showArtistName,
                                showVideoThumbnails = showVideoThumbnails,
                                topContentPadding = topBarHeightDp,
                                bottomContentPadding = listBottomPaddingDp,
                                nestedScrollConnection = chromeState.nestedScrollConnection,
                                onRefresh = { viewModel.refreshMedia() },
                                onRequestPermission = { permissionLauncher.launch(requiredPermissions) },
                                onTrackClick = { list, index ->
                                    viewModel.playFromList(list, index, PlaybackMode.AUDIO)
                                },
                                onTrackLongPress = ::handleTrackLongPress
                            )

                            MediaLibraryMode.VIDEOS -> VideosScreen(
                                videos = videos,
                                audios = audios,
                                labeledVideoUris = labeledVideoUris,
                                pairs = pairs,
                                isScanning = isScanning,
                                hasPermission = canReadVideo,
                                isDenseGridMode = isDenseGridMode,
                                showArtistName = showArtistName,
                                showVideoThumbnails = showVideoThumbnails,
                                topContentPadding = topBarHeightDp,
                                bottomContentPadding = listBottomPaddingDp,
                                nestedScrollConnection = chromeState.nestedScrollConnection,
                                onRefresh = { viewModel.refreshMedia() },
                                onRequestPermission = { permissionLauncher.launch(requiredPermissions) },
                                onPlayVideo = viewModel::playVideoDirectly,
                                onLongPressVideo = ::handleVideoLongPress,
                                groupShortsBelow = true
                            )
                        }

                        MainTab.SHORTS -> ShortsScreen(
                            shortVideos = shortFeedVideos,
                            activeShortUri = activeShortUri,
                            shortJumpNonce = shortJumpNonce,
                            isRandomMode = isShortRandomMode,
                            favoriteKeys = favoriteKeys,
                            shortsPool = viewModel.shortsPool,
                            isInPipMode = isInPipMode,
                            hasPermission = canReadVideo,
                            showArtistName = showArtistName,
                            onRequestPermission = { permissionLauncher.launch(requiredPermissions) },
                            onTargetPageChanged = viewModel::onShortTargetPageChanged,
                            onTogglePlayPause = viewModel::toggleShortPlayPause,
                            onSeekTo = viewModel::seekShortTo,
                            onToggleFavorite = viewModel::toggleFavorite,
                            onToggleRandomMode = viewModel::toggleShortRandomMode,
                            onCaptureFrame = viewModel::captureVideoFrame
                        )

                        MainTab.SHUFFLE -> ShuffleScreen(
                            mediaKind = shuffleMediaKind,
                            shuffledSongs = shuffledSongs,
                            shuffledVideos = shuffledVideos,
                            allAudios = audios,
                            labeledVideoUris = labeledVideoUris,
                            pairs = pairs,
                            currentTrackId = currentTrack?.trackId,
                            isScanning = isScanning,
                            hasPermission = if (shuffleMediaKind == ShuffleMediaKind.VIDEOS) canReadVideo else canReadAudio,
                            isDenseGridMode = isDenseGridMode,
                            showArtistName = showArtistName,
                            showVideoThumbnails = showVideoThumbnails,
                            topContentPadding = topBarHeightDp,
                            bottomContentPadding = listBottomPaddingDp,
                            nestedScrollConnection = chromeState.nestedScrollConnection,
                            onToggleKind = viewModel::toggleShuffleMediaKind,
                            onReshuffle = viewModel::reshuffleCurrent,
                            onRequestPermission = { permissionLauncher.launch(requiredPermissions) },
                            onPlaySong = { list, index ->
                                viewModel.playFromList(list, index, PlaybackMode.AUDIO)
                            },
                            onLongPressSong = ::handleTrackLongPress,
                            onPlayVideo = { queue, video ->
                                viewModel.playVideosFromQueue(queue, video)
                            },
                            onLongPressVideo = ::handleVideoLongPress
                        )

                        MainTab.FAVORITES -> LibraryScreen(
                            tracks = favoriteTracks,
                            currentTrackId = currentTrack?.trackId,
                            isScanning = isScanning,
                            hasPermission = canReadAudio || canReadVideo,
                            isDenseGridMode = isDenseGridMode,
                            showArtistName = showArtistName,
                            showVideoThumbnails = showVideoThumbnails,
                            topContentPadding = topBarHeightDp,
                            bottomContentPadding = listBottomPaddingDp,
                            nestedScrollConnection = chromeState.nestedScrollConnection,
                            onRefresh = { viewModel.refreshMedia() },
                            onRequestPermission = { permissionLauncher.launch(requiredPermissions) },
                            onTrackClick = { list, index ->
                                val picked = list[index]
                                if (picked.audioItem == null && picked.videoItem != null) {
                                    viewModel.playFromList(list, index, PlaybackMode.VIDEO)
                                    viewModel.setNowPlayingExpanded(true)
                                } else {
                                    viewModel.playFromList(list, index, PlaybackMode.AUDIO)
                                }
                            },
                            onTrackLongPress = ::handleTrackLongPress
                        )
                    }
                }

                if (!isShortsTab && !isInPipMode) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .fillMaxWidth()
                            .onSizeChanged { chromeState.topBarHeightPx = it.height.toFloat().coerceAtLeast(1f) }
                            .graphicsLayer {
                                val hidden = chromeState.topBarHidden
                                translationY = -chromeState.topBarHeightPx * hidden
                                alpha = (1f - hidden * 0.45f).coerceIn(0f, 1f)
                            }
                            .background(
                                Brush.verticalGradient(
                                    0.0f to BgDark,
                                    0.86f to BgDark.copy(alpha = 0.98f),
                                    1.0f to Color.Transparent
                                )
                            )
                    ) {
                        SlimTopSearchBar(
                            isFavoritesSelected = selectedTab == MainTab.FAVORITES,
                            hasFavorites = favoriteTracks.isNotEmpty(),
                            isDenseGridMode = isDenseGridMode,
                            hasHiddenItems = hiddenUris.isNotEmpty(),
                            onSearchClick = { viewModel.setSearchOpen(true) },
                            onToggleFavorites = viewModel::toggleFavoritesTab,
                            onOpenHiddenManager = { viewModel.setHiddenManagerOpen(true) },
                            onToggleDenseGrid = viewModel::toggleDenseGridMode,
                            onOpenSettings = { viewModel.setSettingsOpen(true) }
                        )
                    }
                }

                if (!isInPipMode && !isShortsTab) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth()
                    ) {
                        val activeTrack = currentTrack
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            AnimatedVisibility(
                                visible = activeTrack != null,
                                enter = slideInVertically(
                                    initialOffsetY = { it },
                                    animationSpec = spring(dampingRatio = 0.86f, stiffness = 380f)
                                ) + fadeIn(tween(160)),
                                exit = slideOutVertically(
                                    targetOffsetY = { it },
                                    animationSpec = spring(dampingRatio = 0.88f, stiffness = 420f)
                                ) + fadeOut(tween(130))
                            ) {
                                if (activeTrack != null) {
                                    MiniPlayerBar(
                                        track = activeTrack,
                                        previousTrack = previousTrack,
                                        nextTrack = nextTrack,
                                        mode = currentMode,
                                        isPlaying = isPlaying,
                                        showArtistName = showArtistName,
                                        showVideoThumbnails = showVideoThumbnails,
                                        playbackAnchorFlow = viewModel.playbackAnchor,
                                        onExpand = { animatePlayerSheetTo(true) },
                                        onVerticalDragStart = {
                                            isDraggingSheet = true
                                            sheetAnimJob?.cancel()
                                            playerDismissUpPx = 0f
                                        },
                                        onVerticalDragDelta = { deltaY ->
                                            val h = rootHeightPx.coerceAtLeast(1f)
                                            playerExpandProgress = (playerExpandProgress - deltaY / h).coerceIn(0f, 1f)
                                        },
                                        onVerticalDragEnd = { velocityY ->
                                            isDraggingSheet = false
                                            val h = rootHeightPx.coerceAtLeast(1f)
                                            val shouldExpand = velocityY < -420f ||
                                                (velocityY <= 240f && playerExpandProgress > 0.14f)
                                            animatePlayerSheetTo(
                                                expanded = shouldExpand,
                                                velocityProgressPerSec = (-velocityY / h).coerceIn(-6f, 6f)
                                            )
                                        },
                                        onTogglePlayPause = { viewModel.coordinator.togglePlayPause() },
                                        onSkipNext = { viewModel.coordinator.skipNext() },
                                        onSkipPrevious = { viewModel.coordinator.skipPrevious() },
                                        modifier = Modifier.graphicsLayer {
                                            val bottomOffset = tabBarHeightPx * chromeState.bottomBarHidden
                                            val vis = computeEffectiveSheetVisibility()
                                            val expandLift = -vis * 42f
                                            translationY = bottomOffset + expandLift
                                            alpha = (1f - vis * 3.2f).coerceIn(0f, 1f)
                                        }
                                    )
                                }
                            }

                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clipToBounds()
                            ) {
                                SlimBottomBar(
                                    selectedTab = selectedTab,
                                    mediaLibraryMode = mediaLibraryMode,
                                    isInteractive = isBottomBarInteractive,
                                    onSelectTab = viewModel::selectTab,
                                    modifier = Modifier
                                        .onSizeChanged { chromeState.bottomBarHeightPx = it.height.toFloat().coerceAtLeast(1f) }
                                        .graphicsLayer {
                                            val hidden = chromeState.bottomBarHidden
                                            translationY = tabBarHeightPx * hidden
                                            alpha = (1f - hidden).coerceIn(0f, 1f)
                                        }
                                )
                            }

                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(BgDark)
                                    .navigationBarsPadding()
                            )
                        }
                    }
                }
            }
        }

        AnimatedVisibility(
            visible = isSearchOpen && !isInPipMode,
            enter = fadeIn(tween(180)) + slideInVertically(
                initialOffsetY = { it / 14 },
                animationSpec = spring(dampingRatio = 0.90f, stiffness = 460f)
            ),
            exit = fadeOut(tween(150)) + slideOutVertically(
                targetOffsetY = { it / 14 },
                animationSpec = tween(150)
            )
        ) {
            SearchOverlayScreen(
                query = searchQuery,
                searchHistory = searchHistory,
                tracks = tracks,
                videos = videos,
                showArtistName = showArtistName,
                showVideoThumbnails = showVideoThumbnails,
                onQueryChange = viewModel::setSearchQuery,
                onSubmitQuery = viewModel::commitSearchHistory,
                onDeleteHistory = viewModel::removeSearchHistory,
                onSelectTrack = { list, index ->
                    viewModel.playFromList(list, index, PlaybackMode.AUDIO)
                },
                onSelectVideo = viewModel::playVideoDirectly,
                onBack = { viewModel.setSearchOpen(false) }
            )
        }

        AnimatedVisibility(
            visible = isHiddenManagerOpen && !isInPipMode,
            enter = slideInHorizontally(
                initialOffsetX = { it / 3 },
                animationSpec = spring(dampingRatio = 0.88f, stiffness = 420f)
            ) + fadeIn(tween(170)),
            exit = slideOutHorizontally(
                targetOffsetX = { it / 3 },
                animationSpec = spring(dampingRatio = 0.90f, stiffness = 460f)
            ) + fadeOut(tween(150))
        ) {
            HiddenItemsScreen(
                visibleAudios = audios,
                visibleVideos = videos,
                hiddenAudios = hiddenAudios,
                hiddenVideos = hiddenVideos,
                showArtistName = showArtistName,
                showVideoThumbnails = showVideoThumbnails,
                onHideItems = viewModel::hideItems,
                onUnhideItems = viewModel::unhideItems,
                onPlayHiddenVideo = viewModel::playHiddenVideo,
                onPlayHiddenSong = viewModel::playHiddenSong,
                onBack = { viewModel.setHiddenManagerOpen(false) }
            )
        }

        AnimatedVisibility(
            visible = isSettingsOpen && !isInPipMode,
            enter = slideInHorizontally(
                initialOffsetX = { it / 3 },
                animationSpec = spring(dampingRatio = 0.88f, stiffness = 420f)
            ) + fadeIn(tween(170)),
            exit = slideOutHorizontally(
                targetOffsetX = { it / 3 },
                animationSpec = spring(dampingRatio = 0.90f, stiffness = 460f)
            ) + fadeOut(tween(150))
        ) {
            VerificationScreen(
                showArtistName = showArtistName,
                showVideoThumbnails = showVideoThumbnails,
                pipEnabled = pipEnabled,
                autoHidePlayerUi = autoHidePlayerUi,
                signalPath = audioSignalPath,
                verificationReport = verificationReport,
                isRunningVerification = isRunningVerification,
                onToggleShowArtistName = viewModel::setShowArtistName,
                onToggleShowVideoThumbnails = viewModel::setShowVideoThumbnails,
                onTogglePipEnabled = viewModel::setPipEnabled,
                onToggleAutoHidePlayerUi = viewModel::setAutoHidePlayerUi,
                onRunVerification = viewModel::runManualPipelineVerification,
                onManageAccess = if (!canReadAudio || !fullVideo) {
                    { permissionLauncher.launch(requiredPermissions) }
                } else null,
                onBack = { viewModel.setSettingsOpen(false) }
            )
        }

        if (showScrim) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        alpha = 0.72f * computeEffectiveSheetVisibility()
                    }
                    .background(Color.Black)
            )
        }

        val activeTrack = currentTrack
        if (activeTrack != null && showPlayerSheet) {
            val isCurrentFav = activeTrack.favoriteKey in favoriteKeys ||
                (activeTrack.videoItem?.uriString?.let { it in favoriteKeys } == true)
            NowPlayingScreen(
                track = activeTrack,
                previousTrack = previousTrack,
                nextTrack = nextTrack,
                mode = currentMode,
                player = player,
                isPlaying = isPlaying,
                isFullyExpanded = isPlayerFullyExpanded,
                isInPipMode = isInPipMode,
                isFavorite = isCurrentFav,
                showArtistName = showArtistName,
                showVideoThumbnails = showVideoThumbnails,
                autoHideControls = autoHidePlayerUi,
                playbackAnchorFlow = viewModel.playbackAnchor,
                videoAspectRatioFlow = viewModel.videoAspectRatio,
                qualityBadgesFlow = viewModel.qualityBadges,
                videoSurfaceRebindNonceFlow = viewModel.videoSurfaceRebindNonce,
                foregroundNonceFlow = viewModel.foregroundNonce,
                repeatMode = repeatMode,
                shuffleEnabled = shuffleEnabled,
                onCollapse = { animatePlayerSheetTo(false) },
                onSheetDragStart = {
                    isDraggingSheet = true
                    sheetAnimJob?.cancel()
                },
                onSheetDragDelta = { deltaY ->
                    val h = rootHeightPx.coerceAtLeast(1f)
                    if (playerDismissUpPx < 0f || (playerExpandProgress >= 0.92f && deltaY < 0f)) {
                        if (playerExpandProgress < 1f) {
                            playerExpandProgress = 1f
                        }
                        playerDismissUpPx = (playerDismissUpPx + deltaY).coerceIn(-h, 0f)
                        if (playerDismissUpPx >= 0f) {
                            playerDismissUpPx = 0f
                        }
                    } else {
                        val nextExpand = playerExpandProgress - deltaY / h
                        if (nextExpand > 1f) {
                            playerExpandProgress = 1f
                            playerDismissUpPx = ((1f - nextExpand) * h).coerceIn(-h, 0f)
                        } else {
                            playerExpandProgress = nextExpand.coerceIn(0f, 1f)
                        }
                    }
                },
                onSheetDragEnd = { velocityY ->
                    isDraggingSheet = false
                    val h = rootHeightPx.coerceAtLeast(1f)
                    if (playerDismissUpPx < -1f) {
                        val shouldDismissUp = velocityY < -110f ||
                            (velocityY <= 240f && playerDismissUpPx < -h * 0.03f)
                        sheetAnimJob?.cancel()
                        sheetAnimJob = scope.launch {
                            if (shouldDismissUp) {
                                animate(
                                    initialValue = playerDismissUpPx,
                                    targetValue = -h,
                                    initialVelocity = velocityY,
                                    animationSpec = spring(
                                        dampingRatio = Spring.DampingRatioNoBouncy,
                                        stiffness = 440f
                                    )
                                ) { v, _ -> playerDismissUpPx = v }
                                viewModel.setNowPlayingExpanded(false)
                                playerExpandProgress = 0f
                                playerDismissUpPx = 0f
                            } else {
                                animate(
                                    initialValue = playerDismissUpPx,
                                    targetValue = 0f,
                                    initialVelocity = velocityY,
                                    animationSpec = spring(dampingRatio = 0.88f, stiffness = 400f)
                                ) { v, _ -> playerDismissUpPx = v }
                            }
                        }
                    } else {
                        val shouldStayExpanded = velocityY < -220f ||
                            (velocityY <= 240f && playerExpandProgress > 0.90f)
                        animatePlayerSheetTo(
                            expanded = shouldStayExpanded,
                            velocityProgressPerSec = (-velocityY / h).coerceIn(-6f, 6f)
                        )
                    }
                },
                onSwitchMode = viewModel::switchPlaybackMode,
                onTogglePlayPause = { viewModel.coordinator.togglePlayPause() },
                onSeekTo = { viewModel.coordinator.seekTo(it) },
                onSkipNext = { viewModel.coordinator.skipNext() },
                onSkipPrevious = { viewModel.coordinator.skipPrevious() },
                onCycleRepeat = { viewModel.coordinator.cycleRepeatMode() },
                onToggleShuffle = { viewModel.coordinator.toggleShuffle() },
                onToggleFavorite = { viewModel.toggleFavorite(activeTrack.favoriteKey) },
                onOpenPairDialog = { handleTrackLongPress(activeTrack) },
                onCaptureFrame = viewModel::captureVideoFrame,
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        if (isInPipMode) {
                            translationY = 0f
                            alpha = 1f
                            clip = false
                        } else {
                            val h = rootHeightPx.coerceAtLeast(1f)
                            translationY = (1f - playerExpandProgress) * h + playerDismissUpPx
                            val upFrac = (kotlin.math.abs(playerDismissUpPx) / h).coerceIn(0f, 1f)
                            alpha = (1f - upFrac * 0.35f).coerceIn(0f, 1f)
                            val cornerPx = (20.dp.toPx() * (1f - playerExpandProgress)).coerceAtLeast(0f)
                            shape = RoundedCornerShape(topStart = cornerPx, topEnd = cornerPx)
                            clip = cornerPx > 0.5f
                        }
                    }
            )
        }

        val req = pairDialogRequest
        if (req != null && !isInPipMode) {
            val favKey = req.favoriteKey
            PairLinkDialog(
                initialAudio = req.initialAudio,
                initialVideo = req.initialVideo,
                initialOffsetMs = req.initialOffsetMs,
                initialCustomTitle = req.initialCustomTitle,
                allAudios = audios,
                allVideos = videos,
                showArtistName = showArtistName,
                showVideoThumbnails = showVideoThumbnails,
                isFavorite = favKey != null && favKey in favoriteKeys,
                onToggleFavorite = favKey?.let { key -> { viewModel.toggleFavorite(key) } },
                isVideoLabeledAsSong = req.initialVideo?.uriString?.let { it in labeledVideoUris } == true,
                onToggleVideoSongLabel = viewModel::toggleVideoSongLabel,
                onConfirm = { audioUri, videoUri, offsetMs, customTitle ->
                    viewModel.linkAudioAndVideo(audioUri, videoUri, offsetMs, customTitle)
                },
                onDismiss = { pairDialogRequest = null }
            )
        }

        val unlinkReq = unlinkConfirmRequest
        if (unlinkReq != null && !isInPipMode) {
            UnlinkConfirmDialog(
                title = unlinkReq.title,
                isVideoSource = unlinkReq.isVideoSource,
                isFavorite = unlinkReq.favoriteKey in favoriteKeys,
                currentOffsetMs = unlinkReq.currentOffsetMs,
                onToggleFavorite = { viewModel.toggleFavorite(unlinkReq.favoriteKey) },
                onUpdateOffset = { nextOffset ->
                    viewModel.updatePairOffset(unlinkReq.audioUri, nextOffset)
                    unlinkConfirmRequest = unlinkReq.copy(currentOffsetMs = nextOffset)
                },
                onEditPair = {
                    unlinkConfirmRequest = null
                    pairDialogRequest = PairDialogRequest(
                        initialAudio = unlinkReq.reopenAudio,
                        initialVideo = unlinkReq.reopenVideo,
                        initialOffsetMs = unlinkReq.currentOffsetMs,
                        initialCustomTitle = unlinkReq.customTitle,
                        favoriteKey = unlinkReq.favoriteKey
                    )
                },
                onUnlink = {
                    viewModel.unlinkPair(unlinkReq.audioUri)
                    unlinkConfirmRequest = null
                    pairDialogRequest = PairDialogRequest(
                        initialAudio = if (unlinkReq.isVideoSource) null else unlinkReq.reopenAudio,
                        initialVideo = if (unlinkReq.isVideoSource) unlinkReq.reopenVideo else null,
                        favoriteKey = if (unlinkReq.isVideoSource) unlinkReq.reopenVideo?.uriString else unlinkReq.reopenAudio?.uriString
                    )
                },
                onDismiss = { unlinkConfirmRequest = null }
            )
        }
    }
}

@Composable
private fun SlimBottomBar(
    selectedTab: MainTab,
    mediaLibraryMode: MediaLibraryMode,
    isInteractive: Boolean,
    onSelectTab: (MainTab) -> Unit,
    modifier: Modifier = Modifier
) {
    val isVideoMode = mediaLibraryMode == MediaLibraryMode.VIDEOS
    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(BgDark)
    ) {
        HorizontalDivider(color = SurfaceHairline, thickness = 0.5.dp)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(38.dp)
                .padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceEvenly
        ) {
            SlimBottomMediaToggleItem(
                isVideoMode = isVideoMode,
                selected = selectedTab == MainTab.MEDIA,
                enabled = isInteractive,
                onClick = { onSelectTab(MainTab.MEDIA) },
                modifier = Modifier.weight(1f)
            )
            SlimBottomIconItem(
                icon = Icons.Rounded.Bolt,
                contentDescription = "SHORT",
                selected = selectedTab == MainTab.SHORTS,
                activeColor = VideoRed,
                enabled = isInteractive,
                onClick = { onSelectTab(MainTab.SHORTS) },
                modifier = Modifier.weight(1f)
            )
            SlimBottomIconItem(
                icon = Icons.Rounded.Shuffle,
                contentDescription = "シャッフル",
                selected = selectedTab == MainTab.SHUFFLE,
                activeColor = AccentBlue,
                enabled = isInteractive,
                onClick = { onSelectTab(MainTab.SHUFFLE) },
                modifier = Modifier.weight(1f)
            )
        }
    }
}

@Composable
private fun SlimBottomMediaToggleItem(
    isVideoMode: Boolean,
    selected: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val activeColor = if (isVideoMode) VideoRed else SongBlue
    val contentColor by animateColorAsState(
        targetValue = if (selected) activeColor else TextSecondary,
        animationSpec = tween(150),
        label = "mediaToggleColor"
    )
    val pillColor by animateColorAsState(
        targetValue = if (selected) activeColor.copy(alpha = 0.16f) else Color.Transparent,
        animationSpec = tween(150),
        label = "mediaTogglePill"
    )
    val interactionSource = remember { MutableInteractionSource() }

    Box(
        modifier = modifier
            .height(32.dp)
            .clickable(
                enabled = enabled,
                interactionSource = interactionSource,
                indication = null,
                onClick = onClick
            ),
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .clip(SlimTabPillShape)
                .background(pillColor)
                .padding(horizontal = 16.dp, vertical = 4.dp),
            contentAlignment = Alignment.Center
        ) {
            AnimatedContent(
                targetState = isVideoMode,
                transitionSpec = {
                    (scaleIn(initialScale = 0.8f, animationSpec = tween(130)) + fadeIn(tween(130))) togetherWith
                        (scaleOut(targetScale = 0.8f, animationSpec = tween(100)) + fadeOut(tween(100)))
                },
                label = "mediaModeIconSwap"
            ) { video ->
                Icon(
                    imageVector = if (video) Icons.Rounded.VideoLibrary else Icons.Rounded.LibraryMusic,
                    contentDescription = if (video) "動画" else "曲",
                    tint = contentColor,
                    modifier = Modifier.size(20.dp)
                )
            }
        }
    }
}

@Composable
private fun SlimBottomIconItem(
    icon: ImageVector,
    contentDescription: String,
    selected: Boolean,
    activeColor: Color,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val contentColor by animateColorAsState(
        targetValue = if (selected) activeColor else TextSecondary,
        animationSpec = tween(150),
        label = "tabColor"
    )
    val pillColor by animateColorAsState(
        targetValue = if (selected) activeColor.copy(alpha = 0.16f) else Color.Transparent,
        animationSpec = tween(150),
        label = "tabPill"
    )
    val interactionSource = remember { MutableInteractionSource() }

    Box(
        modifier = modifier
            .height(32.dp)
            .clickable(
                enabled = enabled,
                interactionSource = interactionSource,
                indication = null,
                onClick = onClick
            ),
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .clip(SlimTabPillShape)
                .background(pillColor)
                .padding(horizontal = 16.dp, vertical = 4.dp),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = contentDescription,
                tint = contentColor,
                modifier = Modifier.size(20.dp)
            )
        }
    }
}
