package chromahub.rhythm.app.features.local.data.playlist

import chromahub.rhythm.app.features.local.data.database.entity.PlaylistTrackSnapshotEntity
import chromahub.rhythm.app.features.local.data.database.entity.SongEntity

/**
 * One playlist entry as shown in the UI: either a playable local song
 * ([song] != null) or a stale entry that only survives as its snapshot.
 */
data class PlaylistTrackRow(
    val playlistId: String,
    val orderIndex: Int,
    val snapshotId: Long,
    /** Id of the `playlist_songs` row; for stale entries this is the old/synthetic id. */
    val songId: String,
    /** Live song row, only when it exists AND still points at a readable location. */
    val song: SongEntity?,
    val snapshot: PlaylistTrackSnapshotEntity
) {
    val isValid: Boolean get() = song != null && song.uri.isNotBlank()
    val isStale: Boolean get() = !isValid

    val displayTitle: String
        get() = (if (isValid) song?.title else null)?.takeIf { it.isNotBlank() }
            ?: snapshot.title.takeIf { it.isNotBlank() }
            ?: "未知歌曲"

    val displayArtist: String
        get() = (if (isValid) song?.artist else null)?.takeIf { it.isNotBlank() }
            ?: snapshot.artist.takeIf { it.isNotBlank() }
            ?: "未知歌手"

    val displayAlbum: String
        get() = (if (isValid) song?.album else null)?.takeIf { it.isNotBlank() }
            ?: snapshot.album

    val durationMs: Long
        get() = song?.duration?.takeIf { it > 0L } ?: snapshot.durationMs

    /** Best known file location, used for export / diagnostics. */
    val location: String
        get() = song?.path?.takeIf { it.isNotBlank() }
            ?: song?.uri?.takeIf { it.isNotBlank() }
            ?: snapshot.filePath.takeIf { it.isNotBlank() }
            ?: snapshot.uri
}

/**
 * Metadata captured when writing an external playlist (M3U import) into Room,
 * including entries that could not be matched to a local song.
 */
data class PlaylistTrackDraft(
    val songId: String,
    val title: String,
    val artist: String,
    val album: String = "",
    val fileName: String = "",
    val filePath: String = "",
    val uri: String = "",
    val durationMs: Long = 0L,
    val artworkUri: String? = null
) {
    val isSynthetic: Boolean get() = PlaylistTrackSnapshotEntity.isSyntheticSongId(songId)
}

enum class PlaylistMatchStrategy {
    /** a) normalized full path is identical */
    PATH,
    /** b) file name (+ duration when both known) */
    FILE_NAME,
    /** c) normalized title + artist exact match */
    TITLE_ARTIST,
    /** d) title unique in library and duration within tolerance */
    TITLE_DURATION
}

sealed interface PlaylistMatchOutcome {
    /** Exactly one trustworthy candidate; safe to apply without asking. */
    data class Auto(val song: SongEntity, val strategy: PlaylistMatchStrategy) : PlaylistMatchOutcome

    /** Several candidates (or ambiguous evidence); the user must choose or skip. */
    data class NeedsManual(val candidates: List<SongEntity>, val strategy: PlaylistMatchStrategy) : PlaylistMatchOutcome

    object NoMatch : PlaylistMatchOutcome
}

enum class PlaylistTrackApplyResult {
    /** The stale entry was pointed at the matched song. */
    RESTORED,
    /** The target song already existed earlier in the playlist; stale row merged/removed. */
    REMOVED_DUPLICATE,
    /** The stale playlist row no longer exists or the target song is not playable. */
    NOT_FOUND
}

data class PlaylistRepairResult(
    val playlistId: String,
    val restored: Int,
    val stillMissing: Int,
    val removedDuplicates: Int,
    val manualRequired: Int
)

data class PlaylistRepairAllResult(
    val playlistsProcessed: Int,
    val restored: Int,
    val stillMissing: Int,
    val removedDuplicates: Int,
    val manualRequired: Int,
    val details: List<PlaylistRepairResult>
)
