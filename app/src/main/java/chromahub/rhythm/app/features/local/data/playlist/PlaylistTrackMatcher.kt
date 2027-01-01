package chromahub.rhythm.app.features.local.data.playlist

import chromahub.rhythm.app.features.local.data.database.entity.PlaylistTrackSnapshotEntity
import chromahub.rhythm.app.features.local.data.database.entity.SongEntity
import java.net.URLDecoder
import java.text.Normalizer
import java.util.Locale
import kotlin.math.abs

/**
 * Pure (Android-free, network-free) matcher that maps a stale playlist
 * snapshot back to a currently available local song.
 *
 * Priority:
 *  a) normalized full path identical
 *  b) file name identical; auto only when the name is unique in the library
 *     and (when both durations are known) the duration differs by at most
 *     [DURATION_TOLERANCE_MS]
 *  c) normalized title + artist exactly equal; auto only when unique
 *  d) normalized title unique in the library and duration within tolerance
 *
 * The matcher NEVER picks the first of several candidates: any ambiguity is
 * reported as [PlaylistMatchOutcome.NeedsManual] so the UI can ask the user.
 */
object PlaylistTrackMatcher {

    const val DURATION_TOLERANCE_MS = 2000L

    private val whitespaceRegex = Regex("[\\s\\u00A0\\u3000]+")
    private val multipleSlashesRegex = Regex("/+")

    fun findMatches(
        snapshot: PlaylistTrackSnapshotEntity,
        localSongs: List<SongEntity>
    ): PlaylistMatchOutcome {
        val candidates = localSongs.filter { it.uri.isNotBlank() }
        if (candidates.isEmpty()) return PlaylistMatchOutcome.NoMatch

        // ---- a) normalized full path -------------------------------------
        val snapshotLocations = buildSet {
            normalizePath(snapshot.filePath).takeIf { it.isNotEmpty() }?.let { add(it) }
            normalizePath(snapshot.uri).takeIf { it.isNotEmpty() }?.let { add(it) }
            // Some legacy rows stored the location only in fileName (rare).
            if (isEmpty() && snapshot.fileName.contains('/')) {
                normalizePath(snapshot.fileName).takeIf { it.isNotEmpty() }?.let { add(it) }
            }
        }
        if (snapshotLocations.isNotEmpty()) {
            val pathMatches = candidates.filter { song ->
                songLocations(song).any { it in snapshotLocations }
            }
            if (pathMatches.size == 1) {
                return PlaylistMatchOutcome.Auto(pathMatches.first(), PlaylistMatchStrategy.PATH)
            }
            if (pathMatches.size > 1) {
                val narrowed = pathMatches.filter { isDurationClose(snapshot.durationMs, it.duration) }
                if (narrowed.size == 1) {
                    return PlaylistMatchOutcome.Auto(narrowed.first(), PlaylistMatchStrategy.PATH)
                }
                return PlaylistMatchOutcome.NeedsManual(
                    narrowed.ifEmpty { pathMatches },
                    PlaylistMatchStrategy.PATH
                )
            }
        }

        // ---- b) file name (+ duration when available) -------------------
        val snapshotFileNames = buildSet {
            normalizeFileName(snapshot.fileName).takeIf { it.isNotEmpty() }?.let { add(it) }
            normalizeFileName(fileNameFrom(snapshot.filePath)).takeIf { it.isNotEmpty() }?.let { add(it) }
            normalizeFileName(fileNameFrom(snapshot.uri)).takeIf { it.isNotEmpty() }?.let { add(it) }
        }
        var fileNameFallback: List<SongEntity>? = null
        if (snapshotFileNames.isNotEmpty()) {
            val nameMatches = candidates.filter { song ->
                songFileNames(song).any { it in snapshotFileNames }
            }
            if (nameMatches.size == 1) {
                val only = nameMatches.first()
                if (isDurationCompatible(snapshot.durationMs, only.duration)) {
                    return PlaylistMatchOutcome.Auto(only, PlaylistMatchStrategy.FILE_NAME)
                }
                // File name matches but duration contradicts: weak evidence,
                // keep as a manual fallback and let stronger title rules run.
                fileNameFallback = nameMatches
            } else if (nameMatches.size > 1) {
                val narrowed = nameMatches.filter { song ->
                    isDurationClose(snapshot.durationMs, song.duration) ||
                        titleArtistExact(snapshot, song)
                }
                if (narrowed.size == 1) {
                    return PlaylistMatchOutcome.Auto(narrowed.first(), PlaylistMatchStrategy.FILE_NAME)
                }
                return PlaylistMatchOutcome.NeedsManual(
                    narrowed.ifEmpty { nameMatches },
                    PlaylistMatchStrategy.FILE_NAME
                )
            }
        }

        // ---- c) normalized title + artist exact -------------------------
        val snapshotTitle = normalizeText(snapshot.title)
        val snapshotArtist = normalizeText(snapshot.artist)
        if (snapshotTitle.isNotEmpty() && snapshotArtist.isNotEmpty()) {
            val exact = candidates.filter { titleArtistExact(snapshot, it) }
            if (exact.size == 1) {
                return PlaylistMatchOutcome.Auto(exact.first(), PlaylistMatchStrategy.TITLE_ARTIST)
            }
            if (exact.size > 1) {
                val byDuration = exact.filter { isDurationClose(snapshot.durationMs, it.duration) }
                if (byDuration.size == 1) {
                    return PlaylistMatchOutcome.Auto(byDuration.first(), PlaylistMatchStrategy.TITLE_ARTIST)
                }
                return PlaylistMatchOutcome.NeedsManual(exact, PlaylistMatchStrategy.TITLE_ARTIST)
            }
        }

        // ---- d) unique title + duration within tolerance ----------------
        if (snapshotTitle.isNotEmpty()) {
            val sameTitle = candidates.filter { normalizeText(it.title) == snapshotTitle }
            if (sameTitle.size == 1 && isDurationClose(snapshot.durationMs, sameTitle.first().duration)) {
                return PlaylistMatchOutcome.Auto(sameTitle.first(), PlaylistMatchStrategy.TITLE_DURATION)
            }
        }

        // Ambiguous / weak file-name evidence left over: ask the user.
        val fallback = fileNameFallback
        if (!fallback.isNullOrEmpty()) {
            return PlaylistMatchOutcome.NeedsManual(fallback, PlaylistMatchStrategy.FILE_NAME)
        }
        return PlaylistMatchOutcome.NoMatch
    }

    /** Normalizes a title / artist / album for case- and whitespace-insensitive comparison. */
    fun normalizeText(raw: String?): String {
        val value = raw?.trim().orEmpty()
        if (value.isEmpty()) return ""
        val normalized = try {
            Normalizer.normalize(value, Normalizer.Form.NFKC)
        } catch (_: Exception) {
            value
        }
        return whitespaceRegex.replace(normalized, " ").trim().lowercase(Locale.ROOT)
    }

    /**
     * Normalizes a full file location (path or URI) for equality comparison.
     * `file://` URIs and bare paths are percent-decoded; `content://` URIs keep
     * their encoded form because both sides originate from the same provider.
     */
    fun normalizePath(raw: String?): String {
        var value = raw?.trim().orEmpty()
        if (value.isEmpty()) return ""
        val hashIndex = value.indexOf('#')
        if (hashIndex >= 0) value = value.substring(0, hashIndex)
        val queryIndex = value.indexOf('?')
        if (queryIndex >= 0) value = value.substring(0, queryIndex)
        if (value.isEmpty()) return ""

        val schemeSeparator = value.indexOf("://")
        val scheme: String
        var rest: String
        if (schemeSeparator >= 0) {
            scheme = value.substring(0, schemeSeparator).lowercase(Locale.ROOT)
            rest = value.substring(schemeSeparator + 3)
        } else {
            scheme = ""
            rest = value
        }
        if (scheme == "file") {
            rest = percentDecode(rest)
            if (rest.startsWith("localhost/", ignoreCase = true)) {
                rest = rest.substring("localhost".length)
            }
            if (rest.isNotEmpty() && !rest.startsWith("/")) {
                // file://C:/... (malformed but seen in the wild)
                rest = "/$rest"
            }
        } else if (scheme.isEmpty()) {
            rest = percentDecode(rest)
        }
        rest = rest.replace('\\', '/')
        rest = multipleSlashesRegex.replace(rest, "/")
        while (rest.length > 1 && rest.endsWith("/")) {
            rest = rest.dropLast(1)
        }
        val comparableRest = if (scheme == "content") rest else rest.lowercase(Locale.ROOT)
        return if (scheme.isEmpty()) comparableRest else "$scheme://$comparableRest"
    }

    /** Extracts the file name (last path segment, percent-decoded, no query). */
    fun fileNameFrom(location: String?): String {
        var value = location?.trim().orEmpty()
        if (value.isEmpty()) return ""
        val hashIndex = value.indexOf('#')
        if (hashIndex >= 0) value = value.substring(0, hashIndex)
        val queryIndex = value.indexOf('?')
        if (queryIndex >= 0) value = value.substring(0, queryIndex)
        value = value.replace('\\', '/')
        while (value.endsWith("/")) value = value.dropLast(1)
        val segment = value.substringAfterLast('/')
        return percentDecode(segment).trim()
    }

    fun normalizeFileName(raw: String?): String {
        val value = raw?.trim().orEmpty()
        if (value.isEmpty()) return ""
        val normalized = try {
            Normalizer.normalize(value, Normalizer.Form.NFKC)
        } catch (_: Exception) {
            value
        }
        return normalized.trim().lowercase(Locale.ROOT)
    }

    private fun percentDecode(value: String): String {
        if (!value.contains('%')) return value
        return try {
            URLDecoder.decode(value.replace("+", "%2B"), "UTF-8")
        } catch (_: Exception) {
            value
        }
    }

    private fun songLocations(song: SongEntity): List<String> {
        val list = ArrayList<String>(2)
        normalizePath(song.path).takeIf { it.isNotEmpty() }?.let { list.add(it) }
        normalizePath(song.uri).takeIf { it.isNotEmpty() }?.let { list.add(it) }
        return list
    }

    private fun songFileNames(song: SongEntity): List<String> {
        val list = ArrayList<String>(2)
        val fromPath = normalizeFileName(fileNameFrom(song.path))
        if (fromPath.isNotEmpty()) list.add(fromPath)
        if (song.path.isNullOrBlank() || list.isEmpty()) {
            val fromUri = normalizeFileName(fileNameFrom(song.uri))
            if (fromUri.isNotEmpty() && fromUri !in list) list.add(fromUri)
        }
        return list
    }

    private fun titleArtistExact(snapshot: PlaylistTrackSnapshotEntity, song: SongEntity): Boolean {
        val title = normalizeText(snapshot.title)
        val artist = normalizeText(snapshot.artist)
        if (title.isEmpty() || artist.isEmpty()) return false
        return normalizeText(song.title) == title && normalizeText(song.artist) == artist
    }

    private fun isDurationClose(snapshotDurationMs: Long, songDurationMs: Long): Boolean {
        if (snapshotDurationMs <= 0L || songDurationMs <= 0L) return false
        return abs(snapshotDurationMs - songDurationMs) <= DURATION_TOLERANCE_MS
    }

    private fun isDurationCompatible(snapshotDurationMs: Long, songDurationMs: Long): Boolean {
        if (snapshotDurationMs <= 0L || songDurationMs <= 0L) return true
        return abs(snapshotDurationMs - songDurationMs) <= DURATION_TOLERANCE_MS
    }
}
