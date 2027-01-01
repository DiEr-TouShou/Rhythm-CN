/*
 * SPDX-FileCopyrightText: 2024-2026 Anjishnu Nandi <https://github.com/cromaguy>
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package chromahub.rhythm.app.infrastructure.worker

import android.content.Context
import android.util.Log
import androidx.core.net.toUri
import androidx.documentfile.provider.DocumentFile
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import chromahub.rhythm.app.features.local.data.database.RhythmDatabase
import chromahub.rhythm.app.features.local.data.database.entity.PlaylistEntity
import chromahub.rhythm.app.features.local.data.database.entity.PlaylistTrackSnapshotEntity
import chromahub.rhythm.app.features.local.data.database.entity.toSong
import chromahub.rhythm.app.features.local.data.playlist.PlaylistRepairManager
import chromahub.rhythm.app.features.local.data.playlist.PlaylistTrackDraft
import chromahub.rhythm.app.features.local.data.playlist.PlaylistTrackMatcher
import chromahub.rhythm.app.shared.data.model.AppSettings
import chromahub.rhythm.app.shared.data.model.Song
import chromahub.rhythm.app.util.PlaylistImportExportUtils
import chromahub.rhythm.app.util.PlaylistSerializer
import chromahub.rhythm.app.util.diagnostics.SessionMarker
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.UUID

/**
 * Periodically mirrors local playlists as `.m3u8` files in a user-selected SAF directory and
 * imports external `.m3u`/`.m3u8` additions or newer external edits back into Room when
 * continuous sync is configured in [AppSettings.playlistSyncUri].
 */
class M3uSyncWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result = SessionMarker.traceWorker(applicationContext, "m3u_sync") {
        withContext(Dispatchers.IO) {
            val syncUriRaw = AppSettings.getInstance(applicationContext).playlistSyncUri.value
                ?.takeIf { it.isNotBlank() } ?: return@withContext Result.success()

        return@withContext try {
            val treeUri = syncUriRaw.toUri()
            val rootDir = DocumentFile.fromTreeUri(applicationContext, treeUri)
            if (rootDir == null || !rootDir.canRead() || !rootDir.canWrite()) {
                Log.w(TAG, "Configured SAF M3U8 sync directory is missing read/write access")
                return@withContext Result.success()
            }

            val db = RhythmDatabase.getInstance(applicationContext)
            val playlistDao = db.playlistDao()
            val playlists = playlistDao.getAllPlaylists()
            var cachedSongs: List<Song>? = null
            suspend fun getAvailableSongs(): List<Song> {
                return cachedSongs ?: db.songDao().getAllSongs().map { it.toSong() }.also {
                    cachedSongs = it
                }
            }

            val remoteDocsByKey = HashMap<String, DocumentFile>()
            rootDir.listFiles().forEach { doc ->
                val rawName = doc.name ?: return@forEach
                if (!doc.isFile) return@forEach
                if (rawName.endsWith(".m3u8", ignoreCase = true) || rawName.endsWith(".m3u", ignoreCase = true)) {
                    val stem = rawName.substringBeforeLast('.')
                    val key = normalizeSyncKey(stem)
                    val existing = remoteDocsByKey[key]
                    if (existing == null || rawName.endsWith(".m3u8", ignoreCase = true)) {
                        remoteDocsByKey[key] = doc
                    }
                }
            }

            val matchedRemoteKeys = HashSet<String>()

            playlists.forEach { entity ->
                val sanitizedBase = PlaylistImportExportUtils.sanitizeFileName(entity.name)
                val targetName = "$sanitizedBase.m3u8"
                val key = normalizeSyncKey(sanitizedBase)
                val existingDoc = rootDir.findFile(targetName) ?: remoteDocsByKey[key]
                matchedRemoteKeys += key

                val action = decideSyncAction(
                    localModifiedMs = entity.dateModified,
                    remoteModifiedMs = existingDoc?.lastModified() ?: 0L,
                    remoteExists = existingDoc != null
                )

                when (action) {
                    M3uSyncAction.IMPORT_FROM_DOCUMENT -> {
                        val doc = existingDoc ?: return@forEach
                        val content = readDocumentText(doc) ?: return@forEach
                        val parsed = PlaylistSerializer.parseM3u(content)
                        val statuses = PlaylistSerializer.resolveEntriesWithStatus(parsed.entries, getAvailableSongs())
                        if (statuses.isNotEmpty() || parsed.entries.isEmpty()) {
                            val drafts = buildImportTrackDrafts(parsed.entries, statuses)
                            playlistDao.replacePlaylistTracks(entity.id, drafts)
                            playlistDao.insertPlaylist(
                                entity.copy(
                                    dateModified = doc.lastModified().coerceAtLeast(entity.dateModified)
                                )
                            )
                        }
                    }

                    M3uSyncAction.EXPORT_TO_DOCUMENT -> {
                        // Export valid songs AND stale snapshot entries (as their last known
                        // path) so a missing file can be restored on a later import/sync.
                        val tracks = PlaylistRepairManager(db).loadTracks(entity.id)
                        val content = buildString {
                            append("#EXTM3U\n")
                            append("#PLAYLIST:${entity.name}\n")
                            tracks.forEach { track ->
                                val location = track.song?.let { song ->
                                    song.path?.takeIf { it.isNotBlank() } ?: song.uri
                                } ?: track.snapshot.filePath.takeIf { it.isNotBlank() }
                                    ?: track.snapshot.uri
                                if (location.isBlank()) return@forEach
                                val title = track.displayTitle
                                val artist = track.displayArtist
                                val label = if (artist.isBlank()) title else "$artist - $title"
                                append("#EXTINF:${track.durationMs / 1000},$label\n")
                                append("$location\n")
                            }
                        }
                        val docFile = existingDoc ?: rootDir.createFile("application/x-mpegURL", targetName)
                        if (docFile != null) {
                            applicationContext.contentResolver.openOutputStream(docFile.uri, "wt")?.use { out ->
                                out.write(content.toByteArray(Charsets.UTF_8))
                                out.flush()
                            }
                        }
                    }

                    M3uSyncAction.IN_SYNC -> Unit
                }
            }

            // Import brand-new external .m3u / .m3u8 files not yet tracked in Room.
            remoteDocsByKey.forEach { (key, doc) ->
                if (key in matchedRemoteKeys) return@forEach
                val rawName = doc.name ?: return@forEach
                val content = readDocumentText(doc) ?: return@forEach
                val parsed = PlaylistSerializer.parseM3u(content)
                if (parsed.entries.isEmpty()) return@forEach
                val statuses = PlaylistSerializer.resolveEntriesWithStatus(parsed.entries, getAvailableSongs())
                val drafts = buildImportTrackDrafts(parsed.entries, statuses)
                if (drafts.isEmpty()) return@forEach

                val now = doc.lastModified().takeIf { it > 0L } ?: System.currentTimeMillis()
                val playlistId = UUID.randomUUID().toString()
                val playlistName = parsed.name?.takeIf { it.isNotBlank() }
                    ?: rawName.substringBeforeLast('.')
                playlistDao.insertPlaylist(
                    PlaylistEntity(
                        id = playlistId,
                        name = playlistName,
                        dateCreated = now,
                        dateModified = now,
                        artworkUri = null
                    )
                )
                playlistDao.replacePlaylistTracks(playlistId, drafts)
            }

            Result.success()
        } catch (e: Exception) {
            Log.e(TAG, "SAF .m3u8 playlist sync failed", e)
            Result.retry()
        }
        }
    }

    private fun readDocumentText(doc: DocumentFile): String? {
        return runCatching {
            applicationContext.contentResolver.openInputStream(doc.uri)
                ?.bufferedReader(Charsets.UTF_8)
                ?.use { it.readText() }
        }.getOrNull()
    }

    /**
     * Converts parsed M3U entries + resolution results into ordered track drafts.
     * Matched entries use the live song id; unmatched entries get a stable synthetic
     * id so they are persisted as stale snapshot rows (repairable in-app); entries
     * whose resolved song was already added earlier in the same file are skipped.
     */
    private fun buildImportTrackDrafts(
        entries: List<PlaylistSerializer.ParsedTrackEntry>,
        statuses: List<PlaylistSerializer.ResolvedEntry>
    ): List<PlaylistTrackDraft> {
        val drafts = ArrayList<PlaylistTrackDraft>(entries.size)
        entries.forEachIndexed { index, entry ->
            when (val status = statuses.getOrNull(index)) {
                is PlaylistSerializer.ResolvedEntry.Matched -> {
                    val song = status.song
                    drafts += PlaylistTrackDraft(
                        songId = song.id,
                        title = song.title,
                        artist = song.artist,
                        album = song.album,
                        fileName = PlaylistTrackMatcher.fileNameFrom(entry.location),
                        filePath = entry.location,
                        uri = song.uri.toString(),
                        durationMs = song.duration
                    )
                }
                is PlaylistSerializer.ResolvedEntry.Unmatched -> {
                    val (artist, title) = splitEntryArtistTitle(entry.artist, entry.title)
                    drafts += PlaylistTrackDraft(
                        songId = PlaylistTrackSnapshotEntity.SYNTHETIC_SONG_ID_PREFIX + UUID.randomUUID().toString(),
                        title = title,
                        artist = artist,
                        album = entry.album,
                        fileName = PlaylistTrackMatcher.fileNameFrom(entry.location),
                        filePath = entry.location,
                        uri = entry.location,
                        durationMs = entry.durationMs
                    )
                }
                // Same resolved song already added earlier in this playlist: skip the duplicate.
                is PlaylistSerializer.ResolvedEntry.Duplicate -> Unit
                null -> Unit
            }
        }
        return drafts
    }

    private fun splitEntryArtistTitle(artist: String, title: String): Pair<String, String> {
        if (artist.isNotBlank()) return artist.trim() to title.trim()
        val separator = title.indexOf(" - ")
        if (separator > 0) {
            val left = title.substring(0, separator).trim()
            val right = title.substring(separator + 3).trim()
            if (left.isNotEmpty() && right.isNotEmpty()) return left to right
        }
        return "" to title.trim()
    }

    enum class M3uSyncAction {
        EXPORT_TO_DOCUMENT,
        IMPORT_FROM_DOCUMENT,
        IN_SYNC
    }

    companion object {
        private const val TAG = "M3uSyncWorker"
        private const val UNIQUE_WORK_NAME = "rhythm_m3u8_saf_sync"
        internal const val CLOCK_SKEW_TOLERANCE_MS = 2000L

        internal fun normalizeSyncKey(name: String): String {
            return PlaylistImportExportUtils.sanitizeFileName(name).trim().lowercase()
        }

        internal fun decideSyncAction(
            localModifiedMs: Long,
            remoteModifiedMs: Long,
            remoteExists: Boolean
        ): M3uSyncAction {
            if (!remoteExists || remoteModifiedMs <= 0L) {
                return M3uSyncAction.EXPORT_TO_DOCUMENT
            }
            return when {
                remoteModifiedMs > localModifiedMs + CLOCK_SKEW_TOLERANCE_MS -> M3uSyncAction.IMPORT_FROM_DOCUMENT
                localModifiedMs > remoteModifiedMs + CLOCK_SKEW_TOLERANCE_MS -> M3uSyncAction.EXPORT_TO_DOCUMENT
                else -> M3uSyncAction.IN_SYNC
            }
        }

        fun enqueue(context: Context) {
            runCatching {
                val request = OneTimeWorkRequestBuilder<M3uSyncWorker>().build()
                WorkManager.getInstance(context.applicationContext).enqueueUniqueWork(
                    UNIQUE_WORK_NAME,
                    ExistingWorkPolicy.REPLACE,
                    request
                )
            }.onFailure { e ->
                Log.w(TAG, "Unable to enqueue M3uSyncWorker", e)
            }
        }
    }
}
