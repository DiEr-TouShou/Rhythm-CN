package chromahub.rhythm.app.infrastructure.service

import chromahub.rhythm.app.shared.presentation.components.lyrics.LyricsSyncEngine
import chromahub.rhythm.app.util.LyricLine
import chromahub.rhythm.app.util.WordByWordLyricLine
import chromahub.rhythm.app.util.WordByWordWord
import org.junit.Assert.*
import org.junit.Test

class DesktopTimelineTest {
    @Test fun preservesGapsAndRewinds() {
        val line = WordByWordLyricLine(listOf(
            WordByWordWord("春", false, 1000, 1500),
            WordByWordWord("天", true, 2000, 2500)
        ), 1000, 2500)
        val timeline = DesktopTimeline.prepare(LyricsSyncEngine.fromWordByWord(listOf(line)))
        val first = timeline.single()
        assertEquals("春天", first.text)
        assertEquals(1f, DesktopTimeline.cursor(first, 1800))
        assertEquals(1.5f, DesktopTimeline.cursor(first, 2250))
        assertEquals(0.5f, DesktopTimeline.cursor(first, 1250))
        assertEquals(-1, LyricsSyncEngine.resolveLineIndex(timeline, 999))
    }

    @Test fun ordinaryLrcUsesNextTimestampAndHandlesRepeatedText() {
        val lines = DesktopTimeline.prepare(LyricsSyncEngine.fromSyncedLines(listOf(
            LyricLine(5000, "测试"), LyricLine(1000, "测试")
        )))
        assertEquals(2, lines.first().words.size)
        assertEquals(5000L, lines.first().endMs)
        assertEquals(1, LyricsSyncEngine.resolveLineIndex(lines, 5000))
        assertEquals(0, LyricsSyncEngine.resolveLineIndex(lines, 4999))
        assertEquals(0f, DesktopTimeline.cursor(lines[1], 5000))
    }
}
