package chromahub.rhythm.app.infrastructure.audio.cue

import java.io.ByteArrayInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.Charset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CueWaveHeaderTest {

    @Test
    fun probeFindsPcmDataAfterArbitraryChunks() {
        val wav = buildWav(
            formatTag = 1,
            channels = 2,
            sampleRate = 44_100,
            bitsPerSample = 16,
            dataFrames = 3,
            extraBeforeFmt = true
        )
        val info = CueWaveHeader.probe(ByteArrayInputStream(wav), wav.size.toLong())
        assertNotNull(info)
        info!!
        assertEquals(56L, info.dataOffset)
        assertEquals(3 * 2352L, info.dataLength)
        assertEquals(3L, info.totalFrames)
        assertEquals(44_100, info.sampleRate)
        assertEquals(2, info.channels)
        assertEquals(16, info.bitsPerSample)
    }

    @Test
    fun probeRejectsNonCdCompatibleWave() {
        val wav = buildWav(
            formatTag = 1,
            channels = 1,
            sampleRate = 48_000,
            bitsPerSample = 16,
            dataFrames = 2,
            extraBeforeFmt = false
        )
        assertNull(CueWaveHeader.probe(ByteArrayInputStream(wav), wav.size.toLong()))
    }

    @Test
    fun probeTruncatesDataChunkToActualFileSize() {
        val full = buildWav(1, 2, 44_100, 16, 4, extraBeforeFmt = false)
        val truncated = full.copyOf(44 + 2352 * 2 + 100)
        val info = CueWaveHeader.probe(ByteArrayInputStream(truncated), truncated.size.toLong())
        assertNotNull(info)
        assertEquals(2L, info!!.totalFrames)
    }

    @Test
    fun parserDecodesGbkCueAndWaveFileType() {
        val text = listOf(
            "REM GENRE POP",
            "REM DATE 1995",
            "PERFORMER \"罗大佑&OK男女合唱团\"",
            "TITLE \"再会吧！素兰\"",
            "FILE \"再会吧！素兰.wav\" WAVE",
            "  TRACK 01 AUDIO",
            "    TITLE \"再会吧！素兰\"",
            "    INDEX 01 00:00:00",
            "  TRACK 02 AUDIO",
            "    INDEX 00 05:14:22",
            "    TITLE \"苦海遇情郎\"",
            "    INDEX 01 05:16:65"
        ).joinToString("\r\n")
        val bytes = text.toByteArray(Charset.forName("GB18030"))
        val sheet = CueParser.parse(bytes)
        assertNotNull(sheet)
        sheet!!
        assertEquals("罗大佑&OK男女合唱团", sheet.performer)
        assertEquals("再会吧！素兰", sheet.title)
        assertEquals(2, sheet.tracks.size)
        assertEquals("WAVE", sheet.tracks[0].fileType)
        // Album-level PERFORMER before the first TRACK is inherited by the scanner;
        // the parser keeps the track override empty so a track can be distinguished.
        assertNull(sheet.tracks[0].performer)
        assertEquals("再会吧！素兰", sheet.tracks[0].title)
        // INDEX 00 is a pregap marker; INDEX 01 is the audible track start.
        assertEquals(5L * 60L * 75L + 16L * 75L + 65L, sheet.tracks[1].index01Frames)
        assertTrue(CueParser.parse("FILE \"x.wav\" WAVE\n TRACK 01 AUDIO\n  INDEX 01 00:00:00")!!.tracks.isNotEmpty())
    }

    private fun buildWav(
        formatTag: Int,
        channels: Int,
        sampleRate: Int,
        bitsPerSample: Int,
        dataFrames: Int,
        extraBeforeFmt: Boolean
    ): ByteArray {
        val blockAlign = channels * (bitsPerSample / 8)
        val dataSize = dataFrames * 2352
        val extra = if (extraBeforeFmt) 12 else 0
        val total = 12 + extra + 8 + 16 + 8 + dataSize
        val buffer = ByteBuffer.allocate(total).order(ByteOrder.LITTLE_ENDIAN)
        buffer.put("RIFF".toByteArray(Charsets.US_ASCII))
        buffer.putInt(total - 8)
        buffer.put("WAVE".toByteArray(Charsets.US_ASCII))
        if (extraBeforeFmt) {
            buffer.put("JUNK".toByteArray(Charsets.US_ASCII))
            buffer.putInt(3) // odd chunk size, followed by one pad byte
            buffer.put(byteArrayOf(1, 2, 3, 0))
        }
        buffer.put("fmt ".toByteArray(Charsets.US_ASCII))
        buffer.putInt(16)
        buffer.putShort(formatTag.toShort())
        buffer.putShort(channels.toShort())
        buffer.putInt(sampleRate)
        buffer.putInt(sampleRate * blockAlign)
        buffer.putShort(blockAlign.toShort())
        buffer.putShort(bitsPerSample.toShort())
        buffer.put("data".toByteArray(Charsets.US_ASCII))
        buffer.putInt(dataSize)
        buffer.put(ByteArray(dataSize))
        return buffer.array()
    }
}
