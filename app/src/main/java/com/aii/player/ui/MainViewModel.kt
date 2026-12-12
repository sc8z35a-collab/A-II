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
import com.aii.player.data.model.SmartShuffleEngine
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
    SHUFFLE,
    FAVORITES,
    VIDEOS
}

enum class ShuffleMediaKind {
    SONGS,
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
    val favoriteKeys: StateFlow<Set<String>> = repository.favoriteKeys
    val playHistory: StateFlow<Map<String, Long>> = repository.playHistory
    val showArtistName: StateFlow<Boolean> = repository.showArtistName
    val showVideoThumbnails: StateFlow<Boolean> = repository.showVideoThumbnails
    val pipEnabled: StateFlow<Boolean> = repository.pipEnabled

    val player = coordinator.player
    val currentTrack = coordinator.currentTrack
    val previousTrack = coordinator.previousTrack
    val nextTrack = coordinator.nextTrack
    val currentMode = coordinator.currentMode
    val isPlaying = coordinator.isPlaying
    val playbackAnchor = coordinator.playbackAnchor
    val videoAspectRatio = coordinator.videoAspectRatio
    val videoSurfaceRebindNonce = coordinator.videoSurfaceRebindNonce
    val repeatMode = coordinator.repeatMode
    val shuffleEnabled = coordinator.shuffleEnabled

    val signalPath: StateFlow<AudioSignalPathState> = AudioDiagnosticsMonitor.signalPath

    private val _selectedTab = MutableStateFlow(MainTab.LIBRARY)
    val selectedTab: StateFlow<MainTab> = _selectedTab.asStateFlow()

    private val _shuffleMediaKind = MutableStateFlow(ShuffleMediaKind.SONGS)
    val shuffleMediaKind: StateFlow<ShuffleMediaKind> = _shuffleMediaKind.asStateFlow()

    private val _shuffledSongs = MutableStateFlow<List<LibraryTrack>>(emptyList())
    val shuffledSongs: StateFlow<List<LibraryTrack>> = _shuffledSongs.asStateFlow()

    private val _shuffledVideos = MutableStateFlow<List<VideoItem>>(emptyList())
    val shuffledVideos: StateFlow<List<VideoItem>> = _shuffledVideos.asStateFlow()

    private val _isDenseGridMode = MutableStateFlow(false)
    val isDenseGridMode: StateFlow<Boolean> = _isDenseGridMode.asStateFlow()

    private val _isSettingsOpen = MutableStateFlow(false)
    val isSettingsOpen: StateFlow<Boolean> = _isSettingsOpen.asStateFlow()

    private val _isSearchOpen = MutableStateFlow(false)
    val isSearchOpen: StateFlow<Boolean> = _isSearchOpen.asStateFlow()

    private val _searchQuery = MutableStateFlow("")
    val searchQuery: StateFlow<String> = _searchQuery.asStateFlow()

    private val _isNowPlayingExpanded = MutableStateFlow(false)
    val isNowPlayingExpanded: StateFlow<Boolean> = _isNowPlayingExpanded.asStateFlow()

    private val _isInPipMode = MutableStateFlow(false)
    val isInPipMode: StateFlow<Boolean> = _isInPipMode.asStateFlow()

    private val _foregroundNonce = MutableStateFlow(0)
    val foregroundNonce: StateFlow<Int> = _foregroundNonce.asStateFlow()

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
                syncShuffledSongsWithLibrary(updated)
            }
        }
        viewModelScope.launch {
            repository.videoItems.collect { updatedVideos ->
                syncShuffledVideosWithLibrary(updatedVideos)
            }
        }
        viewModelScope.launch {
            var lastRecordedId: String? = null
            coordinator.currentTrack.collect { track ->
                if (track != null && track.trackId != lastRecordedId) {
                    lastRecordedId = track.trackId
                    val keys = buildList {
                        track.audioItem?.uriString?.let { add(it) }
                        track.videoItem?.uriString?.let { add(it) }
                    }
                    repository.recordPlayed(keys)
                }
            }
        }
    }

    fun selectTab(tab: MainTab) {
        if (tab == MainTab.SHUFFLE) {
            if (_selectedTab.value == MainTab.SHUFFLE) {
                reshuffleCurrent()
            } else {
                if (_shuffledSongs.value.isEmpty()) reshuffleSongs()
                if (_shuffledVideos.value.isEmpty()) reshuffleVideos()
            }
        }
        _selectedTab.value = tab
    }

    fun selectShuffleMediaKind(kind: ShuffleMediaKind) {
        _shuffleMediaKind.value = kind
        if (kind == ShuffleMediaKind.SONGS && _shuffledSongs.value.isEmpty()) {
            reshuffleSongs()
        } else if (kind == ShuffleMediaKind.VIDEOS && _shuffledVideos.value.isEmpty()) {
            reshuffleVideos()
        }
    }

    fun reshuffleSongs() {
        // Strictly songs only (never mix standalone videos into shuffled songs)
        val songsOnly = repository.libraryTracks.value.filter { it.audioItem != null }
        _shuffledSongs.value = SmartShuffleEngine.shuffleWeighted(
            items = songsOnly,
            lastPlayedByKey = repository.playHistory.value
        ) { it.favoriteKey }
    }

    fun reshuffleVideos() {
        // Strictly videos only (never mix songs into shuffled videos)
        val videosOnly = repository.videoItems.value
        _shuffledVideos.value = SmartShuffleEngine.shuffleWeighted(
            items = videosOnly,
            lastPlayedByKey = repository.playHistory.value
        ) { it.uriString }
    }

    fun reshuffleCurrent() {
        when (_shuffleMediaKind.value) {
            ShuffleMediaKind.SONGS -> reshuffleSongs()
            ShuffleMediaKind.VIDEOS -> reshuffleVideos()
        }
    }

    private fun syncShuffledSongsWithLibrary(updatedTracks: List<LibraryTrack>) {
        val songsOnly = updatedTracks.filter { it.audioItem != null }
        val current = _shuffledSongs.value
        if (current.isEmpty()) {
            if (songsOnly.isNotEmpty()) reshuffleSongs()
            return
        }
        val byKey = songsOnly.associateBy { it.favoriteKey }
        val kept = current.mapNotNull { byKey[it.favoriteKey] }
        val keptKeys = kept.mapTo(HashSet()) { it.favoriteKey }
        val added = songsOnly.filter { it.favoriteKey !in keptKeys }
        _shuffledSongs.value = kept + added
    }

    private fun syncShuffledVideosWithLibrary(updatedVideos: List<VideoItem>) {
        val current = _shuffledVideos.value
        if (current.isEmpty()) {
            if (updatedVideos.isNotEmpty()) reshuffleVideos()
            return
        }
        val byUri = updatedVideos.associateBy { it.uriString }
        val kept = current.mapNotNull { byUri[it.uriString] }
        val keptUris = kept.mapTo(HashSet()) { it.uriString }
        val added = updatedVideos.filter { it.uriString !in keptUris }
        _shuffledVideos.value = kept + added
    }

    fun toggleDenseGridMode() {
        _isDenseGridMode.value = !_isDenseGridMode.value
    }

    fun toggleFavorite(itemKey: String) {
        viewModelScope.launch {
            repository.toggleFavorite(itemKey)
        }
    }

    fun setShowArtistName(enabled: Boolean) {
        repository.setShowArtistName(enabled)
    }

    fun setShowVideoThumbnails(enabled: Boolean) {
        repository.setShowVideoThumbnails(enabled)
    }

    fun setPipEnabled(enabled: Boolean) {
        repository.setPipEnabled(enabled)
    }

    fun setInPipMode(inPip: Boolean) {
        _isInPipMode.value = inPip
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
        val sourceVideos = if (allVideos.any { it.uriString == video.uriString }) {
            allVideos
        } else {
            listOf(video) + allVideos
        }
        playVideosFromQueue(sourceVideos, video)
    }

    fun playVideosFromQueue(sourceVideos: List<VideoItem>, startVideo: VideoItem) {
        val libraryByVideoUri = libraryTracks.value
            .mapNotNull { t -> t.videoItem?.uriString?.let { it to t } }
            .toMap()

        val effectiveList = if (sourceVideos.any { it.uriString == startVideo.uriString }) {
            sourceVideos
        } else {
            listOf(startVideo) + sourceVideos
        }
        val videoQueue = effectiveList.map { v ->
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
        val startIndex = effectiveList.indexOfFirst { it.uriString == startVideo.uriString }.coerceAtLeast(0)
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
        _foregroundNonce.value = _foregroundNonce.value + 1
        coordinator.onAppForegrounded()
        AudioDiagnosticsMonitor.refreshSystemOutput(app)
    }
}
