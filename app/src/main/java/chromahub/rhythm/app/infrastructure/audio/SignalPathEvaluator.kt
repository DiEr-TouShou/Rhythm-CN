/*
 * SPDX-FileCopyrightText: 2024-2026 Anjishnu Nandi <https://github.com/cromaguy>
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package chromahub.rhythm.app.infrastructure.audio

import chromahub.rhythm.app.infrastructure.audio.output.AudioOutputMode
import chromahub.rhythm.app.infrastructure.audio.output.AudioOutputState
import chromahub.rhythm.app.infrastructure.audio.output.BitPerfectReadiness
import chromahub.rhythm.app.infrastructure.audio.output.FallbackReason
import chromahub.rhythm.app.infrastructure.audio.output.ProfessionalAudioPolicy
import kotlin.math.abs

data class SignalPathCheck(
    val stage: String,
    val detail: String,
    val passed: Boolean
)

data class SignalPathInput(
    val sourceCodec: String,
    val sourceSampleRateHz: Int,
    val sourceBitDepth: Int,
    val sourceChannels: Int,
    val isLosslessSource: Boolean,
    val outputSampleRateHz: Int,
    val outputBitDepth: Int,
    val outputDeviceName: String,
    val isUsbDevice: Boolean,
    val bitPerfectMixerActive: Boolean,
    val bitPerfectRequested: Boolean,
    val hasActiveEq: Boolean,
    val hasActiveViper: Boolean,
    val hasActiveOtherDsp: Boolean,
    val playbackSpeed: Float,
    val sampleRateCapHz: Int,
    val surroundDownmixActive: Boolean,
    val floatPipelineActive: Boolean,
    val driftPpm: Double? = null,
    val glitchCount: Long = 0L,
    /** When present, this is the single source of truth for the professional output path. */
    val audioOutputState: AudioOutputState? = null
)

data class SignalPathReport(
    val verdictTitle: String,
    val verdictSubtitle: String,
    val isBitPerfect: Boolean,
    val checks: List<SignalPathCheck>,
    val dspSummary: String,
    val fidelityScore: Int
)

/**
 * Evaluates end-to-end audio signal integrity across Source -> Resampler/Cap -> DSP/EQ ->
 * Speed/Volume -> Hardware Output / Bit-Perfect USB HAL.
 */
object SignalPathEvaluator {
    fun evaluate(input: SignalPathInput): SignalPathReport {
        val checks = mutableListOf<SignalPathCheck>()
        var penalty = 0
        val output = input.audioOutputState
        val strictRequested = output?.mode?.let { ProfessionalAudioPolicy.isStrictMode(it) } ?: input.bitPerfectRequested
        val sourceFormat = output?.sourceFormat
        val effective = output?.effectiveOutput
        val sourceCodec = sourceFormat?.codec?.takeIf { it.isNotBlank() } ?: input.sourceCodec
        val sourceRate = sourceFormat?.sampleRateHz?.takeIf { it > 0 } ?: input.sourceSampleRateHz
        val sourceBitDepth = sourceFormat?.bitDepth?.takeIf { it > 0 } ?: input.sourceBitDepth
        val sourceChannels = sourceFormat?.channelCount?.takeIf { it > 0 } ?: input.sourceChannels
        val sourceLossless = sourceFormat?.isLossless ?: input.isLosslessSource
        val sourceIsDsd = sourceFormat?.isDsd == true || output?.dsdConvertedToPcm == true

        val srcDetail = buildString {
            append(sourceCodec.ifBlank { "PCM" })
            if (sourceBitDepth > 0) append(" ${sourceBitDepth}-bit")
            if (sourceRate > 0) append(" / ${formatRate(sourceRate)}")
            if (sourceChannels > 2) append(" (${sourceChannels}ch)")
            if (sourceIsDsd) append(" · DSD converted to PCM")
        }
        checks += SignalPathCheck(
            stage = "Source",
            detail = srcDetail,
            passed = sourceRate > 0
        )

        val outRate = effective?.sampleRateHz?.takeIf { it > 0 } ?: input.outputSampleRateHz.takeIf { it > 0 } ?: sourceRate
        val resampled = sourceRate > 0 && outRate != sourceRate
        val capped = !strictRequested && input.sampleRateCapHz > 0 && sourceRate > input.sampleRateCapHz
        val rateDetail = when {
            capped ->
                "Capped ${formatRate(sourceRate)} -> ${formatRate(input.sampleRateCapHz)}"
            !resampled && sourceRate > 0 ->
                "Native ${formatRate(sourceRate)}"
            else ->
                "${formatRate(sourceRate)} -> ${formatRate(outRate)}"
        }
        if (resampled) penalty += 15
        checks += SignalPathCheck(
            stage = "Sample Rate",
            detail = rateDetail,
            passed = !resampled
        )

        // Strict mode keeps DSP bypassed even when a USB profile request falls back to standard output.
        val anyDsp = if (strictRequested) false
        else input.hasActiveEq || input.hasActiveViper || input.hasActiveOtherDsp || input.surroundDownmixActive
        val dspSummary = buildList {
            if (strictRequested) {
                val bypassed = output?.activeBypasses?.size ?: 0
                add(if (bypassed > 0) "Strict DSP bypass ($bypassed features)" else "Strict DSP bypass")
            } else {
                if (input.hasActiveEq) add("Parametric EQ")
                if (input.hasActiveViper) add("ViPER FX")
                if (input.hasActiveOtherDsp) add("Audio Effects")
                if (input.surroundDownmixActive) add("Surround Downmix")
                if (isEmpty()) add(if (input.floatPipelineActive) "32-bit Float" else "Direct Output")
            }
        }.joinToString(" + ")
        if (anyDsp) penalty += 5
        checks += SignalPathCheck(
            stage = "DSP Engine",
            detail = dspSummary,
            passed = !anyDsp
        )

        val tempoChanged = !strictRequested && abs(input.playbackSpeed - 1f) > 0.001f
        if (tempoChanged) penalty += 20
        checks += SignalPathCheck(
            stage = "Playback Tempo",
            detail = if (!tempoChanged) "1.00x (Bit-exact timing)" else "${input.playbackSpeed}x time-stretched",
            passed = !tempoChanged
        )

        val accepted = output?.acceptedProfile
        val exactAccepted = if (accepted != null && sourceFormat != null) {
            accepted.sampleRateHz == sourceFormat.sampleRateHz &&
                accepted.channelCount == sourceFormat.channelCount &&
                ProfessionalAudioPolicy.isLosslessEncodingMatch(
                    sourceFormat.encoding,
                    accepted.encoding
                ) &&
                accepted.encoding.isInteger &&
                accepted.sampleRateHz > 0 &&
                !sourceIsDsd &&
                output.fallbackReason == FallbackReason.NONE &&
                !output.dsdConvertedToPcm
        } else {
            false
        }
        val bitPerfect = if (output != null) {
            strictRequested &&
                output.readiness == BitPerfectReadiness.PROFILE_REQUESTED &&
                exactAccepted &&
                sourceLossless &&
                !resampled &&
                !anyDsp &&
                !tempoChanged &&
                output.usbDevice != null
        } else {
            sourceLossless &&
                !resampled &&
                !anyDsp &&
                !tempoChanged &&
                input.bitPerfectMixerActive &&
                input.isUsbDevice
        }

        val deviceName = output?.usbDevice?.name ?: input.outputDeviceName
        val outputDetail = when {
            bitPerfect -> "$deviceName • USB bit-perfect (system) • ${formatRate(sourceRate)} / ${sourceBitDepth}-bit"
            strictRequested && output != null -> buildString {
                append(deviceName.ifBlank { "No USB output" })
                append(" • fallback: ${output.fallbackReason.name}")
                effective?.let { append(" • ${formatRate(it.sampleRateHz)} / ${it.bitDepth}-bit ${it.encoding.name}") }
            }
            strictRequested -> "$deviceName • Mixer fallback"
            input.floatPipelineActive -> "${input.outputDeviceName} • 32-bit Float Output"
            else -> "$deviceName • ${(effective?.bitDepth ?: input.outputBitDepth).coerceAtLeast(16)}-bit Output"
        }
        if (!bitPerfect && strictRequested) penalty += 15
        checks += SignalPathCheck(
            stage = "Output Stage",
            detail = outputDetail,
            passed = bitPerfect || !strictRequested
        )

        input.driftPpm?.let { ppm ->
            val healthy = abs(ppm) < 2500.0 && input.glitchCount == 0L
            checks += SignalPathCheck(
                stage = "Clock Sync",
                detail = String.format(java.util.Locale.ROOT, "%.1f ppm drift • %d glitches", ppm, input.glitchCount),
                passed = healthy
            )
            if (!healthy) penalty += 10
        }

        val verdictTitle = when {
            bitPerfect -> "USB bit-perfect (system accepted)"
            strictRequested -> "Standard output fallback"
            !anyDsp && !resampled && sourceLossless -> "Lossless Direct"
            anyDsp && input.floatPipelineActive -> "Hi-Res Enhanced"
            else -> "Processed Output"
        }
        val verdictSubtitle = when {
            bitPerfect -> "Android accepted the matching USB mixer profile; end-to-end DAC loopback is still required"
            strictRequested && output != null -> "Strict DSP bypass remains active. ${output.fallbackReason.label}."
            anyDsp -> dspSummary
            resampled -> "Resampled to ${formatRate(outRate)}"
            else -> "Standard system audio output"
        }

        return SignalPathReport(
            verdictTitle = verdictTitle,
            verdictSubtitle = verdictSubtitle,
            isBitPerfect = bitPerfect,
            checks = checks,
            dspSummary = dspSummary,
            fidelityScore = (100 - penalty).coerceIn(30, 100)
        )
    }

    private fun formatRate(rateHz: Int): String = when {
        rateHz <= 0 -> "—"
        rateHz % 1000 == 0 -> "${rateHz / 1000} kHz"
        else -> String.format(java.util.Locale.ROOT, "%.1f kHz", rateHz / 1000.0)
    }
}

/**
 * Lightweight playback-clock drift observer comparing ExoPlayer position advance against
 * monotonic wall-clock delta while playing, counting backward stalls/glitches without affecting audio.
 */
class StreamHealthTracker {
    var driftPpm: Double? = null
        private set
    var glitchCount: Long = 0L
        private set

    private var lastPositionMs = -1L
    private var lastWallMs = 0L

    fun reset() {
        driftPpm = null
        glitchCount = 0L
        lastPositionMs = -1L
        lastWallMs = 0L
    }

    fun sample(positionMs: Long, wallMs: Long, playing: Boolean): Double? {
        if (!playing || positionMs < 0) {
            lastPositionMs = -1L
            if (!playing) driftPpm = null
            return driftPpm
        }
        if (lastPositionMs < 0) {
            lastPositionMs = positionMs
            lastWallMs = wallMs
            return driftPpm
        }
        val wallDelta = wallMs - lastWallMs
        val posDelta = positionMs - lastPositionMs
        lastPositionMs = positionMs
        lastWallMs = wallMs
        if (wallDelta < 400L || wallDelta > 3_000L) return driftPpm
        if (abs(posDelta - wallDelta) > 1_500L) {
            if (posDelta < -250L) glitchCount++
            return driftPpm
        }
        if (posDelta <= 0L) {
            if (wallDelta >= 800L) glitchCount++
            return driftPpm
        }
        val instant = (posDelta - wallDelta).toDouble() / wallDelta * 1_000_000.0
        driftPpm = if (driftPpm == null) instant else driftPpm!! * 0.85 + instant * 0.15
        return driftPpm
    }
}
