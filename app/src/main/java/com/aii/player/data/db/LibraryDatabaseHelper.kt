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
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        // Schema v1 initial release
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
            // Maintain strict 1:1 pairing integrity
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

            // Also ensure the paired video is recorded as a music-related video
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

    companion object {
        private const val DATABASE_NAME = "aii_player_library.db"
        private const val DATABASE_VERSION = 1
    }
}
