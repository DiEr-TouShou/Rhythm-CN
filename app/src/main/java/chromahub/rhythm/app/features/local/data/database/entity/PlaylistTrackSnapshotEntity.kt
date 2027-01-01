package chromahub.rhythm.app.features.local.data.database.entity

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * Snapshot of a playlist entry, decoupled from the live `songs` table.
 *
 * One snapshot row exists per `playlist_songs` row of the same playlist. The
 * snapshot keeps the metadata the entry had when it was added so that deleting
 * the song, moving the file or importing an M3U with unknown tracks does not
 * make the playlist silently shrink: the entry stays visible as "stale" and can
 * be re-matched or removed by the user.
 *
 * `songId` mirrors `playlist_songs.songId`. For entries that never matched a
 * local song (unmatched M3U imports) it is a synthetic id prefixed with
 * [SYNTHETIC_SONG_ID_PREFIX] and has no row in `songs`.
 */
@Entity(
    tableName = "playlist_track_snapshots",
    foreignKeys = [
        ForeignKey(
            entity = PlaylistEntity::class,
            parentColumns = ["id"],
            childColumns = ["playlistId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [
        Index(value = ["playlistId"]),
        Index(value = ["songId"]),
        Index(value = ["playlistId", "orderIndex"])
    ]
)
data class PlaylistTrackSnapshotEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val playlistId: String,
    val songId: String? = null,
    val orderIndex: Int = 0,
    val title: String = "",
    val artist: String = "",
    val album: String = "",
    val fileName: String = "",
    val filePath: String = "",
    val uri: String = "",
    val durationMs: Long = 0L,
    val fileSizeBytes: Long? = null,
    val artworkUri: String? = null,
    val createdAt: Long = 0L,
    val updatedAt: Long = 0L
) {
    companion object {
        const val SYNTHETIC_SONG_ID_PREFIX = "plrep:unmatched:"

        fun isSyntheticSongId(songId: String?): Boolean =
            songId != null && songId.startsWith(SYNTHETIC_SONG_ID_PREFIX)
    }
}
