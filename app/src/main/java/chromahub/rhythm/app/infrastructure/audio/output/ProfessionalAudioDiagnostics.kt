/*
 * SPDX-FileCopyrightText: 2024-2026 Anjishnu Nandi <https://github.com/cromaguy>
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package chromahub.rhythm.app.infrastructure.audio.output

/**
 * Plain-text, hardware-free diagnostics for the professional output path.
 *
 * The report deliberately separates what the app requested from what Android reported back.
 * "Accepted" is a platform acknowledgement, never a claim of bit-identical end-to-end output.
 */
data class ProfessionalAudioDiagnosticsInput(
    val state: AudioOutputState,
    val androidRelease: String,
    val sdkInt: Int,
    val deviceLabel: String,
    val legacyStoredMode: String? = null,
    val musicVolumePercent: Int? = null,
    val systemForcedMixer: String? = null
)

object ProfessionalAudioDiagnostics {
    fun buildText(input: ProfessionalAudioDiagnosticsInput): String = buildString {
        val state = input.state
        appendLine("Rhythm CN · 专业音频输出诊断")
        appendLine("Android: ${input.androidRelease} (API ${input.sdkInt})")
        appendLine("设备: ${input.deviceLabel.ifBlank { "未知" }}")
        appendLine("路由模式: ${state.mode.name} (${state.mode.storageValue})")
        if (input.legacyStoredMode != null) {
            appendLine("旧设置值: ${input.legacyStoredMode}（无法识别，已按跟随系统处理）")
        }
        appendLine("状态: ${state.readiness.name}")
        appendLine("回退原因: ${state.fallbackReason.name} - ${state.fallbackReason.label}")
        appendLine("当前 USB 输出设备: ${state.usbDevice?.let { "${it.name} [id=${it.id}, type=${it.type}]" } ?: "未检测到"}")
        appendLine("源格式: ${format(state.sourceFormat)}")
        appendLine("请求的 profile: ${format(state.requestedProfile)}")
        appendLine("系统接受的 profile: ${format(state.acceptedProfile)}")
        appendLine("实际输出格式（可观测）: ${format(state.effectiveOutput)}")
        val sink = state.sinkTelemetry
        appendLine("Media3 Sink 输入: ${telemetryFormat(sink?.inputEncoding, sink?.sampleRateHz, sink?.channelCount)}")
        appendLine("Media3 Sink 基础输出: ${telemetryFormat(sink?.outputEncoding, sink?.sampleRateHz, sink?.channelCount)}")
        appendLine("Sink 浮点输出启用: ${sink?.floatOutputEnabled?.let { if (it) "是" else "否" } ?: "不可观测/未提供"}")
        appendLine("Sink 回退启用: ${sink?.fallbackActive?.let { if (it) "是" else "否" } ?: "不可观测/未提供"}")
        appendLine("系统强制路由 mixer: ${input.systemForcedMixer ?: "未提供/不可观测"}")
        appendLine("DSD 已转 PCM: ${if (state.dsdConvertedToPcm) "是" else "否"}")
        appendLine("已旁路 DSP: ${state.activeBypasses.joinToString { it.name }.ifBlank { "无" }}")
        appendLine("音乐音量: ${input.musicVolumePercent?.let { "$it%" } ?: "不可观测"}")
        appendLine("最近错误: ${state.lastError ?: "无"}")
        appendLine("故障计数: profile 请求=${state.profileRequestAttempts}, 请求失败=${state.profileRequestFailures}, 清理失败=${state.profileClearFailures}, sink 配置失败=${state.sinkConfigurationFailures}")
        appendLine("验证范围: 仅软件可观察状态；系统接受 profile 不等于已完成 DAC 环回位一致验证。")
    }

    private fun format(summary: AudioFormatSummary?): String {
        if (summary == null) return "不可观测/未提供"
        val lossless = if (summary.isLossless) "lossless" else "lossy"
        return "${summary.codec} ${summary.sampleRateHz} Hz / ${summary.bitDepth} bit / ${summary.channelCount} ch / ${summary.encoding.name} / $lossless"
    }

    private fun telemetryFormat(
        encoding: AudioEncoding?,
        sampleRateHz: Int?,
        channelCount: Int?
    ): String {
        if (encoding == null || encoding == AudioEncoding.UNKNOWN || sampleRateHz == null || sampleRateHz <= 0) {
            return "不可观测/未提供"
        }
        return "${encoding.name} $sampleRateHz Hz / ${channelCount ?: 0} ch"
    }
}
