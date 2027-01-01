// SPDX-License-Identifier: GPL-3.0-or-later
package chromahub.rhythm.app.infrastructure.service

import chromahub.rhythm.app.shared.data.model.LyricsData
import chromahub.rhythm.app.shared.presentation.components.lyrics.LyricsSyncEngine
import chromahub.rhythm.app.shared.presentation.components.lyrics.SyncLine
import chromahub.rhythm.app.util.LyricsDisplayPipeline
import chromahub.rhythm.app.util.LyricsDisplayRules
import chromahub.rhythm.app.util.LyricsParser
import chromahub.rhythm.app.util.RhythmLyricsParser
import chromahub.rhythm.app.util.WordByWordLyricLine
import chromahub.rhythm.app.util.WordByWordWord

internal object DesktopTimeline {
    fun parse(
        data: LyricsData,
        rules: LyricsDisplayRules = LyricsDisplayRules()
    ): List<SyncLine> {
        val rawWords = data.wordByWordLyrics?.let { RhythmLyricsParser.parseWordByWordLyrics(it) }.orEmpty()
        if (rawWords.isNotEmpty()) {
            val words = LyricsDisplayPipeline.filterWordByWordLines(rawWords, rules)
            return prepare(LyricsSyncEngine.fromWordByWord(words))
        }
        val lrc = data.syncedLyrics ?: return emptyList()
        if (LyricsParser.hasWordTimestamps(lrc)) {
            val enhanced = runCatching {
                LyricsParser.parseEnhancedLRC(lrc).map { line ->
                    WordByWordLyricLine(
                        line.words.map { WordByWordWord(it.text, it.isPart, it.timestamp, it.endtime) },
                        line.lineTimestamp, line.lineEndtime, line.background, line.voiceTag,
                        line.translation, line.romanization
                    )
                }
            }.getOrNull()
            if (!enhanced.isNullOrEmpty()) {
                val filtered = LyricsDisplayPipeline.filterWordByWordLines(enhanced, rules)
                return prepare(LyricsSyncEngine.fromWordByWord(filtered))
            }
        }
        val synced = LyricsDisplayPipeline.filterLyricLines(LyricsParser.parseLyrics(lrc), rules)
        return prepare(LyricsSyncEngine.fromSyncedLines(synced))
    }

    // Preserve authored boundaries. Only estimate the intervals missing from line-only LRC.
    fun prepare(lines: List<SyncLine>): List<SyncLine> {
        val ordered = lines.sortedBy { it.startMs }
        val main = ordered.groupBy { it.startMs }.values.map { group ->
            group[LyricsSyncEngine.resolveLineIndex(group, group.first().startMs)]
        }
        return main.mapIndexed { i, line ->
            val next = main.getOrNull(i + 1)?.startMs
            if (line.autoAligned) {
                val limit = line.startMs + 8000
                val end = if (line.endIsImplicit || line.endMs <= line.startMs + 40) {
                    minOf(next ?: (line.startMs + 4000), limit)
                } else minOf(line.endMs, next ?: limit, limit)
                line.copy(index = i, endMs = end,
                    words = LyricsSyncEngine.autoAlignWords(line.text, line.startMs, end))
            } else {
                val repaired = line.words.mapIndexed { j, word ->
                    val boundary = line.words.getOrNull(j + 1)?.startMs ?: next ?: line.endMs
                    if (word.durationMs <= 40 && boundary > word.startMs + 40) {
                        word.copy(endMs = minOf(boundary, word.startMs + 1500))
                    } else word
                }
                line.copy(index = i, words = repaired)
            }
        }
    }

    // Fractional UTF-16 offset for a sweep across the active word, including pauses.
    fun cursor(line: SyncLine, position: Long): Float {
        val index = LyricsSyncEngine.resolveWordIndex(line.words, position)
        val word = line.words.getOrNull(index) ?: return 0f
        val fraction = LyricsSyncEngine.wordFill(word, position)
        return word.startChar + (word.endChar - word.startChar) * fraction
    }
}
