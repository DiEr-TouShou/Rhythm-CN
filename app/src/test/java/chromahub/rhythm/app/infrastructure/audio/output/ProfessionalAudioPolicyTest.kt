/*
 * SPDX-FileCopyrightText: 2024-2026 Anjishnu Nandi <https://github.com/cromaguy>
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package chromahub.rhythm.app.infrastructure.audio.output

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ProfessionalAudioPolicyTest {

    private fun source(
        rate: Int = 44_100,
        depth: Int = 16,
        encoding: AudioEncoding = AudioEncoding.PCM_16BIT,
        channels: Int = 2,
        lossless: Boolean = true,
        dsd: Boolean = false
    ) = AudioFormatSummary(
        codec = "FLAC",
        sampleRateHz = rate,
        bitDepth = depth,
        channelCount = channels,
        encoding = encoding,
        isDsd = dsd,
        isLossless = lossless
    )

    private fun profile(
        rate: Int = 44_100,
        depth: Int = 16,
        encoding: AudioEncoding = AudioEncoding.PCM_16BIT,
        channels: Int = 2,
        bitPerfect: Boolean = true
    ) = AudioMixerProfile(rate, channels, encoding, bitPerfect)

    @Test
    fun strictModeBypassesEveryDspLayerAndNonStrictRestoresThem() {
        assertTrue(ProfessionalAudioPolicy.isStrictMode(AudioOutputMode.USB_BIT_PERFECT))
        assertFalse(ProfessionalAudioPolicy.isStrictMode(AudioOutputMode.SYSTEM_DEFAULT))
        assertEquals(DspFeature.entries.toSet(), ProfessionalAudioPolicy.activeBypasses(AudioOutputMode.USB_BIT_PERFECT))
        assertTrue(ProfessionalAudioPolicy.activeBypasses(AudioOutputMode.SYSTEM_DEFAULT).isEmpty())
        assertFalse(ProfessionalAudioPolicy.isFeatureEffective(DspFeature.EQUALIZER, AudioOutputMode.USB_BIT_PERFECT, true))
        assertTrue(ProfessionalAudioPolicy.isFeatureEffective(DspFeature.EQUALIZER, AudioOutputMode.SYSTEM_DEFAULT, true))
    }

    @Test
    fun losslessWideningIsLimitedToIntegerContainers() {
        assertTrue(ProfessionalAudioPolicy.canWidenLosslessly(AudioEncoding.PCM_16BIT, AudioEncoding.PCM_24BIT))
        assertTrue(ProfessionalAudioPolicy.canWidenLosslessly(AudioEncoding.PCM_24BIT, AudioEncoding.PCM_32BIT))
        assertFalse(ProfessionalAudioPolicy.canWidenLosslessly(AudioEncoding.PCM_24BIT, AudioEncoding.PCM_16BIT))
        assertFalse(ProfessionalAudioPolicy.canWidenLosslessly(AudioEncoding.FLOAT, AudioEncoding.PCM_24BIT))
        assertFalse(ProfessionalAudioPolicy.canWidenLosslessly(AudioEncoding.PCM_24BIT, AudioEncoding.FLOAT))
        assertFalse(ProfessionalAudioPolicy.canWidenLosslessly(AudioEncoding.PCM_24BIT, AudioEncoding.PCM_24BIT))
        assertFalse(ProfessionalAudioPolicy.isLosslessEncodingMatch(AudioEncoding.FLOAT, AudioEncoding.PCM_24BIT))
    }

    @Test
    fun profileSelectionPrefersExactEncodingThenLosslessWidening() {
        val src = source(rate = 48_000, depth = 16, encoding = AudioEncoding.PCM_16BIT)
        val offered = listOf(
            profile(rate = 48_000, encoding = AudioEncoding.PCM_24BIT),
            profile(rate = 48_000, encoding = AudioEncoding.PCM_16BIT),
            profile(rate = 48_000, encoding = AudioEncoding.FLOAT)
        )
        assertEquals(AudioEncoding.PCM_16BIT, ProfessionalAudioPolicy.selectMatchingProfile(src, offered)?.encoding)

        val widened = ProfessionalAudioPolicy.selectMatchingProfile(
            src,
            listOf(profile(rate = 48_000, encoding = AudioEncoding.PCM_24BIT))
        )
        assertEquals(AudioEncoding.PCM_24BIT, widened?.encoding)
    }

    @Test
    fun profileSelectionRejectsWrongRateChannelLossyDsdAndNonBitPerfectProfiles() {
        assertNull(ProfessionalAudioPolicy.selectMatchingProfile(
            source(rate = 48_000),
            listOf(profile(rate = 44_100))
        ))
        assertNull(ProfessionalAudioPolicy.selectMatchingProfile(
            source(channels = 2),
            listOf(profile(channels = 1))
        ))
        assertNull(ProfessionalAudioPolicy.selectMatchingProfile(
            source(lossless = false),
            listOf(profile())
        ))
        assertNull(ProfessionalAudioPolicy.selectMatchingProfile(
            source(depth = 1, encoding = AudioEncoding.UNKNOWN, dsd = true),
            listOf(profile(rate = 2_822_400))
        ))
        assertNull(ProfessionalAudioPolicy.selectMatchingProfile(
            source(),
            listOf(profile(bitPerfect = false))
        ))
    }

    @Test
    fun noMatchDiagnosticsPickTheMostSpecificCause() {
        val src = source(rate = 48_000)
        assertEquals(
            FallbackReason.NO_MATCHING_MIXER_PROFILE,
            ProfessionalAudioPolicy.diagnoseNoMatch(src, emptyList())
        )
        assertEquals(
            FallbackReason.NO_MATCHING_MIXER_PROFILE,
            ProfessionalAudioPolicy.diagnoseNoMatch(src, listOf(profile(rate = 48_000, bitPerfect = false)))
        )
        assertEquals(
            FallbackReason.SAMPLE_RATE_NOT_SUPPORTED,
            ProfessionalAudioPolicy.diagnoseNoMatch(src, listOf(profile(rate = 44_100)))
        )
        assertEquals(
            FallbackReason.CHANNELS_NOT_SUPPORTED,
            ProfessionalAudioPolicy.diagnoseNoMatch(src, listOf(profile(rate = 48_000, channels = 1)))
        )
        assertEquals(
            FallbackReason.ENCODING_NOT_SUPPORTED,
            ProfessionalAudioPolicy.diagnoseNoMatch(src, listOf(profile(rate = 48_000, encoding = AudioEncoding.FLOAT)))
        )
        assertEquals(
            FallbackReason.DSD_TO_PCM,
            ProfessionalAudioPolicy.diagnoseNoMatch(source(depth = 1, encoding = AudioEncoding.UNKNOWN, dsd = true), emptyList())
        )
    }

    @Test
    fun bitPerfectClaimNeedsMatchingRequestAndAcceptedProfileWithoutFallback() {
        val source = source(rate = 48_000, depth = 16)
        val accepted = profile(rate = 48_000, encoding = AudioEncoding.PCM_24BIT).toFormatSummary()
        val valid = AudioOutputState(
            mode = AudioOutputMode.USB_BIT_PERFECT,
            readiness = BitPerfectReadiness.PROFILE_REQUESTED,
            sourceFormat = source,
            requestedProfile = accepted,
            acceptedProfile = accepted,
            effectiveOutput = accepted,
            activeBypasses = ProfessionalAudioPolicy.activeBypasses(AudioOutputMode.USB_BIT_PERFECT),
            fallbackReason = FallbackReason.NONE
        )
        assertTrue(ProfessionalAudioPolicy.isBitPerfectProfileAccepted(valid))
        assertTrue(ProfessionalAudioPolicy.isBitPerfectClaimAllowed(valid))

        assertFalse(ProfessionalAudioPolicy.isBitPerfectProfileAccepted(
            valid.copy(requestedProfile = profile(rate = 48_000, encoding = AudioEncoding.PCM_32BIT).toFormatSummary())
        ))
        assertFalse(ProfessionalAudioPolicy.isBitPerfectProfileAccepted(
            valid.copy(fallbackReason = FallbackReason.SINK_CONFIGURATION_FAILED)
        ))
        assertFalse(ProfessionalAudioPolicy.isBitPerfectProfileAccepted(
            valid.copy(dsdConvertedToPcm = true)
        ))
        assertFalse(ProfessionalAudioPolicy.isBitPerfectProfileAccepted(
            valid.copy(acceptedProfile = valid.acceptedProfile?.copy(bitDepth = 16))
        ))
    }
}
