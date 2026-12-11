package com.aii.player

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material.icons.rounded.Verified
import androidx.compose.material.icons.rounded.VideoLibrary
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.aii.player.data.model.AudioItem
import com.aii.player.data.model.PlaybackMode
import com.aii.player.data.model.VideoItem
import com.aii.player.ui.MainTab
import com.aii.player.ui.MainViewModel
import com.aii.player.ui.components.MiniPlayerBar
import com.aii.player.ui.components.PairLinkDialog
import com.aii.player.ui.screens.LibraryScreen
import com.aii.player.ui.screens.NowPlayingScreen
import com.aii.player.ui.screens.VerificationScreen
import com.aii.player.ui.screens.VideosScreen
import com.aii.player.ui.theme.AiiPlayerTheme

class MainActivity : ComponentActivity() {

    private val viewModel: MainViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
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
        // Safely detach video surface when screen turns off or user switches apps
        // while MediaSessionService keeps audio playing uninterrupted.
        viewModel.onAppBackgrounded()
    }
}

private data class PairDialogRequest(
    val initialAudio: AudioItem? = null,
    val initialVideo: VideoItem? = null,
    val initialOffsetMs: Long = 0L,
    val existingPairAudioUri: String? = null
)

@Composable
private fun AiiPlayerAppRoot(viewModel: MainViewModel) {
    val context = LocalContext.current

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
    val libraryFilter by viewModel.libraryFilter.collectAsStateWithLifecycle()
    val searchQuery by viewModel.searchQuery.collectAsStateWithLifecycle()
    val tracks by viewModel.libraryTracks.collectAsStateWithLifecycle()
    val audios by viewModel.audioItems.collectAsStateWithLifecycle()
    val videos by viewModel.videoItems.collectAsStateWithLifecycle()
    val labeledVideoUris by viewModel.labeledVideoUris.collectAsStateWithLifecycle()
    val pairs by viewModel.pairs.collectAsStateWithLifecycle()
    val isScanning by viewModel.isScanning.collectAsStateWithLifecycle()

    val player by viewModel.player.collectAsStateWithLifecycle()
    val currentTrack by viewModel.currentTrack.collectAsStateWithLifecycle()
    val currentMode by viewModel.currentMode.collectAsStateWithLifecycle()
    val isPlaying by viewModel.isPlaying.collectAsStateWithLifecycle()
    val positionMs by viewModel.currentPositionMs.collectAsStateWithLifecycle()
    val durationMs by viewModel.durationMs.collectAsStateWithLifecycle()
    val repeatMode by viewModel.repeatMode.collectAsStateWithLifecycle()
    val shuffleEnabled by viewModel.shuffleEnabled.collectAsStateWithLifecycle()
    val isNowPlayingExpanded by viewModel.isNowPlayingExpanded.collectAsStateWithLifecycle()

    val signalPath by viewModel.signalPath.collectAsStateWithLifecycle()
    val verificationReport by viewModel.verificationReport.collectAsStateWithLifecycle()
    val isVerifying by viewModel.isVerifying.collectAsStateWithLifecycle()

    var pairDialogRequest by remember { mutableStateOf<PairDialogRequest?>(null) }

    BackHandler(enabled = isNowPlayingExpanded) {
        viewModel.setNowPlayingExpanded(false)
    }

    Box(modifier = Modifier.fillMaxSize()) {
        Scaffold(
            bottomBar = {
                Column {
                    val activeTrack = currentTrack
                    if (activeTrack != null && !isNowPlayingExpanded) {
                        MiniPlayerBar(
                            track = activeTrack,
                            mode = currentMode,
                            isPlaying = isPlaying,
                            positionMs = positionMs,
                            durationMs = durationMs,
                            onExpand = { viewModel.setNowPlayingExpanded(true) },
                            onTogglePlayPause = { viewModel.coordinator.togglePlayPause() },
                            onSkipNext = { viewModel.coordinator.skipNext() },
                            onQuickSwitchMode = {
                                val next = if (currentMode == PlaybackMode.VIDEO) {
                                    PlaybackMode.AUDIO
                                } else {
                                    PlaybackMode.VIDEO
                                }
                                viewModel.switchPlaybackMode(next)
                            }
                        )
                    }
                    NavigationBar {
                        NavigationBarItem(
                            selected = selectedTab == MainTab.LIBRARY,
                            onClick = { viewModel.selectTab(MainTab.LIBRARY) },
                            icon = { Icon(Icons.Rounded.LibraryMusic, contentDescription = null) },
                            label = { Text("曲") }
                        )
                        NavigationBarItem(
                            selected = selectedTab == MainTab.VIDEOS,
                            onClick = { viewModel.selectTab(MainTab.VIDEOS) },
                            icon = { Icon(Icons.Rounded.VideoLibrary, contentDescription = null) },
                            label = { Text("動画") }
                        )
                        NavigationBarItem(
                            selected = selectedTab == MainTab.VERIFY,
                            onClick = { viewModel.selectTab(MainTab.VERIFY) },
                            icon = { Icon(Icons.Rounded.Verified, contentDescription = null) },
                            label = { Text("無劣化証明") }
                        )
                    }
                }
            }
        ) { innerPadding ->
            val contentModifier = Modifier.padding(innerPadding)
            when (selectedTab) {
                MainTab.LIBRARY -> LibraryScreen(
                    tracks = tracks,
                    currentTrackId = currentTrack?.trackId,
                    filter = libraryFilter,
                    searchQuery = searchQuery,
                    isScanning = isScanning,
                    hasPermission = hasMediaPermission,
                    onFilterChange = viewModel::setLibraryFilter,
                    onSearchChange = viewModel::setSearchQuery,
                    onRefresh = viewModel::refreshMedia,
                    onRequestPermission = { permissionLauncher.launch(requiredPermissions) },
                    onTrackClick = { list, index ->
                        viewModel.playFromList(list, index, PlaybackMode.AUDIO)
                    },
                    onLinkClick = { track ->
                        pairDialogRequest = PairDialogRequest(
                            initialAudio = track.audioItem,
                            initialVideo = track.videoItem,
                            initialOffsetMs = track.videoOffsetMs,
                            existingPairAudioUri = if (track.isPaired) track.audioItem?.uriString else null
                        )
                    },
                    modifier = contentModifier
                )

                MainTab.VIDEOS -> VideosScreen(
                    videos = videos,
                    audios = audios,
                    labeledVideoUris = labeledVideoUris,
                    pairs = pairs,
                    hasPermission = hasMediaPermission,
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
                    },
                    modifier = contentModifier
                )

                MainTab.VERIFY -> VerificationScreen(
                    signalPath = signalPath,
                    report = verificationReport,
                    isVerifying = isVerifying,
                    onRunSelfTest = viewModel::runLosslessSelfTest,
                    modifier = contentModifier
                )
            }
        }

        // Full-screen NowPlaying overlay with instant [ Song | Video ] switching
        val activeTrack = currentTrack
        AnimatedVisibility(
            visible = isNowPlayingExpanded && activeTrack != null,
            enter = slideInVertically(initialOffsetY = { it }),
            exit = slideOutVertically(targetOffsetY = { it })
        ) {
            if (activeTrack != null) {
                NowPlayingScreen(
                    track = activeTrack,
                    mode = currentMode,
                    player = player,
                    isPlaying = isPlaying,
                    positionMs = positionMs,
                    durationMs = durationMs,
                    repeatMode = repeatMode,
                    shuffleEnabled = shuffleEnabled,
                    signalPath = signalPath,
                    onCollapse = { viewModel.setNowPlayingExpanded(false) },
                    onSwitchMode = viewModel::switchPlaybackMode,
                    onTogglePlayPause = { viewModel.coordinator.togglePlayPause() },
                    onSeekTo = { viewModel.coordinator.seekTo(it) },
                    onSkipNext = { viewModel.coordinator.skipNext() },
                    onSkipPrevious = { viewModel.coordinator.skipPrevious() },
                    onCycleRepeat = { viewModel.coordinator.cycleRepeatMode() },
                    onToggleShuffle = { viewModel.coordinator.toggleShuffle() },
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
                    onOpenDiagnostics = {
                        viewModel.setNowPlayingExpanded(false)
                        viewModel.selectTab(MainTab.VERIFY)
                    }
                )
            }
        }

        // Pair linking & offset dialog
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
