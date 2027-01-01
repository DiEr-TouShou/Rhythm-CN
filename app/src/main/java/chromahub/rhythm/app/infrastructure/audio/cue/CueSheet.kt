package chromahub.rhythm.app.infrastructure.audio.cue

import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import java.util.Locale

/**
 * Pure-Kotlin CDRWIN CUE sheet model and parser (no Android dependencies).
 *
 * Only what Rhythm needs is modelled: sheet/track TITLE and PERFORMER, sheet-level
 * REM GENRE/DATE, FILE commands (name + type) and INDEX 01 positions. Everything
 * else (PREGAP, FLAGS, ISRC, INDEX 00, CATALOG, ...) is ignored on purpose.
 */
data class CueSheet(
    val performer: String?,
    val title: String?,
    val genre: String?,
    val date: String?,
    val tracks: List<CueTrack>
)

data class CueTrack(
    val number: Int,
    val type: String,
    val title: String?,
    val performer: String?,
    val filePath: String,
    val fileType: String,
    val index01Frames: Long,
    val index01Text: String,
    val genre: String? = null,
    val date: String? = null
)

/** CD sector/frame arithmetic shared by the parser, scanner, registry and data source. */
object CueFrames {
    const val FRAMES_PER_SECOND = 75L
    const val BYTES_PER_FRAME = 2352L
    const val SAMPLE_RATE = 44100
    const val CHANNELS = 2
    const val BITS_PER_SAMPLE = 16
    const val BYTES_PER_SECOND = 176400L // 44100 * 2 channels * 2 bytes

    fun framesToMillis(frames: Long): Long = frames.coerceAtLeast(0L) * 1000L / FRAMES_PER_SECOND

    fun millisToFrames(millis: Long): Long = millis.coerceAtLeast(0L) * FRAMES_PER_SECOND / 1000L

    fun framesToBytes(frames: Long): Long = frames.coerceAtLeast(0L) * BYTES_PER_FRAME

    fun bytesToFrames(bytes: Long): Long = bytes.coerceAtLeast(0L) / BYTES_PER_FRAME
}

object CueParser {
    private val indexRegex = Regex("^(\\d+):(\\d{1,2}):(\\d{1,2})$")

    fun parse(bytes: ByteArray): CueSheet? = parse(decodeText(bytes))

    fun parse(text: String): CueSheet? {
        var sheetPerformer: String? = null
        var sheetTitle: String? = null
        var sheetGenre: String? = null
        var sheetDate: String? = null
        var currentFile: String? = null
        var currentFileType: String = "BINARY"
        val builders = ArrayList<TrackBuilder>()
        var current: TrackBuilder? = null

        for (rawLine in text.lineSequence()) {
            val line = rawLine.trim()
            if (line.isEmpty()) continue
            val tokens = tokenize(line)
            if (tokens.isEmpty()) continue
            when (tokens[0].uppercase(Locale.ROOT)) {
                "REM" -> {
                    val key = tokens.getOrNull(1)?.uppercase(Locale.ROOT) ?: continue
                    val value = tokens.drop(2).joinToString(" ").trim().takeIf { it.isNotEmpty() }
                    when (key) {
                        "GENRE" -> if (value != null) sheetGenre = value
                        "DATE" -> if (value != null) sheetDate = value
                    }
                }
                "FILE" -> {
                    val (path, type) = parseFileCommand(tokens) ?: continue
                    currentFile = path
                    currentFileType = type
                }
                "TRACK" -> {
                    val number = tokens.getOrNull(1)?.toIntOrNull() ?: continue
                    val filePath = currentFile ?: continue
                    val type = tokens.getOrNull(2)?.uppercase(Locale.ROOT) ?: "AUDIO"
                    val builder = TrackBuilder(
                        number = number,
                        type = type,
                        filePath = filePath,
                        fileType = currentFileType,
                        genre = sheetGenre,
                        date = sheetDate
                    )
                    current = builder
                    builders.add(builder)
                }
                "TITLE" -> {
                    val value = valueAfterCommand(tokens)
                    val track = current
                    if (track != null) track.title = value else sheetTitle = value
                }
                "PERFORMER" -> {
                    val value = valueAfterCommand(tokens)
                    val track = current
                    if (track != null) track.performer = value else sheetPerformer = value
                }
                "INDEX" -> {
                    // Only INDEX 01 marks the audible start of a track. INDEX 00 (pregap)
                    // and higher indexes (subindexes) are intentionally ignored.
                    val track = current ?: continue
                    if (!tokens.getOrNull(1).equals("01", ignoreCase = true)) continue
                    if (track.index01Frames != null) continue
                    val frameText = tokens.getOrNull(2) ?: continue
                    val frames = parseFrames(frameText) ?: continue
                    track.index01Frames = frames
                    track.index01Text = frameText
                }
            }
        }

        val tracks = builders.mapNotNull { it.build() }
        if (tracks.isEmpty()) return null
        return CueSheet(
            performer = sheetPerformer,
            title = sheetTitle,
            genre = sheetGenre,
            date = sheetDate,
            tracks = tracks
        )
    }

    /** Parses `mm:ss:ff` (minutes:seconds:frames, 75 frames per second). */
    fun parseFrames(value: String): Long? {
        val match = indexRegex.matchEntire(value.trim()) ?: return null
        val minutes = match.groupValues[1].toLongOrNull() ?: return null
        val seconds = match.groupValues[2].toLongOrNull() ?: return null
        val frames = match.groupValues[3].toLongOrNull() ?: return null
        if (seconds >= 60L || frames >= CueFrames.FRAMES_PER_SECOND) return null
        return (minutes * 60L + seconds) * CueFrames.FRAMES_PER_SECOND + frames
    }

    /**
     * Decodes CUE text: BOM-aware UTF-16/UTF-8, strict UTF-8 (so legacy GBK/Shift-JIS
     * sheets do not silently degrade into replacement characters), then GB18030 and
     * finally Windows-1252 as a permissive last resort.
     */
    fun decodeText(bytes: ByteArray): String {
        if (bytes.size >= 3 && bytes[0] == 0xEF.toByte() && bytes[1] == 0xBB.toByte() && bytes[2] == 0xBF.toByte()) {
            return String(bytes, 3, bytes.size - 3, Charsets.UTF_8)
        }
        if (bytes.size >= 2 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xFE.toByte()) {
            return String(bytes, 2, bytes.size - 2, Charsets.UTF_16LE)
        }
        if (bytes.size >= 2 && bytes[0] == 0xFE.toByte() && bytes[1] == 0xFF.toByte()) {
            return String(bytes, 2, bytes.size - 2, Charsets.UTF_16BE)
        }
        return decodeStrictUtf8(bytes)
            ?: String(bytes, charsetOrNull("GB18030") ?: Charsets.ISO_8859_1)
    }

    private fun decodeStrictUtf8(bytes: ByteArray): String? = try {
        Charsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
            .decode(ByteBuffer.wrap(bytes))
            .toString()
    } catch (_: CharacterCodingException) {
        null
    }

    private fun charsetOrNull(name: String): Charset? = try {
        Charset.forName(name)
    } catch (_: Exception) {
        null
    }

    /**
     * Splits a CUE line into tokens, keeping double-quoted text (which may contain
     * spaces) as a single token. Unquoted file names are also supported.
     */
    private fun tokenize(line: String): List<String> {
        val tokens = ArrayList<String>()
        val current = StringBuilder()
        var inQuotes = false
        var tokenStarted = false
        for (ch in line) {
            when {
                ch == '"' -> {
                    inQuotes = !inQuotes
                    tokenStarted = true
                }
                ch.isWhitespace() && !inQuotes -> {
                    if (tokenStarted) {
                        tokens.add(current.toString())
                        current.setLength(0)
                        tokenStarted = false
                    }
                }
                else -> {
                    current.append(ch)
                    tokenStarted = true
                }
            }
        }
        if (tokenStarted) tokens.add(current.toString())
        return tokens
    }

    private fun parseFileCommand(tokens: List<String>): Pair<String, String>? {
        if (tokens.size < 3) return null
        // CUE grammar: FILE <filename> <file type>. Quoted names that contain spaces are
        // one token, unquoted names with spaces are re-joined here; the type is the tail.
        val type = tokens.last().uppercase(Locale.ROOT)
        val path = tokens.subList(1, tokens.size - 1).joinToString(" ").trim()
        if (path.isEmpty()) return null
        return path to type
    }

    private fun valueAfterCommand(tokens: List<String>): String? =
        tokens.drop(1).joinToString(" ").trim().takeIf { it.isNotEmpty() }

    private class TrackBuilder(
        val number: Int,
        val type: String,
        val filePath: String,
        val fileType: String,
        val genre: String?,
        val date: String?
    ) {
        var title: String? = null
        var performer: String? = null
        var index01Frames: Long? = null
        var index01Text: String = ""

        fun build(): CueTrack? {
            val frames = index01Frames ?: return null
            return CueTrack(
                number = number,
                type = type,
                title = title,
                performer = performer,
                filePath = filePath,
                fileType = fileType,
                index01Frames = frames,
                index01Text = index01Text,
                genre = genre,
                date = date
            )
        }
    }
}
