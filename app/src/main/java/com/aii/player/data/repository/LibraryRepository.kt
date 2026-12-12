package com.aii.player.data.repository

import android.content.Context
import com.aii.player.data.db.LibraryDatabaseHelper
import com.aii.player.data.model.AudioItem
import com.aii.player.data.model.LibraryMergeEngine
import com.aii.player.data.model.LibraryTrack
import com.aii.player.data.model.MediaPair
import com.aii.player.data.model.VideoItem
import com.aii.player.data.scanner.MediaStoreScanner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext

class LibraryRepository(context: Context) {

    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val dbHelper = LibraryDatabaseHelper(appContext)
    private val scanner = MediaStoreScanner(appContext)

    private var rawAudioItems: List<AudioItem> = emptyList()
    private var rawVideoItems: List<VideoItem> = emptyList()

    private val _audioItems = MutableStateFlow<List<AudioItem>>(emptyList())
    val audioItems: StateFlow<List<AudioItem>> = _audioItems.asStateFlow()

    private val _videoItems = MutableStateFlow<List<VideoItem>>(emptyList())
    val videoItems: StateFlow<List<VideoItem>> = _videoItems.asStateFlow()

    private val _hiddenAudioItems = MutableStateFlow<List<AudioItem>>(emptyList())
    val hiddenAudioItems: StateFlow<List<AudioItem>> = _hiddenAudioItems.asStateFlow()

    private val _hiddenVideoItems = MutableStateFlow<List<VideoItem>>(emptyList())
    val hiddenVideoItems: StateFlow<List<VideoItem>> = _hiddenVideoItems.asStateFlow()

    private val _hiddenUris = MutableStateFlow<Set<String>>(emptySet())
    val hiddenUris: StateFlow<Set<String>> = _hiddenUris.asStateFlow()

    private val _labeledVideoUris = MutableStateFlow<Set<String>>(emptySet())
    val labeledVideoUris: StateFlow<Set<String>> = _labeledVideoUris.asStateFlow()

    private val _pairs = MutableStateFlow<List<MediaPair>>(emptyList())
    val pairs: StateFlow<List<MediaPair>> = _pairs.asStateFlow()

    private val _libraryTracks = MutableStateFlow<List<LibraryTrack>>(emptyList())
    val libraryTracks: StateFlow<List<LibraryTrack>> = _libraryTracks.asStateFlow()

    private val _isScanning = MutableStateFlow(false)
    val isScanning: StateFlow<Boolean> = _isScanning.asStateFlow()

    private val _searchHistory = MutableStateFlow<List<String>>(emptyList())
    val searchHistory: StateFlow<List<String>> = _searchHistory.asStateFlow()

    private val _favoriteKeys = MutableStateFlow<Set<String>>(emptySet())
    val favoriteKeys: StateFlow<Set<String>> = _favoriteKeys.asStateFlow()

    private val _playHistory = MutableStateFlow<Map<String, Long>>(emptyMap())
    val playHistory: StateFlow<Map<String, Long>> = _playHistory.asStateFlow()

    private val _showArtistName = MutableStateFlow(prefs.getBoolean(KEY_SHOW_ARTIST, true))
    val showArtistName: StateFlow<Boolean> = _showArtistName.asStateFlow()

    private val _showVideoThumbnails = MutableStateFlow(prefs.getBoolean(KEY_SHOW_VIDEO_THUMBS, true))
    val showVideoThumbnails: StateFlow<Boolean> = _showVideoThumbnails.asStateFlow()

    private val _pipEnabled = MutableStateFlow(prefs.getBoolean(KEY_PIP_ENABLED, false))
    val pipEnabled: StateFlow<Boolean> = _pipEnabled.asStateFlow()

    fun getLastShortUri(): String? = prefs.getString(KEY_LAST_SHORT_URI, null)

    fun getLastShortPositionMs(): Long = prefs.getLong(KEY_LAST_SHORT_POS_MS, 0L).coerceAtLeast(0L)

    fun isShortRandomEnabled(): Boolean = prefs.getBoolean(KEY_SHORT_RANDOM, false)

    fun saveShortResumeState(uriString: String?, positionMs: Long, randomEnabled: Boolean) {
        prefs.edit()
            .putString(KEY_LAST_SHORT_URI, uriString)
            .putLong(KEY_LAST_SHORT_POS_MS, positionMs.coerceAtLeast(0L))
            .putBoolean(KEY_SHORT_RANDOM, randomEnabled)
            .apply()
    }

    fun setShowArtistName(enabled: Boolean) {
        _showArtistName.value = enabled
        prefs.edit().putBoolean(KEY_SHOW_ARTIST, enabled).apply()
    }

    fun setShowVideoThumbnails(enabled: Boolean) {
        _showVideoThumbnails.value = enabled
        prefs.edit().putBoolean(KEY_SHOW_VIDEO_THUMBS, enabled).apply()
    }

    fun setPipEnabled(enabled: Boolean) {
        _pipEnabled.value = enabled
        prefs.edit().putBoolean(KEY_PIP_ENABLED, enabled).apply()
    }

    suspend fun refreshAll() {
        _isScanning.value = true
        try {
            val scanResult = withContext(Dispatchers.IO) {
                _searchHistory.value = dbHelper.getSearchHistory()
                _favoriteKeys.value = dbHelper.getFavoriteKeys()
                _playHistory.value = dbHelper.getPlayHistory()
                ScanBundle(
                    audios = scanner.scanAudioFiles(),
                    videos = scanner.scanVideoFiles(),
                    labeled = dbHelper.getLabeledVideoUris(),
                    pairs = dbHelper.getAllPairs(),
                    hidden = dbHelper.getHiddenUris()
                )
            }
            rawAudioItems = scanResult.audios
            rawVideoItems = scanResult.videos
            _labeledVideoUris.value = scanResult.labeled
            _pairs.value = scanResult.pairs
            _hiddenUris.value = scanResult.hidden
            recomputeLibrary()
        } finally {
            _isScanning.value = false
        }
    }

    suspend fun loadSearchHistory() {
        withContext(Dispatchers.IO) {
            _searchHistory.value = dbHelper.getSearchHistory()
            _favoriteKeys.value = dbHelper.getFavoriteKeys()
            _playHistory.value = dbHelper.getPlayHistory()
            _hiddenUris.value = dbHelper.getHiddenUris()
        }
        if (rawAudioItems.isNotEmpty() || rawVideoItems.isNotEmpty()) {
            recomputeLibrary()
        }
    }

    suspend fun hideItems(itemUris: Collection<String>) {
        if (itemUris.isEmpty()) return
        _hiddenUris.value = withContext(Dispatchers.IO) {
            dbHelper.hideItems(itemUris)
            dbHelper.getHiddenUris()
        }
        recomputeLibrary()
    }

    suspend fun unhideItems(itemUris: Collection<String>) {
        if (itemUris.isEmpty()) return
        _hiddenUris.value = withContext(Dispatchers.IO) {
            dbHelper.unhideItems(itemUris)
            dbHelper.getHiddenUris()
        }
        recomputeLibrary()
    }

    suspend fun recordPlayed(itemKeys: Collection<String>) {
        if (itemKeys.isEmpty()) return
        val now = System.currentTimeMillis()
        _playHistory.value = withContext(Dispatchers.IO) {
            dbHelper.recordPlayed(itemKeys, now)
            dbHelper.getPlayHistory()
        }
    }

    suspend fun toggleFavorite(itemKey: String) {
        val next = itemKey !in _favoriteKeys.value
        _favoriteKeys.value = withContext(Dispatchers.IO) {
            dbHelper.setFavorite(itemKey, next)
            dbHelper.getFavoriteKeys()
        }
    }

    suspend fun addSearchHistory(query: String) {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return
        _searchHistory.value = withContext(Dispatchers.IO) {
            dbHelper.addSearchHistory(trimmed)
            dbHelper.getSearchHistory()
        }
    }

    suspend fun removeSearchHistory(query: String) {
        _searchHistory.value = withContext(Dispatchers.IO) {
            dbHelper.removeSearchHistory(query)
            dbHelper.getSearchHistory()
        }
    }

    suspend fun toggleVideoSongLabel(videoUri: String, labeled: Boolean) {
        withContext(Dispatchers.IO) {
            dbHelper.setVideoLabeled(videoUri, labeled)
            _labeledVideoUris.value = dbHelper.getLabeledVideoUris()
        }
        recomputeLibrary()
    }

    suspend fun linkAudioAndVideo(
        audioUri: String,
        videoUri: String,
        videoOffsetMs: Long = 0L,
        customTitle: String? = null
    ) {
        withContext(Dispatchers.IO) {
            dbHelper.upsertPair(audioUri, videoUri, videoOffsetMs, customTitle)
            _pairs.value = dbHelper.getAllPairs()
            _labeledVideoUris.value = dbHelper.getLabeledVideoUris()
        }
        recomputeLibrary()
    }

    suspend fun updatePairOffset(audioUri: String, videoOffsetMs: Long) {
        withContext(Dispatchers.IO) {
            dbHelper.updatePairOffset(audioUri, videoOffsetMs)
            _pairs.value = dbHelper.getAllPairs()
        }
        recomputeLibrary()
    }

    suspend fun unlinkPair(audioUri: String) {
        withContext(Dispatchers.IO) {
            dbHelper.deletePairByAudioUri(audioUri)
            _pairs.value = dbHelper.getAllPairs()
        }
        recomputeLibrary()
    }

    private fun recomputeLibrary() {
        val hidden = _hiddenUris.value
        val visibleAudios = rawAudioItems.filter { it.uriString !in hidden }
        val visibleVideos = rawVideoItems.filter { it.uriString !in hidden }
        val hiddenAudios = rawAudioItems.filter { it.uriString in hidden }
        val hiddenVideos = rawVideoItems.filter { it.uriString in hidden }

        _audioItems.value = visibleAudios
        _videoItems.value = visibleVideos
        _hiddenAudioItems.value = hiddenAudios
        _hiddenVideoItems.value = hiddenVideos
        _libraryTracks.value = LibraryMergeEngine.merge(
            audios = visibleAudios,
            videos = visibleVideos,
            labeledVideoUris = _labeledVideoUris.value,
            pairs = _pairs.value
        )
    }

    private data class ScanBundle(
        val audios: List<AudioItem>,
        val videos: List<VideoItem>,
        val labeled: Set<String>,
        val pairs: List<MediaPair>,
        val hidden: Set<String>
    )

    companion object {
        private const val PREFS_NAME = "aii_player_display_prefs"
        private const val KEY_SHOW_ARTIST = "show_artist_name"
        private const val KEY_SHOW_VIDEO_THUMBS = "show_video_thumbnails"
        private const val KEY_PIP_ENABLED = "pip_enabled"
        private const val KEY_LAST_SHORT_URI = "last_short_uri"
        private const val KEY_LAST_SHORT_POS_MS = "last_short_pos_ms"
        private const val KEY_SHORT_RANDOM = "short_random_enabled"
    }
}
