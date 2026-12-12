package com.aii.player.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.aii.player.AiiApplication
import com.aii.player.data.model.AudioItem
import com.aii.player.data.model.AudioSignalPathState
import com.aii.player.data.model.LibraryTrack
import com.aii.player.data.model.MediaPair
import com.aii.player.data.model.PipelineVerificationReport
import com.aii.player.data.model.PlaybackMode
import com.aii.player.data.model.TrackKind
import com.aii.player.data.model.VideoItem
import com.aii.player.playback.AudioDiagnosticsMonitor
import com.aii.player.ui.components.FastThumbnailEngine
import com.aii.player.verification.PipelineVerifier
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class MainTab {
    LIBRARY,
    VIDEOS
}

class MainViewModel(application: Application) : AndroidViewModel(application) {

    private val app = application as AiiApplication
    val repository = app.libraryRepository
    val coordinator = app.playbackCoordinator

    val audioItems: StateFlow<List<AudioItem>> = repository.audioItems
    val videoItems: StateFlow<List<VideoItem>> = repository.videoItems
    val labeledVideoUris: StateFlow<Set<String>> = repository.labeledVideoUris
    val pairs: StateFlow<List<MediaPair>> = repository.pairs
    val libraryTracks: StateFlow<List<LibraryTrack>> = repository.libraryTracks
    val isScanning: StateFlow<Boolean> = repository.isScanning
    val searchHistory: StateFlow<List<String>> = repository.searchHistory

    val player = coordinator.player
    val currentTrack = coordinator.currentTrack
    val previousTrack = coordinator.previousTrack
    val nextTrack = coordinator.nextTrack
    val currentMode = coordinator.currentMode
    val isPlaying = coordinator.isPlaying
    val playbackAnchor = coordinator.playbackAnchor
    val videoAspectRatio = coordinator.videoAspectRatio
    val repeatMode = coordinator.repeatMode
    val shuffleEnabled = coordinator.shuffleEnabled

    val signalPath: StateFlow<AudioSignalPathState> = AudioDiagnosticsMonitor.signalPath

    private val _selectedTab = MutableStateFlow(MainTab.LIBRARY)
    val selectedTab: StateFlow<MainTab> = _selectedTab.asStateFlow()

    private val _isSettingsOpen = MutableStateFlow(false)
    val isSettingsOpen: StateFlow<Boolean> = _isSettingsOpen.asStateFlow()

    private val _isSearchOpen = MutableStateFlow(false)
    val isSearchOpen: StateFlow<Boolean> = _isSearchOpen.asStateFlow()

    private val _searchQuery = MutableStateFlow("")
    val searchQuery: StateFlow<String> = _searchQuery.asStateFlow()

    private val _isNowPlayingExpanded = MutableStateFlow(false)
    val isNowPlayingExpanded: StateFlow<Boolean> = _isNowPlayingExpanded.asStateFlow()

    private val _verificationReport = MutableStateFlow<PipelineVerificationReport?>(null)
    val verificationReport: StateFlow<PipelineVerificationReport?> = _verificationReport.asStateFlow()

    private val _isVerifying = MutableStateFlow(false)
    val isVerifying: StateFlow<Boolean> = _isVerifying.asStateFlow()

    init {
        coordinator.connect()
        viewModelScope.launch {
            repository.loadSearchHistory()
        }
        viewModelScope.launch {
            repository.libraryTracks.collect { updated ->
                coordinator.syncUpdatedTracks(updated)
            }
        }
    }

    fun selectTab(tab: MainTab) {
        _selectedTab.value = tab
    }

    fun setSettingsOpen(open: Boolean) {
        _isSettingsOpen.value = open
        if (open) {
            AudioDiagnosticsMonitor.refreshSystemOutput(app)
            if (_verificationReport.value == null && !_isVerifying.value) {
                runLosslessSelfTest()
            }
        }
    }

    fun setSearchOpen(open: Boolean) {
        _isSearchOpen.value = open
        if (!open) {
            _searchQuery.value = ""
        }
    }

    fun setSearchQuery(query: String) {
        _searchQuery.value = query
    }

    fun commitSearchHistory(query: String) {
        viewModelScope.launch {
            repository.addSearchHistory(query)
        }
    }

    fun removeSearchHistory(query: String) {
        viewModelScope.launch {
            repository.removeSearchHistory(query)
        }
    }

    fun setNowPlayingExpanded(expanded: Boolean) {
        _isNowPlayingExpanded.value = expanded
    }

    fun refreshMedia() {
        viewModelScope.launch {
            repository.refreshAll()
            AudioDiagnosticsMonitor.refreshSystemOutput(app)
            FastThumbnailEngine.clearNegativeCache()
            val targets = repository.libraryTracks.value.take(16).mapNotNull { track ->
                track.thumbnailUri?.let { uri ->
                    FastThumbnailEngine.PrefetchTarget(
                        uriString = uri,
                        albumId = track.thumbnailAlbumId,
                        isVideo = track.isVideoThumbnail,
                        fallbackUriString = if (!track.isVideoThumbnail) track.videoItem?.uriString else null
                    )
                }
            }
            FastThumbnailEngine.prefetchListThumbnails(app, targets)
        }
    }

    fun toggleVideoSongLabel(videoUri: String, labeled: Boolean) {
        viewModelScope.launch {
            repository.toggleVideoSongLabel(videoUri, labeled)
        }
    }

    fun linkAudioAndVideo(
        audioUri: String,
        videoUri: String,
        videoOffsetMs: Long = 0L,
        customTitle: String? = null
    ) {
        viewModelScope.launch {
            repository.linkAudioAndVideo(audioUri, videoUri, videoOffsetMs, customTitle)
        }
    }

    fun updatePairOffset(audioUri: String, videoOffsetMs: Long) {
        viewModelScope.launch {
            repository.updatePairOffset(audioUri, videoOffsetMs)
        }
    }

    fun unlinkPair(audioUri: String) {
        viewModelScope.launch {
            repository.unlinkPair(audioUri)
        }
    }

    fun playFromList(tracks: List<LibraryTrack>, index: Int, mode: PlaybackMode? = null) {
        coordinator.playQueue(tracks, index, mode)
    }

    fun playVideoDirectly(video: VideoItem) {
        val allVideos = videoItems.value
        val libraryByVideoUri = libraryTracks.value
            .mapNotNull { t -> t.videoItem?.uriString?.let { it to t } }
            .toMap()

        val sourceVideos = if (allVideos.any { it.uriString == video.uriString }) {
            allVideos
        } else {
            listOf(video) + allVideos
        }
        val videoQueue = sourceVideos.map { v ->
            libraryByVideoUri[v.uriString] ?: LibraryTrack(
                trackId = "video:${v.uriString}",
                title = v.title,
                subtitle = "",
                kind = TrackKind.VIDEO_LABELED,
                audioItem = null,
                videoItem = v,
                videoOffsetMs = 0L,
                durationMs = v.durationMs,
                dateAddedSec = v.dateAddedSec
            )
        }
        val startIndex = sourceVideos.indexOfFirst { it.uriString == video.uriString }.coerceAtLeast(0)
        coordinator.playQueue(
            tracks = videoQueue,
            startIndex = startIndex,
            initialMode = PlaybackMode.VIDEO,
            queueDefaultMode = PlaybackMode.VIDEO
        )
        _isNowPlayingExpanded.value = true
    }

    fun switchPlaybackMode(mode: PlaybackMode) {
        coordinator.switchMode(mode)
    }

    fun runLosslessSelfTest() {
        if (_isVerifying.value) return
        viewModelScope.launch {
            _isVerifying.value = true
            try {
                AudioDiagnosticsMonitor.refreshSystemOutput(app)
                val report = withContext(Dispatchers.Default) {
                    PipelineVerifier.runFullVerificationSuite()
                }
                _verificationReport.value = report
            } catch (t: Throwable) {
                android.util.Log.e("AiiVerify", "Lossless verification failed", t)
            } finally {
                _isVerifying.value = false
            }
        }
    }

    fun onAppBackgrounded() {
        coordinator.onAppBackgrounded()
    }

    fun onAppForegrounded() {
        coordinator.onAppForegrounded()
        AudioDiagnosticsMonitor.refreshSystemOutput(app)
    }
}
