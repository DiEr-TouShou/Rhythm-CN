/*
 * SPDX-FileCopyrightText: 2024-2026 Anjishnu Nandi <https://github.com/cromaguy>
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package chromahub.rhythm.app.network

import chromahub.rhythm.app.shared.data.model.LyricsData
import chromahub.rhythm.app.util.RhythmLyricsParser
import chromahub.rhythm.app.util.WordByWordLyricLine
import chromahub.rhythm.app.util.WordByWordWord
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.util.Base64
import java.util.zip.Inflater
import kotlin.math.max

/**
 * Decoder for the Kugou KRC format used by the PC lyric API.
 *
 * KRC layout and XOR key match ESLyric's local krc.js / kugou.js scripts:
 *   "krc1" + XOR-encrypted zlib stream, with per-word <offset, duration, flag> tags.
 * Keeping this parser independent from Android types makes it testable on the JVM.
 */
internal object KugouKrc {
    private val xorKey = intArrayOf(
        0x40, 0x47, 0x61, 0x77, 0x5E, 0x32, 0x74, 0x47,
        0x51, 0x36, 0x31, 0x2D, 0xCE, 0xD2, 0x6E, 0x69
    )
    private val magic = byteArrayOf(0x6B, 0x72, 0x63, 0x31) // "krc1"
    private val linePattern = Regex("""^\[(\d+),(\d+)\](.*)$""")
    private val wordPattern = Regex("""<(\d+),(\d+),(\d+)>([^<]*)""")
    private val languagePattern = Regex("""^\[language:([^\]]+)\]$""")
    private const val maxInflatedBytes = 4 * 1024 * 1024

    fun isKrc(content: ByteArray): Boolean =
        content.size > magic.size && magic.indices.all { content[it] == magic[it] }

    /**
     * Decrypts an encrypted KRC payload. Returns null for malformed or oversized data so the
     * network layer can fall back to the regular line-timed LRC response.
     */
    fun decrypt(content: ByteArray): String? {
        if (!isKrc(content)) return null
        val encrypted = content.copyOfRange(magic.size, content.size)
        val clear = ByteArray(encrypted.size) { index ->
            (encrypted[index].toInt() xor xorKey[index % xorKey.size]).toByte()
        }
        return inflate(clear)
    }

    /**
     * Converts an encrypted KRC payload into Rhythm's word-by-word lyrics representation.
     * Returns null unless the decoded text contains genuine word timings.
     */
    fun decodeToLyrics(content: ByteArray): LyricsData? {
        val plain = decrypt(content) ?: return null
        val parsed = parse(plain)
        if (parsed.isEmpty() || !RhythmLyricsParser.hasWordTiming(parsed)) return null
        return toLyricsData(parsed)
    }

    fun toLyricsData(parsed: List<WordByWordLyricLine>): LyricsData {
        val wordByWord = RhythmLyricsParser.toWordByWordJson(parsed)
        return LyricsData(
            plainLyrics = RhythmLyricsParser.toPlainText(parsed),
            syncedLyrics = RhythmLyricsParser.toLRCFormat(parsed),
            wordByWordLyrics = wordByWord,
            source = "Kugou"
        )
    }

    private data class KrcLine(
        val start: Long,
        val end: Long,
        val words: List<WordByWordWord>
    )

    fun parse(krc: String): List<WordByWordLyricLine> {
        val lines = krc.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.toList()
        val parsedLines = ArrayList<KrcLine>()
        for (line in lines) {
            val match = linePattern.matchEntire(line) ?: continue
            val start = match.groupValues[1].toLongOrNull() ?: continue
            val duration = match.groupValues[2].toLongOrNull()?.coerceAtLeast(0L) ?: 0L
            val words = parseWords(match.groupValues[3], start)
            if (words.isNotEmpty()) {
                parsedLines += KrcLine(start, start + duration, words)
            }
        }
        if (parsedLines.isEmpty()) return emptyList()

        val translations = lineTranslations(krc, parsedLines)
        return parsedLines.mapIndexed { index, line ->
            val lineEnd = max(line.end, line.words.maxOf { it.endtime })
            WordByWordLyricLine(
                words = line.words,
                lineTimestamp = line.start,
                lineEndtime = max(line.start, lineEnd),
                translation = translations.getOrNull(index)
            )
        }.sortedBy { it.lineTimestamp }
    }

    private fun parseWords(content: String, lineStart: Long): List<WordByWordWord> {
        val tokens = wordPattern.findAll(content)
            .map { match ->
                Triple(
                    match.groupValues[1].toLongOrNull() ?: 0L,
                    match.groupValues[2].toLongOrNull() ?: 0L,
                    match.groupValues[4]
                )
            }
            .filter { it.third.isNotBlank() }
            .toList()

        if (tokens.isEmpty()) {
            val text = content.replace(Regex("""^\[\d+,\d+\]"""), "").trim()
            return if (text.isEmpty()) emptyList() else {
                listOf(WordByWordWord(text, false, lineStart, lineStart))
            }
        }

        val words = ArrayList<WordByWordWord>(tokens.size)
        var previousRaw = ""
        for ((offset, duration, raw) in tokens) {
            val text = raw.trim()
            if (text.isEmpty()) continue
            val start = lineStart + offset.coerceAtLeast(0L)
            val end = start + duration.coerceAtLeast(0L)
            val hasGap = previousRaw.lastOrNull()?.isWhitespace() == true ||
                raw.firstOrNull()?.isWhitespace() == true
            val isPart = words.isNotEmpty() && !hasGap
            words += WordByWordWord(text, isPart, start, end)
            previousRaw = raw
        }
        return words
    }

    private fun lineTranslations(krc: String, lines: List<KrcLine>): List<String?> {
        val encoded = krc.lineSequence()
            .map { it.trim() }
            .firstNotNullOfOrNull { line -> languagePattern.matchEntire(line)?.groupValues?.get(1) }
            ?: return emptyList()
        val candidates = runCatching { decodeTranslationCandidates(encoded) }.getOrDefault(emptyList())
        val candidate = candidates.firstOrNull { it.size == lines.size }
            ?: candidates.firstOrNull { it.size == lines.count { line -> line.words.any { word -> word.text.isNotBlank() } } }
            ?: candidates.firstOrNull()
            ?: return emptyList()

        return if (candidate.size == lines.size) {
            candidate.map { it.trim().takeIf { text -> text.isNotEmpty() } }
        } else {
            var translationIndex = 0
            lines.map { line ->
                if (line.words.any { it.text.isNotBlank() } && translationIndex < candidate.size) {
                    candidate[translationIndex++].trim()
                } else {
                    null
                }
            }.map { it?.takeIf { text -> text.isNotEmpty() } }
        }
    }

    private fun decodeTranslationCandidates(encoded: String): List<List<String>> {
        val json = JSONObject(String(Base64.getMimeDecoder().decode(encoded), Charsets.UTF_8))
        val content = json.optJSONArray("content") ?: return emptyList()
        val result = ArrayList<List<String>>()
        for (i in 0 until content.length()) {
            val item = content.optJSONObject(i) ?: continue
            if (item.optInt("type", -1) != 1) continue
            val lyricContent = item.optJSONArray("lyricContent") ?: continue
            val rows = ArrayList<String>(lyricContent.length())
            for (j in 0 until lyricContent.length()) {
                rows += translationText(lyricContent.opt(j))
            }
            if (rows.any { it.isNotBlank() }) result += rows
        }
        return result
    }

    private fun translationText(value: Any?): String = when (value) {
        is JSONArray -> if (value.length() == 0) "" else translationText(value.opt(0))
        is String -> value
        is JSONObject -> value.optString("text")
        else -> ""
    }

    private fun inflate(data: ByteArray): String? {
        val inflater = Inflater()
        return try {
            inflater.setInput(data)
            val out = ByteArrayOutputStream()
            val buffer = ByteArray(8 * 1024)
            while (!inflater.finished()) {
                val count = inflater.inflate(buffer)
                if (count > 0) {
                    if (out.size() + count > maxInflatedBytes) return null
                    out.write(buffer, 0, count)
                } else if (inflater.needsInput() || inflater.needsDictionary()) {
                    return null
                }
            }
            out.toByteArray().toString(Charsets.UTF_8).removePrefix("\uFEFF")
        } catch (_: Exception) {
            null
        } finally {
            inflater.end()
        }
    }
}
