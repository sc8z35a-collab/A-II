package com.aii.player.data.db

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import com.aii.player.data.model.MediaPair

class LibraryDatabaseHelper(context: Context) : SQLiteOpenHelper(
    context.applicationContext,
    DATABASE_NAME,
    null,
    DATABASE_VERSION
) {

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE labeled_videos (
                video_uri TEXT PRIMARY KEY NOT NULL,
                labeled_at INTEGER NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE media_pairs (
                audio_uri TEXT PRIMARY KEY NOT NULL,
                video_uri TEXT UNIQUE NOT NULL,
                video_offset_ms INTEGER NOT NULL DEFAULT 0,
                custom_title TEXT,
                updated_at INTEGER NOT NULL
            )
            """.trimIndent()
        )
        createSearchHistoryTable(db)
        createFavoritesTable(db)
        createPlayHistoryTable(db)
        createHiddenItemsTable(db)
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) {
            createSearchHistoryTable(db)
        }
        if (oldVersion < 3) {
            createFavoritesTable(db)
        }
        if (oldVersion < 4) {
            createPlayHistoryTable(db)
        }
        if (oldVersion < 5) {
            createHiddenItemsTable(db)
        }
    }

    private fun createSearchHistoryTable(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS search_history (
                query TEXT PRIMARY KEY NOT NULL,
                searched_at INTEGER NOT NULL
            )
            """.trimIndent()
        )
    }

    private fun createFavoritesTable(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS favorites (
                item_key TEXT PRIMARY KEY NOT NULL,
                favorited_at INTEGER NOT NULL
            )
            """.trimIndent()
        )
    }

    private fun createPlayHistoryTable(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS play_history (
                item_key TEXT PRIMARY KEY NOT NULL,
                last_played_at INTEGER NOT NULL
            )
            """.trimIndent()
        )
    }

    private fun createHiddenItemsTable(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS hidden_items (
                item_uri TEXT PRIMARY KEY NOT NULL,
                hidden_at INTEGER NOT NULL
            )
            """.trimIndent()
        )
    }

    fun getLabeledVideoUris(): Set<String> {
        val result = LinkedHashSet<String>()
        readableDatabase.query(
            "labeled_videos",
            arrayOf("video_uri"),
            null,
            null,
            null,
            null,
            "labeled_at DESC"
        ).use { cursor ->
            while (cursor.moveToNext()) {
                result.add(cursor.getString(0))
            }
        }
        return result
    }

    fun setVideoLabeled(videoUri: String, labeled: Boolean) {
        val db = writableDatabase
        if (labeled) {
            val values = ContentValues().apply {
                put("video_uri", videoUri)
                put("labeled_at", System.currentTimeMillis())
            }
            db.insertWithOnConflict("labeled_videos", null, values, SQLiteDatabase.CONFLICT_REPLACE)
        } else {
            db.delete("labeled_videos", "video_uri = ?", arrayOf(videoUri))
        }
    }

    fun getAllPairs(): List<MediaPair> {
        val result = ArrayList<MediaPair>()
        readableDatabase.query(
            "media_pairs",
            arrayOf("audio_uri", "video_uri", "video_offset_ms", "custom_title"),
            null,
            null,
            null,
            null,
            "updated_at DESC"
        ).use { cursor ->
            while (cursor.moveToNext()) {
                result.add(
                    MediaPair(
                        audioUri = cursor.getString(0),
                        videoUri = cursor.getString(1),
                        videoOffsetMs = cursor.getLong(2),
                        customTitle = if (cursor.isNull(3)) null else cursor.getString(3)
                    )
                )
            }
        }
        return result
    }

    fun upsertPair(
        audioUri: String,
        videoUri: String,
        videoOffsetMs: Long = 0L,
        customTitle: String? = null
    ) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            db.delete(
                "media_pairs",
                "audio_uri = ? OR video_uri = ?",
                arrayOf(audioUri, videoUri)
            )
            val values = ContentValues().apply {
                put("audio_uri", audioUri)
                put("video_uri", videoUri)
                put("video_offset_ms", videoOffsetMs)
                if (customTitle != null) {
                    put("custom_title", customTitle)
                } else {
                    putNull("custom_title")
                }
                put("updated_at", System.currentTimeMillis())
            }
            db.insertOrThrow("media_pairs", null, values)

            val labelValues = ContentValues().apply {
                put("video_uri", videoUri)
                put("labeled_at", System.currentTimeMillis())
            }
            db.insertWithOnConflict(
                "labeled_videos",
                null,
                labelValues,
                SQLiteDatabase.CONFLICT_IGNORE
            )
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun updatePairOffset(audioUri: String, videoOffsetMs: Long) {
        val values = ContentValues().apply {
            put("video_offset_ms", videoOffsetMs)
            put("updated_at", System.currentTimeMillis())
        }
        writableDatabase.update("media_pairs", values, "audio_uri = ?", arrayOf(audioUri))
    }

    fun deletePairByAudioUri(audioUri: String) {
        writableDatabase.delete("media_pairs", "audio_uri = ?", arrayOf(audioUri))
    }

    // --- Search history (strictly capped at 10 newest entries) ---

    fun getSearchHistory(): List<String> {
        val result = ArrayList<String>(MAX_SEARCH_HISTORY)
        readableDatabase.query(
            "search_history",
            arrayOf("query"),
            null,
            null,
            null,
            null,
            "searched_at DESC",
            MAX_SEARCH_HISTORY.toString()
        ).use { cursor ->
            while (cursor.moveToNext()) {
                result.add(cursor.getString(0))
            }
        }
        return result
    }

    fun addSearchHistory(rawQuery: String, searchedAtMs: Long = System.currentTimeMillis()) {
        val trimmed = rawQuery.trim()
        if (trimmed.isEmpty()) return
        val db = writableDatabase
        db.beginTransaction()
        try {
            val values = ContentValues().apply {
                put("query", trimmed)
                put("searched_at", searchedAtMs)
            }
            db.insertWithOnConflict("search_history", null, values, SQLiteDatabase.CONFLICT_REPLACE)

            // Keep only the 10 most recent entries
            db.execSQL(
                """
                DELETE FROM search_history
                WHERE query NOT IN (
                    SELECT query FROM search_history
                    ORDER BY searched_at DESC
                    LIMIT $MAX_SEARCH_HISTORY
                )
                """.trimIndent()
            )
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun removeSearchHistory(query: String) {
        writableDatabase.delete("search_history", "query = ?", arrayOf(query))
    }

    // --- Favorites ---

    fun getFavoriteKeys(): Set<String> {
        val result = LinkedHashSet<String>()
        readableDatabase.query(
            "favorites",
            arrayOf("item_key"),
            null,
            null,
            null,
            null,
            "favorited_at DESC"
        ).use { cursor ->
            while (cursor.moveToNext()) {
                result.add(cursor.getString(0))
            }
        }
        return result
    }

    fun toggleFavorite(itemKey: String, linkedKey: String?) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            // Deleting by primary key also handles old pairs with both sides favorited.
            val removed = if (linkedKey == null) {
                db.delete("favorites", "item_key = ?", arrayOf(itemKey))
            } else {
                db.delete("favorites", "item_key IN (?, ?)", arrayOf(itemKey, linkedKey))
            }
            if (removed == 0) setFavorite(itemKey, true)
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun setFavorite(itemKey: String, favorite: Boolean) {
        val db = writableDatabase
        if (favorite) {
            val values = ContentValues().apply {
                put("item_key", itemKey)
                put("favorited_at", System.currentTimeMillis())
            }
            db.insertWithOnConflict("favorites", null, values, SQLiteDatabase.CONFLICT_REPLACE)
        } else {
            db.delete("favorites", "item_key = ?", arrayOf(itemKey))
        }
    }

    // --- Play history (for 2+ day unheard smart shuffle) ---

    fun getPlayHistory(): Map<String, Long> {
        val result = HashMap<String, Long>()
        readableDatabase.query(
            "play_history",
            arrayOf("item_key", "last_played_at"),
            null,
            null,
            null,
            null,
            null
        ).use { cursor ->
            while (cursor.moveToNext()) {
                result[cursor.getString(0)] = cursor.getLong(1)
            }
        }
        return result
    }

    fun recordPlayed(itemKeys: Collection<String>, playedAtMs: Long = System.currentTimeMillis()) {
        if (itemKeys.isEmpty()) return
        val db = writableDatabase
        db.beginTransaction()
        try {
            for (key in itemKeys) {
                if (key.isBlank()) continue
                val values = ContentValues().apply {
                    put("item_key", key)
                    put("last_played_at", playedAtMs)
                }
                db.insertWithOnConflict("play_history", null, values, SQLiteDatabase.CONFLICT_REPLACE)
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    // --- App-local hidden items (songs & videos hidden inside this APK only) ---

    fun getHiddenUris(): Set<String> {
        val result = LinkedHashSet<String>()
        readableDatabase.query(
            "hidden_items",
            arrayOf("item_uri"),
            null,
            null,
            null,
            null,
            "hidden_at DESC"
        ).use { cursor ->
            while (cursor.moveToNext()) {
                result.add(cursor.getString(0))
            }
        }
        return result
    }

    fun hideItems(itemUris: Collection<String>, hiddenAtMs: Long = System.currentTimeMillis()) {
        if (itemUris.isEmpty()) return
        val db = writableDatabase
        db.beginTransaction()
        try {
            for (uri in itemUris) {
                if (uri.isBlank()) continue
                val values = ContentValues().apply {
                    put("item_uri", uri)
                    put("hidden_at", hiddenAtMs)
                }
                db.insertWithOnConflict("hidden_items", null, values, SQLiteDatabase.CONFLICT_REPLACE)
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun unhideItems(itemUris: Collection<String>) {
        if (itemUris.isEmpty()) return
        val db = writableDatabase
        db.beginTransaction()
        try {
            for (uri in itemUris) {
                if (uri.isBlank()) continue
                db.delete("hidden_items", "item_uri = ?", arrayOf(uri))
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    /**
     * Atomically purges every trace of media files that were deleted from the device:
     * - Force-unlinks pairs in media_pairs when either the video or audio is gone
     * - Deletes missing videos from labeled_videos
     * - Deletes missing media from favorites (いいね), play_history, and hidden_items
     *
     * Pass null for a set if that media category was not authoritatively scanned (e.g. permission denied).
     * Returns all purged URI strings so caches & in-memory state can evict them cleanly.
     */
    fun pruneMissingMedia(
        existingAudioUris: Set<String>?,
        existingVideoUris: Set<String>?
    ): Set<String> {
        if (existingAudioUris == null && existingVideoUris == null) return emptySet()

        val removed = LinkedHashSet<String>()
        val db = writableDatabase
        db.beginTransaction()
        try {
            // 1. Force-unlink any audio<->video pair whose video or audio was deleted from device
            val pairsToDelete = ArrayList<Pair<String, String>>()
            db.query(
                "media_pairs",
                arrayOf("audio_uri", "video_uri"),
                null,
                null,
                null,
                null,
                null
            ).use { cursor ->
                while (cursor.moveToNext()) {
                    val audioUri = cursor.getString(0)
                    val videoUri = cursor.getString(1)
                    val audioGone = existingAudioUris != null && audioUri !in existingAudioUris
                    val videoGone = existingVideoUris != null && videoUri !in existingVideoUris
                    if (audioGone || videoGone) {
                        pairsToDelete.add(audioUri to videoUri)
                        if (audioGone) removed.add(audioUri)
                        if (videoGone) removed.add(videoUri)
                    }
                }
            }
            for ((audioUri, videoUri) in pairsToDelete) {
                db.delete(
                    "media_pairs",
                    "audio_uri = ? AND video_uri = ?",
                    arrayOf(audioUri, videoUri)
                )
            }

            // 2. Purge missing videos from labeled_videos
            if (existingVideoUris != null) {
                val labeledToDelete = ArrayList<String>()
                db.query(
                    "labeled_videos",
                    arrayOf("video_uri"),
                    null,
                    null,
                    null,
                    null,
                    null
                ).use { cursor ->
                    while (cursor.moveToNext()) {
                        val videoUri = cursor.getString(0)
                        if (videoUri !in existingVideoUris) {
                            labeledToDelete.add(videoUri)
                            removed.add(videoUri)
                        }
                    }
                }
                for (videoUri in labeledToDelete) {
                    db.delete("labeled_videos", "video_uri = ?", arrayOf(videoUri))
                }
            }

            // 3. Purge missing media from favorites (いいね), play_history, and hidden_items
            pruneSingleKeyTable(
                db = db,
                table = "favorites",
                column = "item_key",
                existingAudioUris = existingAudioUris,
                existingVideoUris = existingVideoUris,
                removedOut = removed
            )
            pruneSingleKeyTable(
                db = db,
                table = "play_history",
                column = "item_key",
                existingAudioUris = existingAudioUris,
                existingVideoUris = existingVideoUris,
                removedOut = removed
            )
            pruneSingleKeyTable(
                db = db,
                table = "hidden_items",
                column = "item_uri",
                existingAudioUris = existingAudioUris,
                existingVideoUris = existingVideoUris,
                removedOut = removed
            )

            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        return removed
    }

    /**
     * Immediately purges a single URI from all persistent tables (e.g. if playback discovers
     * a file disappeared from device storage before the next MediaStore scan).
     */
    fun purgeSingleMediaUri(uri: String) {
        if (uri.isBlank()) return
        val db = writableDatabase
        db.beginTransaction()
        try {
            db.delete("media_pairs", "audio_uri = ? OR video_uri = ?", arrayOf(uri, uri))
            db.delete("labeled_videos", "video_uri = ?", arrayOf(uri))
            db.delete("favorites", "item_key = ?", arrayOf(uri))
            db.delete("play_history", "item_key = ?", arrayOf(uri))
            db.delete("hidden_items", "item_uri = ?", arrayOf(uri))
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    private fun pruneSingleKeyTable(
        db: SQLiteDatabase,
        table: String,
        column: String,
        existingAudioUris: Set<String>?,
        existingVideoUris: Set<String>?,
        removedOut: MutableSet<String>
    ) {
        val toDelete = ArrayList<String>()
        db.query(
            table,
            arrayOf(column),
            null,
            null,
            null,
            null,
            null
        ).use { cursor ->
            while (cursor.moveToNext()) {
                val key = cursor.getString(0)
                if (isUriMissing(key, existingAudioUris, existingVideoUris)) {
                    toDelete.add(key)
                    removedOut.add(key)
                }
            }
        }
        for (key in toDelete) {
            db.delete(table, "$column = ?", arrayOf(key))
        }
    }

    private fun isUriMissing(
        uri: String,
        existingAudioUris: Set<String>?,
        existingVideoUris: Set<String>?
    ): Boolean {
        if (existingAudioUris != null && uri in existingAudioUris) return false
        if (existingVideoUris != null && uri in existingVideoUris) return false
        val lower = uri.lowercase()
        return when {
            lower.contains("/video/") -> existingVideoUris != null
            lower.contains("/audio/") -> existingAudioUris != null
            else -> existingAudioUris != null && existingVideoUris != null
        }
    }

    companion object {
        private const val DATABASE_NAME = "aii_player_library.db"
        private const val DATABASE_VERSION = 5
        const val MAX_SEARCH_HISTORY = 10
    }
}
