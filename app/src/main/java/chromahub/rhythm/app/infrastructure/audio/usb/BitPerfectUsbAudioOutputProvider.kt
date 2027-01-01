/*
 * SPDX-FileCopyrightText: 2024-2026 Anjishnu Nandi <https://github.com/cromaguy>
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package chromahub.rhythm.app.infrastructure.audio.usb

import android.content.Context
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.Clock
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.audio.AudioOutput
import androidx.media3.exoplayer.audio.AudioOutputProvider
import androidx.media3.exoplayer.audio.AudioOutputProvider.FormatConfig
import androidx.media3.exoplayer.audio.AudioOutputProvider.OutputConfig
import androidx.media3.exoplayer.audio.AudioTrackAudioOutputProvider
import chromahub.rhythm.app.infrastructure.audio.output.AudioEncoding
import chromahub.rhythm.app.infrastructure.audio.output.AudioFormatSummary
import chromahub.rhythm.app.infrastructure.audio.output.AudioOutputState
import chromahub.rhythm.app.infrastructure.audio.output.ProfessionalAudioPolicy

/**
 * The mixer profile request is owned by [chromahub.rhythm.app.infrastructure.audio.output.AudioOutputCoordinator].
 * This provider only adapts the accepted profile to the Media3 sink and performs lossless integer
 * container widening. It never sets or clears Android mixer attributes and keeps no second
 * "bit-perfect active" status.
 */
@OptIn(UnstableApi::class)
class BitPerfectUsbAudioOutputProvider(
    context: Context,
    private val delegate: AudioOutputProvider = AudioTrackAudioOutputProvider.Builder(context).build(),
    private val acceptedProfile: () -> AudioFormatSummary? = { null },
    private val sourceProfile: () -> AudioFormatSummary? = { null },
    private val resolveOutputState: (sampleRateHz: Int, channelCount: Int, pcmEncoding: Int) -> AudioOutputState? =
        { _, _, _ -> null },
    private val onConfigurationFailed: (String) -> Unit = {},
    private val onConfigurationApplied: (AudioFormatSummary) -> Unit = {}
) : AudioOutputProvider {

    private companion object {
        private const val TAG = "BitPerfectUsb"
        private const val MAX_PLANS = 8
    }

    private class Plan(
        val outputConfig: OutputConfig,
        val effective: AudioFormatSummary,
        var reported: Boolean = false
    )

    private val plans = LinkedHashMap<OutputConfig, Plan>()

    override fun getFormatSupport(formatConfig: FormatConfig): AudioOutputProvider.FormatSupport {
        val baseSupport = delegate.getFormatSupport(formatConfig)
        val accepted = acceptedProfile() ?: return baseSupport
        val format = formatConfig.format
        if (formatConfig.enableOffload || formatConfig.enableTunneling ||
            format.sampleMimeType != MimeTypes.AUDIO_RAW
        ) {
            return baseSupport
        }
        if (format.sampleRate != accepted.sampleRateHz || format.channelCount != accepted.channelCount) {
            return baseSupport
        }
        val targetEncoding = accepted.encoding.media3Encoding
        return if (targetEncoding == format.pcmEncoding) {
            baseSupport
        } else {
            // Never make Media3 reject the track merely because the integer widening target is
            // unavailable. Advertising the base source config lets getOutputConfig() fall back to
            // the normal AudioTrack path and report the real sink failure instead.
            val widenedSupport = delegate.getFormatSupport(
                formatConfig.withPcmEncoding(targetEncoding, enableHighRes = true)
            )
            if (widenedSupport.supportLevel >= C.FORMAT_HANDLED) widenedSupport else baseSupport
        }
    }

    override fun getOutputConfig(formatConfig: FormatConfig): OutputConfig {
        val baseConfig = delegate.getOutputConfig(formatConfig)
        val format = formatConfig.format
        if (formatConfig.enableOffload || formatConfig.enableTunneling ||
            baseConfig.isOffload || baseConfig.isTunneling ||
            format.sampleMimeType != MimeTypes.AUDIO_RAW
        ) {
            return if (acceptedProfile() != null) {
                fallback(baseConfig, "Strict USB output does not permit offload, tunneling or non-PCM input")
            } else {
                baseConfig
            }
        }
        // Reconcile through the coordinator on the playback thread before Media3 opens the sink.
        // This closes the race where the service's asynchronous notification has not yet published
        // an accepted profile while Media3 is already choosing its output configuration.
        val resolvedState = resolveOutputState(format.sampleRate, format.channelCount, format.pcmEncoding)
        val accepted = resolvedState?.acceptedProfile ?: acceptedProfile() ?: return baseConfig

        if (format.sampleRate != accepted.sampleRateHz || format.channelCount != accepted.channelCount) {
            return fallback(baseConfig, "Decoded format changed after the USB mixer profile was accepted")
        }
        val targetEncoding = accepted.encoding.media3Encoding
        val sourceEncoding = AudioEncoding.fromMedia3Encoding(format.pcmEncoding)
        val source = resolvedState?.sourceFormat ?: sourceProfile()
        if (source != null && (sourceEncoding.bitDepth < source.bitDepth || !source.isLossless || source.isDsd)) {
            return fallback(
                baseConfig,
                "Decoder output ($sourceEncoding) does not preserve the verified source format (${source.encoding}, ${source.bitDepth}-bit)"
            )
        }
        if (!ProfessionalAudioPolicy.isLosslessEncodingMatch(sourceEncoding, accepted.encoding)) {
            return fallback(baseConfig, "Accepted USB mixer encoding cannot be reached losslessly from $sourceEncoding")
        }

        if (plans.size >= MAX_PLANS) plans.clear()
        if (targetEncoding == format.pcmEncoding) {
            plans[baseConfig] = Plan(baseConfig, accepted)
            return baseConfig
        }

        val widened = delegate.getOutputConfig(formatConfig.withPcmEncoding(targetEncoding, enableHighRes = true))
        if (widened.encoding != targetEncoding || widened.isOffload || widened.isTunneling) {
            return fallback(baseConfig, "Audio sink could not open the accepted integer encoding ${accepted.encoding}")
        }
        val channelCount = format.channelCount.coerceAtLeast(1)
        val widenedFrameBytes = channelCount * PcmWideningAudioOutput.bytesPerSample(targetEncoding)
        val sinkFrameBytes = channelCount * PcmWideningAudioOutput.bytesPerSample(format.pcmEncoding)
        val sinkBufferSize = (widened.bufferSize / widenedFrameBytes) * sinkFrameBytes
        val forSink = widened.buildUpon()
            .setEncoding(format.pcmEncoding)
            .setBufferSize(sinkBufferSize)
            .build()
        plans[forSink] = Plan(widened, accepted)
        return forSink
    }

    private fun fallback(config: OutputConfig, detail: String): OutputConfig {
        Log.w(TAG, "$detail; using standard AudioTrack configuration")
        plans.remove(config)
        onConfigurationFailed(detail)
        return config
    }

    override fun getAudioOutput(config: OutputConfig): AudioOutput {
        val plan = plans[config] ?: return delegate.getAudioOutput(config)
        val output = try {
            delegate.getAudioOutput(plan.outputConfig)
        } catch (e: Exception) {
            fallback(config, "Audio sink could not open the accepted output: ${e.message ?: e.javaClass.simpleName}")
            throw e
        }
        if (!plan.reported) {
            plan.reported = true
            runCatching { onConfigurationApplied(plan.effective) }
                .onFailure { Log.w(TAG, "Unable to report applied USB output", it) }
        }
        return if (plan.outputConfig.encoding == config.encoding) {
            output
        } else {
            PcmWideningAudioOutput(output, config.encoding, plan.outputConfig.encoding)
        }
    }

    override fun addListener(listener: AudioOutputProvider.Listener) = delegate.addListener(listener)

    override fun removeListener(listener: AudioOutputProvider.Listener) = delegate.removeListener(listener)

    override fun setClock(clock: Clock) = delegate.setClock(clock)

    override fun release() {
        plans.clear()
        delegate.release()
    }

    private fun FormatConfig.withPcmEncoding(
        encoding: Int,
        enableHighRes: Boolean = enableHighResolutionPcmOutput
    ): FormatConfig =
        FormatConfig.Builder(format.buildUpon().setPcmEncoding(encoding).build())
            .setAudioAttributes(audioAttributes)
            .setPreferredDevice(preferredDevice)
            .setEnableHighResolutionPcmOutput(enableHighRes)
            .setEnablePlaybackParameters(enablePlaybackParameters)
            .setEnableOffload(false)
            .setAudioSessionId(audioSessionId)
            .setVirtualDeviceId(virtualDeviceId)
            .setEnableTunneling(false)
            .setPreferredBufferSize(preferredBufferSize)
            .build()
}
