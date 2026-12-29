package chromahub.rhythm.app.network

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import chromahub.rhythm.app.shared.data.model.LyricsApiPriority
import chromahub.rhythm.app.util.RhythmLyricsParser

class ManualLyricsTest {
    @Test fun sourceOrderPreservesSavedChoicesAndIncludesAllFourExactlyOnce() {
        assertEquals("LYRICALLY_FIRST", LyricsApiPriority.fromOrdinal(0).name)
        assertEquals("LRCLIB_FIRST", LyricsApiPriority.fromOrdinal(1).name)
        assertEquals("BETTERLYRICS_FIRST", LyricsApiPriority.fromOrdinal(2).name)
        for (first in LyricsApiPriority.entries) {
            assertEquals(first, first.ordered().first())
            assertEquals(4, first.ordered().size)
            assertEquals(LyricsApiPriority.entries.toSet(), first.ordered().toSet())
        }
    }

    @Test fun enhancedTimingSurvivesPreviewSerialization() {
        val rows = RhythmLyricsParser.parseEnhancedLRCtoWordByWord(
            "[00:01.00]<00:01.00>A<00:01.22>B<00:01.90>C<00:02.00>\n[00:03.00]End"
        )
        val restored = RhythmLyricsParser.parseWordByWordLyrics(RhythmLyricsParser.toWordByWordJson(rows))
        assertTrue(RhythmLyricsParser.hasWordTiming(restored))
        assertEquals(1220L, restored.first().words[1].timestamp)
    }

    @Test fun kugouSeparatesArtistFromTitle() {
        assertEquals("甲 - 曲名", ManualLyrics.kugouKeyword(" 曲名 ", "甲 "))
        assertEquals("甲、乙 - 曲名", ManualLyrics.kugouKeyword("曲名", "甲 & 乙"))
    }

    @Test fun kugouAcceptsMediaStoreArtistSeparators() {
        assertEquals("甲、乙 - 曲名", ManualLyrics.kugouKeyword("曲名", "甲; 乙"))
        assertEquals("甲、乙 - 曲名", ManualLyrics.kugouKeyword("曲名", "甲 ； 乙"))
    }

    @Test fun rankPrefersMatchingArtistAndDuration() {
        val hit = LyricMatch("1", "曲名", "甲", 164000)
        fun score(item: LyricMatch) = item.score("曲名", "甲", 160000)
        assertTrue(score(hit) > score(hit.copy(artist = "乙")))
        assertTrue(score(hit) > score(hit.copy(durationMs = 164001)))
        assertTrue(score(hit) > score(hit.copy(durationMs = 0)))
        assertTrue(score(hit) > score(hit.copy(title = "现场版")))
    }
}
