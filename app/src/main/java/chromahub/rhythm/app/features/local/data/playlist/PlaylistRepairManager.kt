package chromahub.rhythm.app.features.local.data.playlist

import androidx.room.withTransaction
import chromahub.rhythm.app.features.local.data.database.RhythmDatabase
import chromahub.rhythm.app.features.local.data.database.entity.PlaylistTrackSnapshotEntity
import chromahub.rhythm.app.features.local.data.database.entity.SongEntity

/**
 * Reads the complete ordered track list of a playlist (valid songs + stale
 * snapshot entries) and applies re-matching / removal operations.
 *
 * De-duplication rule when a stale entry is matched to song X: the earliest
 * occurrence of X in the playlist wins. If X already exists earlier, the stale
 * entry is merged away (removed). If X only exists later, the later row is
 * removed and X takes the stale entry's (earlier) position / orderIndex. If the
 * stale entry is the only occurrence, its songId is updated in place and the
 * orderIndex is preserved.
 *
 * Only local songs are ever considered; no network access is involved.
 */
class PlaylistRepairManager(private val db: RhythmDatabase) {

    private val playlistDao get() = db.playlistDao()
    private val songDao get() = db.songDao()

    /** Local songs that are actually playable (non-blank URI). */
    suspend fun loadLocalSongs(): List<SongEntity> =
        songDao.getAllSongs().filter { it.uri.isNotBlank() }

    /** All playlist entries in display order, including stale snapshot entries. */
    suspend fun loadTracks(playlistId: String): List<PlaylistTrackRow> {
        val rows = playlistDao.getPlaylistSongRows(playlistId)
        if (rows.isEmpty()) return emptyList()
        val snapshots = playlistDao.getSnapshotsForPlaylist(playlistId).associateBy { it.songId ?: "" }
        val songMap = HashMap<String, SongEntity>()
        rows.map { it.songId }.distinct().chunked(500).forEach { ids ->
            playlistDao.getSongsByIdsForSnapshot(ids).forEach { song -> songMap[song.id] = song }
        }
        val now = System.currentTimeMillis()
        return rows.map { row ->
            val snapshot = snapshots[row.songId] ?: PlaylistTrackSnapshotEntity(
                playlistId = playlistId,
                songId = row.songId,
                orderIndex = row.orderIndex,
                createdAt = now,
                updatedAt = now
            )
            val liveSong = songMap[row.songId]?.takeIf { it.uri.isNotBlank() }
            PlaylistTrackRow(
                playlistId = playlistId,
                orderIndex = row.orderIndex,
                snapshotId = snapshot.id,
                songId = row.songId,
                song = liveSong,
                snapshot = snapshot
            )
        }
    }

    /**
     * Auto-matches all stale entries of one playlist. Ambiguous entries are
     * left untouched (counted in [PlaylistRepairResult.manualRequired] and
     * [PlaylistRepairResult.stillMissing]) so the user can pick a candidate.
     */
    suspend fun repairPlaylist(
        playlistId: String,
        preloadedSongs: List<SongEntity>? = null
    ): PlaylistRepairResult {
        val localSongs = (preloadedSongs ?: songDao.getAllSongs()).filter { it.uri.isNotBlank() }
        val tracks = loadTracks(playlistId)
        var restored = 0
        var removedDuplicates = 0
        var manualRequired = 0
        for (track in tracks) {
            if (track.isValid) continue
            when (val outcome = PlaylistTrackMatcher.findMatches(track.snapshot, localSongs)) {
                is PlaylistMatchOutcome.Auto -> {
                    val applied = db.withTransaction {
                        val result = applyMatch(playlistId, track.songId, outcome.song)
                        playlistDao.reconcileSnapshots(listOf(playlistId))
                        result
                    }
                    when (applied) {
                        PlaylistTrackApplyResult.RESTORED -> restored++
                        PlaylistTrackApplyResult.REMOVED_DUPLICATE -> removedDuplicates++
                        PlaylistTrackApplyResult.NOT_FOUND -> Unit
                    }
                }
                is PlaylistMatchOutcome.NeedsManual -> manualRequired++
                PlaylistMatchOutcome.NoMatch -> Unit
            }
        }
        db.withTransaction { playlistDao.reconcileSnapshots(listOf(playlistId)) }
        val stillMissing = loadTracks(playlistId).count { it.isStale }
        return PlaylistRepairResult(
            playlistId = playlistId,
            restored = restored,
            stillMissing = stillMissing,
            removedDuplicates = removedDuplicates,
            manualRequired = manualRequired
        )
    }

    /** One-click repair across every playlist in the database. */
    suspend fun repairAllPlaylists(): PlaylistRepairAllResult {
        val localSongs = loadLocalSongs()
        val playlists = playlistDao.getAllPlaylists()
        val details = playlists.map { playlist -> repairPlaylist(playlist.id, localSongs) }
        return PlaylistRepairAllResult(
            playlistsProcessed = details.size,
            restored = details.sumOf { it.restored },
            stillMissing = details.sumOf { it.stillMissing },
            removedDuplicates = details.sumOf { it.removedDuplicates },
            manualRequired = details.sumOf { it.manualRequired },
            details = details
        )
    }

    /**
     * Applies a user-chosen song (manual pick or auto result) to one stale
     * entry. The target must be a playable local song.
     */
    suspend fun applyManualMatch(
        playlistId: String,
        staleSongId: String,
        targetSongId: String
    ): PlaylistTrackApplyResult {
        val target = songDao.getSongById(targetSongId)?.takeIf { it.uri.isNotBlank() }
            ?: return PlaylistTrackApplyResult.NOT_FOUND
        return db.withTransaction {
            val result = applyMatch(playlistId, staleSongId, target)
            playlistDao.reconcileSnapshots(listOf(playlistId))
            result
        }
    }

    /** Removes one entry (used for stale rows in the repair screen). */
    suspend fun removeTrack(playlistId: String, songId: String): Boolean {
        return db.withTransaction {
            val exists = playlistDao.getPlaylistSongRows(playlistId).any { it.songId == songId }
            if (!exists) return@withTransaction false
            playlistDao.deletePlaylistSong(playlistId, songId)
            playlistDao.reconcileSnapshots(listOf(playlistId))
            true
        }
    }

    /** Removes every stale entry of one playlist; returns how many were removed. */
    suspend fun removeAllStaleTracks(playlistId: String): Int {
        return db.withTransaction {
            val stale = loadTracks(playlistId).filter { it.isStale }
            if (stale.isEmpty()) return@withTransaction 0
            stale.forEach { track -> playlistDao.deletePlaylistSong(playlistId, track.songId) }
            playlistDao.reconcileSnapshots(listOf(playlistId))
            stale.size
        }
    }

    /**
     * Core remap that must run inside a transaction. Returns what happened so
     * callers can report restored vs. merged-duplicate counts.
     */
    private suspend fun applyMatch(
        playlistId: String,
        staleSongId: String,
        target: SongEntity
    ): PlaylistTrackApplyResult {
        if (target.uri.isBlank()) return PlaylistTrackApplyResult.NOT_FOUND
        val rows = playlistDao.getPlaylistSongRows(playlistId)
        val staleRow = rows.firstOrNull { it.songId == staleSongId }
            ?: return PlaylistTrackApplyResult.NOT_FOUND
        val existingTargetRow = rows.firstOrNull { it.songId == target.id }
        if (existingTargetRow != null) {
            if (existingTargetRow.orderIndex < staleRow.orderIndex) {
                // Target already sits earlier in the playlist: drop the stale duplicate.
                playlistDao.deletePlaylistSong(playlistId, staleSongId)
                return PlaylistTrackApplyResult.REMOVED_DUPLICATE
            }
            // Target only exists later: remove that later row (+ its snapshot) so the
            // stale entry can take the earlier position without a primary-key clash.
            playlistDao.deletePlaylistSong(playlistId, target.id)
        }
        playlistDao.updatePlaylistSongId(playlistId, staleSongId, target.id)
        playlistDao.updateSnapshotSongId(playlistId, staleSongId, target.id, System.currentTimeMillis())
        return PlaylistTrackApplyResult.RESTORED
    }
}
