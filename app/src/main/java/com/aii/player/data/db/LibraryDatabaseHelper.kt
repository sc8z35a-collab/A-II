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
            arrayOf("audio_uri", "video_uri", "video_offset_ms", "custom_title", "updated_at"),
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
                        customTitle = if (cursor.isNull(3)) null else cursor.getString(3),
                        updatedAtMs = cursor.getLong(4)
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

    fun deletePairByVideoUri(videoUri: String) {
        writableDatabase.delete("media_pairs", "video_uri = ?", arrayOf(videoUri))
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

    companion object {
        private const val DATABASE_NAME = "aii_player_library.db"
        private const val DATABASE_VERSION = 5
        const val MAX_SEARCH_HISTORY = 10
    }
}
