/*
 * SPDX-FileCopyrightText: 2024-2026 Anjishnu Nandi <https://github.com/cromaguy>
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)

package chromahub.rhythm.app.shared.presentation.screens.settings


import chromahub.rhythm.app.ui.LocalMiniPlayerPadding
import androidx.compose.foundation.layout.PaddingValues
import chromahub.rhythm.app.shared.presentation.components.icons.RhythmIcons
import chromahub.rhythm.app.shared.presentation.components.icons.MaterialSymbolIcon
import chromahub.rhythm.app.shared.presentation.components.icons.Icon

import android.content.Context
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.runtime.*
import androidx.compose.ui.unit.dp
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import chromahub.rhythm.app.R
import chromahub.rhythm.app.shared.data.model.AppSettings
import chromahub.rhythm.app.util.HapticUtils
import chromahub.rhythm.app.util.HapticType
import chromahub.rhythm.app.shared.presentation.components.common.CollapsibleHeaderScreen
import chromahub.rhythm.app.shared.presentation.components.Material3SettingsGroup
import chromahub.rhythm.app.shared.presentation.components.Material3SettingsItem
import androidx.lifecycle.viewmodel.compose.viewModel
import chromahub.rhythm.app.features.local.presentation.viewmodel.MusicViewModel
import chromahub.rhythm.app.shared.presentation.viewmodel.rememberMusicViewModel
import chromahub.rhythm.app.shared.presentation.components.dialogs.PlaybackSpeedDialog
import chromahub.rhythm.app.features.local.playback.PlaybackRule
import chromahub.rhythm.app.features.local.playback.PlaybackRulesStore
import kotlin.math.roundToLong

@Composable
fun PlaybackSettingsScreen(
    onBackClick: () -> Unit,
    onNavigateTo: (String) -> Unit = {}
) {
    val context = LocalContext.current
    val appSettings = AppSettings.getInstance(context)
    val hapticFeedback = LocalHapticFeedback.current
    val musicViewModel: MusicViewModel = rememberMusicViewModel()

    val replayGain by appSettings.replayGain.collectAsState()
    val restartPrevious by appSettings.restartPrevious.collectAsState()
    val skipSilenceEnabled by appSettings.skipSilenceEnabled.collectAsState()
    val repeatModePersistence by appSettings.repeatModePersistence.collectAsState()
    val shuffleModePersistence by appSettings.shuffleModePersistence.collectAsState()
    val keepShuffleOnSelection by appSettings.keepShuffleOnSelection.collectAsState()
    val useHoursInTimeFormat by appSettings.useHoursInTimeFormat.collectAsState()
    val showRemainingTime by appSettings.showRemainingTime.collectAsState()
    val gaplessEnabled by appSettings.gaplessPlayback.collectAsState()
    val crossfadeEnabled by appSettings.crossfade.collectAsState()
    val crossfadeDuration by appSettings.crossfadeDuration.collectAsState()
    val stopPlaybackOnAppClose by appSettings.stopPlaybackOnAppClose.collectAsState()
    val monoAudioEnabled by appSettings.monoAudioEnabled.collectAsState()
    val useSystemVolume by appSettings.useSystemVolume.collectAsState()
    val resumeOnDeviceReconnect by appSettings.resumeOnDeviceReconnect.collectAsState()
    val autoPlayOnLaunch by appSettings.autoPlayOnLaunch.collectAsState()
    val audioOffloadEnabled by appSettings.audioOffloadEnabled.collectAsState()
    val isAudioOffloadActive by appSettings.isAudioOffloadActive.collectAsState()
    val batterySaverEnabled by appSettings.batterySaverEnabled.collectAsState()
    val batterySaverMode by appSettings.batterySaverMode.collectAsState()
    val batterySaverEnableOffload by appSettings.batterySaverEnableOffload.collectAsState()
    val isOffloadEnforced = batterySaverEnabled && (batterySaverMode == "auto" || (batterySaverMode == "manual" && batterySaverEnableOffload))

    val defaultPlaybackSpeed by appSettings.defaultPlaybackSpeed.collectAsState()
    val useDefaultPlaybackSpeed by appSettings.useDefaultPlaybackSpeed.collectAsState()
    var showDefaultSpeedDialog by remember { mutableStateOf(false) }
    val playbackRulesStore = remember(context) { PlaybackRulesStore.getInstance(context) }
    val queueEndPause by playbackRulesStore.queueEndPause.collectAsState()
    val globalPlaybackRule by playbackRulesStore.globalRule.collectAsState()
    val songPlaybackRules by playbackRulesStore.songRules.collectAsState()
    val playlistPlaybackRules by playbackRulesStore.playlistRules.collectAsState()
    val activePlaybackPlaylistId by playbackRulesStore.activePlaylistId.collectAsState()
    val ruleSong by musicViewModel.currentSong.collectAsState()
    var ruleDialogRequest by remember { mutableStateOf<PlaybackRuleDialogRequest?>(null) }

    val audioRoutingMode by appSettings.audioRoutingMode.collectAsState()
    val isBitPerfect = chromahub.rhythm.app.infrastructure.audio.output.ProfessionalAudioPolicy.isStrictMode(audioRoutingMode)

    CollapsibleHeaderScreen(
        title = context.getString(R.string.settings_playback_title),
        showBackButton = true,
        onBackClick = onBackClick
    ) { modifier ->
        val settingGroups = listOf(
            SettingGroup(
                title = context.getString(R.string.settings_section_volume_device),
                items = listOf(
                    SettingItem(
                        icon = RhythmIcons.Player.VolumeUp,
                        title = context.getString(R.string.settings_system_volume),
                        description = context.getString(R.string.settings_system_volume_desc),
                        toggleState = useSystemVolume,
                        onToggleChange = { musicViewModel.setUseSystemVolumeMode(it) }
                    ),
                    SettingItem(
                        icon = MaterialSymbolIcon("bluetooth_connected", filled = true),
                        title = context.getString(R.string.settings_resume_on_device_reconnect),
                        description = context.getString(R.string.settings_resume_on_device_reconnect_desc),
                        toggleState = resumeOnDeviceReconnect,
                        onToggleChange = { appSettings.setResumeOnDeviceReconnect(it) }
                    )
                )
            ),
            SettingGroup(
                title = context.getString(R.string.settings_playback_persistence),
                items = listOf(
                    SettingItem(
                        icon = RhythmIcons.Repeat,
                        title = context.getString(R.string.settings_remember_repeat_mode),
                        description = context.getString(R.string.settings_remember_repeat_mode_desc),
                        toggleState = repeatModePersistence,
                        onToggleChange = { appSettings.setRepeatModePersistence(it) }
                    ),
                    SettingItem(
                        icon = RhythmIcons.Shuffle,
                        title = context.getString(R.string.settings_remember_shuffle_mode),
                        description = context.getString(R.string.settings_remember_shuffle_mode_desc),
                        toggleState = shuffleModePersistence,
                        onToggleChange = { appSettings.setShuffleModePersistence(it) }
                    ),
                    SettingItem(
                        icon = MaterialSymbolIcon("shuffle_on", filled = true),
                        title = context.getString(R.string.settings_keep_shuffle_on_selection),
                        description = context.getString(R.string.settings_keep_shuffle_on_selection_desc),
                        toggleState = keepShuffleOnSelection,
                        onToggleChange = { appSettings.setKeepShuffleOnSelection(it) }
                    ),
                    SettingItem(
                        icon = MaterialSymbolIcon("stop_circle", filled = true),
                        title = context.getString(R.string.settings_stop_playback_on_close),
                        description = context.getString(R.string.settings_stop_playback_on_close_desc),
                        toggleState = stopPlaybackOnAppClose,
                        onToggleChange = { appSettings.setStopPlaybackOnAppClose(it) }
                    ),
                    SettingItem(
                        icon = RhythmIcons.Play,
                        title = context.getString(R.string.settings_auto_play_on_launch),
                        description = context.getString(R.string.settings_auto_play_on_launch_desc),
                        toggleState = autoPlayOnLaunch,
                        onToggleChange = { appSettings.setAutoPlayOnLaunch(it) }
                    ),
                    SettingItem(
                        icon = RhythmIcons.Player.Speed,
                        title = context.getString(R.string.use_default_playback_speed),
                        description = context.getString(R.string.use_default_playback_speed_desc),
                        toggleState = useDefaultPlaybackSpeed,
                        onToggleChange = { appSettings.setUseDefaultPlaybackSpeed(it) }
                    ),
                    SettingItem(
                        icon = MaterialSymbolIcon("skip_previous", filled = true),
                        title = context.getString(R.string.previous_restart),
                        description = context.getString(R.string.previous_restart_hint),
                        toggleState = restartPrevious,
                        onToggleChange = appSettings::setRestartPrevious
                    ),
                    SettingItem(
                        icon = MaterialSymbolIcon("pace", filled = true),
                        title = context.getString(R.string.default_playback_speed),
                        description = "${String.format(java.util.Locale.US, "%.3f", defaultPlaybackSpeed).dropLastWhile { it == '0' }.dropLastWhile { it == '.' }}x — ${context.getString(R.string.default_playback_speed_desc)}",
                        onClick = { showDefaultSpeedDialog = true }
                    )
                )
            ),
            SettingGroup(
                title = context.getString(R.string.settings_audio_effects),
                items = listOf(
                    SettingItem(
                        icon = MaterialSymbolIcon("graphic_eq", filled = true),
                        title = context.getString(R.string.settings_gapless_playback),
                        description = context.getString(R.string.settings_gapless_playback_desc),
                        toggleState = gaplessEnabled,
                        onToggleChange = { appSettings.setGaplessPlayback(it) }
                    ),
                    SettingItem(
                        icon = MaterialSymbolIcon("hearing", filled = true),
                        title = context.getString(R.string.settings_skip_silence),
                        description = when {
                            isBitPerfect -> context.getString(R.string.audio_routing_bit_perfect_disabled_effect)
                            isOffloadEnforced -> "Unavailable in Lite Mode"
                            isAudioOffloadActive && !skipSilenceEnabled -> "Unavailable while Audio Offload is active"
                            else -> context.getString(R.string.settings_skip_silence_desc)
                        },
                        toggleState = if (isOffloadEnforced || isAudioOffloadActive || isBitPerfect) false else skipSilenceEnabled,
                        onToggleChange = {
                            if (!isOffloadEnforced && !isAudioOffloadActive && !isBitPerfect) {
                                appSettings.setSkipSilenceEnabled(it)
                            }
                        },
                        enabled = !isOffloadEnforced && !isAudioOffloadActive && !isBitPerfect
                    ),
                    SettingItem(
                        icon = MaterialSymbolIcon("compare_arrows", filled = true),
                        title = context.getString(R.string.settings_crossfade),
                        description = when {
                            isBitPerfect -> context.getString(R.string.audio_routing_bit_perfect_disabled_effect)
                            isOffloadEnforced -> "Unavailable in Lite Mode"
                            crossfadeEnabled -> "${context.getString(R.string.status_active)} • ${String.format(java.util.Locale.US, "%.1f", crossfadeDuration)}s"
                            isAudioOffloadActive -> "${context.getString(R.string.status_disabled)} • Turns off Audio Offload if enabled"
                            else -> context.getString(R.string.settings_crossfade_desc)
                        },
                        onClick = { if (!isBitPerfect) onNavigateTo(SettingsRoutes.CROSSFADE) },
                        enabled = !isBitPerfect
                    ),
                    SettingItem(
                        icon = MaterialSymbolIcon("spatial_audio_off", filled = true),
                        title = context.getString(R.string.settings_mono_audio),
                        description = when {
                            isBitPerfect -> context.getString(R.string.audio_routing_bit_perfect_disabled_effect)
                            isOffloadEnforced -> "Unavailable in Lite Mode"
                            isAudioOffloadActive && !monoAudioEnabled -> "Turns off Audio Offload when enabled"
                            else -> context.getString(R.string.settings_mono_audio_desc)
                        },
                        toggleState = if (isOffloadEnforced || isBitPerfect) false else monoAudioEnabled,
                        onToggleChange = { if (!isOffloadEnforced && !isBitPerfect) musicViewModel.setMonoAudioEnabled(it) },
                        enabled = !isOffloadEnforced && !isBitPerfect
                    ),
                    SettingItem(
                        icon = MaterialSymbolIcon("equalizer", filled = true),
                        title = context.getString(R.string.replay_gain),
                        description = when {
                            isBitPerfect -> context.getString(R.string.audio_routing_bit_perfect_disabled_effect)
                            isOffloadEnforced -> "Unavailable in Lite Mode"
                            isAudioOffloadActive && !replayGain -> "Turns off Audio Offload when enabled"
                            else -> context.getString(R.string.replay_gain_desc)
                        },
                        onClick = { if (!isBitPerfect) onNavigateTo(SettingsRoutes.REPLAY_GAIN) },
                        enabled = !isBitPerfect
                    )
                )
            ),
            SettingGroup(
                title = context.getString(R.string.settings_section_audio_playback),
                items = listOf(
                    SettingItem(
                        icon = MaterialSymbolIcon("bolt", filled = true),
                        title = context.getString(R.string.settingsscreen_audio_offload),
                        description = when {
                            isBitPerfect -> context.getString(R.string.audio_routing_bit_perfect_disabled_effect)
                            isOffloadEnforced -> "Always enabled in Lite Mode"
                            else -> context.getString(R.string.settingsscreen_audio_offload_desc)
                        },
                        toggleState = if (isOffloadEnforced) true else if (isBitPerfect) false else audioOffloadEnabled,
                        onToggleChange = { if (!isOffloadEnforced && !isBitPerfect) appSettings.setAudioOffloadEnabled(it) },
                        enabled = !isOffloadEnforced && !isBitPerfect
                    ),
                    SettingItem(
                        icon = MaterialSymbolIcon("tune", filled = true),
                        title = context.getString(R.string.settings_category_audio_engine_title),
                        description = context.getString(R.string.settings_category_audio_engine_desc),
                        onClick = { onNavigateTo(SettingsRoutes.AUDIO_ENGINE) }
                    ),
                    SettingItem(
                        icon = MaterialSymbolIcon("perm_device_information", filled = true),
                        title = context.getString(R.string.settings_category_device_capabilities_title),
                        description = context.getString(R.string.settings_category_device_capabilities_desc),
                        onClick = { onNavigateTo(SettingsRoutes.DEVICE_CAPABILITIES) }
                    )
                )
            ),
            SettingGroup(
                title = context.getString(R.string.settings_time_display),
                items = listOf(
                    SettingItem(
                        icon = RhythmIcons.AccessTime,
                        title = context.getString(R.string.settings_use_hours),
                        description = if (useHoursInTimeFormat) context.getString(R.string.settings_use_hours_enabled) else context.getString(R.string.settings_use_hours_disabled),
                        toggleState = useHoursInTimeFormat,
                        onToggleChange = { appSettings.setUseHoursInTimeFormat(it) }
                    ),
                    SettingItem(
                        icon = MaterialSymbolIcon("timelapse", filled = true),
                        title = context.getString(R.string.settings_show_remaining_time),
                        description = context.getString(R.string.settings_show_remaining_time_desc),
                        toggleState = showRemainingTime,
                        onToggleChange = { appSettings.setShowRemainingTime(it) }
                    )
                )
            ),
            SettingGroup(
                title = context.getString(R.string.playback_rules_title),
                items = listOf(
                    SettingItem(
                        icon = MaterialSymbolIcon("pause_circle", filled = true),
                        title = context.getString(R.string.queue_end_pause_title),
                        description = context.getString(R.string.queue_end_pause_desc),
                        toggleState = queueEndPause,
                        onToggleChange = { playbackRulesStore.setQueueEndPause(it) }
                    ),
                    SettingItem(
                        icon = MaterialSymbolIcon("timer", filled = true),
                        title = context.getString(R.string.track_gap_title),
                        description = if ((globalPlaybackRule.trackGapMs ?: 0L) > 0L) {
                            context.getString(R.string.track_gap_desc_enabled, formatRuleSecondsValue(globalPlaybackRule.trackGapMs!!))
                        } else {
                            context.getString(R.string.rule_disabled)
                        },
                        onClick = { ruleDialogRequest = PlaybackRuleDialogRequest(PlaybackRuleDialogMode.TRACK_GAP) }
                    ),
                    SettingItem(
                        icon = MaterialSymbolIcon("skip_next", filled = true),
                        title = context.getString(R.string.skip_intro_title),
                        description = if ((globalPlaybackRule.skipIntroMs ?: 0L) > 0L) {
                            context.getString(R.string.skip_intro_desc_enabled, formatRuleSecondsValue(globalPlaybackRule.skipIntroMs!!))
                        } else {
                            context.getString(R.string.rule_disabled)
                        },
                        onClick = { ruleDialogRequest = PlaybackRuleDialogRequest(PlaybackRuleDialogMode.SKIP_INTRO) }
                    ),
                    SettingItem(
                        icon = MaterialSymbolIcon("skip_next", filled = true),
                        title = context.getString(R.string.skip_outro_title),
                        description = if ((globalPlaybackRule.skipOutroMs ?: 0L) > 0L) {
                            context.getString(R.string.skip_outro_desc_enabled, formatRuleSecondsValue(globalPlaybackRule.skipOutroMs!!))
                        } else {
                            context.getString(R.string.rule_disabled)
                        },
                        onClick = { ruleDialogRequest = PlaybackRuleDialogRequest(PlaybackRuleDialogMode.SKIP_OUTRO) }
                    ),
                    SettingItem(
                        icon = MaterialSymbolIcon("repeat_one", filled = true),
                        title = context.getString(R.string.repeat_one_count_title),
                        description = if ((globalPlaybackRule.repeatOneCount ?: 0) > 0) {
                            context.getString(R.string.repeat_one_count_desc_enabled, globalPlaybackRule.repeatOneCount!!)
                        } else {
                            context.getString(R.string.repeat_one_count_desc_unlimited)
                        },
                        onClick = { ruleDialogRequest = PlaybackRuleDialogRequest(PlaybackRuleDialogMode.REPEAT_ONE) }
                    ),
                    SettingItem(
                        icon = MaterialSymbolIcon("music_note", filled = true),
                        title = context.getString(R.string.current_song_rule_title),
                        description = if (ruleSong == null) {
                            context.getString(R.string.no_current_song)
                        } else {
                            val suffix = if (ruleSong?.id?.let { songPlaybackRules.containsKey(it) } == true) {
                                context.getString(R.string.rule_override_active)
                            } else {
                                context.getString(R.string.current_song_rule_desc)
                            }
                            "${ruleSong?.title.orEmpty()} · $suffix"
                        },
                        enabled = ruleSong?.id != null,
                        onClick = {
                            ruleSong?.id?.let { songId ->
                                ruleDialogRequest = PlaybackRuleDialogRequest(
                                    PlaybackRuleDialogMode.SONG_OVERRIDE,
                                    songId = songId
                                )
                            }
                        }
                    ),
                    SettingItem(
                        icon = MaterialSymbolIcon("queue_music", filled = true),
                        title = context.getString(R.string.current_playlist_rule_title),
                        description = activePlaybackPlaylistId?.let { playlistId ->
                            if (playlistPlaybackRules.containsKey(playlistId)) {
                                context.getString(R.string.rule_override_active)
                            } else {
                                context.getString(R.string.current_playlist_rule_desc)
                            }
                        } ?: context.getString(R.string.no_active_playlist),
                        enabled = activePlaybackPlaylistId != null,
                        onClick = {
                            activePlaybackPlaylistId?.let { playlistId ->
                                ruleDialogRequest = PlaybackRuleDialogRequest(
                                    PlaybackRuleDialogMode.PLAYLIST_OVERRIDE,
                                    playlistId = playlistId
                                )
                            }
                        }
                    )
                )
            )
        )

        LazyColumn(
            contentPadding = PaddingValues(bottom = 24.dp + LocalMiniPlayerPadding.current.calculateBottomPadding()),
            modifier = modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.background)
                .padding(horizontal = 24.dp)
        ) {
            items(
                items = settingGroups,
                key = { "playback_${it.title}" },
                contentType = { "settingGroup" }
            ) { group ->
                Spacer(modifier = Modifier.height(24.dp))

                val materialItems = group.items.map { item ->
                    Material3SettingsItem(
                        icon = item.icon,
                        settingKey = item.settingKey,
                        settingTitle = item.title,
                        title = { Text(item.title) },
                        description = item.description?.let { desc -> { Text(desc) } },
                        trailingContent = when {
                            item.toggleState != null && item.onClick != null -> {
                                {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Icon(
                                            imageVector = MaterialSymbolIcon("arrow_forward_ios", filled = true),
                                            contentDescription = context.getString(R.string.cd_navigate),
                                            modifier = Modifier.size(16.dp),
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f)
                                        )
                                        Spacer(modifier = Modifier.width(12.dp))
                                        Box(
                                            modifier = Modifier
                                                .width(1.dp)
                                                .height(20.dp)
                                                .background(MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.3f))
                                        )
                                        Spacer(modifier = Modifier.width(12.dp))
                                        TunerAnimatedSwitch(
                                            checked = item.toggleState,
                                            onCheckedChange = {
                                                item.onToggleChange?.invoke(it)
                                            }
                                        )
                                    }
                                }
                            }
                            item.toggleState != null -> {
                                {
                                    TunerAnimatedSwitch(
                                        checked = item.toggleState,
                                        onCheckedChange = {
                                            item.onToggleChange?.invoke(it)
                                        }
                                    )
                                }
                            }
                            item.onClick != null -> {
                                {
                                    Icon(
                                        imageVector = MaterialSymbolIcon("arrow_forward_ios", filled = true),
                                        contentDescription = context.getString(R.string.cd_navigate),
                                        modifier = Modifier.size(16.dp),
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                            else -> null
                        },
                        isHighlighted = item.toggleState == true,
                        enabled = item.enabled,
                        onClick = when {
                            item.onClick != null -> {
                                {
                                    HapticUtils.performHapticFeedback(context, hapticFeedback, HapticType.HEAVY)
                                    item.onClick.invoke()
                                }
                            }

                            item.toggleState != null && item.onToggleChange != null -> {
                                {
                                    HapticUtils.performHapticFeedback(context, hapticFeedback, HapticType.LIGHT)
                                    item.onToggleChange.invoke(!item.toggleState)
                                }
                            }

                            else -> null
                        }
                    )
                }

                Material3SettingsGroup(
                    title = group.title,
                    items = materialItems,
                    containerColor = MaterialTheme.colorScheme.surfaceContainer
                )
            }

            item(key = "playback_bottom_spacer") { Spacer(modifier = Modifier.height(100.dp)) }
        }

        if (showDefaultSpeedDialog) {
            PlaybackSpeedDialog(
                currentSpeed = defaultPlaybackSpeed,
                syncEnabled = false,
                onDismiss = { showDefaultSpeedDialog = false },
                onSave = { speed ->
                    appSettings.setDefaultPlaybackSpeed(speed)
                    showDefaultSpeedDialog = false
                }
            )
        }
        ruleDialogRequest?.let { request ->
            when (request.mode) {
                PlaybackRuleDialogMode.SONG_OVERRIDE -> {
                    val existing = request.songId?.let { songPlaybackRules[it] }
                    PlaybackRuleEditDialog(
                        request = request,
                        existing = existing,
                        onDismiss = { ruleDialogRequest = null },
                        onSave = { rule ->
                            request.songId?.let { playbackRulesStore.setSongRule(it, rule) }
                            ruleDialogRequest = null
                        }
                    )
                }
                PlaybackRuleDialogMode.PLAYLIST_OVERRIDE -> {
                    val existing = request.playlistId?.let { playlistPlaybackRules[it] }
                    PlaybackRuleEditDialog(
                        request = request,
                        existing = existing,
                        onDismiss = { ruleDialogRequest = null },
                        onSave = { rule ->
                            request.playlistId?.let { playbackRulesStore.setPlaylistRule(it, rule) }
                            ruleDialogRequest = null
                        }
                    )
                }
                PlaybackRuleDialogMode.TRACK_GAP,
                PlaybackRuleDialogMode.SKIP_INTRO,
                PlaybackRuleDialogMode.SKIP_OUTRO,
                PlaybackRuleDialogMode.REPEAT_ONE -> {
                    PlaybackRuleEditDialog(
                        request = request,
                        existing = null,
                        onDismiss = { ruleDialogRequest = null },
                        onSave = { rule ->
                            when (request.mode) {
                                PlaybackRuleDialogMode.TRACK_GAP -> playbackRulesStore.setGlobalTrackGap(rule.trackGapMs ?: 0L)
                                PlaybackRuleDialogMode.SKIP_INTRO -> playbackRulesStore.setGlobalSkipIntro(rule.skipIntroMs ?: 0L)
                                PlaybackRuleDialogMode.SKIP_OUTRO -> playbackRulesStore.setGlobalSkipOutro(rule.skipOutroMs ?: 0L)
                                PlaybackRuleDialogMode.REPEAT_ONE -> playbackRulesStore.setGlobalRepeatOneCount(rule.repeatOneCount ?: 0)
                                else -> Unit
                            }
                            ruleDialogRequest = null
                        }
                    )
                }
            }
        }
    }
}

private enum class PlaybackRuleDialogMode {
    TRACK_GAP, SKIP_INTRO, SKIP_OUTRO, REPEAT_ONE, SONG_OVERRIDE, PLAYLIST_OVERRIDE
}

private data class PlaybackRuleDialogRequest(
    val mode: PlaybackRuleDialogMode,
    val songId: String? = null,
    val playlistId: String? = null
)

private fun formatRuleSecondsValue(ms: Long): String {
    val tenths = (ms.coerceAtLeast(0L) + 50L) / 100L
    return if (tenths % 10L == 0L) (tenths / 10L).toString() else "${tenths / 10L}.${tenths % 10L}"
}

private fun formatRuleSecondsInput(ms: Long?): String =
    ms?.takeIf { it > 0L }?.let { formatRuleSecondsValue(it) }.orEmpty()

@Composable
private fun PlaybackRuleEditDialog(
    request: PlaybackRuleDialogRequest,
    existing: PlaybackRule?,
    onDismiss: () -> Unit,
    onSave: (PlaybackRule) -> Unit
) {
    val context = LocalContext.current
    val isOverride = request.mode == PlaybackRuleDialogMode.SONG_OVERRIDE ||
        request.mode == PlaybackRuleDialogMode.PLAYLIST_OVERRIDE
    val globalRule = PlaybackRulesStore.getInstance(context).globalRule.collectAsState().value

    val initialGap = when (request.mode) {
        PlaybackRuleDialogMode.TRACK_GAP -> formatRuleSecondsInput(globalRule.trackGapMs)
        PlaybackRuleDialogMode.SONG_OVERRIDE -> existing?.trackGapMs?.let { formatRuleSecondsValue(it) } ?: ""
        PlaybackRuleDialogMode.PLAYLIST_OVERRIDE -> existing?.trackGapMs?.let { formatRuleSecondsValue(it) } ?: ""
        else -> ""
    }
    val initialIntro = when (request.mode) {
        PlaybackRuleDialogMode.SKIP_INTRO -> formatRuleSecondsInput(globalRule.skipIntroMs)
        PlaybackRuleDialogMode.SONG_OVERRIDE -> existing?.skipIntroMs?.let { formatRuleSecondsValue(it) } ?: ""
        PlaybackRuleDialogMode.PLAYLIST_OVERRIDE -> existing?.skipIntroMs?.let { formatRuleSecondsValue(it) } ?: ""
        else -> ""
    }
    val initialOutro = when (request.mode) {
        PlaybackRuleDialogMode.SKIP_OUTRO -> formatRuleSecondsInput(globalRule.skipOutroMs)
        PlaybackRuleDialogMode.SONG_OVERRIDE -> existing?.skipOutroMs?.let { formatRuleSecondsValue(it) } ?: ""
        PlaybackRuleDialogMode.PLAYLIST_OVERRIDE -> existing?.skipOutroMs?.let { formatRuleSecondsValue(it) } ?: ""
        else -> ""
    }
    val initialRepeat = when (request.mode) {
        PlaybackRuleDialogMode.REPEAT_ONE -> (globalRule.repeatOneCount ?: 0).takeIf { it > 0 }?.toString().orEmpty()
        PlaybackRuleDialogMode.SONG_OVERRIDE -> existing?.repeatOneCount?.toString().orEmpty()
        PlaybackRuleDialogMode.PLAYLIST_OVERRIDE -> existing?.repeatOneCount?.toString().orEmpty()
        else -> ""
    }

    var gapText by remember(request.mode, request.songId, request.playlistId) { mutableStateOf(initialGap) }
    var introText by remember(request.mode, request.songId, request.playlistId) { mutableStateOf(initialIntro) }
    var outroText by remember(request.mode, request.songId, request.playlistId) { mutableStateOf(initialOutro) }
    var repeatText by remember(request.mode, request.songId, request.playlistId) { mutableStateOf(initialRepeat) }
    var error by remember { mutableStateOf<String?>(null) }

    val showGap = request.mode == PlaybackRuleDialogMode.TRACK_GAP || isOverride
    val showIntro = request.mode == PlaybackRuleDialogMode.SKIP_INTRO || isOverride
    val showOutro = request.mode == PlaybackRuleDialogMode.SKIP_OUTRO || isOverride
    val showRepeat = request.mode == PlaybackRuleDialogMode.REPEAT_ONE || isOverride
    val title = when (request.mode) {
        PlaybackRuleDialogMode.TRACK_GAP -> context.getString(R.string.track_gap_title)
        PlaybackRuleDialogMode.SKIP_INTRO -> context.getString(R.string.skip_intro_title)
        PlaybackRuleDialogMode.SKIP_OUTRO -> context.getString(R.string.skip_outro_title)
        PlaybackRuleDialogMode.REPEAT_ONE -> context.getString(R.string.repeat_one_count_title)
        PlaybackRuleDialogMode.SONG_OVERRIDE -> context.getString(R.string.current_song_rule_title)
        PlaybackRuleDialogMode.PLAYLIST_OVERRIDE -> context.getString(R.string.current_playlist_rule_title)
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (isOverride) {
                    Text(
                        context.getString(R.string.rule_inherit_hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                if (showGap) {
                    OutlinedTextField(
                        value = gapText,
                        onValueChange = { gapText = it; error = null },
                        label = { Text(context.getString(R.string.rule_track_gap_label)) },
                        singleLine = true
                    )
                }
                if (showIntro) {
                    OutlinedTextField(
                        value = introText,
                        onValueChange = { introText = it; error = null },
                        label = { Text(context.getString(R.string.rule_skip_intro_label)) },
                        singleLine = true
                    )
                }
                if (showOutro) {
                    OutlinedTextField(
                        value = outroText,
                        onValueChange = { outroText = it; error = null },
                        label = { Text(context.getString(R.string.rule_skip_outro_label)) },
                        singleLine = true
                    )
                }
                if (showRepeat) {
                    OutlinedTextField(
                        value = repeatText,
                        onValueChange = { repeatText = it; error = null },
                        label = { Text(context.getString(R.string.rule_repeat_one_label)) },
                        singleLine = true
                    )
                }
                error?.let {
                    Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                fun seconds(raw: String, maxSeconds: Double): Long? {
                    if (raw.isBlank()) return if (isOverride) null else 0L
                    val value = raw.trim().replace(',', '.').toDoubleOrNull() ?: return -1L
                    if (value < 0.0 || value > maxSeconds) return -1L
                    return (value * 1000.0).roundToLong()
                }
                fun invalidSeconds(raw: String, maxSeconds: Double): Boolean {
                    if (raw.isBlank()) return false
                    val value = raw.trim().replace(',', '.').toDoubleOrNull() ?: return true
                    return value < 0.0 || value > maxSeconds
                }
                if ((showGap && invalidSeconds(gapText, 30.0)) ||
                    (showIntro && invalidSeconds(introText, 60.0)) ||
                    (showOutro && invalidSeconds(outroText, 60.0))
                ) {
                    error = context.getString(R.string.rule_invalid)
                    return@TextButton
                }
                val repeatValue: Int? = if (showRepeat) {
                    if (repeatText.isBlank()) {
                        if (isOverride) null else 0
                    } else {
                        val parsed = repeatText.trim().toIntOrNull()
                        if (parsed == null || parsed < 0 || parsed > PlaybackRulesStore.MAX_REPEAT_ONE_COUNT) {
                            error = context.getString(R.string.rule_invalid)
                            return@TextButton
                        }
                        parsed
                    }
                } else null
                val rule = PlaybackRule(
                    trackGapMs = if (showGap) seconds(gapText, 30.0) else null,
                    skipIntroMs = if (showIntro) seconds(introText, 60.0) else null,
                    skipOutroMs = if (showOutro) seconds(outroText, 60.0) else null,
                    repeatOneCount = repeatValue
                )
                if (showGap && rule.trackGapMs == -1L ||
                    showIntro && rule.skipIntroMs == -1L ||
                    showOutro && rule.skipOutroMs == -1L
                ) {
                    error = context.getString(R.string.rule_invalid)
                    return@TextButton
                }
                onSave(rule)
            }) { Text(context.getString(R.string.rule_save)) }
        },
        dismissButton = {
            Row {
                if (isOverride && existing != null) {
                    TextButton(onClick = {
                        onSave(PlaybackRule())
                    }) { Text(context.getString(R.string.rule_clear)) }
                }
                TextButton(onClick = onDismiss) { Text(context.getString(R.string.rule_cancel)) }
            }
        }
    )
}
