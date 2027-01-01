// SPDX-License-Identifier: GPL-3.0-or-later
package chromahub.rhythm.app.util

import org.junit.Assert.assertEquals
import org.junit.Test

class JapaneseReadingTest {

    @Test
    fun romaji_usesWordSpacesAndKeepsAuxiliaryVerbsAttached() {
        assertEquals(
            "hora nagai maegami de mae ga mienee",
            JapaneseReading.generateReading("ほら長い前髪で前が見えねえ", JapaneseReadingMode.ROMAJI)
        )
        assertEquals(
            "itsumo doori no toori hitori",
            JapaneseReading.generateReading("いつもどおりの通り独り", JapaneseReadingMode.ROMAJI)
        )
        assertEquals(
            "yumemite oyasumi",
            JapaneseReading.generateReading("夢見ておやすみ", JapaneseReadingMode.ROMAJI)
        )
        assertEquals(
            "aisaretainara sou iou ze",
            JapaneseReading.generateReading("愛されたいならそう言おうぜ", JapaneseReadingMode.ROMAJI)
        )
    }

    @Test
    fun romaji_keepsGeminateAndLongVowelAcrossTokenBoundaries() {
        assertEquals(
            "surihette nokoru suppai budou",
            JapaneseReading.generateReading("すり減って残る酸っぱい葡萄", JapaneseReadingMode.ROMAJI)
        )
        assertEquals(
            "waratchimau ne patto wakitatte",
            JapaneseReading.generateReading("笑っちまうねパッと沸き立って", JapaneseReadingMode.ROMAJI)
        )
    }

    @Test
    fun romaji_separatesParticlesButKeepsQuotedReadingsTogether() {
        assertEquals(
            "mou doko ni mo ikeyashinai noni",
            JapaneseReading.generateReading("もうどこにも行けやしないのに", JapaneseReadingMode.ROMAJI)
        )
        assertEquals(
            "LOSER- yonetsu genshi (yonezu kenshi)",
            JapaneseReading.generateReading(
                "LOSER - 米津玄師 (よねづ けんし)",
                JapaneseReadingMode.ROMAJI
            )
        )
    }

    @Test
    fun hiraganaOutputStaysUnspaced() {
        assertEquals(
            "ほらながいまえがみでまえがみえねえ",
            JapaneseReading.generateReading(
                "ほら長い前髪で前が見えねえ",
                JapaneseReadingMode.HIRAGANA
            )
        )
    }
}
