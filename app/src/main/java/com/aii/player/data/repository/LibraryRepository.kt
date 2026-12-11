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

    private val dbHelper = LibraryDatabaseHelper(context)
    private val scanner = MediaStoreScanner(context)

    private val _audioItems = MutableStateFlow<List<AudioItem>>(emptyList())
    val audioItems: StateFlow<List<AudioItem>> = _audioItems.asStateFlow()

    private val _videoItems = MutableStateFlow<List<VideoItem>>(emptyList())
    val videoItems: StateFlow<List<VideoItem>> = _videoItems.asStateFlow()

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

    suspend fun refreshAll() {
        _isScanning.value = true
        try {
            val (audios, videos, labels, pairList) = withContext(Dispatchers.IO) {
                _searchHistory.value = dbHelper.getSearchHistory()
                Quadruple(
                    scanner.scanAudioFiles(),
                    scanner.scanVideoFiles(),
                    dbHelper.getLabeledVideoUris(),
                    dbHelper.getAllPairs()
                )
            }
            _audioItems.value = audios
            _videoItems.value = videos
            _labeledVideoUris.value = labels
            _pairs.value = pairList
            recomputeLibrary()
        } finally {
            _isScanning.value = false
        }
    }

    suspend fun loadSearchHistory() {
        _searchHistory.value = withContext(Dispatchers.IO) {
            dbHelper.getSearchHistory()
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
        _libraryTracks.value = LibraryMergeEngine.merge(
            audios = _audioItems.value,
            videos = _videoItems.value,
            labeledVideoUris = _labeledVideoUris.value,
            pairs = _pairs.value
        )
    }

    private data class Quadruple<A, B, C, D>(
        val first: A,
        val second: B,
        val third: C,
        val fourth: D
    )
}
