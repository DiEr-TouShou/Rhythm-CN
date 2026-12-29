package chromahub.rhythm.app.network

import chromahub.rhythm.app.util.RhythmLyricsParser
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.Base64
import java.util.zip.Deflater

class KugouKrcTest {
    private val key = intArrayOf(
        0x40, 0x47, 0x61, 0x77, 0x5E, 0x32, 0x74, 0x47,
        0x51, 0x36, 0x31, 0x2D, 0xCE, 0xD2, 0x6E, 0x69
    )

    private fun sampleKrc(): String {
        val language = JSONObject()
            .put("content", JSONArray().put(
                JSONObject()
                    .put("type", 1)
                    .put("lyricContent", JSONArray().put(JSONArray().put("你好")).put(JSONArray().put("下一句")))
            ))
            .toString()
        val encoded = Base64.getEncoder().encodeToString(language.toByteArray(Charsets.UTF_8))
        return listOf(
            "[id:\$00000000]",
            "[ti:test]",
            "[language:$encoded]",
            "[1000,2000]<0,500,0>你<500,500,0>好 <1000,500,0>world<1500,500,0>",
            "[4000,1000]<0,1000,0>下一句"
        ).joinToString("\n")
    }

    private fun encrypted(krc: String): ByteArray {
        val input = krc.toByteArray(Charsets.UTF_8)
        val deflater = Deflater()
        deflater.setInput(input)
        deflater.finish()
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(1024)
        while (!deflater.finished()) {
            val count = deflater.deflate(buffer)
            if (count > 0) out.write(buffer, 0, count)
        }
        deflater.end()
        val compressed = out.toByteArray()
        val result = ByteArray(4 + compressed.size)
        "krc1".toByteArray(Charsets.US_ASCII).copyInto(result, 0)
        compressed.forEachIndexed { index, byte ->
            result[4 + index] = (byte.toInt() xor key[index % key.size]).toByte()
        }
        return result
    }

    @Test
    fun parsesKrcCharacterTimingsAndSpacing() {
        val lines = KugouKrc.parse(sampleKrc())
        assertEquals(2, lines.size)
        val words = lines.first().words
        assertEquals(listOf("你", "好", "world"), words.map { it.text })
        assertEquals(listOf(1000L, 1500L, 2000L), words.map { it.timestamp })
        assertEquals(listOf(1500L, 2000L, 2500L), words.map { it.endtime })
        assertFalse(words[0].isPart)
        assertTrue(words[1].isPart)
        assertFalse(words[2].isPart)
        assertEquals("你好 world", RhythmLyricsParser.parseWordByWordLyrics(
            RhythmLyricsParser.toWordByWordJson(lines)
        ).first().words.let { chromahub.rhythm.app.util.WordByWordLyricsPolicy.formatLineText(it) })
    }

    @Test
    fun keepsKrcTranslationForItsLine() {
        val lines = KugouKrc.parse(sampleKrc())
        assertEquals("你好", lines[0].translation)
        assertEquals("下一句", lines[1].translation)
    }

    @Test
    fun decryptsKrcAndEmitsWordByWordLyricsData() {
        val encrypted = encrypted(sampleKrc())
        assertTrue(KugouKrc.isKrc(encrypted))
        assertEquals(sampleKrc(), KugouKrc.decrypt(encrypted))

        val data = KugouKrc.decodeToLyrics(encrypted)
        assertNotNull(data)
        assertTrue(data!!.hasWordByWordLyrics())
        val parsed = RhythmLyricsParser.parseWordByWordLyrics(data.wordByWordLyrics!!)
        assertTrue(RhythmLyricsParser.hasWordTiming(parsed))
        assertEquals(2000L, parsed.first().words[2].timestamp)
    }

    @Test
    fun rejectsLineOnlyAndMalformedKrc() {
        val lineOnly = "[1000,2000]<0,2000,0>整句\n[4000,1000]<0,1000,0>第二句"
        assertNull(KugouKrc.decodeToLyrics(encrypted(lineOnly)))
        assertNull(KugouKrc.decrypt("not-krc".toByteArray()))
        assertNull(KugouKrc.decrypt(byteArrayOf(0x6B, 0x72, 0x63, 0x31, 0x00)))
        assertTrue(KugouKrc.parse("not KRC") .isEmpty())
    }
}
