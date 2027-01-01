/*
 * SPDX-FileCopyrightText: 2026 Rhythm CN contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package chromahub.rhythm.app.core.domain.playback

import kotlin.random.Random

/**
 * A durable shuffle round for a playlist. The order is a permutation of the
 * playlist's song ids; [currentSongIndex] and [playedSongIds] let the player
 * resume both the queue order and the progress within the round.
 */
data class PlaylistShuffleSession(
    val playlistId: String,
    val order: List<String>,
    val currentSongIndex: Int,
    val playedSongIds: Set<String>,
    val round: Int,
    val completed: Boolean,
    val updatedAtMs: Long
)

/**
 * Pure planning rules for per-playlist shuffle sessions. Keeping the rules free
 * of Android classes makes them cheap to test and safe to call from the main
 * thread only for small list transformations.
 */
object PlaylistShufflePlanner {

    fun newSession(
        playlistId: String,
        songIds: List<String>,
        random: Random = Random.Default,
        nowMs: Long = System.currentTimeMillis()
    ): PlaylistShuffleSession? {
        val uniqueIds = songIds.distinct()
        if (playlistId.isBlank() || uniqueIds.isEmpty()) return null
        val order = uniqueIds.shuffled(random)
        return PlaylistShuffleSession(
            playlistId = playlistId,
            order = order,
            currentSongIndex = 0,
            playedSongIds = setOf(order.first()),
            round = 1,
            completed = false,
            updatedAtMs = nowMs
        )
    }

    /**
     * A saved round can only be replayed when it still describes exactly the
     * playlist's current songs. Reordering or removing a song starts a new round
     * instead of silently dropping or duplicating tracks.
     */
    fun isCompatible(session: PlaylistShuffleSession?, songIds: List<String>): Boolean {
        if (session == null) return false
        val uniqueIds = songIds.distinct()
        if (uniqueIds.isEmpty() || session.order.size != uniqueIds.size) return false
        return session.order.toSet() == uniqueIds.toSet()
    }

    /**
     * Returns the resumable session, with its index clamped to the current order.
     * Completed rounds intentionally return null so the next tap begins a fresh
     * shuffle round rather than trapping the listener at the end of a playlist.
     */
    fun resumable(
        session: PlaylistShuffleSession?,
        songIds: List<String>
    ): PlaylistShuffleSession? {
        if (session == null || session.completed || !isCompatible(session, songIds)) return null
        return session.copy(
            currentSongIndex = session.currentSongIndex.coerceIn(0, session.order.lastIndex)
        )
    }

    /**
     * Records the newly active song. A transition from the final position back
     * to the first position of a completed round begins the next round while
     * preserving the saved shuffled order; this keeps the ExoPlayer timeline
     * stable and still tracks round progression across app restarts.
     */
    fun recordPlayed(
        session: PlaylistShuffleSession,
        songId: String,
        nowMs: Long = System.currentTimeMillis()
    ): PlaylistShuffleSession {
        val newIndex = session.order.indexOf(songId)
        if (newIndex < 0 || session.completed) return session

        val previousIndex = session.currentSongIndex
        val wrappedToNextRound = previousIndex == session.order.lastIndex && newIndex == 0
        if (newIndex == previousIndex && session.playedSongIds.contains(songId) && !wrappedToNextRound) {
            return session
        }

        return if (wrappedToNextRound) {
            session.copy(
                currentSongIndex = 0,
                playedSongIds = setOf(songId),
                round = session.round + 1,
                updatedAtMs = nowMs
            )
        } else {
            session.copy(
                currentSongIndex = newIndex,
                playedSongIds = session.playedSongIds + songId,
                updatedAtMs = nowMs
            )
        }
    }

    fun markCompleted(
        session: PlaylistShuffleSession,
        nowMs: Long = System.currentTimeMillis()
    ): PlaylistShuffleSession {
        if (session.completed) return session
        return session.copy(completed = true, updatedAtMs = nowMs)
    }
}
