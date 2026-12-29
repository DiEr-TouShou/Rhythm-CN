// SPDX-License-Identifier: GPL-3.0-or-later
package chromahub.rhythm.app.shared.presentation.components.lyrics

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import chromahub.rhythm.app.shared.data.model.LyricsApiPriority
import chromahub.rhythm.app.features.local.data.repository.MusicRepository
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import chromahub.rhythm.app.R
import chromahub.rhythm.app.infrastructure.service.DesktopLyrics
import chromahub.rhythm.app.network.*
import chromahub.rhythm.app.shared.data.model.AppSettings
import chromahub.rhythm.app.shared.data.model.LyricsData
import chromahub.rhythm.app.shared.data.model.Song
import kotlinx.coroutines.*

@Composable
internal fun DesktopLyricControl(compact: Boolean = false, status: Boolean = false) {
    val key = if (status) "status_enabled" else "enabled"
    val context = LocalContext.current
    val prefs = remember { DesktopLyrics.prefs(context) }
    var allowed by remember { mutableStateOf(Settings.canDrawOverlays(context)) }
    var enabled by remember { mutableStateOf(prefs.getBoolean(key, false)) }
    var locked by remember { mutableStateOf(prefs.getBoolean("locked", false)) }
    DisposableEffect(prefs) {
        val listener = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, _ ->
            enabled = prefs.getBoolean(key, false)
            locked = prefs.getBoolean("locked", false)
        }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        onDispose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }
    fun toggle(on: Boolean) {
        val edit = prefs.edit().putBoolean(key, on)
        if (!status) edit.putBoolean("locked", false)
        edit.apply()
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        allowed = Settings.canDrawOverlays(context)
        toggle(allowed)
    }
    fun change(on: Boolean) {
        allowed = Settings.canDrawOverlays(context)
        if (!on || allowed) toggle(on)
        else runCatching {
            permission.launch(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:" + context.packageName)))
        }.onFailure { Toast.makeText(context, R.string.desktop_permission, Toast.LENGTH_LONG).show() }
    }
    val active = enabled && allowed
    var customize by remember { mutableStateOf(false) }
    if (customize && status) StatusLyricsDialog(prefs, active, ::change) { customize = false }
    else if (customize) DesktopStyleDialog(prefs, active, locked, { change(it) }) { customize = false }
    if (compact) {
        TextButton(onClick = { customize = true }) {
            Text(stringResource(if (status) R.string.status_lyrics else R.string.desktop_title))
        }
    } else {
        Card(Modifier.fillMaxWidth()) {
            Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(stringResource(if (status) R.string.status_lyrics else R.string.desktop_title), style = MaterialTheme.typography.titleMedium)
                    Text(stringResource(if (!allowed) R.string.desktop_permission else if (status) R.string.status_hint else R.string.desktop_hint),
                        style = MaterialTheme.typography.bodySmall)
                }
                Switch(active, onCheckedChange = { change(it) })
            }
            TextButton(onClick = { customize = true }) {
                Text(stringResource(if (status) R.string.status_adjust else R.string.desktop_style))
            }
            if (!status && active && locked) {
                TextButton(onClick = { prefs.edit().putBoolean("locked", false).apply() }) {
                    Text(stringResource(R.string.desktop_unlock))
                }
            }
        }
    }
}

@Composable
internal fun LyricSearchDialog(song: Song, repository: MusicRepository, close: () -> Unit, applied: () -> Unit) {
    val context = LocalContext.current
    val settings = remember { AppSettings.getInstance(context) }
    val integrations by settings.integrationsEnabled.collectAsState()
    val lrclib by settings.lrclibApiEnabled.collectAsState()
    val scope = rememberCoroutineScope()
    var title by remember { mutableStateOf(song.title) }
    var artist by remember { mutableStateOf(song.artist.takeUnless { it == "<unknown>" || it == "Unknown Artist" }.orEmpty()) }
    val better by settings.betterLyricsApiEnabled.collectAsState()
    val lyrically by settings.lyricallyApiEnabled.collectAsState()
    val preferred by settings.lyricsApiPriority.collectAsState()
    val order = preferred.ordered()
    fun enabled(api: LyricsApiPriority) = when (api) {
        LyricsApiPriority.KUGOU_FIRST -> true // Explicit queries never opt into background lookups.
        LyricsApiPriority.LRCLIB_FIRST -> lrclib
        LyricsApiPriority.BETTERLYRICS_FIRST -> better
        LyricsApiPriority.LYRICALLY_FIRST -> lyrically
    }
    var source by remember(preferred) { mutableStateOf(order.first { enabled(it) }) }
    val kugou = source == LyricsApiPriority.KUGOU_FIRST
    val name = if (kugou) stringResource(R.string.lyric_kugou) else source.displayName
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableIntStateOf(0) }
    var results by remember { mutableStateOf(emptyList<LyricMatch>()) }
    var preview by remember { mutableStateOf<LyricsData?>(null) }
    var selected by remember { mutableStateOf<LyricMatch?>(null) }
    val existing by produceState<LyricsData?>(null, song.id) {
        value = withContext(Dispatchers.IO) { PickedLyrics.get(context, song.id) }
    }
    fun runTask(error: Int = R.string.lyric_query_failed, action: suspend () -> Unit) {
        busy = true
        message = 0
        scope.launch {
            try { action() }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) { message = error }
            finally { busy = false }
        }
    }
    fun apply(data: LyricsData?) = runTask(R.string.lyric_pick_failed) {
        withContext(Dispatchers.IO) { PickedLyrics.set(context, song.id, data) }
        applied()
    }
    fun reset() { results = emptyList(); message = 0 }
    val canSearch = integrations && enabled(source)
    Dialog(
        onDismissRequest = { if (preview != null) preview = null else close() },
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(Modifier.padding(12.dp).widthIn(max = 560.dp).fillMaxWidth().fillMaxHeight(.92f),
            shape = MaterialTheme.shapes.extraLarge) {
            Column(Modifier.padding(18.dp).imePadding(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(if (preview == null) R.string.lyric_query else R.string.lyric_preview),
                        Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                    TextButton(onClick = { if (preview != null) preview = null else close() }) {
                        Text(stringResource(if (preview == null) R.string.desktop_close else R.string.lyric_results))
                    }
                }
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                if (message != 0) Text(stringResource(message), color = MaterialTheme.colorScheme.error)
                val data = preview
                if (data != null) {
                    Text(listOfNotNull(selected?.title, selected?.artist, data.source,
                        selected?.detail?.takeIf { it.isNotBlank() }).joinToString(" · "))
                    if (data.hasSyncedLyrics() || !data.wordByWordLyrics.isNullOrBlank()) {
                        Text(stringResource(if (data.wordByWordLyrics.isNullOrBlank()) R.string.lyrics_line_by_line else R.string.lyrics_word_by_word))
                    }
                    Text(data.syncedLyrics ?: data.getBestLyrics().orEmpty(), Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()))
                    Text(stringResource(R.string.lyric_pick_hint), style = MaterialTheme.typography.bodySmall)
                    Button({ apply(data) }, Modifier.fillMaxWidth(), enabled = !busy) {
                        Text(stringResource(R.string.lyric_pick))
                    }
                } else {
                    LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        item {
                            OutlinedTextField(title, { title = it; reset() }, Modifier.fillMaxWidth(),
                                enabled = !busy, singleLine = true, label = { Text(stringResource(R.string.lyric_track)) })
                            OutlinedTextField(artist, { artist = it; reset() }, Modifier.fillMaxWidth(),
                                enabled = !busy, singleLine = true, label = { Text(stringResource(if (kugou) R.string.lyric_singer_required else R.string.lyric_singer)) })
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                order.forEach { api ->
                                    FilterChip(source == api, { source = api; reset() }, {
                                        Text(if (api == LyricsApiPriority.KUGOU_FIRST) stringResource(R.string.lyric_kugou) else api.displayName)
                                    }, enabled = !busy)
                                }
                            }
                            Text(stringResource(R.string.lyric_query_hint), style = MaterialTheme.typography.bodySmall)
                            if (!canSearch) {
                                TextButton(onClick = {
                                    when (source) {
                                        LyricsApiPriority.KUGOU_FIRST -> settings.setIntegrationsEnabled(true)
                                        LyricsApiPriority.LRCLIB_FIRST -> settings.setLrcLibApiEnabled(true)
                                        LyricsApiPriority.BETTERLYRICS_FIRST -> settings.setBetterLyricsApiEnabled(true)
                                        LyricsApiPriority.LYRICALLY_FIRST -> settings.setLyricallyApiEnabled(true)
                                    }
                                }) { Text(stringResource(R.string.source_enable, name)) }
                            }
                            Button(onClick = {
                                reset()
                                runTask {
                                    results = if (kugou || source == LyricsApiPriority.LRCLIB_FIRST) {
                                        ManualLyrics.search(kugou, title.trim(), artist.trim(), song.duration)
                                    } else {
                                        val data = repository.fetchLyricsFromAPIs(artist.trim(), title.trim(), song.duration, source)
                                        listOfNotNull(data?.let {
                                            LyricMatch(source.name, title.trim(), artist.trim(), 0L, data = it, detail = name)
                                        })
                                    }
                                    if (results.isEmpty()) message = R.string.lyric_not_found
                                }
                            }, enabled = canSearch && title.isNotBlank() && (!kugou || artist.isNotBlank()) && !busy, modifier = Modifier.fillMaxWidth()) {
                                Text(stringResource(R.string.lyric_start_search))
                            }
                            if (existing != null) {
                                TextButton({ apply(null) }, enabled = !busy) { Text(stringResource(R.string.lyric_restore)) }
                            }
                        }
                        items(results, key = { it.id }) { match ->
                            Surface(Modifier.fillMaxWidth().clickable(enabled = !busy && canSearch) {
                                runTask { selected = match; preview = ManualLyrics.preview(match) }
                            }, shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surfaceContainerHigh) {
                                Column(Modifier.padding(12.dp)) {
                                    Text(match.title, style = MaterialTheme.typography.titleMedium)
                                    if (match.detail.isNotBlank()) {
                                        Text(match.detail, style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.primary)
                                    }
                                    val seconds = match.durationMs / 1000
                                    val length = if (seconds > 0) "${seconds / 60}:${(seconds % 60).toString().padStart(2, '0')}" else ""
                                    Text(listOf(match.artist, match.album, length, if (!match.data?.wordByWordLyrics.isNullOrBlank()) stringResource(R.string.lyrics_word_by_word) else if (match.synced) "LRC" else "TXT")
                                        .filter { it.isNotBlank() }.joinToString(" · "), style = MaterialTheme.typography.bodySmall)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
