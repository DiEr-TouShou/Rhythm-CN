/*
 * SPDX-FileCopyrightText: 2024-2026 Anjishnu Nandi <https://github.com/cromaguy>
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package chromahub.rhythm.app.infrastructure.audio.output

/**
 * Pure policy shared by the playback engine, providers and settings UI.
 *
 * Strict mode (`USB_BIT_PERFECT`) bypasses all processing even when the platform falls back to a
 * normal output. This is deliberate: a DAC disconnect must not silently re-enable EQ or gain.
 * Saved user preferences are never rewritten; switching back to a standard mode restores them.
 */
object ProfessionalAudioPolicy {
    const val BIT_PERFECT_MIXER_MIN_API = 34

    val STRICT_BYPASSES: Set<DspFeature> = DspFeature.entries.toSet()

    fun isStrictMode(mode: AudioOutputMode): Boolean = mode == AudioOutputMode.USB_BIT_PERFECT

    /** Additional runtime flags (offload, sample-rate cap, etc.) are bypassed in strict mode too. */
    fun activeBypasses(mode: AudioOutputMode): Set<DspFeature> =
        if (isStrictMode(mode)) STRICT_BYPASSES else emptySet()

    fun shouldBypass(feature: DspFeature, mode: AudioOutputMode): Boolean =
        feature in activeBypasses(mode)

    /** Combines a saved preference with the effective policy; the preference itself is untouched. */
    fun isFeatureEffective(feature: DspFeature, mode: AudioOutputMode, requestedByUser: Boolean): Boolean =
        requestedByUser && !shouldBypass(feature, mode)

    fun supportsBitPerfectMixer(sdkInt: Int): Boolean = sdkInt >= BIT_PERFECT_MIXER_MIN_API

    /**
     * Whether the strict mixer may be requested for this input. It never requests for lossy, DSD,
     * float, monaural, or multi-channel sources.
     */
    fun canRequestBitPerfectProfile(
        mode: AudioOutputMode,
        sdkInt: Int,
        usbPresent: Boolean,
        source: AudioFormatSummary?
    ): Boolean = isStrictMode(mode) &&
        supportsBitPerfectMixer(sdkInt) &&
        usbPresent &&
        source != null &&
        source.isEligibleForBitPerfectPcm()

    /** Integer container widening only; float conversion is explicitly not lossless. */
    fun canWidenLosslessly(source: AudioEncoding, target: AudioEncoding): Boolean = when (source) {
        AudioEncoding.PCM_8BIT -> target == AudioEncoding.PCM_16BIT || target == AudioEncoding.PCM_24BIT || target == AudioEncoding.PCM_32BIT
        AudioEncoding.PCM_16BIT -> target == AudioEncoding.PCM_24BIT || target == AudioEncoding.PCM_32BIT
        AudioEncoding.PCM_24BIT -> target == AudioEncoding.PCM_32BIT
        else -> false
    }

    /** Returns true only for an exact integer encoding or an explicitly lossless integer widening. */
    fun isLosslessEncodingMatch(source: AudioEncoding, target: AudioEncoding): Boolean =
        source.isInteger && target.isInteger && (source == target || canWidenLosslessly(source, target))

    private fun rankFor(source: AudioEncoding, target: AudioEncoding): Int = when {
        target == source -> 0
        target == AudioEncoding.PCM_24BIT -> 1
        target == AudioEncoding.PCM_32BIT -> 2
        else -> 3
    }

    /**
     * Selects the best offered bit-perfect mixer profile at exact rate/channel count, with exact
     * encoding preferred and only lossless integer widening as a fallback.
     */
    fun selectMatchingProfile(
        source: AudioFormatSummary,
        offered: List<AudioMixerProfile>
    ): AudioMixerProfile? {
        if (!source.isEligibleForBitPerfectPcm()) return null
        return offered
            .asSequence()
            .filter {
                it.bitPerfect &&
                    it.sampleRateHz == source.sampleRateHz &&
                    it.channelCount == source.channelCount &&
                    isLosslessEncodingMatch(source.encoding, it.encoding)
            }
            .sortedWith(compareBy<AudioMixerProfile> { rankFor(source.encoding, it.encoding) })
            .firstOrNull()
    }

    fun diagnoseNoMatch(
        source: AudioFormatSummary,
        offered: List<AudioMixerProfile>
    ): FallbackReason {
        if (source.isDsd) return FallbackReason.DSD_TO_PCM
        if (source.channelCount != 2) return FallbackReason.CHANNELS_NOT_SUPPORTED
        if (!source.isLossless) return FallbackReason.ENCODING_NOT_SUPPORTED
        if (!source.encoding.isInteger) return FallbackReason.ENCODING_NOT_SUPPORTED
        if (source.sampleRateHz <= 0) return FallbackReason.SAMPLE_RATE_NOT_SUPPORTED
        val perfect = offered.filter { it.bitPerfect }
        if (perfect.isEmpty()) return FallbackReason.NO_MATCHING_MIXER_PROFILE
        if (perfect.none { it.sampleRateHz == source.sampleRateHz }) return FallbackReason.SAMPLE_RATE_NOT_SUPPORTED
        if (perfect.none { it.channelCount == source.channelCount }) return FallbackReason.CHANNELS_NOT_SUPPORTED
        if (perfect.none { isLosslessEncodingMatch(source.encoding, it.encoding) }) return FallbackReason.ENCODING_NOT_SUPPORTED
        return FallbackReason.NO_MATCHING_MIXER_PROFILE
    }

    /**
     * A UI "bit-perfect profile active" report may only be shown when the system accepted an exact
     * lossless profile, with no DSD conversion or fallback. It is still a system report: V1 cannot
     * prove bit identity end to end without a DAC loopback.
     */
    fun isBitPerfectProfileAccepted(state: AudioOutputState): Boolean {
        val source = state.sourceFormat ?: return false
        val accepted = state.acceptedProfile ?: return false
        return state.mode == AudioOutputMode.USB_BIT_PERFECT &&
            state.readiness == BitPerfectReadiness.PROFILE_REQUESTED &&
            state.requestedProfile == accepted &&
            accepted.sampleRateHz > 0 &&
            accepted.channelCount > 0 &&
            accepted.bitDepth > 0 &&
            accepted.bitDepth == accepted.encoding.bitDepth &&
            accepted.sampleRateHz == source.sampleRateHz &&
            accepted.channelCount == source.channelCount &&
            isLosslessEncodingMatch(source.encoding, accepted.encoding) &&
            source.isEligibleForBitPerfectPcm() &&
            state.fallbackReason == FallbackReason.NONE &&
            !state.dsdConvertedToPcm
    }

    /** Legacy-facing label helper. Never claims direct DAC access or end-to-end verification. */
    fun isBitPerfectClaimAllowed(state: AudioOutputState): Boolean = isBitPerfectProfileAccepted(state)
}
