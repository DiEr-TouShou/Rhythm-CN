/*
 * SPDX-FileCopyrightText: 2024-2026 Anjishnu Nandi <https://github.com/cromaguy>
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

@file:OptIn(ExperimentalMaterial3Api::class)

package chromahub.rhythm.app.features.local.presentation.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.media.AudioManager
import android.os.Build
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import chromahub.rhythm.app.R
import chromahub.rhythm.app.infrastructure.audio.output.AudioEncoding
import chromahub.rhythm.app.infrastructure.audio.output.AudioFormatSummary
import chromahub.rhythm.app.infrastructure.audio.output.AudioOutputMode
import chromahub.rhythm.app.infrastructure.audio.output.AudioOutputState
import chromahub.rhythm.app.infrastructure.audio.output.BitPerfectReadiness
import chromahub.rhythm.app.infrastructure.audio.output.FallbackReason
import chromahub.rhythm.app.infrastructure.audio.output.ProfessionalAudioDiagnostics
import chromahub.rhythm.app.infrastructure.audio.output.ProfessionalAudioDiagnosticsInput
import chromahub.rhythm.app.infrastructure.audio.output.ProfessionalAudioPolicy
import chromahub.rhythm.app.infrastructure.service.MediaPlaybackService
import chromahub.rhythm.app.shared.data.model.AppSettings
import chromahub.rhythm.app.shared.presentation.components.common.CollapsibleHeaderScreen
import chromahub.rhythm.app.ui.LocalMiniPlayerPadding

@Composable
fun ProfessionalAudioOutputScreen(
    onBackClick: () -> Unit,
    onNavigateTo: (String) -> Unit = {}
) {
    val context = LocalContext.current
    val appSettings = remember(context) { AppSettings.getInstance(context) }
    val mode by appSettings.audioRoutingMode.collectAsState()
    val legacyStoredMode by appSettings.audioRoutingModeLegacyUnknown.collectAsState()
    val state by MediaPlaybackService.audioOutputState.collectAsState()
    val audioManager = remember(context) { context.getSystemService(AudioManager::class.java) }
    var showDiagnostics by remember { mutableStateOf(false) }
    val diagnosticsText = remember(state, legacyStoredMode, mode) {
        val volumePercent = audioManager?.let { manager ->
            val max = manager.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
            if (max > 0) manager.getStreamVolume(AudioManager.STREAM_MUSIC) * 100 / max else null
        }
        ProfessionalAudioDiagnostics.buildText(
            ProfessionalAudioDiagnosticsInput(
                state = state,
                androidRelease = Build.VERSION.RELEASE.orEmpty(),
                sdkInt = Build.VERSION.SDK_INT,
                deviceLabel = "${Build.MANUFACTURER} ${Build.MODEL}",
                legacyStoredMode = legacyStoredMode,
                musicVolumePercent = volumePercent,
                systemForcedMixer = null
            )
        )
    }

    CollapsibleHeaderScreen(
        title = stringResource(R.string.audio_output_title),
        showBackButton = true,
        onBackClick = onBackClick
    ) { modifier ->
        LazyColumn(
            contentPadding = PaddingValues(
                top = 12.dp,
                bottom = 24.dp + LocalMiniPlayerPadding.current.calculateBottomPadding()
            ),
            verticalArrangement = Arrangement.spacedBy(16.dp),
            modifier = modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.background)
                .padding(horizontal = 24.dp)
        ) {
            item(key = "mode") {
                SettingsCard(title = stringResource(R.string.audio_output_mode_title)) {
                    Text(
                        text = stringResource(R.string.audio_output_mode_desc),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.height(8.dp))
                    AudioOutputMode.entries.forEach { candidate ->
                        val selected = candidate == mode
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            FilterChip(
                                selected = selected,
                                onClick = { appSettings.setAudioRoutingMode(candidate) },
                                label = { Text(modeTitle(candidate)) },
                                modifier = Modifier.weight(1f)
                            )
                        }
                        Text(
                            text = modeDescription(candidate),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(start = 8.dp, bottom = 8.dp)
                        )
                    }
                    if (legacyStoredMode != null) {
                        Text(
                            text = stringResource(R.string.audio_output_legacy_migrated),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.tertiary
                        )
                    }
                }
            }

            item(key = "status") {
                SettingsCard(title = stringResource(R.string.audio_output_status_title)) {
                    val strict = ProfessionalAudioPolicy.isStrictMode(mode)
                    Text(
                        text = when {
                            !strict -> stringResource(R.string.audio_output_status_system_managed)
                            state.readiness == BitPerfectReadiness.UNSUPPORTED ->
                                stringResource(R.string.audio_output_status_unsupported)
                            state.readiness == BitPerfectReadiness.WAITING_FOR_USB ->
                                stringResource(R.string.audio_output_status_waiting_usb)
                            state.readiness == BitPerfectReadiness.PROFILE_REQUESTED ->
                                stringResource(R.string.audio_output_status_profile_requested)
                            state.readiness == BitPerfectReadiness.FALLBACK ->
                                stringResource(R.string.audio_output_status_fallback)
                            else -> stringResource(R.string.audio_output_status_unknown)
                        },
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = if (strict && state.readiness == BitPerfectReadiness.PROFILE_REQUESTED) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.onSurface
                        }
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = state.usbDevice?.let {
                            stringResource(R.string.audio_output_device_label, "${it.name} (id=${it.id})")
                        } ?: stringResource(R.string.audio_output_no_usb),
                        style = MaterialTheme.typography.bodyMedium
                    )
                    Text(
                        text = stringResource(
                            R.string.audio_output_android_api,
                            Build.VERSION.SDK_INT,
                            Build.VERSION.RELEASE.orEmpty().ifBlank { "?" }
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = stringResource(
                            R.string.audio_output_track_label,
                            state.trackTitle?.takeIf { it.isNotBlank() }
                                ?: stringResource(R.string.audio_output_track_unavailable)
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (strict) {
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = stringResource(R.string.audio_output_fallback_reason) +
                                ": ${fallbackReasonText(state.fallbackReason)}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            item(key = "path") {
                SettingsCard(title = stringResource(R.string.audio_output_current_path_title)) {
                    val unavailable = stringResource(R.string.audio_output_unobservable)
                    val telemetry = state.sinkTelemetry
                    val sourceText = formatSummaryText(state.sourceFormat) ?: unavailable
                    val decodeText = telemetry?.inputEncoding
                        ?.takeIf { it != AudioEncoding.UNKNOWN }?.name ?: unavailable
                    val dspText = if (state.activeBypasses.isEmpty()) {
                        stringResource(R.string.audio_output_none)
                    } else {
                        stringResource(R.string.audio_output_path_dsp_bypassed)
                    }
                    val outputText = state.effectiveOutput?.encoding?.name
                        ?: state.acceptedProfile?.encoding?.name
                        ?: telemetry?.outputEncoding?.takeIf { it != AudioEncoding.UNKNOWN }?.name
                        ?: unavailable
                    val usbText = state.usbDevice?.name?.takeIf { it.isNotBlank() } ?: unavailable
                    val chain = listOf(
                        stringResource(R.string.audio_output_path_source) to sourceText,
                        stringResource(R.string.audio_output_path_decode) to decodeText,
                        stringResource(R.string.audio_output_path_resample) to
                            stringResource(R.string.audio_output_path_resample_unknown),
                        stringResource(R.string.audio_output_path_dsp) to dspText,
                        stringResource(R.string.audio_output_path_output) to outputText,
                        stringResource(R.string.audio_output_path_usb) to usbText
                    ).joinToString(" \u2192 ") { "${it.first}: ${it.second}" }
                    Text(
                        text = stringResource(R.string.audio_output_path_chain_title),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = chain,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(bottom = 6.dp)
                    )
                    FormatRow(stringResource(R.string.audio_output_source_format), state.sourceFormat)
                    FormatRow(stringResource(R.string.audio_output_requested_profile), state.requestedProfile)
                    FormatRow(stringResource(R.string.audio_output_accepted_profile), state.acceptedProfile)
                    FormatRow(stringResource(R.string.audio_output_effective_output), state.effectiveOutput)
                    val sinkTelemetry = state.sinkTelemetry
                    SinkTelemetryFormatRow(
                        label = stringResource(R.string.audio_output_sink_input_format),
                        encoding = sinkTelemetry?.inputEncoding,
                        sampleRateHz = sinkTelemetry?.sampleRateHz ?: 0,
                        channelCount = sinkTelemetry?.channelCount ?: 0
                    )
                    SinkTelemetryFormatRow(
                        label = stringResource(R.string.audio_output_sink_observed_output),
                        encoding = sinkTelemetry?.outputEncoding,
                        sampleRateHz = sinkTelemetry?.sampleRateHz ?: 0,
                        channelCount = sinkTelemetry?.channelCount ?: 0
                    )
                    if (sinkTelemetry != null) {
                        Text(
                            text = stringResource(R.string.audio_output_float_output_enabled) + ": " +
                                stringResource(
                                    if (sinkTelemetry.floatOutputEnabled) R.string.audio_output_yes else R.string.audio_output_no
                                ),
                            style = MaterialTheme.typography.bodySmall
                        )
                        Text(
                            text = stringResource(R.string.audio_output_sink_fallback_active) + ": " +
                                stringResource(
                                    if (sinkTelemetry.fallbackActive) R.string.audio_output_yes else R.string.audio_output_no
                                ),
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = stringResource(
                            R.string.audio_output_dsd_converted,
                            stringResource(if (state.dsdConvertedToPcm) R.string.audio_output_yes else R.string.audio_output_no)
                        ),
                        style = MaterialTheme.typography.bodySmall
                    )
                    Text(
                        text = stringResource(
                            R.string.audio_output_bypassed_dsp,
                            state.activeBypasses.joinToString { it.name }
                                .ifBlank { stringResource(R.string.audio_output_none) }
                        ),
                        style = MaterialTheme.typography.bodySmall
                    )
                    state.lastError?.let { error ->
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = error,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                }
            }

            item(key = "bypass") {
                SettingsCard(title = stringResource(R.string.audio_output_auto_bypass_title)) {
                    Text(
                        text = stringResource(R.string.audio_output_auto_bypass_desc),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            item(key = "diagnostics") {
                SettingsCard(title = stringResource(R.string.audio_output_actions_title)) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Button(
                            onClick = { MediaPlaybackService.refreshAudioOutput(context) },
                            modifier = Modifier.weight(1f)
                        ) {
                            Text(stringResource(R.string.audio_output_refresh))
                        }
                        OutlinedButton(
                            onClick = {
                                val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                clipboard.setPrimaryClip(ClipData.newPlainText("Rhythm audio diagnostics", diagnosticsText))
                                Toast.makeText(
                                    context,
                                    context.getString(R.string.audio_output_copy_success),
                                    Toast.LENGTH_SHORT
                                ).show()
                                showDiagnostics = true
                            },
                            modifier = Modifier.weight(1f)
                        ) {
                            Text(stringResource(R.string.audio_output_copy_diagnostics))
                        }
                    }
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = stringResource(R.string.audio_output_verification_hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (showDiagnostics) {
                        Spacer(Modifier.height(10.dp))
                        Text(
                            text = stringResource(R.string.audio_output_diagnostics_title),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = diagnosticsText,
                            style = MaterialTheme.typography.bodySmall,
                            fontFamily = FontFamily.Monospace
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SettingsCard(
    title: String,
    content: @Composable () -> Unit
) {
    Card(
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold
            )
            Spacer(Modifier.height(8.dp))
            content()
        }
    }
}

@Composable
private fun FormatRow(label: String, format: AudioFormatSummary?) {
    val value = formatSummaryText(format) ?: stringResource(R.string.audio_output_unobservable)
    Column(modifier = Modifier.padding(vertical = 3.dp)) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(text = value, style = MaterialTheme.typography.bodyMedium)
    }
}

private fun formatSummaryText(format: AudioFormatSummary?): String? = format?.let {
    buildString {
        append(it.codec.ifBlank { "PCM" })
        if (it.sampleRateHz > 0) append(" · ${it.sampleRateHz} Hz")
        if (it.bitDepth > 0) append(" · ${it.bitDepth}-bit")
        if (it.channelCount > 0) append(" · ${it.channelCount} ch")
        append(" · ${it.encoding.name}")
        if (!it.isLossless) append(" · lossy")
    }
}

@Composable
private fun fallbackReasonText(reason: FallbackReason): String = stringResource(
    when (reason) {
        FallbackReason.NONE -> R.string.audio_output_fallback_none
        FallbackReason.ANDROID_TOO_OLD -> R.string.audio_output_fallback_android_too_old
        FallbackReason.NO_USB_OUTPUT -> R.string.audio_output_fallback_no_usb
        FallbackReason.NO_MATCHING_MIXER_PROFILE -> R.string.audio_output_fallback_no_matching_profile
        FallbackReason.SAMPLE_RATE_NOT_SUPPORTED -> R.string.audio_output_fallback_sample_rate
        FallbackReason.ENCODING_NOT_SUPPORTED -> R.string.audio_output_fallback_encoding
        FallbackReason.CHANNELS_NOT_SUPPORTED -> R.string.audio_output_fallback_channels
        FallbackReason.SINK_CONFIGURATION_FAILED -> R.string.audio_output_fallback_sink
        FallbackReason.DEVICE_DISCONNECTED -> R.string.audio_output_fallback_disconnected
        FallbackReason.DSD_TO_PCM -> R.string.audio_output_fallback_dsd
        FallbackReason.VOLUME_ATTENUATION -> R.string.audio_output_fallback_volume
        FallbackReason.PROFILE_CLEARED -> R.string.audio_output_fallback_profile_cleared
        FallbackReason.UNKNOWN -> R.string.audio_output_fallback_unknown
    }
)

@Composable
private fun SinkTelemetryFormatRow(
    label: String,
    encoding: AudioEncoding?,
    sampleRateHz: Int,
    channelCount: Int
) {
    val value = if (encoding == null || encoding == AudioEncoding.UNKNOWN || sampleRateHz <= 0) {
        stringResource(R.string.audio_output_unobservable)
    } else {
        "${encoding.name} · ${sampleRateHz} Hz · ${channelCount} ch"
    }
    Column(modifier = Modifier.padding(vertical = 3.dp)) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(text = value, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun modeTitle(mode: AudioOutputMode): String = stringResource(
    when (mode) {
        AudioOutputMode.SYSTEM_DEFAULT -> R.string.audio_output_mode_system_default
        AudioOutputMode.SYSTEM_FORCED -> R.string.audio_output_mode_system_forced
        AudioOutputMode.USB_BIT_PERFECT -> R.string.audio_output_mode_usb
    }
)

@Composable
private fun modeDescription(mode: AudioOutputMode): String = stringResource(
    when (mode) {
        AudioOutputMode.SYSTEM_DEFAULT -> R.string.audio_output_mode_system_default_desc
        AudioOutputMode.SYSTEM_FORCED -> R.string.audio_output_mode_system_forced_desc
        AudioOutputMode.USB_BIT_PERFECT -> R.string.audio_output_mode_usb_desc
    }
)
