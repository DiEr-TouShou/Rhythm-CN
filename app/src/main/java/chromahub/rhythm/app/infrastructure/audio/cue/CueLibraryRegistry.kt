package chromahub.rhythm.app.infrastructure.audio.cue

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Log
import chromahub.rhythm.app.features.local.data.database.entity.SongEntity
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/**
 * Persisted metadata for one virtual CUE track. Written by [CueImageScanner] on the
 * scan thread and read by the playback data source on ExoPlayer's loader thread, so
 * all access goes through [CueLibraryRegistry] which is thread-safe and disk-backed
 * (surviving process death / playback restart from a notification).
 */
data class CueTrackRecord(
    val songId: String,
    val cueUri: String,
    val binUri: String,
    val binSize: Long,
    val startFrame: Long,
    val endFrame: Long,
    val trackNumber: Int,
    val title: String,
    val artist: String,
    val album: String,
    val albumArtist: String?,
    val albumId: String,
    val durationMs: Long,
    val genre: String?,
    val year: Int?,
    val cueTitle: String?,
    val cuePerformer: String?,
    val sourceKind: String,
    val path: String?,
    val dateAdded: Long,
    val dateModified: Long,
    /** Byte offset of the PCM data inside a WAVE image; zero for raw CDDA images. */
    val pcmDataOffset: Long = 0L,
    /** Real on-disk path of the backing image, when known, for MediaStore deduplication. */
    val imagePath: String? = null
) {
    val startByte: Long get() = pcmDataOffset.coerceAtLeast(0L) + CueFrames.framesToBytes(startFrame)
    val endByte: Long get() = pcmDataOffset.coerceAtLeast(0L) + CueFrames.framesToBytes(endFrame)
    val pcmByteLength: Long get() = (endByte - startByte).coerceAtLeast(0L)

    fun toSongEntity(): SongEntity {
        val normalizedAdded = normalizeEpochMillis(dateAdded)
        val normalizedModified = normalizeEpochMillis(dateModified).takeIf { it > 0L } ?: normalizedAdded
        val bitrateKbps = if (durationMs > 0L) {
            (pcmByteLength * 8L / durationMs).coerceIn(1L, Int.MAX_VALUE.toLong()).toInt()
        } else {
            (CueFrames.SAMPLE_RATE * CueFrames.CHANNELS * CueFrames.BITS_PER_SAMPLE) / 1000
        }
        return SongEntity(
            id = songId,
            title = title,
            artist = artist,
            album = album,
            albumId = albumId,
            duration = durationMs,
            uri = TRACK_URI_PREFIX + songId,
            artworkUri = null,
            trackNumber = trackNumber,
            year = year ?: 0,
            genre = genre,
            dateAdded = normalizedAdded,
            dateModified = normalizedModified,
            albumArtist = albumArtist,
            bitrate = bitrateKbps,
            sampleRate = CueFrames.SAMPLE_RATE,
            channels = CueFrames.CHANNELS,
            codec = CODEC_CDDA,
            discNumber = 1,
            path = path
        )
    }

    fun toJson(): JSONObject = JSONObject().apply {
        put("songId", songId)
        put("cueUri", cueUri)
        put("binUri", binUri)
        put("binSize", binSize)
        put("startFrame", startFrame)
        put("endFrame", endFrame)
        put("trackNumber", trackNumber)
        put("title", title)
        put("artist", artist)
        put("album", album)
        put("albumArtist", albumArtist ?: JSONObject.NULL)
        put("albumId", albumId)
        put("durationMs", durationMs)
        put("genre", genre ?: JSONObject.NULL)
        put("year", year ?: JSONObject.NULL)
        put("cueTitle", cueTitle ?: JSONObject.NULL)
        put("cuePerformer", cuePerformer ?: JSONObject.NULL)
        put("sourceKind", sourceKind)
        put("path", path ?: JSONObject.NULL)
        put("dateAdded", dateAdded)
        put("dateModified", dateModified)
        put("pcmDataOffset", pcmDataOffset.coerceAtLeast(0L))
        put("imagePath", imagePath ?: JSONObject.NULL)
    }

    companion object {
        const val CODEC_CDDA = "CDDA"
        const val TRACK_URI_PREFIX = "rhythm-cue://track/"

        fun normalizeEpochMillis(value: Long): Long {
            if (value <= 0L) return 0L
            return if (value < 10_000_000_000L) value * 1000L else value
        }

        fun fromJson(json: JSONObject): CueTrackRecord? {
            val songId = json.optString("songId").takeIf { it.isNotEmpty() } ?: return null
            val binUri = json.optString("binUri").takeIf { it.isNotEmpty() } ?: return null
            val binSize = json.optLong("binSize", -1L)
            val startFrame = json.optLong("startFrame", -1L)
            val endFrame = json.optLong("endFrame", -1L)
            if (binSize < 0L || startFrame < 0L || endFrame <= startFrame) return null
            val cueUri = json.optString("cueUri")
            val yearValue = json.optInt("year", -1)
            return CueTrackRecord(
                songId = songId,
                cueUri = cueUri,
                binUri = binUri,
                binSize = binSize,
                startFrame = startFrame,
                endFrame = endFrame,
                trackNumber = json.optInt("trackNumber", 0),
                title = json.optString("title"),
                artist = json.optString("artist"),
                album = json.optString("album"),
                albumArtist = json.optString("albumArtist").takeIf { it.isNotEmpty() },
                albumId = json.optString("albumId"),
                durationMs = json.optLong("durationMs", 0L),
                genre = json.optString("genre").takeIf { it.isNotEmpty() },
                year = yearValue.takeIf { it > 0 },
                cueTitle = json.optString("cueTitle").takeIf { it.isNotEmpty() },
                cuePerformer = json.optString("cuePerformer").takeIf { it.isNotEmpty() },
                sourceKind = json.optString("sourceKind"),
                path = json.optString("path").takeIf { it.isNotEmpty() },
                dateAdded = json.optLong("dateAdded", 0L),
                dateModified = json.optLong("dateModified", 0L),
                pcmDataOffset = json.optLong("pcmDataOffset", 0L).coerceAtLeast(0L),
                imagePath = json.optString("imagePath").takeIf { it.isNotEmpty() }
            )
        }
    }
}

object CueLibraryRegistry {
    private const val TAG = "CueLibraryRegistry"
    private const val PREFS_NAME = "cue_library"
    private const val KEY_TREE_URIS = "saf_tree_uris_v1"
    private const val TRACKS_DIR = "cue_library"
    private const val TRACKS_FILE = "cue_tracks_v1.json"

    private val lock = ReentrantLock()

    @Volatile
    private var cachedTracks: Map<String, CueTrackRecord>? = null

    // ---- Virtual URI helpers -------------------------------------------------

    fun isCueUri(uri: String?): Boolean =
        uri != null && uri.startsWith(CueTrackRecord.TRACK_URI_PREFIX, ignoreCase = true)

    fun songIdFromUri(uri: String?): String? {
        if (uri == null) return null
        if (!uri.startsWith(CueTrackRecord.TRACK_URI_PREFIX, ignoreCase = true)) return null
        return uri.substring(CueTrackRecord.TRACK_URI_PREFIX.length).takeIf { it.isNotEmpty() }
    }

    // ---- SAF tree registry ---------------------------------------------------

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun getTreeUris(context: Context): List<String> {
        val raw = prefs(context).getString(KEY_TREE_URIS, null) ?: return emptyList()
        return try {
            val array = JSONArray(raw)
            (0 until array.length()).mapNotNull { index ->
                array.optString(index).takeIf { it.isNotEmpty() }
            }.distinct()
        } catch (e: Exception) {
            Log.w(TAG, "Failed to read CUE SAF tree registry", e)
            emptyList()
        }
    }

    /** Returns true when the tree URI was newly added. */
    fun addTreeUri(context: Context, treeUri: Uri): Boolean {
        val uriString = treeUri.toString()
        val existing = getTreeUris(context)
        if (existing.any { it.equals(uriString, ignoreCase = true) }) return false
        val updated = existing + uriString
        writeTreeUris(context, updated)
        return true
    }

    fun removeTreeUri(context: Context, treeUri: Uri): Boolean {
        val uriString = treeUri.toString()
        val existing = getTreeUris(context)
        val updated = existing.filterNot { it.equals(uriString, ignoreCase = true) }
        if (updated.size == existing.size) return false
        writeTreeUris(context, updated)
        releaseTreePermission(context, treeUri)
        return true
    }

    fun clearTreeUris(context: Context) {
        val existing = getTreeUris(context)
        writeTreeUris(context, emptyList())
        existing.forEach { uriString ->
            try {
                releaseTreePermission(context, Uri.parse(uriString))
            } catch (_: Exception) {
            }
        }
    }

    private fun writeTreeUris(context: Context, uris: List<String>) {
        val array = JSONArray()
        uris.forEach { array.put(it) }
        // commit() so the registry is durable before the follow-up library scan starts.
        prefs(context).edit().putString(KEY_TREE_URIS, array.toString()).commit()
    }

    private fun releaseTreePermission(context: Context, treeUri: Uri) {
        try {
            context.applicationContext.contentResolver.releasePersistableUriPermission(
                treeUri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION
            )
        } catch (e: SecurityException) {
            Log.w(TAG, "Could not release persisted access for $treeUri", e)
        } catch (e: Exception) {
            Log.w(TAG, "Could not release persisted access for $treeUri", e)
        }
    }

    // ---- Virtual track registry ----------------------------------------------

    fun getAllTracks(context: Context): Map<String, CueTrackRecord> {
        val file = tracksFile(context)
        lock.withLock {
            val cached = cachedTracks
            if (cached != null) return cached
            val loaded = loadTracksFromDisk(file)
            cachedTracks = loaded
            return loaded
        }
    }

    fun getTrack(context: Context, songId: String): CueTrackRecord? = getAllTracks(context)[songId]

    fun getTrackByUri(context: Context, uri: String?): CueTrackRecord? =
        songIdFromUri(uri)?.let { getTrack(context, it) }

    fun replaceAllTracks(context: Context, records: List<CueTrackRecord>) {
        val file = tracksFile(context)
        val map = LinkedHashMap<String, CueTrackRecord>(records.size)
        records.forEach { record -> map[record.songId] = record }
        lock.withLock {
            writeTracksToDisk(file, map)
            cachedTracks = map
        }
    }

    fun clearTracks(context: Context) {
        replaceAllTracks(context, emptyList())
    }

    private fun tracksFile(context: Context): File =
        File(File(context.applicationContext.filesDir, TRACKS_DIR), TRACKS_FILE)

    private fun loadTracksFromDisk(file: File): Map<String, CueTrackRecord> {
        if (!file.isFile) return emptyMap()
        return try {
            val root = JSONObject(file.readText(Charsets.UTF_8))
            val array = root.optJSONArray("tracks") ?: return emptyMap()
            val result = LinkedHashMap<String, CueTrackRecord>()
            for (index in 0 until array.length()) {
                val item = array.optJSONObject(index) ?: continue
                val record = CueTrackRecord.fromJson(item) ?: continue
                result[record.songId] = record
            }
            result
        } catch (e: Exception) {
            Log.w(TAG, "Failed to load CUE track registry", e)
            emptyMap()
        }
    }

    private fun writeTracksToDisk(file: File, tracks: Map<String, CueTrackRecord>) {
        try {
            file.parentFile?.mkdirs()
            val root = JSONObject()
            root.put("version", 1)
            val array = JSONArray()
            tracks.values.forEach { array.put(it.toJson()) }
            root.put("tracks", array)
            val payload = root.toString()
            val tempFile = File(file.parentFile, file.name + ".tmp")
            tempFile.writeText(payload, Charsets.UTF_8)
            if (!tempFile.renameTo(file)) {
                file.writeText(payload, Charsets.UTF_8)
                tempFile.delete()
            }
        } catch (e: Exception) {
            Log.w(TAG, "Failed to persist CUE track registry", e)
        }
    }
}
