/*
 * SPDX-FileCopyrightText: 2026 Rhythm CN contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package chromahub.rhythm.app.core.domain.playback

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class PlaylistShufflePlannerTest {

    private val songs = listOf("a", "b", "c", "d")

    @Test
    fun newSession_shufflesAllSongsAndStartsAtFirstWithItPlayed() {
        val created = PlaylistShufflePlanner.newSession("p1", songs + "a", Random(7), nowMs = 10L)
        assertNotNull(created)
        val session = created!!
        assertEquals("p1", session.playlistId)
        assertEquals(songs.toSet(), session.order.toSet())
        assertEquals(session.order.first(), session.order[session.currentSongIndex])
        assertEquals(setOf(session.order.first()), session.playedSongIds)
        assertEquals(1, session.round)
        assertFalse(session.completed)
        assertEquals(10L, session.updatedAtMs)
    }

    @Test
    fun resumable_returnsSavedPositionAndRejectsCompletedOrChangedPlaylists() {
        val saved = PlaylistShuffleSession(
            playlistId = "p1",
            order = listOf("c", "a", "d", "b"),
            currentSongIndex = 2,
            playedSongIds = setOf("c", "a", "d"),
            round = 2,
            completed = false,
            updatedAtMs = 5L
        )
        assertEquals(saved, PlaylistShufflePlanner.resumable(saved, songs))
        assertNull(PlaylistShufflePlanner.resumable(saved.copy(completed = true), songs))
        assertNull(PlaylistShufflePlanner.resumable(saved, songs + "e"))
        assertNull(PlaylistShufflePlanner.resumable(saved.copy(currentSongIndex = 99), listOf("a")))
        assertFalse(PlaylistShufflePlanner.isCompatible(saved, listOf("c", "a", "d")))
    }

    @Test
    fun recordPlayed_advancesRoundAndPreservesShuffleOrder() {
        val session = PlaylistShuffleSession(
            playlistId = "p1",
            order = listOf("c", "a", "d", "b"),
            currentSongIndex = 0,
            playedSongIds = setOf("c"),
            round = 1,
            completed = false,
            updatedAtMs = 0L
        )
        val second = PlaylistShufflePlanner.recordPlayed(session, "a", nowMs = 11L)
        assertEquals(1, second.currentSongIndex)
        assertEquals(setOf("c", "a"), second.playedSongIds)
        assertEquals(11L, second.updatedAtMs)

        val last = PlaylistShufflePlanner.recordPlayed(second.copy(currentSongIndex = 3), "b")
        val wrapped = PlaylistShufflePlanner.recordPlayed(last, "c", nowMs = 25L)
        assertEquals(0, wrapped.currentSongIndex)
        assertEquals(setOf("c"), wrapped.playedSongIds)
        assertEquals(2, wrapped.round)
        assertEquals(session.order, wrapped.order)
        assertEquals(25L, wrapped.updatedAtMs)
    }

    @Test
    fun recordPlayed_ignoresUnknownOrFinishedSessions() {
        val session = PlaylistShuffleSession(
            playlistId = "p1",
            order = listOf("a", "b"),
            currentSongIndex = 0,
            playedSongIds = setOf("a"),
            round = 1,
            completed = false,
            updatedAtMs = 1L
        )
        assertEquals(session, PlaylistShufflePlanner.recordPlayed(session, "unknown"))
        assertEquals(session, PlaylistShufflePlanner.recordPlayed(session, "a"))
        val completed = PlaylistShufflePlanner.markCompleted(session, nowMs = 3L)
        assertTrue(completed.completed)
        assertEquals(3L, completed.updatedAtMs)
        assertEquals(completed, PlaylistShufflePlanner.recordPlayed(completed, "b"))
    }
}
