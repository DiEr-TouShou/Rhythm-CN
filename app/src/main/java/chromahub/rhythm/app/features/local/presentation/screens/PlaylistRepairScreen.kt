package chromahub.rhythm.app.features.local.presentation.screens

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import chromahub.rhythm.app.R
import chromahub.rhythm.app.features.local.data.database.RhythmDatabase
import chromahub.rhythm.app.features.local.data.database.entity.SongEntity
import chromahub.rhythm.app.features.local.data.playlist.PlaylistMatchOutcome
import chromahub.rhythm.app.features.local.data.playlist.PlaylistRepairManager
import chromahub.rhythm.app.features.local.data.playlist.PlaylistTrackApplyResult
import chromahub.rhythm.app.features.local.data.playlist.PlaylistTrackMatcher
import chromahub.rhythm.app.features.local.data.playlist.PlaylistTrackRow
import chromahub.rhythm.app.shared.presentation.components.icons.Icon
import chromahub.rhythm.app.shared.presentation.components.icons.RhythmIcons
import kotlinx.coroutines.launch
import java.util.Locale

/**
 * Standalone repair page for the stale (file missing / moved) entries of one
 * playlist. Every stale entry is shown as an error-colored row with its
 * snapshot title/artist/path and offers:
 *  - "重新匹配": auto-match; when several local candidates exist a chooser
 *    dialog lists them and never picks one arbitrarily.
 *  - "移除": deletes the stale entry from the playlist.
 * Top actions repair the whole playlist or clear all stale entries in it.
 */
@Composable
fun PlaylistRepairScreen(
    playlistId: String,
    playlistName: String,
    onBack: () -> Unit,
    onPlaylistsChanged: () -> Unit = {}
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val appContext = context.applicationContext
    val db = remember(appContext) { RhythmDatabase.getInstance(appContext) }
    val manager = remember(db) { PlaylistRepairManager(db) }

    var tracks by remember { mutableStateOf<List<PlaylistTrackRow>>(emptyList()) }
    var localSongs by remember { mutableStateOf<List<SongEntity>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var busy by remember { mutableStateOf(false) }
    var refreshKey by remember { mutableStateOf(0) }
    var dialogTrack by remember { mutableStateOf<PlaylistTrackRow?>(null) }
    var dialogCandidates by remember { mutableStateOf<List<SongEntity>>(emptyList()) }

    LaunchedEffect(playlistId, refreshKey) {
        loading = true
        val loadedTracks = runCatching { manager.loadTracks(playlistId) }.getOrDefault(emptyList())
        val songs = runCatching { manager.loadLocalSongs() }.getOrDefault(emptyList())
        tracks = loadedTracks
        localSongs = songs
        loading = false
    }

    fun refreshAfterChange() {
        onPlaylistsChanged()
        refreshKey += 1
    }

    fun showMessage(message: String) {
        Toast.makeText(context, message, Toast.LENGTH_LONG).show()
    }

    fun matchMessage(result: PlaylistTrackApplyResult?, restoredText: String): String = when (result) {
        PlaylistTrackApplyResult.RESTORED -> restoredText
        PlaylistTrackApplyResult.REMOVED_DUPLICATE -> context.getString(R.string.plrep_message_merged)
        PlaylistTrackApplyResult.NOT_FOUND, null -> context.getString(R.string.plrep_message_not_found)
    }

    fun autoMatchTrack(track: PlaylistTrackRow) {
        if (busy) return
        when (val outcome = PlaylistTrackMatcher.findMatches(track.snapshot, localSongs)) {
            is PlaylistMatchOutcome.Auto -> {
                scope.launch {
                    busy = true
                    val result = runCatching { manager.applyManualMatch(playlistId, track.songId, outcome.song.id) }.getOrNull()
                    busy = false
                    showMessage(matchMessage(result, context.getString(R.string.plrep_message_auto_done, outcome.song.title.ifBlank { outcome.song.id })))
                    refreshAfterChange()
                }
            }
            is PlaylistMatchOutcome.NeedsManual -> {
                dialogTrack = track
                dialogCandidates = outcome.candidates
            }
            PlaylistMatchOutcome.NoMatch -> {
                // "重新匹配" is also the manual fallback. A missing or
                // misspelled file path naturally produces no automatic
                // candidate, but every playable local track is still a valid
                // choice for the user. Only report "no candidates" when the
                // local library itself is empty.
                if (localSongs.isEmpty()) {
                    showMessage(context.getString(R.string.plrep_message_no_candidates))
                } else {
                    dialogTrack = track
                    dialogCandidates = localSongs
                }
            }
        }
    }

    fun applyManual(track: PlaylistTrackRow, target: SongEntity) {
        if (busy) return
        dialogTrack = null
        dialogCandidates = emptyList()
        scope.launch {
            busy = true
            val result = runCatching { manager.applyManualMatch(playlistId, track.songId, target.id) }.getOrNull()
            busy = false
            showMessage(matchMessage(result, context.getString(R.string.plrep_message_applied)))
            refreshAfterChange()
        }
    }

    fun removeTrack(track: PlaylistTrackRow) {
        if (busy) return
        scope.launch {
            busy = true
            val removed = runCatching { manager.removeTrack(playlistId, track.songId) }.getOrDefault(false)
            busy = false
            showMessage(context.getString(if (removed) R.string.plrep_message_removed else R.string.plrep_message_not_found))
            refreshAfterChange()
        }
    }

    fun repairWholePlaylist() {
        if (busy) return
        scope.launch {
            busy = true
            val result = runCatching { manager.repairPlaylist(playlistId, localSongs) }.getOrNull()
            busy = false
            val message = if (result == null) {
                context.getString(R.string.plrep_message_failed, "")
            } else {
                val resolvedCount = result.restored + result.removedDuplicates
                if (result.manualRequired > 0) {
                    context.getString(R.string.plrep_message_repaired_with_manual, resolvedCount, result.stillMissing, result.manualRequired)
                } else {
                    context.getString(R.string.plrep_message_repaired, resolvedCount, result.stillMissing)
                }
            }
            showMessage(message)
            refreshAfterChange()
        }
    }

    fun clearStaleTracks() {
        if (busy) return
        scope.launch {
            busy = true
            val removed = runCatching { manager.removeAllStaleTracks(playlistId) }.getOrDefault(0)
            busy = false
            showMessage(context.getString(R.string.plrep_message_cleared, removed))
            refreshAfterChange()
        }
    }

    val staleTracks = tracks.filter { it.isStale }
    val validCount = tracks.count { it.isValid }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(horizontal = 16.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onBack) {
                Icon(
                    icon = RhythmIcons.Back,
                    contentDescription = stringResource(R.string.plrep_back),
                    modifier = Modifier.size(24.dp)
                )
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(R.string.plrep_title),
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (playlistName.isNotBlank()) {
                    Text(
                        text = playlistName,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }

        if (staleTracks.isNotEmpty()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Button(
                    onClick = { repairWholePlaylist() },
                    enabled = !busy,
                    modifier = Modifier.weight(1f)
                ) {
                    Text(
                        text = stringResource(R.string.plrep_action_repair_all),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                OutlinedButton(
                    onClick = { clearStaleTracks() },
                    enabled = !busy,
                    modifier = Modifier.weight(1f)
                ) {
                    Text(
                        text = stringResource(R.string.plrep_action_clear_stale),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }

        when {
            loading -> {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text(
                        text = stringResource(R.string.plrep_loading),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            staleTracks.isEmpty() && validCount == 0 -> {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text(
                        text = stringResource(R.string.plrep_empty),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            else -> {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    contentPadding = PaddingValues(top = 4.dp, bottom = 24.dp)
                ) {
                    if (staleTracks.isNotEmpty()) {
                        item(key = "plrep_stale_header") {
                            Text(
                                text = stringResource(R.string.plrep_section_stale) + " (${staleTracks.size})",
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.error,
                                modifier = Modifier.padding(vertical = 4.dp)
                            )
                        }
                        items(staleTracks, key = { "plrep_stale_" + it.songId }) { track ->
                            StaleTrackRow(
                                track = track,
                                enabled = !busy,
                                onAutoMatch = { autoMatchTrack(track) },
                                onRemove = { removeTrack(track) }
                            )
                        }
                    }
                    if (validCount > 0) {
                        item(key = "plrep_valid_header") {
                            Text(
                                text = stringResource(R.string.plrep_section_valid) + " ($validCount)",
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(top = 8.dp, bottom = 4.dp)
                            )
                        }
                        item(key = "plrep_valid_note") {
                            Text(
                                text = stringResource(R.string.plrep_section_valid_more, validCount),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        }
    }

    val currentDialogTrack = dialogTrack
    if (currentDialogTrack != null) {
        AlertDialog(
            onDismissRequest = {
                dialogTrack = null
                dialogCandidates = emptyList()
            },
            title = { Text(text = stringResource(R.string.plrep_manual_title)) },
            text = {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 380.dp)
                        .verticalScroll(rememberScrollState())
                ) {
                    Text(
                        text = stringResource(R.string.plrep_manual_subtitle, dialogCandidates.size),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = currentDialogTrack.displayTitle.ifBlank { stringResource(R.string.plrep_stale_title_unknown) } +
                            if (currentDialogTrack.displayArtist.isNotBlank()) " · " + currentDialogTrack.displayArtist else "",
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.padding(top = 8.dp, bottom = 8.dp)
                    )
                    dialogCandidates.forEach { candidate ->
                        Surface(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 3.dp)
                                .clickable(enabled = !busy) { applyManual(currentDialogTrack, candidate) },
                            shape = RoundedCornerShape(10.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
                        ) {
                            Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
                                Text(
                                    text = candidate.title.ifBlank { candidate.id },
                                    style = MaterialTheme.typography.bodyMedium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                val subtitle = buildString {
                                    if (candidate.artist.isNotBlank()) append(candidate.artist)
                                    if (candidate.album.isNotBlank()) {
                                        if (isNotEmpty()) append(" · ")
                                        append(candidate.album)
                                    }
                                }
                                if (subtitle.isNotBlank()) {
                                    Text(
                                        text = subtitle,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                Text(
                                    text = stringResource(R.string.plrep_candidate_duration, formatDuration(candidate.duration)),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    dialogTrack = null
                    dialogCandidates = emptyList()
                }) {
                    Text(text = stringResource(R.string.plrep_action_skip))
                }
            }
        )
    }
}

@Composable
private fun StaleTrackRow(
    track: PlaylistTrackRow,
    enabled: Boolean,
    onAutoMatch: () -> Unit,
    onRemove: () -> Unit
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.45f)
    ) {
        Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = track.displayTitle.ifBlank { stringResource(R.string.plrep_stale_title_unknown) },
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.62f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = stringResource(R.string.plrep_stale_badge),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.error
                )
            }
            Text(
                text = track.displayArtist.ifBlank { stringResource(R.string.plrep_stale_artist_unknown) },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            val location = track.location
            if (location.isNotBlank()) {
                Text(
                    text = location,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.75f),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 2.dp)
                )
            }
            Row(
                modifier = Modifier.padding(top = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                TextButton(
                    onClick = onAutoMatch,
                    enabled = enabled,
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp)
                ) {
                    Text(text = stringResource(R.string.plrep_action_rematch))
                }
                TextButton(
                    onClick = onRemove,
                    enabled = enabled,
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp)
                ) {
                    Text(
                        text = stringResource(R.string.plrep_action_remove),
                        color = MaterialTheme.colorScheme.error
                    )
                }
            }
        }
    }
}

/**
 * Error-colored summary banner shown in the playlist detail header when the
 * playlist has stale (snapshot-only) entries. Tapping the action opens
 * [PlaylistRepairScreen] for that playlist.
 */
@Composable
fun PlaylistStaleBanner(
    count: Int,
    onOpen: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = 6.dp),
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.6f)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 4.dp)
        ) {
            Text(
                text = stringResource(R.string.plrep_banner, count),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onErrorContainer,
                modifier = Modifier.weight(1f)
            )
            TextButton(onClick = onOpen) {
                Text(
                    text = stringResource(R.string.plrep_banner_action),
                    color = MaterialTheme.colorScheme.error
                )
            }
        }
    }
}

private fun formatDuration(durationMs: Long): String {
    if (durationMs <= 0L) return "0:00"
    val totalSeconds = durationMs / 1000
    val minutes = totalSeconds / 60
    val seconds = totalSeconds % 60
    return String.format(Locale.US, "%d:%02d", minutes, seconds)
}
