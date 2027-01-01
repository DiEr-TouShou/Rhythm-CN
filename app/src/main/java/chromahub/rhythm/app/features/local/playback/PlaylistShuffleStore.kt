/*
 * SPDX-FileCopyrightText: 2026 Rhythm CN contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package chromahub.rhythm.app.features.local.playback

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import chromahub.rhythm.app.core.domain.playback.PlaylistShuffleSession
import org.json.JSONArray
import org.json.JSONObject

/**
 * Persists one active shuffle round per playlist. Sessions intentionally survive
 * queue restoration and app restarts so a playlist resumes at the exact shuffled
 * position instead of repeatedly starting from a newly generated order.
 */
class PlaylistShuffleStore private constructor(context: Context) {

    companion object {
        private const val PREFS = "rhythm_playlist_shuffle_sessions"
        private const val KEY_PREFIX = "playlist_"

        @Volatile
        private var instance: PlaylistShuffleStore? = null

        fun getInstance(context: Context): PlaylistShuffleStore =
            instance ?: synchronized(this) {
                instance ?: PlaylistShuffleStore(context.applicationContext).also { instance = it }
            }
    }

    private val prefs: SharedPreferences =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun load(playlistId: String): PlaylistShuffleSession? {
        if (playlistId.isBlank()) return null
        val raw = prefs.getString(key(playlistId), null) ?: return null
        return runCatching { decode(raw, playlistId) }.getOrNull()
    }

    fun save(session: PlaylistShuffleSession) {
        if (session.playlistId.isBlank() || session.order.isEmpty()) return
        prefs.edit { putString(key(session.playlistId), encode(session)) }
    }

    fun clear(playlistId: String) {
        prefs.edit { remove(key(playlistId)) }
    }

    private fun key(playlistId: String): String = KEY_PREFIX + playlistId

    private fun encode(session: PlaylistShuffleSession): String = JSONObject().apply {
        put("playlistId", session.playlistId)
        put("order", JSONArray(session.order))
        put("currentSongIndex", session.currentSongIndex)
        put("playedSongIds", JSONArray(session.playedSongIds.toList()))
        put("round", session.round)
        put("completed", session.completed)
        put("updatedAtMs", session.updatedAtMs)
    }.toString()

    private fun decode(raw: String, fallbackPlaylistId: String): PlaylistShuffleSession? {
        val json = JSONObject(raw)
        val playlistId = json.optString("playlistId").ifBlank { fallbackPlaylistId }
        val orderJson = json.optJSONArray("order") ?: return null
        val order = buildList {
            for (i in 0 until orderJson.length()) {
                val id = orderJson.optString(i)
                if (id.isNotBlank()) add(id)
            }
        }
        if (order.isEmpty() || order.distinct().size != order.size) return null

        val playedJson = json.optJSONArray("playedSongIds") ?: JSONArray()
        val played = buildSet {
            for (i in 0 until playedJson.length()) {
                val id = playedJson.optString(i)
                if (id.isNotBlank() && id in order) add(id)
            }
        }
        return PlaylistShuffleSession(
            playlistId = playlistId,
            order = order,
            currentSongIndex = json.optInt("currentSongIndex", 0).coerceIn(0, order.lastIndex),
            playedSongIds = played,
            round = json.optInt("round", 1).coerceAtLeast(1),
            completed = json.optBoolean("completed", false),
            updatedAtMs = json.optLong("updatedAtMs", 0L)
        )
    }
}
