// SPDX-License-Identifier: GPL-3.0-or-later
package chromahub.rhythm.app.util

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LyricsDisplayPipelineReadingTest {
    @Test
    fun generatedReadingIsShownForJapaneseLinesWithKanji() {
        val rules = LyricsDisplayRules(japaneseReadingMode = JapaneseReadingMode.ROMAJI)

        assertTrue(
            LyricsDisplayPipeline.shouldShowRomanization(
                text = "夢見ておやすみ",
                romanization = "yumemite oyasumi",
                showRomanization = false,
                rules = rules
            )
        )
    }

    @Test
    fun romanizationIsNotForcedForChineseLines() {
        val rules = LyricsDisplayRules(japaneseReadingMode = JapaneseReadingMode.ROMAJI)

        assertFalse(
            LyricsDisplayPipeline.shouldShowRomanization(
                text = "万里河山千代人物",
                romanization = "wan li he shan qian dai ren wu",
                showRomanization = false,
                rules = rules
            )
        )
    }
}
