package com.aii.player.data.scanner

import android.Manifest
import android.content.ContentResolver
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.database.Cursor
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.DocumentsContract
import android.provider.MediaStore
import androidx.core.content.ContextCompat
import com.aii.player.data.model.AudioItem
import com.aii.player.data.model.ShortVideoClassifier
import com.aii.player.data.model.VideoItem
import android.util.Log
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

enum class ScanScope { FULL, SELECTED, DENIED, FAILED }

data class MediaScanResult<T>(
    val items: List<T>,
    val scope: ScanScope,
    // Null means this scan cannot establish deletions. Include temporarily unplayable rows.
    val catalogUris: Set<String>? = null
)

class MediaStoreScanner(private val context: Context) {

    fun hasAudioPermission(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(context, Manifest.permission.READ_MEDIA_AUDIO) ==
                PackageManager.PERMISSION_GRANTED
        } else {
            ContextCompat.checkSelfPermission(context, Manifest.permission.READ_EXTERNAL_STORAGE) ==
                PackageManager.PERMISSION_GRANTED
        }
    }

    fun hasFullVideoPermission(): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(context, Manifest.permission.READ_MEDIA_VIDEO) ==
                PackageManager.PERMISSION_GRANTED
        } else {
            hasAudioPermission()
        }

    fun hasVideoPermission(): Boolean = hasFullVideoPermission() ||
        (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED) ==
                PackageManager.PERMISSION_GRANTED)

    private suspend fun <T> readCatalog(
        items: List<T>,
        fullAccess: Boolean,
        stillAllowed: () -> Boolean,
        collection: Uri,
        projection: List<String>,
        readRows: (Cursor, nextPlayableUri: () -> String?) -> Unit
    ): MediaScanResult<T> {
        val catalog = HashSet<String>()
        val job = currentCoroutineContext()
        var canPrune = fullAccess
        val complete = try {
            val columns = projection.toMutableList()
            columns += MediaStore.MediaColumns.SIZE
            columns += MediaStore.MediaColumns.IS_PENDING
            val args = Bundle().apply {
                putString(ContentResolver.QUERY_ARG_SQL_SORT_ORDER, "${MediaStore.MediaColumns.DATE_ADDED} DESC")
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                columns += MediaStore.MediaColumns.IS_TRASHED
                args.putInt(MediaStore.QUERY_ARG_MATCH_TRASHED, MediaStore.MATCH_INCLUDE)
                args.putInt(MediaStore.QUERY_ARG_MATCH_PENDING, MediaStore.MATCH_INCLUDE)
            }
            // Preserve records when a removable card is temporarily disconnected.
            val mounted = if (fullAccess && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                MediaStore.getExternalVolumeNames(context)
            } else emptySet()
            if (mounted.isNotEmpty() && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                columns += MediaStore.MediaColumns.VOLUME_NAME
                args.putBoolean(MediaStore.QUERY_ARG_INCLUDE_RECENTLY_UNMOUNTED_VOLUMES, true)
            } else if (Build.VERSION.SDK_INT == Build.VERSION_CODES.R && fullAccess) {
                canPrune = mounted.containsAll(MediaStore.getRecentExternalVolumeNames(context))
            }
            @Suppress("DEPRECATION")
            val uri = if (Build.VERSION.SDK_INT == Build.VERSION_CODES.Q) {
                MediaStore.setIncludePending(collection)
            } else collection
            context.contentResolver.query(uri, columns.toTypedArray(), args, null)?.use { cursor ->
                val id = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns._ID)
                val size = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.SIZE)
                val duration = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.DURATION)
                val pending = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.IS_PENDING)
                val trashed = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.IS_TRASHED)
                } else -1
                val volume = if (columns.contains(MediaStore.MediaColumns.VOLUME_NAME)) {
                    cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.VOLUME_NAME)
                } else -1
                val count = cursor.count
                var visited = 0
                fun nextPlayableUri(): String? {
                    while (cursor.moveToNext()) {
                        job.ensureActive()
                        visited++
                        check(!cursor.isNull(id)) { "Missing media ID" }
                        val mediaUri = ContentUris.withAppendedId(collection, cursor.getLong(id)).toString()
                        if (canPrune) catalog += mediaUri
                        if (cursor.getLong(size) > 0L && cursor.getLong(duration) >= 1000L &&
                            cursor.getInt(pending) == 0 && (trashed < 0 || cursor.getInt(trashed) == 0) &&
                            (volume < 0 || cursor.getString(volume) in mounted)
                        ) return mediaUri
                    }
                    return null
                }
                readRows(cursor, ::nextPlayableUri)
                visited == count && cursor.extras.getInt(ContentResolver.EXTRA_TOTAL_COUNT, -1) <= count &&
                    !cursor.extras.getBoolean(DocumentsContract.EXTRA_LOADING)
            } ?: false
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            Log.w("MediaStoreScanner", "Media query interrupted", error)
            false
        }
        return when {
            !stillAllowed() -> MediaScanResult(emptyList(), ScanScope.DENIED)
            !complete -> MediaScanResult(emptyList(), ScanScope.FAILED)
            fullAccess -> MediaScanResult(items, ScanScope.FULL, catalog.takeIf { canPrune })
            else -> MediaScanResult(items, ScanScope.SELECTED)
        }
    }

    suspend fun scanAudioFilesWithStatus(): MediaScanResult<AudioItem> = withContext(Dispatchers.IO) {
        if (!hasAudioPermission()) {
            return@withContext MediaScanResult(emptyList(), ScanScope.DENIED)
        }
        val items = ArrayList<AudioItem>()
        val collection = MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
        val projectionList = mutableListOf(
            MediaStore.Audio.Media._ID,
            MediaStore.Audio.Media.TITLE,
            MediaStore.Audio.Media.DISPLAY_NAME,
            MediaStore.Audio.Media.ARTIST,
            MediaStore.Audio.Media.ALBUM,
            MediaStore.Audio.Media.DURATION,
            MediaStore.Audio.Media.MIME_TYPE,
            MediaStore.Audio.Media.DATE_ADDED,
            MediaStore.Audio.Media.RELATIVE_PATH,
            MediaStore.Audio.Media.IS_ALARM,
            MediaStore.Audio.Media.IS_NOTIFICATION,
            MediaStore.Audio.Media.IS_RINGTONE
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            projectionList += MediaStore.Audio.Media.IS_RECORDING
        }
        readCatalog(items, true, ::hasAudioPermission, collection, projectionList) { cursor, nextPlayableUri ->
            val idCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media._ID)
            val titleCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.TITLE)
            val displayNameCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DISPLAY_NAME)
            val artistCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.ARTIST)
            val albumCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.ALBUM)
            val durationCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DURATION)
            val mimeCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.MIME_TYPE)
            val dateCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DATE_ADDED)
            val pathCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.RELATIVE_PATH)
            val alarmCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.IS_ALARM)
            val notifCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.IS_NOTIFICATION)
            val ringCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.IS_RINGTONE)
            val recordingCol = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                cursor.getColumnIndex(MediaStore.Audio.Media.IS_RECORDING)
            } else {
                -1
            }

            while (true) {
                val contentUri = nextPlayableUri() ?: break
                val isSystemTone =
                    cursor.getInt(alarmCol) != 0 ||
                        cursor.getInt(notifCol) != 0 ||
                        cursor.getInt(ringCol) != 0
                if (isSystemTone) continue

                val isRecordingFlag = if (recordingCol >= 0) cursor.getInt(recordingCol) else 0
                val relativePath = cursor.getString(pathCol).orEmpty()
                val displayName = cursor.getString(displayNameCol).orEmpty()
                val rawTitle = cursor.getString(titleCol).orEmpty()
                val mimeType = cursor.getString(mimeCol).orEmpty()

                if (isRecordingAudio(isRecordingFlag, relativePath, displayName, rawTitle, mimeType)) {
                    continue
                }

                val id = cursor.getLong(idCol)
                val rawArtist = cursor.getString(artistCol).orEmpty()
                val artist = if (rawArtist == "<unknown>") "" else rawArtist
                val rawAlbum = cursor.getString(albumCol).orEmpty()
                val album = if (rawAlbum == "<unknown>") "" else rawAlbum

                items += AudioItem(
                    id = id,
                    uriString = contentUri,
                    title = rawTitle.ifBlank { displayName.substringBeforeLast('.') }.ifBlank { "無題の曲 #$id" },
                    artist = artist,
                    album = album,
                    durationMs = cursor.getLong(durationCol),
                    mimeType = mimeType,
                    dateAddedSec = cursor.getLong(dateCol)
                )
            }
        }
    }

    suspend fun scanVideoFilesWithStatus(): MediaScanResult<VideoItem> = withContext(Dispatchers.IO) {
        if (!hasVideoPermission()) {
            return@withContext MediaScanResult(emptyList(), ScanScope.DENIED)
        }
        val items = ArrayList<VideoItem>()
        val collection = MediaStore.Video.Media.EXTERNAL_CONTENT_URI
        val projection = listOf(
            MediaStore.Video.Media._ID,
            MediaStore.Video.Media.TITLE,
            MediaStore.Video.Media.DISPLAY_NAME,
            MediaStore.Video.Media.ARTIST,
            MediaStore.Video.Media.DURATION,
            MediaStore.Video.Media.MIME_TYPE,
            MediaStore.Video.Media.DATE_ADDED,
            MediaStore.Video.Media.WIDTH,
            MediaStore.Video.Media.HEIGHT,
            MediaStore.Video.Media.ORIENTATION
        )

        val full = hasFullVideoPermission()
        val stillAllowed = if (full) ::hasFullVideoPermission else ::hasVideoPermission
        readCatalog(items, full, stillAllowed, collection, projection) { cursor, nextPlayableUri ->
            val idCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media._ID)
            val titleCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.TITLE)
            val nameCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.DISPLAY_NAME)
            val artistCol = cursor.getColumnIndex(MediaStore.Video.Media.ARTIST)
            val durationCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.DURATION)
            val mimeCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.MIME_TYPE)
            val dateCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.DATE_ADDED)
            val widthCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.WIDTH)
            val heightCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.HEIGHT)
            val orientationCol = cursor.getColumnIndex(MediaStore.Video.Media.ORIENTATION)

            while (true) {
                val contentUri = nextPlayableUri() ?: break
                val id = cursor.getLong(idCol)
                val displayName = cursor.getString(nameCol).orEmpty()
                val title = cursor.getString(titleCol)
                    .orEmpty()
                    .ifBlank { displayName.substringBeforeLast('.') }
                    .ifBlank { "無題の動画 #$id" }
                val rawArtist = if (artistCol >= 0) cursor.getString(artistCol).orEmpty() else ""
                val artist = if (rawArtist == "<unknown>") "" else rawArtist.trim()
                val rawWidth = cursor.getInt(widthCol)
                val rawHeight = cursor.getInt(heightCol)
                val orientation = if (orientationCol >= 0) cursor.getInt(orientationCol) else 0
                val (effectiveWidth, effectiveHeight) = ShortVideoClassifier.effectiveDimensions(
                    rawWidth = rawWidth,
                    rawHeight = rawHeight,
                    orientationDegrees = orientation
                )

                items += VideoItem(
                    id = id,
                    uriString = contentUri,
                    title = title,
                    displayName = displayName,
                    durationMs = cursor.getLong(durationCol),
                    mimeType = cursor.getString(mimeCol).orEmpty(),
                    dateAddedSec = cursor.getLong(dateCol),
                    width = effectiveWidth,
                    height = effectiveHeight,
                    artist = artist
                )
            }
        }
    }

    companion object {
        private val RECORDING_PATH_SEGMENTS = setOf(
            "recordings",
            "recording",
            "sound_recorder",
            "soundrecorder",
            "sound recorder",
            "voice_recorder",
            "voicerecorder",
            "voice recorder",
            "voice_memos",
            "voice memos",
            "voicememos",
            "call_rec",
            "callrec",
            "callrecord",
            "call_record",
            "callrecordings",
            "call_recordings",
            "call recordings",
            "audiorecorder",
            "audio_recorder",
            "easyvoicerecorder",
            "録音",
            "通話録音",
            "ボイスレコーダー",
            "ボイスメモ"
        )

        private val VOICE_ONLY_MIMES = setOf(
            "audio/amr",
            "audio/amr-wb",
            "audio/3gpp",
            "audio/3gpp2",
            "audio/qcelp"
        )

        private val VOICE_ONLY_EXTENSIONS = setOf(
            ".amr",
            ".awb",
            ".3gp",
            ".3gpp",
            ".3ga",
            ".qcp"
        )

        private val RECORDING_NAME_PREFIXES = listOf(
            "call@",
            "call_rec",
            "callrec_",
            "voice_",
            "voice ",
            "rec_",
            "recording_",
            "recording ",
            "録音",
            "通話録音",
            "新規録音",
            "ボイスメモ"
        )

        /**
         * Returns true if an audio entry represents a voice memo, system Sound Recorder file,
         * or call recording rather than music.
         */
        fun isRecordingAudio(
            isRecordingFlag: Int,
            relativePath: String,
            displayName: String,
            title: String,
            mimeType: String
        ): Boolean {
            if (isRecordingFlag != 0) return true

            val normMime = mimeType.trim().lowercase(Locale.ROOT)
            if (normMime in VOICE_ONLY_MIMES) return true

            val normName = displayName.trim().lowercase(Locale.ROOT)
            if (VOICE_ONLY_EXTENSIONS.any { normName.endsWith(it) }) return true

            val pathSegments = relativePath
                .replace('\\', '/')
                .split('/')
                .map { it.trim().lowercase(Locale.ROOT) }
                .filter { it.isNotEmpty() }

            if (pathSegments.any { seg ->
                    seg in RECORDING_PATH_SEGMENTS ||
                        seg.contains("sound_recorder") ||
                        seg.contains("call_rec") ||
                        seg.contains("callrecord") ||
                        seg.contains("voicerecord") ||
                        seg.contains("録音")
                }
            ) {
                return true
            }

            val normTitle = title.trim().lowercase(Locale.ROOT)
            if (RECORDING_NAME_PREFIXES.any { prefix ->
                    normName.startsWith(prefix) || normTitle.startsWith(prefix)
                }
            ) {
                return true
            }

            return false
        }
    }
}
