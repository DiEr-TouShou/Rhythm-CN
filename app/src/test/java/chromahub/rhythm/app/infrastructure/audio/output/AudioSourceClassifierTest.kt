/*
 * SPDX-FileCopyrightText: 2024-2026 Anjishnu Nandi <https://github.com/cromaguy>
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package chromahub.rhythm.app.infrastructure.audio.output

import chromahub.rhythm.app.util.AudioHeaderInspector
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AudioSourceClassifierTest {

    @Test
    fun codecAndMimeClassificationDoesNotAssumeUnknownLossless() {
        assertTrue(AudioSourceClassifier.isLossless("audio/flac", "flac", "song.flac"))
        assertTrue(AudioSourceClassifier.isLossless("application/octet-stream", "alac", "song.m4a"))
        assertFalse(AudioSourceClassifier.isLossless("audio/mpeg", "mp3", "song.mp3"))
        assertFalse(AudioSourceClassifier.isLossless("audio/mp4a-latm", "aac", "song.m4a"))
        assertFalse(AudioSourceClassifier.isLossless(null, "codec.unknown", "song.bin"))
        assertFalse(AudioSourceClassifier.isLossless(null, "opus", "song.opus"))
    }

    @Test
    fun dsdIsDetectedFromMimeCodecOrPath() {
        assertTrue(AudioSourceClassifier.isDsd("audio/x-dsd", "pcm_s16le", "song.flac"))
        assertTrue(AudioSourceClassifier.isDsd(null, "dsd_lsbf", "song.flac"))
        assertTrue(AudioSourceClassifier.isDsd(null, null, "song.DSF"))
        assertFalse(AudioSourceClassifier.isDsd("audio/flac", "flac", "song.flac"))
    }

    @Test
    fun containerHeaderFeedsSourceFactsIncludingFloatFlag() {
        // Minimal IEEE float WAV: RIFF/WAVE/fmt (formatTag=3, stereo, 48 kHz, 32-bit).
        val wav = ByteArray(44)
        "RIFF".toByteArray().copyInto(wav, 0)
        "WAVE".toByteArray().copyInto(wav, 8)
        "fmt ".toByteArray().copyInto(wav, 12)
        wav[16] = 16
        wav[20] = 3
        wav[22] = 2
        wav[24] = 0x80.toByte()
        wav[25] = 0xBB.toByte()
        wav[34] = 32
        val header = AudioHeaderInspector.inspectBytes(wav)!!
        val summary = AudioSourceClassifier.fromInspectedHeader(
            mimeType = "audio/wav",
            codecName = "pcm_f32le",
            filePath = "song.wav",
            headerCodec = header.codec,
            headerIsLossless = header.isLossless,
            sampleRateHz = header.sampleRateHz,
            bitDepth = header.bitDepth,
            channelCount = header.channelCount,
            headerIsFloat = header.isFloat
        )!!
        assertEquals(AudioEncoding.FLOAT, summary.encoding)
        assertTrue(summary.isLossless)
        assertFalse(summary.isEligibleForBitPerfectPcm())
    }

    @Test
    fun inspectedPcmWithoutHeaderFactsFailsClosedWithUnknownDepth() {
        val unverified = AudioSourceClassifier.summarizeUnverifiedPcm(
            mimeType = "audio/flac",
            codecName = "flac",
            filePath = "song.flac",
            sampleRateHz = 96_000,
            channelCount = 2
        )!!
        assertEquals(AudioEncoding.UNKNOWN, unverified.encoding)
        assertEquals(0, unverified.bitDepth)
        assertFalse(unverified.isEligibleForBitPerfectPcm())
    }

    @Test
    fun invalidSummaryInputsReturnNull() {
        assertNull(AudioSourceClassifier.summarize("audio/flac", "flac", "x", 0, 2, AudioEncoding.PCM_16BIT))
        assertNull(AudioSourceClassifier.summarize("audio/flac", "flac", "x", 44_100, 0, AudioEncoding.PCM_16BIT))
        assertNull(AudioSourceClassifier.summarize("audio/flac", "flac", "x", 44_100, 2, AudioEncoding.UNKNOWN))
        assertNull(AudioSourceClassifier.summarizeUnverifiedPcm("audio/flac", "flac", "x", 0, 2))
    }
}
