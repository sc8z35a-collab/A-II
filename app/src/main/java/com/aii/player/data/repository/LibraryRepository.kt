package com.aii.player.data.repository

import android.content.Context
import android.net.Uri
import com.aii.player.data.db.LibraryDatabaseHelper
import com.aii.player.data.model.AudioItem
import com.aii.player.data.model.LibraryMergeEngine
import com.aii.player.data.model.LibraryTrack
import com.aii.player.data.model.MediaPair
import com.aii.player.data.model.VideoItem
import com.aii.player.data.scanner.MediaStoreScanner
import com.aii.player.ui.components.FastThumbnailEngine
import java.io.FileNotFoundException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

data class DeviceMediaSnapshot(
    val existingAudioUris: Set<String>? = null,
    val existingVideoUris: Set<String>? = null,
    val recentlyPurgedUris: Set<String> = emptySet(),
    val revision: Long = 0L
)

class LibraryRepository(context: Context) {

    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val dbHelper = LibraryDatabaseHelper(appContext)
    private val scanner = MediaStoreScanner(appContext)
    private val refreshMutex = Mutex()

    private var rawAudioItems: List<AudioItem> = emptyList()
    private var rawVideoItems: List<VideoItem> = emptyList()
    private var hasAuthoritativeAudioScan = false
    private var hasAuthoritativeVideoScan = false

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

    private val _deviceMediaSnapshot = MutableStateFlow(DeviceMediaSnapshot())
    val deviceMediaSnapshot: StateFlow<DeviceMediaSnapshot> = _deviceMediaSnapshot.asStateFlow()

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

    private val _autoHidePlayerUi = MutableStateFlow(prefs.getBoolean(KEY_AUTO_HIDE_PLAYER_UI, true))
    val autoHidePlayerUi: StateFlow<Boolean> = _autoHidePlayerUi.asStateFlow()

    fun hasAnyMediaPermission(): Boolean = scanner.hasAudioPermission() || scanner.hasVideoPermission()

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

    fun setAutoHidePlayerUi(enabled: Boolean) {
        _autoHidePlayerUi.value = enabled
        prefs.edit().putBoolean(KEY_AUTO_HIDE_PLAYER_UI, enabled).apply()
    }

    suspend fun refreshAll(showScanningIndicator: Boolean = true) = refreshMutex.withLock {
        if (showScanningIndicator) {
            _isScanning.value = true
        }
        try {
            val prevAudioUris = if (hasAuthoritativeAudioScan) rawAudioItems.mapTo(HashSet()) { it.uriString } else emptySet()
            val prevVideoUris = if (hasAuthoritativeVideoScan) rawVideoItems.mapTo(HashSet()) { it.uriString } else emptySet()

            val scanResult = withContext(Dispatchers.IO) {
                val audioScan = scanner.scanAudioFilesWithStatus()
                val videoScan = scanner.scanVideoFilesWithStatus()

                val authoritativeAudioUris = if (audioScan.authoritative) {
                    audioScan.items.mapTo(HashSet()) { it.uriString }
                } else {
                    null
                }
                val authoritativeVideoUris = if (videoScan.authoritative) {
                    videoScan.items.mapTo(HashSet()) { it.uriString }
                } else {
                    null
                }

                // Capture existing pairs BEFORE pruning so paired fallback thumbnail keys are also purged
                val pairsBeforePrune = dbHelper.getAllPairs()
                val dbRemovedUris = dbHelper.pruneMissingMedia(
                    existingAudioUris = authoritativeAudioUris,
                    existingVideoUris = authoritativeVideoUris
                )

                val allRemovedUris = LinkedHashSet<String>(dbRemovedUris)
                if (authoritativeAudioUris != null) {
                    for (u in prevAudioUris) {
                        if (u !in authoritativeAudioUris) allRemovedUris.add(u)
                    }
                }
                if (authoritativeVideoUris != null) {
                    for (u in prevVideoUris) {
                        if (u !in authoritativeVideoUris) allRemovedUris.add(u)
                    }
                }

                // Clear persisted Short resume state if that Short video was deleted from the device
                val savedShortUri = prefs.getString(KEY_LAST_SHORT_URI, null)
                if (!savedShortUri.isNullOrBlank()) {
                    val savedShortGone = (authoritativeVideoUris != null && savedShortUri !in authoritativeVideoUris) ||
                        savedShortUri in allRemovedUris
                    if (savedShortGone) {
                        prefs.edit()
                            .remove(KEY_LAST_SHORT_URI)
                            .putLong(KEY_LAST_SHORT_POS_MS, 0L)
                            .apply()
                        allRemovedUris.add(savedShortUri)
                    }
                }

                // Evict all L1/L2 thumbnail caches (including paired audio->video fallback keys)
                if (allRemovedUris.isNotEmpty()) {
                    val extraFallbackKeys = ArrayList<String>()
                    for (pair in pairsBeforePrune) {
                        val videoGone = (authoritativeVideoUris != null && pair.videoUri !in authoritativeVideoUris) ||
                            pair.videoUri in allRemovedUris
                        if (videoGone) {
                            extraFallbackKeys.add(
                                FastThumbnailEngine.makeKey(
                                    uriString = pair.audioUri,
                                    albumId = null,
                                    isVideo = false,
                                    large = false,
                                    fallbackUriString = pair.videoUri
                                )
                            )
                            extraFallbackKeys.add(
                                FastThumbnailEngine.makeKey(
                                    uriString = pair.audioUri,
                                    albumId = null,
                                    isVideo = false,
                                    large = true,
                                    fallbackUriString = pair.videoUri
                                )
                            )
                        }
                    }
                    FastThumbnailEngine.evictUris(appContext, allRemovedUris, extraFallbackKeys)
                }

                ScanBundle(
                    audios = audioScan.items,
                    audioAuthoritative = audioScan.authoritative,
                    videos = videoScan.items,
                    videoAuthoritative = videoScan.authoritative,
                    authoritativeAudioUris = authoritativeAudioUris,
                    authoritativeVideoUris = authoritativeVideoUris,
                    removedUris = allRemovedUris,
                    searchHistory = dbHelper.getSearchHistory(),
                    favorites = dbHelper.getFavoriteKeys(),
                    playHistory = dbHelper.getPlayHistory(),
                    labeled = dbHelper.getLabeledVideoUris(),
                    pairs = dbHelper.getAllPairs(),
                    hidden = dbHelper.getHiddenUris()
                )
            }

            if (scanResult.audioAuthoritative) {
                rawAudioItems = scanResult.audios
                hasAuthoritativeAudioScan = true
            }
            if (scanResult.videoAuthoritative) {
                rawVideoItems = scanResult.videos
                hasAuthoritativeVideoScan = true
            }

            _searchHistory.value = scanResult.searchHistory
            _favoriteKeys.value = scanResult.favorites
            _playHistory.value = scanResult.playHistory
            _labeledVideoUris.value = scanResult.labeled
            _pairs.value = scanResult.pairs
            _hiddenUris.value = scanResult.hidden
            recomputeLibrary()

            _deviceMediaSnapshot.value = DeviceMediaSnapshot(
                existingAudioUris = if (hasAuthoritativeAudioScan) {
                    rawAudioItems.mapTo(HashSet()) { it.uriString }
                } else {
                    scanResult.authoritativeAudioUris
                },
                existingVideoUris = if (hasAuthoritativeVideoScan) {
                    rawVideoItems.mapTo(HashSet()) { it.uriString }
                } else {
                    scanResult.authoritativeVideoUris
                },
                recentlyPurgedUris = scanResult.removedUris,
                revision = _deviceMediaSnapshot.value.revision + 1L
            )
        } finally {
            if (showScanningIndicator) {
                _isScanning.value = false
            }
        }
    }

    /**
     * Checks whether a media content URI still resolves to a readable file on device storage.
     */
    suspend fun isMediaUriAccessible(uriString: String): Boolean = withContext(Dispatchers.IO) {
        if (uriString.isBlank()) return@withContext false
        try {
            appContext.contentResolver.openAssetFileDescriptor(Uri.parse(uriString), "r")?.use {
                true
            } ?: false
        } catch (_: FileNotFoundException) {
            false
        } catch (_: SecurityException) {
            false
        } catch (_: IllegalArgumentException) {
            false
        } catch (_: Throwable) {
            true
        }
    }

    /**
     * Immediately erases every trace of a single deleted URI (e.g. discovered during playback error)
     * from SQLite, SharedPreferences, thumbnail caches, and live repository flows.
     */
    suspend fun purgeDeletedMediaUri(uri: String) = refreshMutex.withLock {
        if (uri.isBlank()) return@withLock
        val snapshot = withContext(Dispatchers.IO) {
            val oldPairs = dbHelper.getAllPairs()
            dbHelper.purgeSingleMediaUri(uri)
            if (prefs.getString(KEY_LAST_SHORT_URI, null) == uri) {
                prefs.edit()
                    .remove(KEY_LAST_SHORT_URI)
                    .putLong(KEY_LAST_SHORT_POS_MS, 0L)
                    .apply()
            }
            val extraKeys = oldPairs
                .filter { it.videoUri == uri }
                .flatMap { p ->
                    listOf(
                        FastThumbnailEngine.makeKey(p.audioUri, null, false, false, p.videoUri),
                        FastThumbnailEngine.makeKey(p.audioUri, null, false, true, p.videoUri)
                    )
                }
            FastThumbnailEngine.evictUris(appContext, listOf(uri), extraKeys)
            PurgeReload(
                favorites = dbHelper.getFavoriteKeys(),
                playHistory = dbHelper.getPlayHistory(),
                labeled = dbHelper.getLabeledVideoUris(),
                pairs = dbHelper.getAllPairs(),
                hidden = dbHelper.getHiddenUris()
            )
        }

        rawAudioItems = rawAudioItems.filterNot { it.uriString == uri }
        rawVideoItems = rawVideoItems.filterNot { it.uriString == uri }
        _favoriteKeys.value = snapshot.favorites
        _playHistory.value = snapshot.playHistory
        _labeledVideoUris.value = snapshot.labeled
        _pairs.value = snapshot.pairs
        _hiddenUris.value = snapshot.hidden
        recomputeLibrary()

        _deviceMediaSnapshot.value = DeviceMediaSnapshot(
            existingAudioUris = if (hasAuthoritativeAudioScan) {
                rawAudioItems.mapTo(HashSet()) { it.uriString }
            } else {
                _deviceMediaSnapshot.value.existingAudioUris?.minus(uri)
            },
            existingVideoUris = if (hasAuthoritativeVideoScan) {
                rawVideoItems.mapTo(HashSet()) { it.uriString }
            } else {
                _deviceMediaSnapshot.value.existingVideoUris?.minus(uri)
            },
            recentlyPurgedUris = setOf(uri),
            revision = _deviceMediaSnapshot.value.revision + 1L
        )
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
        val audioAuthoritative: Boolean,
        val videos: List<VideoItem>,
        val videoAuthoritative: Boolean,
        val authoritativeAudioUris: Set<String>?,
        val authoritativeVideoUris: Set<String>?,
        val removedUris: Set<String>,
        val searchHistory: List<String>,
        val favorites: Set<String>,
        val playHistory: Map<String, Long>,
        val labeled: Set<String>,
        val pairs: List<MediaPair>,
        val hidden: Set<String>
    )

    private data class PurgeReload(
        val favorites: Set<String>,
        val playHistory: Map<String, Long>,
        val labeled: Set<String>,
        val pairs: List<MediaPair>,
        val hidden: Set<String>
    )

    companion object {
        private const val PREFS_NAME = "aii_player_display_prefs"
        private const val KEY_SHOW_ARTIST = "show_artist_name"
        private const val KEY_SHOW_VIDEO_THUMBS = "show_video_thumbnails"
        private const val KEY_PIP_ENABLED = "pip_enabled"
        private const val KEY_AUTO_HIDE_PLAYER_UI = "auto_hide_player_ui"
        private const val KEY_LAST_SHORT_URI = "last_short_uri"
        private const val KEY_LAST_SHORT_POS_MS = "last_short_pos_ms"
        private const val KEY_SHORT_RANDOM = "short_random_enabled"
    }
}
