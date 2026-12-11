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
import com.aii.player.data.model.VideoItem
import com.aii.player.playback.AudioDiagnosticsMonitor
import com.aii.player.verification.PipelineVerifier
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class MainTab {
    LIBRARY,
    VIDEOS,
    VERIFY
}

enum class LibraryFilter {
    ALL,
    PAIRED,
    AUDIO_ONLY,
    VIDEO_LABELED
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

    val player = coordinator.player
    val currentTrack = coordinator.currentTrack
    val currentMode = coordinator.currentMode
    val isPlaying = coordinator.isPlaying
    val currentPositionMs = coordinator.currentPositionMs
    val durationMs = coordinator.durationMs
    val repeatMode = coordinator.repeatMode
    val shuffleEnabled = coordinator.shuffleEnabled

    val signalPath: StateFlow<AudioSignalPathState> = AudioDiagnosticsMonitor.signalPath

    private val _selectedTab = MutableStateFlow(MainTab.LIBRARY)
    val selectedTab: StateFlow<MainTab> = _selectedTab.asStateFlow()

    private val _libraryFilter = MutableStateFlow(LibraryFilter.ALL)
    val libraryFilter: StateFlow<LibraryFilter> = _libraryFilter.asStateFlow()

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
            repository.libraryTracks.collect { updated ->
                coordinator.syncUpdatedTracks(updated)
            }
        }
    }

    fun selectTab(tab: MainTab) {
        _selectedTab.value = tab
        if (tab == MainTab.VERIFY) {
            AudioDiagnosticsMonitor.refreshSystemOutput(app)
        }
    }

    fun setLibraryFilter(filter: LibraryFilter) {
        _libraryFilter.value = filter
    }

    fun setSearchQuery(query: String) {
        _searchQuery.value = query
    }

    fun setNowPlayingExpanded(expanded: Boolean) {
        _isNowPlayingExpanded.value = expanded
    }

    fun refreshMedia() {
        viewModelScope.launch {
            repository.refreshAll()
            AudioDiagnosticsMonitor.refreshSystemOutput(app)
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
        // Ensure video is playable immediately even before checking it, opening in VIDEO mode
        val existingTrackIndex = libraryTracks.value.indexOfFirst {
            it.videoItem?.uriString == video.uriString
        }
        if (existingTrackIndex >= 0) {
            coordinator.playQueue(libraryTracks.value, existingTrackIndex, PlaybackMode.VIDEO)
        } else {
            val transientTrack = LibraryTrack(
                trackId = "video:${video.uriString}",
                title = video.title,
                subtitle = video.relativePath.trimEnd('/').ifBlank { "ローカル動画" },
                kind = com.aii.player.data.model.TrackKind.VIDEO_LABELED,
                audioItem = null,
                videoItem = video,
                videoOffsetMs = 0L,
                durationMs = video.durationMs,
                dateAddedSec = video.dateAddedSec
            )
            coordinator.playQueue(listOf(transientTrack), 0, PlaybackMode.VIDEO)
        }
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
