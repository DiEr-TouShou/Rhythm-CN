package chromahub.rhythm.app.features.local.data.database.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import chromahub.rhythm.app.features.local.data.database.entity.PlaylistEntity
import chromahub.rhythm.app.features.local.data.database.entity.PlaylistSongEntity
import chromahub.rhythm.app.features.local.data.database.entity.PlaylistTrackSnapshotEntity
import chromahub.rhythm.app.features.local.data.database.entity.SongEntity
import chromahub.rhythm.app.features.local.data.playlist.PlaylistTrackDraft
import chromahub.rhythm.app.features.local.data.playlist.PlaylistTrackMatcher

/**
 * Playlist data access.
 *
 * Every public membership write keeps the `playlist_track_snapshots` table in
 * sync with `playlist_songs`, so deleting a song row or moving its file never
 * silently shortens a playlist: the entry remains as a snapshot and can be
 * re-matched or removed later.
 *
 * Snapshot rows are keyed logically by (playlistId, songId) where songId
 * mirrors `playlist_songs.songId`. A snapshot is only considered authoritative
 * while the corresponding `playlist_songs` row exists; rows without a snapshot
 * (legacy data, failed migrations) are rebuilt from the `songs` table when the
 * playlist is rewritten. The live song metadata is only copied into the
 * snapshot when the `songs` row actually points at a readable location
 * (non-blank uri); placeholder rows written by MusicViewModel for unresolved
 * ids are ignored so they cannot clobber the original title/artist.
 */
@Dao
abstract class PlaylistDao {

    // ------------------------------------------------------------------ playlists

    @Query("SELECT * FROM playlists ORDER BY dateCreated DESC")
    abstract suspend fun getAllPlaylists(): List<PlaylistEntity>

    @Query("SELECT * FROM playlists WHERE id = :playlistId")
    abstract suspend fun getPlaylistById(playlistId: String): PlaylistEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    abstract suspend fun insertPlaylist(playlist: PlaylistEntity)

    @Query("UPDATE playlists SET artworkUri = :artworkUri WHERE id = :playlistId")
    abstract suspend fun updateArtworkForPlaylist(playlistId: String, artworkUri: String?)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    abstract suspend fun insertPlaylists(playlists: List<PlaylistEntity>)

    // ------------------------------------------------------------------ raw membership writes

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    abstract suspend fun insertPlaylistSongRaw(playlistSong: PlaylistSongEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    abstract suspend fun insertPlaylistSongsRaw(playlistSongs: List<PlaylistSongEntity>)

    @Query("DELETE FROM playlist_songs WHERE playlistId = :playlistId AND songId = :songId")
    abstract suspend fun deletePlaylistSongRaw(playlistId: String, songId: String)

    @Query("DELETE FROM playlist_songs WHERE playlistId = :playlistId")
    abstract suspend fun deleteSongsFromPlaylistRaw(playlistId: String)

    @Query("DELETE FROM playlist_songs")
    abstract suspend fun deleteAllPlaylistSongsRaw()

    @Query("DELETE FROM playlists WHERE id = :playlistId")
    abstract suspend fun deletePlaylistByIdRaw(playlistId: String)

    @Query("DELETE FROM playlists")
    abstract suspend fun deleteAllPlaylistsRaw()

    /** Changes the song id of an existing playlist row, keeping its orderIndex. */
    @Query("UPDATE playlist_songs SET songId = :newSongId WHERE playlistId = :playlistId AND songId = :oldSongId")
    abstract suspend fun updatePlaylistSongId(playlistId: String, oldSongId: String, newSongId: String)

    // ------------------------------------------------------------------ public membership API (snapshot-aware)

    @Transaction
    open suspend fun deletePlaylistById(playlistId: String) {
        deleteSnapshotsForPlaylist(playlistId)
        deleteSongsFromPlaylistRaw(playlistId)
        deletePlaylistByIdRaw(playlistId)
    }

    @Transaction
    open suspend fun deleteAllPlaylists() {
        deleteAllSnapshots()
        deleteAllPlaylistSongsRaw()
        deleteAllPlaylistsRaw()
    }

    @Transaction
    open suspend fun insertPlaylistSong(playlistSong: PlaylistSongEntity) {
        insertPlaylistSongRaw(playlistSong)
        reconcileSnapshots(listOf(playlistSong.playlistId))
    }

    @Transaction
    open suspend fun insertPlaylistSongs(playlistSongs: List<PlaylistSongEntity>) {
        if (playlistSongs.isEmpty()) return
        insertPlaylistSongsRaw(playlistSongs)
        reconcileSnapshots(playlistSongs.map { it.playlistId }.distinct())
    }

    @Transaction
    open suspend fun deletePlaylistSong(playlistId: String, songId: String) {
        deletePlaylistSongRaw(playlistId, songId)
        deleteSnapshotForSong(playlistId, songId)
    }

    /**
     * Removes only the membership rows. Snapshots survive on purpose: callers
     * like MusicViewModel.savePlaylistsToRoom perform "delete all + insert all"
     * inside a transaction, and keeping the snapshots until the following
     * [reconcileSnapshots] lets stale entries keep their original metadata.
     * Rows left without membership are invisible (all reads join through
     * `playlist_songs`) and are purged as soon as the playlist is rewritten.
     */
    open suspend fun deleteSongsFromPlaylist(playlistId: String) {
        deleteSongsFromPlaylistRaw(playlistId)
    }

    @Transaction
    open suspend fun deleteAllPlaylistSongs() {
        deleteAllPlaylistSongsRaw()
        deleteAllSnapshots()
    }

    /**
     * Replaces the whole membership list of a playlist (used when a playlist
     * is saved, reordered or synced). Existing snapshot metadata is preserved
     * for entries whose songId stays, including stale / synthetic entries.
     */
    @Transaction
    open suspend fun updatePlaylistSongs(playlistId: String, playlistSongs: List<PlaylistSongEntity>) {
        deleteSongsFromPlaylistRaw(playlistId)
        if (playlistSongs.isNotEmpty()) {
            insertPlaylistSongsRaw(playlistSongs.map { it.copy(playlistId = playlistId) })
        }
        reconcileSnapshots(listOf(playlistId))
    }

    /**
     * Replaces a playlist with full track drafts (used by M3U import/sync).
     * Drafts may carry synthetic ids for entries that did not match any local
     * song; those become stale playlist entries with a real snapshot.
     */
    @Transaction
    open suspend fun replacePlaylistTracks(playlistId: String, drafts: List<PlaylistTrackDraft>) {
        val existing = getSnapshotsForPlaylist(playlistId).associateBy { it.songId ?: "" }
        val deduped = drafts.distinctBy { it.songId }
        deleteSongsFromPlaylistRaw(playlistId)
        deleteSnapshotsForPlaylist(playlistId)
        if (deduped.isEmpty()) return
        val now = System.currentTimeMillis()
        insertPlaylistSongsRaw(
            deduped.mapIndexed { index, draft ->
                PlaylistSongEntity(playlistId = playlistId, songId = draft.songId, orderIndex = index)
            }
        )
        insertSnapshots(
            deduped.mapIndexed { index, draft ->
                val prev = existing[draft.songId]
                val matchedSong = if (draft.isSynthetic) null else getSongForSnapshot(draft.songId)
                val liveSong = matchedSong?.takeIf { it.uri.isNotBlank() }
                val base = prev ?: PlaylistTrackSnapshotEntity(
                    playlistId = playlistId,
                    songId = draft.songId,
                    createdAt = now
                )
                base.copy(
                    id = 0L,
                    playlistId = playlistId,
                    songId = draft.songId,
                    orderIndex = index,
                    title = liveSong?.title?.ifBlank { null }
                        ?: draft.title.ifBlank { if (draft.isSynthetic) base.title else liveSong?.title.orEmpty() },
                    artist = liveSong?.artist?.ifBlank { null }
                        ?: draft.artist.ifBlank { if (draft.isSynthetic) base.artist else liveSong?.artist.orEmpty() },
                    album = liveSong?.album?.ifBlank { null }
                        ?: draft.album.ifBlank { if (draft.isSynthetic) base.album else liveSong?.album.orEmpty() },
                    fileName = draft.fileName.ifBlank { prev?.fileName ?: fileNameOf(draft.filePath.ifBlank { draft.uri }) },
                    filePath = draft.filePath.ifBlank { prev?.filePath.orEmpty() },
                    uri = draft.uri.ifBlank { prev?.uri ?: liveSong?.uri.orEmpty() },
                    durationMs = draft.durationMs.takeIf { it > 0L } ?: prev?.durationMs ?: liveSong?.duration ?: 0L,
                    artworkUri = draft.artworkUri ?: liveSong?.artworkUri ?: prev?.artworkUri,
                    createdAt = base.createdAt.takeIf { it > 0L } ?: now,
                    updatedAt = now
                )
            }
        )
    }

    /**
     * Ensures exactly one snapshot row exists per `playlist_songs` row of the
     * given playlists, ordered by orderIndex. Snapshots of entries that remain
     * in the playlist keep their createdAt and (when the song row is missing,
     * is a placeholder or is synthetic) their original metadata.
     */
    @Transaction
    open suspend fun reconcileSnapshots(playlistIds: Collection<String>) {
        val now = System.currentTimeMillis()
        for (playlistId in playlistIds.distinct()) {
            val rows = getPlaylistSongRowsForReconcile(playlistId)
            val existing = getSnapshotsForPlaylist(playlistId).associateBy { it.songId ?: "" }
            deleteSnapshotsForPlaylist(playlistId)
            if (rows.isEmpty()) continue
            val fresh = rows.map { row ->
                val prev = existing[row.songId]
                val song = getSongForSnapshot(row.songId)
                val liveSong = song?.takeIf { it.uri.isNotBlank() }
                if (liveSong != null) {
                    val location = liveSong.path?.takeIf { it.isNotBlank() } ?: liveSong.uri
                    val fileName = fileNameOf(location)
                    PlaylistTrackSnapshotEntity(
                        playlistId = playlistId,
                        songId = row.songId,
                        orderIndex = row.orderIndex,
                        title = liveSong.title.ifBlank { prev?.title.orEmpty() },
                        artist = liveSong.artist.ifBlank { prev?.artist.orEmpty() },
                        album = liveSong.album.ifBlank { prev?.album.orEmpty() },
                        fileName = fileName.ifBlank { prev?.fileName.orEmpty() },
                        filePath = location.ifBlank { prev?.filePath.orEmpty() },
                        uri = liveSong.uri.ifBlank { prev?.uri.orEmpty() },
                        durationMs = liveSong.duration.takeIf { d -> d > 0L } ?: prev?.durationMs ?: 0L,
                        fileSizeBytes = prev?.fileSizeBytes,
                        artworkUri = liveSong.artworkUri ?: prev?.artworkUri,
                        createdAt = prev?.createdAt?.takeIf { it > 0L } ?: now,
                        updatedAt = now
                    )
                } else {
                    // Missing song row or a blank-uri placeholder: keep the snapshot as-is.
                    if (prev != null) {
                        prev.copy(
                            id = 0L,
                            playlistId = playlistId,
                            songId = row.songId,
                            orderIndex = row.orderIndex,
                            updatedAt = now
                        )
                    } else {
                        val placeholder = song
                        PlaylistTrackSnapshotEntity(
                            playlistId = playlistId,
                            songId = row.songId,
                            orderIndex = row.orderIndex,
                            title = placeholder?.title?.takeIf { it.isNotBlank() && it != UNRESOLVED_SONG_TITLE }.orEmpty(),
                            artist = placeholder?.artist?.takeIf { it.isNotBlank() } ?: "",
                            album = placeholder?.album?.takeIf { it.isNotBlank() } ?: "",
                            fileName = fileNameOf(placeholder?.path?.takeIf { it.isNotBlank() } ?: placeholder?.uri.orEmpty()),
                            filePath = placeholder?.path?.takeIf { it.isNotBlank() } ?: placeholder?.uri.orEmpty(),
                            uri = placeholder?.uri.orEmpty(),
                            durationMs = placeholder?.duration ?: 0L,
                            artworkUri = placeholder?.artworkUri,
                            createdAt = now,
                            updatedAt = now
                        )
                    }
                }
            }
            insertSnapshots(fresh)
        }
    }

    // ------------------------------------------------------------------ playlist_songs reads

    @Query("SELECT songId FROM playlist_songs WHERE playlistId = :playlistId ORDER BY orderIndex ASC, rowid ASC")
    abstract suspend fun getSongIdsForPlaylist(playlistId: String): List<String>

    @Query("SELECT s.* FROM songs s INNER JOIN playlist_songs ps ON s.id = ps.songId WHERE ps.playlistId = :playlistId ORDER BY ps.orderIndex ASC")
    abstract suspend fun getSongsForPlaylist(playlistId: String): List<SongEntity>

    @Query("SELECT * FROM playlist_songs WHERE playlistId = :playlistId ORDER BY orderIndex ASC, rowid ASC")
    abstract suspend fun getPlaylistSongRows(playlistId: String): List<PlaylistSongEntity>

    @Query("SELECT * FROM playlist_songs ORDER BY playlistId ASC, orderIndex ASC, rowid ASC")
    abstract suspend fun getAllPlaylistSongRows(): List<PlaylistSongEntity>

    @Query("DELETE FROM playlist_songs WHERE songId = :songId")
    abstract suspend fun deleteSongFromAllPlaylists(songId: String)

    // ------------------------------------------------------------------ snapshot reads / writes

    @Query("SELECT * FROM playlist_track_snapshots WHERE playlistId = :playlistId ORDER BY orderIndex ASC, id ASC")
    abstract suspend fun getSnapshotsForPlaylist(playlistId: String): List<PlaylistTrackSnapshotEntity>

    @Query("SELECT * FROM playlist_track_snapshots WHERE id = :snapshotId")
    abstract suspend fun getSnapshotById(snapshotId: Long): PlaylistTrackSnapshotEntity?

    @Query("SELECT * FROM playlist_track_snapshots ORDER BY playlistId ASC, orderIndex ASC, id ASC")
    abstract suspend fun getAllSnapshots(): List<PlaylistTrackSnapshotEntity>

    @Query("SELECT * FROM playlist_track_snapshots WHERE songId = :songId ORDER BY playlistId ASC, orderIndex ASC")
    abstract suspend fun getSnapshotsForSong(songId: String): List<PlaylistTrackSnapshotEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    abstract suspend fun insertSnapshot(snapshot: PlaylistTrackSnapshotEntity): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    abstract suspend fun insertSnapshots(snapshots: List<PlaylistTrackSnapshotEntity>)

    @Query("DELETE FROM playlist_track_snapshots WHERE playlistId = :playlistId")
    abstract suspend fun deleteSnapshotsForPlaylist(playlistId: String)

    @Query("DELETE FROM playlist_track_snapshots WHERE playlistId = :playlistId AND songId = :songId")
    abstract suspend fun deleteSnapshotForSong(playlistId: String, songId: String)

    @Query("DELETE FROM playlist_track_snapshots WHERE songId = :songId")
    abstract suspend fun deleteSnapshotsForSong(songId: String)

    @Query("DELETE FROM playlist_track_snapshots WHERE id = :snapshotId")
    abstract suspend fun deleteSnapshotById(snapshotId: Long)

    @Query("DELETE FROM playlist_track_snapshots")
    abstract suspend fun deleteAllSnapshots()

    @Query("UPDATE playlist_track_snapshots SET songId = :newSongId, updatedAt = :updatedAt WHERE playlistId = :playlistId AND songId = :oldSongId")
    abstract suspend fun updateSnapshotSongId(playlistId: String, oldSongId: String, newSongId: String, updatedAt: Long)

    @Query("SELECT * FROM songs WHERE id = :songId LIMIT 1")
    abstract suspend fun getSongForSnapshot(songId: String): SongEntity?

    @Query("SELECT * FROM songs WHERE id IN (:songIds)")
    abstract suspend fun getSongsByIdsForSnapshot(songIds: List<String>): List<SongEntity>

    @Query("SELECT * FROM playlist_songs WHERE playlistId = :playlistId ORDER BY orderIndex ASC, rowid ASC")
    abstract suspend fun getPlaylistSongRowsForReconcile(playlistId: String): List<PlaylistSongEntity>
}

private const val UNRESOLVED_SONG_TITLE = "Unresolved song"

/** File name of a location, matching [PlaylistTrackMatcher.fileNameFrom]. */
private fun fileNameOf(location: String): String {
    if (location.isBlank()) return ""
    return PlaylistTrackMatcher.fileNameFrom(location)
}
