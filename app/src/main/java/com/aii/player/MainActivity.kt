package com.aii.player

import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import android.graphics.Color as AndroidColor
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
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
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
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
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material.icons.rounded.VideoLibrary
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.aii.player.data.model.AudioItem
import com.aii.player.data.model.PlaybackMode
import com.aii.player.data.model.TrackKind
import com.aii.player.data.model.VideoItem
import com.aii.player.ui.MainTab
import com.aii.player.ui.MainViewModel
import com.aii.player.ui.components.MiniPlayerBar
import com.aii.player.ui.components.PairLinkDialog
import com.aii.player.ui.components.SlimTopSearchBar
import com.aii.player.ui.components.rememberScrollChromeState
import com.aii.player.ui.screens.LibraryScreen
import com.aii.player.ui.screens.NowPlayingScreen
import com.aii.player.ui.screens.SearchOverlayScreen
import com.aii.player.ui.screens.VerificationScreen
import com.aii.player.ui.screens.VideosScreen
import com.aii.player.ui.theme.AccentCyan
import com.aii.player.ui.theme.AiiPlayerTheme
import com.aii.player.ui.theme.BgDark
import com.aii.player.ui.theme.SurfaceDark
import com.aii.player.ui.theme.SurfaceVariantDark
import com.aii.player.ui.theme.TextSecondary
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {

    private val viewModel: MainViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(AndroidColor.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(AndroidColor.TRANSPARENT)
        )
        setContent {
            AiiPlayerTheme {
                AiiPlayerAppRoot(viewModel = viewModel)
            }
        }
    }

    override fun onStart() {
        super.onStart()
        viewModel.onAppForegrounded()
    }

    override fun onStop() {
        super.onStop()
        viewModel.onAppBackgrounded()
    }
}

private data class PairDialogRequest(
    val initialAudio: AudioItem? = null,
    val initialVideo: VideoItem? = null,
    val initialOffsetMs: Long = 0L,
    val existingPairAudioUri: String? = null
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
                add(Manifest.permission.POST_NOTIFICATIONS)
            } else {
                add(Manifest.permission.READ_EXTERNAL_STORAGE)
            }
        }.toTypedArray()
    }

    fun checkMediaGranted(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(context, Manifest.permission.READ_MEDIA_AUDIO) ==
                PackageManager.PERMISSION_GRANTED ||
                ContextCompat.checkSelfPermission(context, Manifest.permission.READ_MEDIA_VIDEO) ==
                PackageManager.PERMISSION_GRANTED
        } else {
            ContextCompat.checkSelfPermission(context, Manifest.permission.READ_EXTERNAL_STORAGE) ==
                PackageManager.PERMISSION_GRANTED
        }
    }

    var hasMediaPermission by remember { mutableStateOf(checkMediaGranted()) }
    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) {
        hasMediaPermission = checkMediaGranted()
        if (hasMediaPermission) {
            viewModel.refreshMedia()
        }
    }

    LaunchedEffect(Unit) {
        if (hasMediaPermission) {
            viewModel.refreshMedia()
        } else {
            permissionLauncher.launch(requiredPermissions)
        }
    }

    val selectedTab by viewModel.selectedTab.collectAsStateWithLifecycle()
    val isSettingsOpen by viewModel.isSettingsOpen.collectAsStateWithLifecycle()
    val isSearchOpen by viewModel.isSearchOpen.collectAsStateWithLifecycle()
    val searchQuery by viewModel.searchQuery.collectAsStateWithLifecycle()
    val searchHistory by viewModel.searchHistory.collectAsStateWithLifecycle()
    val tracks by viewModel.libraryTracks.collectAsStateWithLifecycle()
    val audios by viewModel.audioItems.collectAsStateWithLifecycle()
    val videos by viewModel.videoItems.collectAsStateWithLifecycle()
    val labeledVideoUris by viewModel.labeledVideoUris.collectAsStateWithLifecycle()
    val pairs by viewModel.pairs.collectAsStateWithLifecycle()
    val isScanning by viewModel.isScanning.collectAsStateWithLifecycle()

    val player by viewModel.player.collectAsStateWithLifecycle()
    val currentTrack by viewModel.currentTrack.collectAsStateWithLifecycle()
    val previousTrack by viewModel.previousTrack.collectAsStateWithLifecycle()
    val nextTrack by viewModel.nextTrack.collectAsStateWithLifecycle()
    val currentMode by viewModel.currentMode.collectAsStateWithLifecycle()
    val isPlaying by viewModel.isPlaying.collectAsStateWithLifecycle()
    val repeatMode by viewModel.repeatMode.collectAsStateWithLifecycle()
    val isNowPlayingExpanded by viewModel.isNowPlayingExpanded.collectAsStateWithLifecycle()

    val signalPath by viewModel.signalPath.collectAsStateWithLifecycle()
    val verificationReport by viewModel.verificationReport.collectAsStateWithLifecycle()
    val isVerifying by viewModel.isVerifying.collectAsStateWithLifecycle()

    var pairDialogRequest by remember { mutableStateOf<PairDialogRequest?>(null) }
    var lastBackPressElapsedMs by remember { mutableLongStateOf(0L) }

    // Continuous 120FPS scroll-driven top/bottom bar controller
    val chromeState = rememberScrollChromeState()
    LaunchedEffect(selectedTab) {
        chromeState.revealAll()
    }

    // Continuous interactive player sheet state (0f = minimized MiniPlayer, 1f = fullscreen NowPlaying)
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

    // Back handler: close overlays smoothly first, then double-back on root exits app
    BackHandler(enabled = true) {
        when {
            pairDialogRequest != null -> pairDialogRequest = null
            isNowPlayingExpanded || playerExpandProgress > 0.05f -> animatePlayerSheetTo(false)
            isSearchOpen -> viewModel.setSearchOpen(false)
            isSettingsOpen -> viewModel.setSettingsOpen(false)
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
    val topBarHeightDp = with(density) { chromeState.topBarHeightPx.toDp() }.coerceAtLeast(statusBarTopDp + 48.dp)
    val tabBarHeightDp = 46.dp
    val tabBarHeightPx = with(density) { tabBarHeightDp.toPx() }
    val miniPlayerAllowanceDp = if (currentTrack != null) 66.dp else 0.dp
    val listBottomPaddingDp = navBarBottomDp + tabBarHeightDp + miniPlayerAllowanceDp

    fun computeEffectiveSheetVisibility(): Float {
        val h = rootHeightPx.coerceAtLeast(1f)
        return (playerExpandProgress * (1f - (kotlin.math.abs(playerDismissUpPx) / h))).coerceIn(0f, 1f)
    }

    val isBottomBarInteractive by remember {
        derivedStateOf { chromeState.bottomBarHidden < 0.92f }
    }
    val showScrim by remember {
        derivedStateOf { computeEffectiveSheetVisibility() > 0.002f }
    }
    val showPlayerSheet by remember {
        derivedStateOf { playerExpandProgress > 0.001f || isNowPlayingExpanded }
    }
    val isPlayerFullyExpanded by remember {
        derivedStateOf { playerExpandProgress > 0.94f && playerDismissUpPx == 0f }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(BgDark)
            .clipToBounds()
            .onSizeChanged { rootHeightPx = it.height.toFloat().coerceAtLeast(1f) }
    ) {
        // 1. Main Library & Videos Viewport (subtle 120FPS depth scale when player expands)
        Box(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    val vis = computeEffectiveSheetVisibility()
                    val scale = 1f - 0.032f * vis
                    scaleX = scale
                    scaleY = scale
                }
        ) {
            AnimatedContent(
                targetState = selectedTab,
                transitionSpec = {
                    fadeIn(tween(170)) togetherWith fadeOut(tween(130))
                },
                label = "mainTabTransition"
            ) { tab ->
                when (tab) {
                    MainTab.LIBRARY -> LibraryScreen(
                        tracks = tracks,
                        currentTrackId = currentTrack?.trackId,
                        isScanning = isScanning,
                        hasPermission = hasMediaPermission,
                        topContentPadding = topBarHeightDp,
                        bottomContentPadding = listBottomPaddingDp,
                        nestedScrollConnection = chromeState.nestedScrollConnection,
                        onRefresh = viewModel::refreshMedia,
                        onRequestPermission = { permissionLauncher.launch(requiredPermissions) },
                        onTrackClick = { list, index ->
                            viewModel.playFromList(list, index, PlaybackMode.AUDIO)
                        },
                        onTrackLongPress = { track ->
                            if (track.kind == TrackKind.VIDEO_LABELED && track.videoItem != null) {
                                viewModel.toggleVideoSongLabel(track.videoItem.uriString, false)
                            } else {
                                pairDialogRequest = PairDialogRequest(
                                    initialAudio = track.audioItem,
                                    initialVideo = track.videoItem,
                                    initialOffsetMs = track.videoOffsetMs,
                                    existingPairAudioUri = if (track.isPaired) track.audioItem?.uriString else null
                                )
                            }
                        },
                        onLinkClick = { track ->
                            pairDialogRequest = PairDialogRequest(
                                initialAudio = track.audioItem,
                                initialVideo = track.videoItem,
                                initialOffsetMs = track.videoOffsetMs,
                                existingPairAudioUri = if (track.isPaired) track.audioItem?.uriString else null
                            )
                        }
                    )

                    MainTab.VIDEOS -> VideosScreen(
                        videos = videos,
                        audios = audios,
                        labeledVideoUris = labeledVideoUris,
                        pairs = pairs,
                        isScanning = isScanning,
                        hasPermission = hasMediaPermission,
                        topContentPadding = topBarHeightDp,
                        bottomContentPadding = listBottomPaddingDp,
                        nestedScrollConnection = chromeState.nestedScrollConnection,
                        onRefresh = viewModel::refreshMedia,
                        onRequestPermission = { permissionLauncher.launch(requiredPermissions) },
                        onToggleSongLabel = viewModel::toggleVideoSongLabel,
                        onPlayVideo = viewModel::playVideoDirectly,
                        onLinkVideoToAudio = { video ->
                            val existingPair = pairs.firstOrNull { it.videoUri == video.uriString }
                            val existingAudio = existingPair?.let { p -> audios.firstOrNull { it.uriString == p.audioUri } }
                            pairDialogRequest = PairDialogRequest(
                                initialAudio = existingAudio,
                                initialVideo = video,
                                initialOffsetMs = existingPair?.videoOffsetMs ?: 0L,
                                existingPairAudioUri = existingPair?.audioUri
                            )
                        }
                    )
                }
            }

            // 2. Top Search + Settings Bar (GPU-translated smoothly on scroll down/up)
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
                            0.82f to BgDark.copy(alpha = 0.96f),
                            1.0f to Color.Transparent
                        )
                    )
            ) {
                SlimTopSearchBar(
                    onSearchClick = { viewModel.setSearchOpen(true) },
                    onOpenSettings = { viewModel.setSettingsOpen(true) }
                )
            }

            // 3. Bottom Chrome Overlay: MiniPlayerBar + SlimBottomBar (GPU-translated smoothly on scroll up/down)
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
                    // Minimized Audio Bar: tracks bottom bar slide smoothly + swipe left/right/up at 120FPS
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
                                    val shouldExpand = velocityY < -520f ||
                                        (velocityY <= 260f && playerExpandProgress > 0.16f)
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

                    // Slim Bottom Bar (曲 / 動画): hides smoothly on scroll up, reveals on scroll down
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clipToBounds()
                    ) {
                        SlimBottomBar(
                            selectedTab = selectedTab,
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

                    // Pure-black system navigation bar safe inset
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(BgDark)
                            .navigationBarsPadding()
                    )
                }
            }
        }

        // 4. Scrim behind rising fullscreen player sheet (pure GPU alpha)
        if (showScrim) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        alpha = 0.65f * computeEffectiveSheetVisibility()
                    }
                    .background(Color.Black)
            )
        }

        // 5. Fullscreen Interactive NowPlaying Sheet (continuous 1:1 expand/collapse, zero skipped frames)
        val activeTrack = currentTrack
        if (activeTrack != null && showPlayerSheet) {
            NowPlayingScreen(
                track = activeTrack,
                previousTrack = previousTrack,
                nextTrack = nextTrack,
                mode = currentMode,
                player = player,
                isPlaying = isPlaying,
                isFullyExpanded = isPlayerFullyExpanded,
                playbackAnchorFlow = viewModel.playbackAnchor,
                videoAspectRatioFlow = viewModel.videoAspectRatio,
                repeatMode = repeatMode,
                onCollapse = { animatePlayerSheetTo(false) },
                onSheetDragStart = {
                    isDraggingSheet = true
                    sheetAnimJob?.cancel()
                },
                onSheetDragDelta = { deltaY ->
                    val h = rootHeightPx.coerceAtLeast(1f)
                    if (playerDismissUpPx < 0f || (playerExpandProgress >= 0.999f && deltaY < 0f)) {
                        // Swiping UP on NowPlayingScreen -> smoothly slides upward to reveal library
                        playerDismissUpPx = (playerDismissUpPx + deltaY).coerceIn(-h, 0f)
                        if (playerDismissUpPx >= 0f) {
                            playerDismissUpPx = 0f
                        }
                    } else {
                        // Swiping DOWN on NowPlayingScreen -> smoothly collapses back into MiniPlayer
                        playerExpandProgress = (playerExpandProgress - deltaY / h).coerceIn(0f, 1f)
                    }
                },
                onSheetDragEnd = { velocityY ->
                    isDraggingSheet = false
                    val h = rootHeightPx.coerceAtLeast(1f)
                    if (playerDismissUpPx < -1f) {
                        val shouldDismissUp = velocityY < -520f ||
                            (velocityY <= 240f && playerDismissUpPx < -h * 0.16f)
                        sheetAnimJob?.cancel()
                        sheetAnimJob = scope.launch {
                            if (shouldDismissUp) {
                                animate(
                                    initialValue = playerDismissUpPx,
                                    targetValue = -h,
                                    initialVelocity = velocityY,
                                    animationSpec = spring(
                                        dampingRatio = Spring.DampingRatioNoBouncy,
                                        stiffness = 380f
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
                                    animationSpec = spring(dampingRatio = 0.88f, stiffness = 380f)
                                ) { v, _ -> playerDismissUpPx = v }
                            }
                        }
                    } else {
                        val shouldStayExpanded = velocityY < -260f ||
                            (velocityY <= 520f && playerExpandProgress > 0.82f)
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
                onOpenPairDialog = {
                    pairDialogRequest = PairDialogRequest(
                        initialAudio = activeTrack.audioItem,
                        initialVideo = activeTrack.videoItem,
                        initialOffsetMs = activeTrack.videoOffsetMs,
                        existingPairAudioUri = if (activeTrack.isPaired) activeTrack.audioItem?.uriString else null
                    )
                },
                onAdjustOffset = { newOffset ->
                    activeTrack.audioItem?.uriString?.let { audioUri ->
                        viewModel.updatePairOffset(audioUri, newOffset)
                    }
                },
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        val h = rootHeightPx.coerceAtLeast(1f)
                        translationY = (1f - playerExpandProgress) * h + playerDismissUpPx
                        val upFrac = (kotlin.math.abs(playerDismissUpPx) / h).coerceIn(0f, 1f)
                        alpha = (1f - upFrac * 0.35f).coerceIn(0f, 1f)
                        val cornerPx = (20.dp.toPx() * (1f - playerExpandProgress)).coerceAtLeast(0f)
                        shape = RoundedCornerShape(topStart = cornerPx, topEnd = cornerPx)
                        clip = cornerPx > 0.5f
                    }
            )
        }

        // 6. Pure-black Search Overlay (max 10 history with X delete, matching songs & videos only)
        AnimatedVisibility(
            visible = isSearchOpen,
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

        // 7. Settings Overlay (hosts verification pass/fail list)
        AnimatedVisibility(
            visible = isSettingsOpen,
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
                signalPath = signalPath,
                report = verificationReport,
                isVerifying = isVerifying,
                onRunSelfTest = viewModel::runLosslessSelfTest,
                onBack = { viewModel.setSettingsOpen(false) }
            )
        }

        val req = pairDialogRequest
        if (req != null) {
            PairLinkDialog(
                initialAudio = req.initialAudio,
                initialVideo = req.initialVideo,
                initialOffsetMs = req.initialOffsetMs,
                allAudios = audios,
                allVideos = videos,
                existingPairAudioUri = req.existingPairAudioUri,
                onConfirm = { audioUri, videoUri, offsetMs ->
                    viewModel.linkAudioAndVideo(audioUri, videoUri, offsetMs)
                },
                onUnlink = { audioUri ->
                    viewModel.unlinkPair(audioUri)
                },
                onDismiss = { pairDialogRequest = null }
            )
        }
    }
}

/**
 * Compact 46dp bottom bar with only Song and Video tabs (unified blue accent).
 */
@Composable
private fun SlimBottomBar(
    selectedTab: MainTab,
    isInteractive: Boolean,
    onSelectTab: (MainTab) -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(SurfaceDark)
    ) {
        HorizontalDivider(color = SurfaceVariantDark, thickness = 0.5.dp)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(46.dp)
                .padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceEvenly
        ) {
            SlimBottomTabItem(
                label = "曲",
                icon = Icons.Rounded.LibraryMusic,
                selected = selectedTab == MainTab.LIBRARY,
                enabled = isInteractive,
                onClick = { onSelectTab(MainTab.LIBRARY) },
                modifier = Modifier.weight(1f)
            )
            SlimBottomTabItem(
                label = "動画",
                icon = Icons.Rounded.VideoLibrary,
                selected = selectedTab == MainTab.VIDEOS,
                enabled = isInteractive,
                onClick = { onSelectTab(MainTab.VIDEOS) },
                modifier = Modifier.weight(1f)
            )
        }
    }
}

@Composable
private fun SlimBottomTabItem(
    label: String,
    icon: ImageVector,
    selected: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val contentColor by animateColorAsState(
        targetValue = if (selected) AccentCyan else TextSecondary,
        animationSpec = tween(160),
        label = "tabColor"
    )
    val pillColor by animateColorAsState(
        targetValue = if (selected) AccentCyan.copy(alpha = 0.16f) else Color.Transparent,
        animationSpec = tween(160),
        label = "tabPill"
    )
    val interactionSource = remember { MutableInteractionSource() }

    Box(
        modifier = modifier
            .height(34.dp)
            .clickable(
                enabled = enabled,
                interactionSource = interactionSource,
                indication = null,
                onClick = onClick
            ),
        contentAlignment = Alignment.Center
    ) {
        Row(
            modifier = Modifier
                .clip(SlimTabPillShape)
                .background(pillColor)
                .padding(horizontal = 20.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = label,
                tint = contentColor,
                modifier = Modifier.size(18.dp)
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                color = contentColor
            )
        }
    }
}
