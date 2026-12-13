package com.aii.player.ui

import android.app.Application
import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.aii.player.AiiApplication
import com.aii.player.data.model.AudioItem
import com.aii.player.data.model.AudioSignalPathState
import com.aii.player.data.model.LibraryTrack
import com.aii.player.data.model.MediaPair
import com.aii.player.data.model.PipelineVerificationReport
import com.aii.player.data.model.PlaybackMode
import com.aii.player.data.model.ShortVideoClassifier
import com.aii.player.data.model.SmartShuffleEngine
import com.aii.player.data.model.TrackKind
import com.aii.player.data.model.VideoItem
import com.aii.player.playback.AudioDiagnosticsMonitor
import com.aii.player.playback.FrameCaptureRequest
import com.aii.player.playback.LosslessFrameExtractor
import com.aii.player.playback.ShortsPlayerPool
import com.aii.player.ui.components.FastThumbnailEngine
import com.aii.player.verification.PipelineVerifier
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Primary navigation tabs:
 * - MEDIA: unified Song <-> Video toggle tab (tapping while active toggles Songs <-> Videos)
 * - SHORTS: fullscreen vertical Short video feed (bottom bar hidden; single Back returns to list)
 * - SHUFFLE: weighted 2+ day unheard shuffle tab (Songs & Videos strictly separate)
 * - FAVORITES: favorited songs & videos (triggered from the top-bar Heart button left of Hide)
 */
enum class MainTab {
    MEDIA,
    SHORTS,
    SHUFFLE,
    FAVORITES
}

enum class MediaLibraryMode {
    SONGS,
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
    val shortsPool = ShortsPlayerPool(app)

    val audioItems: StateFlow<List<AudioItem>> = repository.audioItems
    val videoItems: StateFlow<List<VideoItem>> = repository.videoItems
    val hiddenAudioItems: StateFlow<List<AudioItem>> = repository.hiddenAudioItems
    val hiddenVideoItems: StateFlow<List<VideoItem>> = repository.hiddenVideoItems
    val hiddenUris: StateFlow<Set<String>> = repository.hiddenUris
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
    val autoHidePlayerUi: StateFlow<Boolean> = repository.autoHidePlayerUi

    val player = coordinator.player
    val currentTrack = coordinator.currentTrack
    val previousTrack = coordinator.previousTrack
    val nextTrack = coordinator.nextTrack
    val currentMode = coordinator.currentMode
    val isPlaying = coordinator.isPlaying
    val playbackAnchor = coordinator.playbackAnchor
    val videoAspectRatio = coordinator.videoAspectRatio
    val qualityBadges = coordinator.qualityBadges
    val videoSurfaceRebindNonce = coordinator.videoSurfaceRebindNonce
    val repeatMode = coordinator.repeatMode
    val shuffleEnabled = coordinator.shuffleEnabled

    val audioSignalPath: StateFlow<AudioSignalPathState> = AudioDiagnosticsMonitor.signalPath
    private val _verificationReport = MutableStateFlow<PipelineVerificationReport?>(null)
    val verificationReport: StateFlow<PipelineVerificationReport?> = _verificationReport.asStateFlow()
    private val _isRunningVerification = MutableStateFlow(false)
    val isRunningVerification: StateFlow<Boolean> = _isRunningVerification.asStateFlow()

    val isShortsPlaying: StateFlow<Boolean> = shortsPool.isActivePlaying
    val shortsVideoAspectRatio: StateFlow<Float> = shortsPool.activeAspectRatio

    private val _selectedTab = MutableStateFlow(MainTab.MEDIA)
    val selectedTab: StateFlow<MainTab> = _selectedTab.asStateFlow()

    private val _mediaLibraryMode = MutableStateFlow(MediaLibraryMode.SONGS)
    val mediaLibraryMode: StateFlow<MediaLibraryMode> = _mediaLibraryMode.asStateFlow()

    private val _shuffleMediaKind = MutableStateFlow(ShuffleMediaKind.SONGS)
    val shuffleMediaKind: StateFlow<ShuffleMediaKind> = _shuffleMediaKind.asStateFlow()

    private val _shuffledSongs = MutableStateFlow<List<LibraryTrack>>(emptyList())
    val shuffledSongs: StateFlow<List<LibraryTrack>> = _shuffledSongs.asStateFlow()

    private val _shuffledVideos = MutableStateFlow<List<VideoItem>>(emptyList())
    val shuffledVideos: StateFlow<List<VideoItem>> = _shuffledVideos.asStateFlow()

    private val _shortFeedVideos = MutableStateFlow<List<VideoItem>>(emptyList())
    val shortFeedVideos: StateFlow<List<VideoItem>> = _shortFeedVideos.asStateFlow()

    private val _isShortRandomMode = MutableStateFlow(repository.isShortRandomEnabled())
    val isShortRandomMode: StateFlow<Boolean> = _isShortRandomMode.asStateFlow()

    private val _activeShortUri = MutableStateFlow<String?>(repository.getLastShortUri())
    val activeShortUri: StateFlow<String?> = _activeShortUri.asStateFlow()

    private val _shortJumpNonce = MutableStateFlow(0)
    val shortJumpNonce: StateFlow<Int> = _shortJumpNonce.asStateFlow()

    private val shortPositionsByUri = HashMap<String, Long>().apply {
        val savedUri = repository.getLastShortUri()
        val savedPos = repository.getLastShortPositionMs()
        if (!savedUri.isNullOrBlank() && savedPos > 0L) {
            put(savedUri, savedPos)
        }
    }
    private var tabBeforeShorts: MainTab = MainTab.MEDIA
    private var tabBeforeFavorites: MainTab = MainTab.MEDIA
    private var mediaObserverDebounceJob: Job? = null
    private var mediaObserverRegistered: Boolean = false

    private val _isDenseGridMode = MutableStateFlow(true)
    val isDenseGridMode: StateFlow<Boolean> = _isDenseGridMode.asStateFlow()

    private val _isHiddenManagerOpen = MutableStateFlow(false)
    val isHiddenManagerOpen: StateFlow<Boolean> = _isHiddenManagerOpen.asStateFlow()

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

    private val _captureFeedback = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val captureFeedback: SharedFlow<String> = _captureFeedback.asSharedFlow()

    private val mediaStoreObserver = object : ContentObserver(Handler(Looper.getMainLooper())) {
        override fun onChange(selfChange: Boolean) {
            scheduleSilentMediaRefresh()
        }
    }

    init {
        coordinator.connect()
        // A failed read can mean lost access, an unsupported codec or transient storage.
        // Only a complete MediaStore scan can confirm removal.
        coordinator.onMediaPlaybackError = { scheduleSilentMediaRefresh() }
        shortsPool.onShortPlaybackError = { scheduleSilentMediaRefresh() }
        registerMediaStoreObservers()

        viewModelScope.launch {
            repository.loadSearchHistory()
        }
        viewModelScope.launch {
            combine(
                repository.libraryTracks,
                repository.deviceMediaSnapshot,
                repository.hiddenUris
            ) { tracks, snapshot, hidden ->
                Triple(tracks, snapshot, hidden)
            }.collect { (updated, snapshot, hidden) ->
                coordinator.syncMediaLibrary(
                    updatedTracks = updated,
                    existingAudioUris = snapshot.existingAudioUris,
                    existingVideoUris = snapshot.existingVideoUris,
                    purgedUris = snapshot.recentlyPurgedUris,
                    hiddenUris = hidden
                )
                if (snapshot.recentlyPurgedUris.isNotEmpty()) {
                    snapshot.recentlyPurgedUris.forEach { shortPositionsByUri.remove(it) }
                }
                syncShuffledSongsWithLibrary(updated)
            }
        }
        viewModelScope.launch {
            repository.videoItems.collect { updatedVideos ->
                syncShuffledVideosWithLibrary(updatedVideos)
                syncShortsFeedWithVideos(updatedVideos)
            }
        }
        viewModelScope.launch {
            var lastRecordedId: String? = null
            coordinator.currentTrack.collect { track ->
                if (track == null) {
                    lastRecordedId = null
                } else if (track.trackId != lastRecordedId) {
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

    override fun onCleared() {
        mediaObserverDebounceJob?.cancel()
        unregisterMediaStoreObservers()
        coordinator.onMediaPlaybackError = null
        shortsPool.onShortPlaybackError = null
        shortsPool.releaseAll()
        super.onCleared()
    }

    private fun registerMediaStoreObservers() {
        runCatching {
            val resolver = app.contentResolver
            resolver.registerContentObserver(
                MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
                true,
                mediaStoreObserver
            )
            resolver.registerContentObserver(
                MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                true,
                mediaStoreObserver
            )
            mediaObserverRegistered = true
        }
    }

    private fun unregisterMediaStoreObservers() {
        if (!mediaObserverRegistered) return
        runCatching {
            app.contentResolver.unregisterContentObserver(mediaStoreObserver)
        }
        mediaObserverRegistered = false
    }

    private fun scheduleSilentMediaRefresh() {
        mediaObserverDebounceJob?.cancel()
        mediaObserverDebounceJob = viewModelScope.launch {
            delay(350L)
            refreshMedia(silent = true)
        }
    }

    fun runManualPipelineVerification() {
        if (_isRunningVerification.value) return
        _isRunningVerification.value = true
        _verificationReport.value = null
        viewModelScope.launch {
            try {
                AudioDiagnosticsMonitor.refreshSystemOutput(app)
                val report = withContext(Dispatchers.Default) {
                    PipelineVerifier.runFullVerificationSuite(app)
                }
                _verificationReport.value = report
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                android.util.Log.w("MainViewModel", "Audio verification failed", error)
                _captureFeedback.tryEmit("音声経路を検証できませんでした。再試行してください。")
            } finally {
                _isRunningVerification.value = false
            }
        }
    }

    fun selectTab(tab: MainTab) {
        val previousTab = _selectedTab.value
        if (previousTab == MainTab.SHORTS && tab != MainTab.SHORTS) {
            leaveShortsTab()
        }

        when (tab) {
            MainTab.MEDIA -> {
                if (previousTab == MainTab.MEDIA) {
                    _mediaLibraryMode.value = when (_mediaLibraryMode.value) {
                        MediaLibraryMode.SONGS -> MediaLibraryMode.VIDEOS
                        MediaLibraryMode.VIDEOS -> MediaLibraryMode.SONGS
                    }
                }
            }
            MainTab.SHORTS -> {
                if (previousTab != MainTab.SHORTS) {
                    tabBeforeShorts = previousTab
                    enterShortsTab()
                }
            }
            MainTab.SHUFFLE -> {
                if (previousTab == MainTab.SHUFFLE) {
                    reshuffleCurrent()
                } else {
                    if (_shuffledSongs.value.isEmpty()) reshuffleSongs()
                    if (_shuffledVideos.value.isEmpty()) reshuffleVideos()
                }
            }
            MainTab.FAVORITES -> {
                if (previousTab != MainTab.FAVORITES && previousTab != MainTab.SHORTS) {
                    tabBeforeFavorites = previousTab
                }
            }
        }
        _selectedTab.value = tab
    }

    fun exitShortsToNormal() {
        if (_selectedTab.value == MainTab.SHORTS) {
            selectTab(tabBeforeShorts)
        }
    }

    fun toggleFavoritesTab() {
        if (_selectedTab.value == MainTab.FAVORITES) {
            selectTab(tabBeforeFavorites)
        } else {
            selectTab(MainTab.FAVORITES)
        }
    }

    fun exitFavoritesToPreviousTab() {
        if (_selectedTab.value == MainTab.FAVORITES) {
            selectTab(tabBeforeFavorites)
        }
    }

    private fun enterShortsTab() {
        _isNowPlayingExpanded.value = false
        coordinator.pausePlayback()

        val feed = _shortFeedVideos.value
        if (feed.isEmpty()) return

        val savedUri = _activeShortUri.value ?: repository.getLastShortUri()
        val targetIndex = savedUri?.let { uri -> feed.indexOfFirst { it.uriString == uri } }
            ?.takeIf { it >= 0 }
            ?: 0
        val targetVideo = feed[targetIndex]
        _activeShortUri.value = targetVideo.uriString
        _shortJumpNonce.value = _shortJumpNonce.value + 1

        val resumeMs = shortPositionsByUri[targetVideo.uriString]
            ?: if (targetVideo.uriString == repository.getLastShortUri()) repository.getLastShortPositionMs() else 0L

        shortsPool.syncWindow(
            videos = feed,
            activeIndex = targetIndex,
            initialStartPositionMs = resumeMs.takeIf { it > 0L },
            resetUserPaused = true
        )
        viewModelScope.launch {
            repository.recordPlayed(listOf(targetVideo.uriString))
        }
    }

    private fun leaveShortsTab() {
        saveCurrentShortProgress()
        shortsPool.releaseAll()
    }

    /**
     * Short page transition called when pagerState.targetPage changes.
     * Saves outgoing Short position and restores saved position for the incoming Short.
     */
    fun onShortTargetPageChanged(targetIndex: Int) {
        if (_selectedTab.value != MainTab.SHORTS) return
        val feed = _shortFeedVideos.value
        val video = feed.getOrNull(targetIndex) ?: return

        val prevUri = _activeShortUri.value
        if (prevUri != null && prevUri != video.uriString) {
            val prevPos = shortsPool.positionForUri(prevUri) ?: shortsPool.currentPositionMs()
            shortPositionsByUri[prevUri] = prevPos
        }

        val alreadyActiveInPool = shortsPool.activeUri.value == video.uriString
        _activeShortUri.value = video.uriString

        val resumeMs = shortPositionsByUri[video.uriString]
            ?: if (video.uriString == repository.getLastShortUri()) repository.getLastShortPositionMs() else 0L
        repository.saveShortResumeState(video.uriString, resumeMs, _isShortRandomMode.value)

        if (!alreadyActiveInPool) {
            shortsPool.syncWindow(
                videos = feed,
                activeIndex = targetIndex,
                initialStartPositionMs = resumeMs.takeIf { it > 0L },
                resetUserPaused = true
            )
            viewModelScope.launch {
                repository.recordPlayed(listOf(video.uriString))
            }
        }
    }

    fun toggleShortPlayPause() {
        shortsPool.togglePlayPause()
    }

    fun seekShortTo(positionMs: Long) {
        shortsPool.seekTo(positionMs)
    }

    fun stepShortPage(delta: Int) {
        val feed = _shortFeedVideos.value
        if (feed.size <= 1) return
        val currentIdx = _activeShortUri.value
            ?.let { uri -> feed.indexOfFirst { it.uriString == uri } }
            ?.takeIf { it >= 0 }
            ?: 0
        val nextIdx = (currentIdx + delta).coerceIn(0, feed.lastIndex)
        if (nextIdx == currentIdx) return
        onShortTargetPageChanged(nextIdx)
        _shortJumpNonce.value = _shortJumpNonce.value + 1
    }

    fun toggleShortRandomMode() {
        saveCurrentShortProgress()
        val nextRandom = !_isShortRandomMode.value
        _isShortRandomMode.value = nextRandom

        val allShorts = repository.videoItems.value.filter { ShortVideoClassifier.isShortVideo(it) }
        if (allShorts.isEmpty()) {
            repository.saveShortResumeState(null, 0L, nextRandom)
            shortsPool.releaseAll()
            return
        }

        if (nextRandom) {
            val weightedRandom = SmartShuffleEngine.shuffleWeighted(
                items = allShorts,
                lastPlayedByKey = repository.playHistory.value
            ) { it.uriString }
            _shortFeedVideos.value = weightedRandom
            val topVideo = weightedRandom.first()
            _activeShortUri.value = topVideo.uriString
            _shortJumpNonce.value = _shortJumpNonce.value + 1
            val resumeMs = shortPositionsByUri[topVideo.uriString] ?: 0L
            repository.saveShortResumeState(topVideo.uriString, resumeMs, true)
            if (_selectedTab.value == MainTab.SHORTS) {
                shortsPool.syncWindow(
                    videos = weightedRandom,
                    activeIndex = 0,
                    initialStartPositionMs = resumeMs.takeIf { it > 0L },
                    resetUserPaused = true
                )
            }
        } else {
            _shortFeedVideos.value = allShorts
            val keepIndex = _activeShortUri.value
                ?.let { u -> allShorts.indexOfFirst { it.uriString == u } }
                ?.takeIf { it >= 0 }
                ?: 0
            val keepUri = allShorts[keepIndex].uriString
            _activeShortUri.value = keepUri
            _shortJumpNonce.value = _shortJumpNonce.value + 1
            val resumeMs = shortPositionsByUri[keepUri] ?: 0L
            repository.saveShortResumeState(keepUri, resumeMs, false)
            if (_selectedTab.value == MainTab.SHORTS) {
                shortsPool.syncWindow(
                    videos = allShorts,
                    activeIndex = keepIndex,
                    initialStartPositionMs = null,
                    resetUserPaused = false
                )
            }
        }
    }

    fun saveCurrentShortProgress() {
        val uri = _activeShortUri.value ?: return
        val pos = if (shortsPool.activeUri.value == uri) {
            shortsPool.currentPositionMs()
        } else {
            shortPositionsByUri[uri]
                ?: if (repository.getLastShortUri() == uri) repository.getLastShortPositionMs() else 0L
        }
        shortPositionsByUri[uri] = pos
        repository.saveShortResumeState(uri, pos, _isShortRandomMode.value)
    }

    private fun syncShortsFeedWithVideos(updatedVideos: List<VideoItem>) {
        val allShorts = updatedVideos.filter { ShortVideoClassifier.isShortVideo(it) }
        if (allShorts.isEmpty()) {
            _shortFeedVideos.value = emptyList()
            _activeShortUri.value = null
            if (_selectedTab.value == MainTab.SHORTS) {
                shortsPool.releaseAll()
            }
            return
        }

        if (_isShortRandomMode.value) {
            val current = _shortFeedVideos.value
            if (current.isEmpty()) {
                _shortFeedVideos.value = SmartShuffleEngine.shuffleWeighted(
                    items = allShorts,
                    lastPlayedByKey = repository.playHistory.value
                ) { it.uriString }
            } else {
                val byUri = allShorts.associateBy { it.uriString }
                val kept = current.mapNotNull { byUri[it.uriString] }
                val keptUris = kept.mapTo(HashSet()) { it.uriString }
                val added = allShorts.filter { it.uriString !in keptUris }
                _shortFeedVideos.value = kept + added
            }
        } else {
            _shortFeedVideos.value = allShorts
        }

        val feed = _shortFeedVideos.value
        val curUri = _activeShortUri.value
        val curStillPresent = curUri != null && feed.any { it.uriString == curUri }
        if (!curStillPresent) {
            val restored = repository.getLastShortUri()?.takeIf { saved -> feed.any { it.uriString == saved } }
            val nextUri = restored ?: feed.firstOrNull()?.uriString
            _activeShortUri.value = nextUri
            _shortJumpNonce.value = _shortJumpNonce.value + 1
            if (_selectedTab.value == MainTab.SHORTS && nextUri != null) {
                val nextIdx = feed.indexOfFirst { it.uriString == nextUri }.coerceAtLeast(0)
                shortsPool.syncWindow(
                    videos = feed,
                    activeIndex = nextIdx,
                    initialStartPositionMs = shortPositionsByUri[nextUri]
                        ?: if (restored == nextUri) repository.getLastShortPositionMs() else 0L,
                    resetUserPaused = false
                )
            }
        } else if (_selectedTab.value == MainTab.SHORTS) {
            val activeIdx = feed.indexOfFirst { it.uriString == curUri }.coerceAtLeast(0)
            shortsPool.syncWindow(
                videos = feed,
                activeIndex = activeIdx,
                initialStartPositionMs = null,
                resetUserPaused = false
            )
        }
    }

    fun toggleShuffleMediaKind() {
        val next = when (_shuffleMediaKind.value) {
            ShuffleMediaKind.SONGS -> ShuffleMediaKind.VIDEOS
            ShuffleMediaKind.VIDEOS -> ShuffleMediaKind.SONGS
        }
        _shuffleMediaKind.value = next
        if (next == ShuffleMediaKind.SONGS && _shuffledSongs.value.isEmpty()) {
            reshuffleSongs()
        } else if (next == ShuffleMediaKind.VIDEOS && _shuffledVideos.value.isEmpty()) {
            reshuffleVideos()
        }
    }

    fun reshuffleSongs() {
        val songsOnly = repository.libraryTracks.value.filter { it.audioItem != null }
        _shuffledSongs.value = SmartShuffleEngine.shuffleWeighted(
            items = songsOnly,
            lastPlayedByKey = repository.playHistory.value
        ) { it.favoriteKey }
    }

    fun reshuffleVideos() {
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

    fun setHiddenManagerOpen(open: Boolean) {
        _isHiddenManagerOpen.value = open
    }

    fun hideItems(uris: Collection<String>) {
        viewModelScope.launch {
            repository.hideItems(uris)
        }
    }

    fun unhideItems(uris: Collection<String>) {
        viewModelScope.launch {
            repository.unhideItems(uris)
        }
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

    fun setAutoHidePlayerUi(enabled: Boolean) {
        repository.setAutoHidePlayerUi(enabled)
    }

    fun setInPipMode(inPip: Boolean) {
        _isInPipMode.value = inPip
    }

    fun setSettingsOpen(open: Boolean) {
        _isSettingsOpen.value = open
        if (open) {
            AudioDiagnosticsMonitor.refreshSystemOutput(app)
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

    fun captureVideoFrame(request: FrameCaptureRequest) {
        viewModelScope.launch {
            val result = LosslessFrameExtractor.extractAndSavePng(app, request)
            if (result.success) {
                val suffix = if (result.usedKeyframeFallback) " / キーフレーム補正" else ""
                _captureFeedback.tryEmit("PNG保存 (${result.width}×${result.height}$suffix)")
            } else {
                _captureFeedback.tryEmit(result.errorMessage ?: "抽出失敗")
            }
        }
    }

    fun refreshMedia(silent: Boolean = false) {
        viewModelScope.launch {
            if (!repository.refreshAll(showScanningIndicator = !silent) && !silent) {
                _captureFeedback.tryEmit("メディアを読み込めませんでした。再読み込みしてください。")
            }
            AudioDiagnosticsMonitor.refreshSystemOutput(app)
            if (!silent) {
                FastThumbnailEngine.clearNegativeCache()
            }
            val targets = repository.libraryTracks.value.take(36).mapNotNull { track ->
                track.thumbnailUri?.let { uri ->
                    FastThumbnailEngine.PrefetchTarget(
                        uriString = uri,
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

    fun playHiddenSong(audio: AudioItem) {
        val hiddenAudios = hiddenAudioItems.value
        val source = if (hiddenAudios.any { it.uriString == audio.uriString }) {
            hiddenAudios
        } else {
            listOf(audio) + hiddenAudios
        }
        val queue = source.map { a ->
            LibraryTrack(
                trackId = "hidden_audio:${a.uriString}",
                title = a.title,
                subtitle = a.artist.ifBlank { a.album },
                kind = TrackKind.AUDIO_ONLY,
                audioItem = a,
                videoItem = null,
                videoOffsetMs = 0L,
                durationMs = a.durationMs,
                dateAddedSec = a.dateAddedSec
            )
        }
        val startIndex = source.indexOfFirst { it.uriString == audio.uriString }.coerceAtLeast(0)
        coordinator.playQueue(queue, startIndex, PlaybackMode.AUDIO, PlaybackMode.AUDIO)
        _isNowPlayingExpanded.value = true
    }

    fun playHiddenVideo(video: VideoItem) {
        val hiddenVideos = hiddenVideoItems.value
        val source = if (hiddenVideos.any { it.uriString == video.uriString }) {
            hiddenVideos
        } else {
            listOf(video) + hiddenVideos
        }
        val queue = source.map { v ->
            LibraryTrack(
                trackId = "hidden_video:${v.uriString}",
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
        val startIndex = source.indexOfFirst { it.uriString == video.uriString }.coerceAtLeast(0)
        coordinator.playQueue(queue, startIndex, PlaybackMode.VIDEO, PlaybackMode.VIDEO)
        _isNowPlayingExpanded.value = true
    }

    fun playVideoDirectly(video: VideoItem) {
        val orderedVideos = ShortVideoClassifier.orderLandscapeFirst(videoItems.value)
        val sourceVideos = if (orderedVideos.any { it.uriString == video.uriString }) {
            orderedVideos
        } else {
            listOf(video) + orderedVideos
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
                subtitle = v.artist,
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

    fun onAppBackgrounded() {
        if (_selectedTab.value == MainTab.SHORTS) {
            saveCurrentShortProgress()
            if (!_isInPipMode.value) {
                shortsPool.pauseForBackground()
            }
        }
        coordinator.onAppBackgrounded()
    }

    fun onAppForegrounded() {
        _foregroundNonce.value = _foregroundNonce.value + 1
        coordinator.onAppForegrounded()
        if (_selectedTab.value == MainTab.SHORTS) {
            shortsPool.resumeFromForeground()
        }
        AudioDiagnosticsMonitor.refreshSystemOutput(app)
        refreshMedia(silent = true)
    }
}
