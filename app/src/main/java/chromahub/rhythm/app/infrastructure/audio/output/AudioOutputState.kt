/*
 * SPDX-FileCopyrightText: 2024-2026 Anjishnu Nandi <https://github.com/cromaguy>
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package chromahub.rhythm.app.infrastructure.audio.output

/** PCM encodings used by the output control plane. Media3 constants are stable ABI values. */
enum class AudioEncoding(val media3Encoding: Int, val bitDepth: Int) {
    PCM_8BIT(3, 8),
    PCM_16BIT(2, 16),
    PCM_24BIT(21, 24),
    PCM_32BIT(22, 32),
    FLOAT(4, 32),
    UNKNOWN(0, 0);

    val isInteger: Boolean
        get() = this == PCM_8BIT || this == PCM_16BIT || this == PCM_24BIT || this == PCM_32BIT

    val isFloat: Boolean
        get() = this == FLOAT

    companion object {
        fun fromMedia3Encoding(value: Int): AudioEncoding = entries.firstOrNull { it.media3Encoding == value } ?: UNKNOWN
    }
}

/**
 * Immutable description of a source/output format. [isLossless] refers to the decoded PCM
 * representation (codec losslessness is reported by [codec]), so lossy codecs still produce
 * integer PCM yet cannot count as bit-perfect source material.
 */
data class AudioFormatSummary(
    val codec: String,
    val sampleRateHz: Int,
    val bitDepth: Int,
    val channelCount: Int,
    val encoding: AudioEncoding,
    val isDsd: Boolean = false,
    val isLossless: Boolean = true
) {
    /** A bit-perfect request requires stereo lossless integer PCM with known format fields. */
    fun isEligibleForBitPerfectPcm(): Boolean =
        !isDsd &&
            isLossless &&
            encoding.isInteger &&
            sampleRateHz > 0 &&
            channelCount == 2 &&
            bitDepth > 0
}

data class AudioDeviceSummary(
    val id: Int,
    val name: String,
    val type: Int
)

/** Last pipeline observation reported by the Media3 audio sink; never used as a guess. */
data class AudioSinkTelemetry(
    val inputEncoding: AudioEncoding = AudioEncoding.UNKNOWN,
    val outputEncoding: AudioEncoding = AudioEncoding.UNKNOWN,
    val sampleRateHz: Int = 0,
    val channelCount: Int = 0,
    val floatOutputEnabled: Boolean = false,
    val fallbackActive: Boolean = false
)

data class AudioMixerProfile(
    val sampleRateHz: Int,
    val channelCount: Int,
    val encoding: AudioEncoding,
    val bitPerfect: Boolean
) {
    fun toFormatSummary(codec: String = "PCM"): AudioFormatSummary = AudioFormatSummary(
        codec = codec,
        sampleRateHz = sampleRateHz,
        bitDepth = encoding.bitDepth,
        channelCount = channelCount,
        encoding = encoding,
        isDsd = false,
        isLossless = encoding.isInteger
    )
}

enum class BitPerfectReadiness {
    /** API level/ROM cannot provide the system bit-perfect mixer profile. */
    UNSUPPORTED,
    /** Strict mode is selected but there is no usable USB output yet. */
    WAITING_FOR_USB,
    /** The system accepted the exact requested profile (a system report, not an end-to-end proof). */
    PROFILE_REQUESTED,
    /** Standard output is active with an explicit reason. */
    FALLBACK,
    UNKNOWN
}

enum class FallbackReason(val label: String) {
    NONE("None"),
    ANDROID_TOO_OLD("Android 14+ is required for the USB bit-perfect mixer"),
    NO_USB_OUTPUT("No USB audio output is connected"),
    NO_MATCHING_MIXER_PROFILE("No matching bit-perfect USB mixer profile was offered"),
    SAMPLE_RATE_NOT_SUPPORTED("The source sample rate is not supported by the USB mixer"),
    ENCODING_NOT_SUPPORTED("The source encoding is not supported for bit-perfect integer output"),
    CHANNELS_NOT_SUPPORTED("The source channel layout is not stereo"),
    SINK_CONFIGURATION_FAILED("The audio sink rejected or failed to configure the requested profile"),
    DEVICE_DISCONNECTED("The USB output device was disconnected"),
    DSD_TO_PCM("DSD is converted to PCM and cannot be bit-perfect"),
    VOLUME_ATTENUATION("Volume attenuation prevents a bit-perfect path"),
    PROFILE_CLEARED("The system cleared the preferred USB mixer profile"),
    UNKNOWN("Unknown output limitation")
}

/** Processing that strict professional output forces off without mutating the user's saved choices. */
enum class DspFeature {
    EQUALIZER,
    VIPER_FX,
    LIMITER_COMPRESSOR,
    SPATIAL_AUDIO,
    REPLAY_GAIN,
    CROSSFADE,
    SPEED_PITCH,
    SKIP_SILENCE,
    MONO_MIX,
    SURROUND_DOWNMIX,
    HAPTICS,
    SPECTRUM_ANALYSIS,
    AUDIO_OFFLOAD,
    RESAMPLING,
    LOSSY_BIT_DEPTH_CONVERSION,
    FLOAT_WIDENING
}

/**
 * The single observable truth for professional output. [acceptedProfile] is only populated after
 * the coordinator's platform transaction succeeds; [effectiveOutput] is never fabricated when the
 * output path is unobservable.
 */
data class AudioOutputState(
    val mode: AudioOutputMode = AudioOutputMode.SYSTEM_DEFAULT,
    val readiness: BitPerfectReadiness = BitPerfectReadiness.UNKNOWN,
    val usbDevice: AudioDeviceSummary? = null,
    val sourceFormat: AudioFormatSummary? = null,
    val requestedProfile: AudioFormatSummary? = null,
    val acceptedProfile: AudioFormatSummary? = null,
    val effectiveOutput: AudioFormatSummary? = null,
    /** Display-only media title reported by the player; never inferred from the format. */
    val trackTitle: String? = null,
    val fallbackReason: FallbackReason = FallbackReason.NONE,
    val activeBypasses: Set<DspFeature> = emptySet(),
    val dsdConvertedToPcm: Boolean = false,
    val sinkTelemetry: AudioSinkTelemetry? = null,
    val lastError: String? = null,
    /** Software-observable fault counters for the in-app diagnostics report. */
    val profileRequestAttempts: Int = 0,
    val profileRequestFailures: Int = 0,
    val profileClearFailures: Int = 0,
    val sinkConfigurationFailures: Int = 0
)
