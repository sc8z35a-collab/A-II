package com.aii.player.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.media3.common.Player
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
import com.aii.player.ui.components.FastThumbnailEngine
import com.aii.player.verification.PipelineVerifier
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Ultra-slim icon-only bottom tabs:
 * - MEDIA: unified Song <-> Video toggle tab (tapping while active toggles Songs <-> Videos)
 * - SHORTS: fullscreen vertical Short video feed (auto-filtered by ~9:16 aspect ratio)
 * - SHUFFLE: weighted 2+ day unheard shuffle tab (Songs & Videos strictly separate)
 * - FAVORITES: favorited songs & videos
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

    // Vertical Short video feed state + persisted resume memory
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
    private var repeatModeBeforeShorts: Int = Player.REPEAT_MODE_OFF

    // 36-item dense grid view ("一覧") is the default layout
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
                syncShortsFeedWithVideos(updatedVideos)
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

    /**
     * Bottom bar navigation:
     * - MEDIA: tapping while active toggles Songs <-> Videos
     * - SHORTS: enters fullscreen Short feed resuming last watched Short & exact timestamp;
     *   leaving SHORTS saves exact watched position & pauses cleanly
     * - SHUFFLE: tapping while active reshuffles current media kind
     */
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
            MainTab.FAVORITES -> Unit
        }
        _selectedTab.value = tab
    }

    private fun enterShortsTab() {
        _isNowPlayingExpanded.value = false
        repeatModeBeforeShorts = coordinator.repeatMode.value
        coordinator.setRepeatMode(Player.REPEAT_MODE_ONE)

        val feed = _shortFeedVideos.value
        if (feed.isEmpty()) return

        val savedUri = _activeShortUri.value ?: repository.getLastShortUri()
        val targetVideo = feed.firstOrNull { it.uriString == savedUri } ?: feed.first()
        _activeShortUri.value = targetVideo.uriString
        _shortJumpNonce.value = _shortJumpNonce.value + 1

        val resumeMs = shortPositionsByUri[targetVideo.uriString]
            ?: if (targetVideo.uriString == repository.getLastShortUri()) repository.getLastShortPositionMs() else 0L
        playShortVideo(targetVideo, resumeMs)
    }

    private fun leaveShortsTab() {
        saveCurrentShortProgress()
        coordinator.setRepeatMode(repeatModeBeforeShorts)
        if (coordinator.currentTrack.value?.trackId?.startsWith("short:") == true) {
            coordinator.pausePlayback()
        }
    }

    fun onShortPageChanged(video: VideoItem) {
        if (_selectedTab.value != MainTab.SHORTS) return

        val prevUri = _activeShortUri.value
        if (prevUri != null && prevUri != video.uriString) {
            val prevPos = coordinator.currentPositionMs()
            shortPositionsByUri[prevUri] = prevPos
        }

        _activeShortUri.value = video.uriString
        val resumeMs = shortPositionsByUri[video.uriString]
            ?: if (video.uriString == repository.getLastShortUri()) repository.getLastShortPositionMs() else 0L
        repository.saveShortResumeState(video.uriString, resumeMs, _isShortRandomMode.value)

        val currentlyPlayingUri = coordinator.currentTrack.value?.videoItem?.uriString
        val isShortTrackActive = coordinator.currentTrack.value?.trackId?.startsWith("short:") == true
        if (!isShortTrackActive || currentlyPlayingUri != video.uriString || coordinator.currentMode.value != PlaybackMode.VIDEO) {
            playShortVideo(video, resumeMs)
        }
    }

    fun toggleShortRandomMode() {
        saveCurrentShortProgress()
        val nextRandom = !_isShortRandomMode.value
        _isShortRandomMode.value = nextRandom

        val allShorts = repository.videoItems.value.filter { ShortVideoClassifier.isShortVideo(it) }
        if (allShorts.isEmpty()) {
            repository.saveShortResumeState(null, 0L, nextRandom)
            return
        }

        if (nextRandom) {
            // Bias Short videos unwatched for >= 2 days to surface near the top with high probability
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
                playShortVideo(topVideo, resumeMs)
            }
        } else {
            _shortFeedVideos.value = allShorts
            val keepUri = _activeShortUri.value?.takeIf { u -> allShorts.any { it.uriString == u } }
                ?: allShorts.first().uriString
            _activeShortUri.value = keepUri
            _shortJumpNonce.value = _shortJumpNonce.value + 1
            val resumeMs = shortPositionsByUri[keepUri] ?: 0L
            repository.saveShortResumeState(keepUri, resumeMs, false)
        }
    }

    fun saveCurrentShortProgress() {
        val uri = _activeShortUri.value ?: return
        val isPlayingThisShort = coordinator.currentTrack.value?.videoItem?.uriString == uri
        val pos = if (isPlayingThisShort) {
            coordinator.currentPositionMs()
        } else {
            shortPositionsByUri[uri] ?: repository.getLastShortPositionMs()
        }
        shortPositionsByUri[uri] = pos
        repository.saveShortResumeState(uri, pos, _isShortRandomMode.value)
    }

    private fun playShortVideo(video: VideoItem, startPositionMs: Long) {
        val shortTrack = LibraryTrack(
            trackId = "short:${video.uriString}",
            title = video.title,
            subtitle = video.artist,
            kind = TrackKind.VIDEO_LABELED,
            audioItem = null,
            videoItem = video,
            videoOffsetMs = 0L,
            durationMs = video.durationMs,
            dateAddedSec = video.dateAddedSec
        )
        coordinator.setRepeatMode(Player.REPEAT_MODE_ONE)
        coordinator.playQueue(
            tracks = listOf(shortTrack),
            startIndex = 0,
            initialMode = PlaybackMode.VIDEO,
            queueDefaultMode = PlaybackMode.VIDEO,
            startPositionMs = startPositionMs
        )
    }

    private fun syncShortsFeedWithVideos(updatedVideos: List<VideoItem>) {
        val allShorts = updatedVideos.filter { ShortVideoClassifier.isShortVideo(it) }
        if (allShorts.isEmpty()) {
            _shortFeedVideos.value = emptyList()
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
        if (curUri == null || feed.none { it.uriString == curUri }) {
            val restored = repository.getLastShortUri()?.takeIf { saved -> feed.any { it.uriString == saved } }
            _activeShortUri.value = restored ?: feed.firstOrNull()?.uriString
            _shortJumpNonce.value = _shortJumpNonce.value + 1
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
            val targets = repository.libraryTracks.value.take(36).mapNotNull { track ->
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
        // Match the displayed order in VideosScreen: horizontal/standard videos top, Shorts grouped below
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
        if (_selectedTab.value == MainTab.SHORTS) {
            saveCurrentShortProgress()
        }
        coordinator.onAppBackgrounded()
    }

    fun onAppForegrounded() {
        _foregroundNonce.value = _foregroundNonce.value + 1
        coordinator.onAppForegrounded()
        AudioDiagnosticsMonitor.refreshSystemOutput(app)
    }
}
