/*
 * SPDX-FileCopyrightText: 2026 Rhythm CN contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package chromahub.rhythm.app.features.local.playback

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject

/**
 * A single playback rule. A null field means "inherit from the parent scope":
 * song override -> playlist override -> global setting.
 */
data class PlaybackRule(
    val trackGapMs: Long? = null,
    val skipIntroMs: Long? = null,
    val skipOutroMs: Long? = null,
    /** 0 (or null for an override) means repeat one without a limit. */
    val repeatOneCount: Int? = null
) {
    val isEmpty: Boolean
        get() = trackGapMs == null && skipIntroMs == null && skipOutroMs == null && repeatOneCount == null

    fun inheritFrom(parent: PlaybackRule): PlaybackRule = PlaybackRule(
        trackGapMs = trackGapMs ?: parent.trackGapMs,
        skipIntroMs = skipIntroMs ?: parent.skipIntroMs,
        skipOutroMs = skipOutroMs ?: parent.skipOutroMs,
        repeatOneCount = repeatOneCount ?: parent.repeatOneCount
    )
}

data class ABLoopState(
    val startMs: Long? = null,
    val endMs: Long? = null
) {
    val isActive: Boolean
        get() = startMs != null && endMs != null && endMs > startMs
}

/**
 * Stores playback rules that don't belong to a single audio sink. The store is
 * intentionally independent from AppSettings so that changing a rule is cheap
 * and can be read from the playback ticker without touching DataStore.
 */
class PlaybackRulesStore private constructor(context: Context) {

    companion object {
        @Volatile
        private var instance: PlaybackRulesStore? = null

        fun getInstance(context: Context): PlaybackRulesStore =
            instance ?: synchronized(this) {
                instance ?: PlaybackRulesStore(context.applicationContext).also { instance = it }
            }

        private const val PREFS = "rhythm_playback_rules"
        private const val KEY_QUEUE_END_PAUSE = "queue_end_pause"
        private const val KEY_TRACK_GAP = "track_gap_ms"
        private const val KEY_SKIP_INTRO = "skip_intro_ms"
        private const val KEY_SKIP_OUTRO = "skip_outro_ms"
        private const val KEY_REPEAT_ONE_COUNT = "repeat_one_count"
        private const val KEY_SONG_RULES = "song_rules"
        private const val KEY_PLAYLIST_RULES = "playlist_rules"
        private const val KEY_ACTIVE_PLAYLIST = "active_playlist_id"

        const val MAX_TRACK_GAP_MS = 30_000L
        const val MAX_SKIP_MS = 60_000L
        const val MAX_REPEAT_ONE_COUNT = 99
    }

    private val prefs: SharedPreferences = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private val _queueEndPause = MutableStateFlow(prefs.getBoolean(KEY_QUEUE_END_PAUSE, false))
    val queueEndPause: StateFlow<Boolean> = _queueEndPause.asStateFlow()

    private val _globalRule = MutableStateFlow(
        PlaybackRule(
            trackGapMs = prefs.getLong(KEY_TRACK_GAP, 0L).coerceIn(0L, MAX_TRACK_GAP_MS),
            skipIntroMs = prefs.getLong(KEY_SKIP_INTRO, 0L).coerceIn(0L, MAX_SKIP_MS),
            skipOutroMs = prefs.getLong(KEY_SKIP_OUTRO, 0L).coerceIn(0L, MAX_SKIP_MS),
            repeatOneCount = prefs.getInt(KEY_REPEAT_ONE_COUNT, 0).coerceIn(0, MAX_REPEAT_ONE_COUNT)
        )
    )
    val globalRule: StateFlow<PlaybackRule> = _globalRule.asStateFlow()

    private val _songRules = MutableStateFlow(decodeRules(prefs.getString(KEY_SONG_RULES, null)))
    val songRules: StateFlow<Map<String, PlaybackRule>> = _songRules.asStateFlow()

    private val _playlistRules = MutableStateFlow(decodeRules(prefs.getString(KEY_PLAYLIST_RULES, null)))
    val playlistRules: StateFlow<Map<String, PlaybackRule>> = _playlistRules.asStateFlow()

    private val _activePlaylistId =
        MutableStateFlow(prefs.getString(KEY_ACTIVE_PLAYLIST, null)?.takeIf { it.isNotBlank() })
    val activePlaylistId: StateFlow<String?> = _activePlaylistId.asStateFlow()

    fun setQueueEndPause(enabled: Boolean) {
        prefs.edit { putBoolean(KEY_QUEUE_END_PAUSE, enabled) }
        _queueEndPause.value = enabled
    }

    fun setGlobalTrackGap(ms: Long) {
        val value = ms.coerceIn(0L, MAX_TRACK_GAP_MS)
        prefs.edit { putLong(KEY_TRACK_GAP, value) }
        _globalRule.value = _globalRule.value.copy(trackGapMs = value)
    }

    fun setGlobalSkipIntro(ms: Long) {
        val value = ms.coerceIn(0L, MAX_SKIP_MS)
        prefs.edit { putLong(KEY_SKIP_INTRO, value) }
        _globalRule.value = _globalRule.value.copy(skipIntroMs = value)
    }

    fun setGlobalSkipOutro(ms: Long) {
        val value = ms.coerceIn(0L, MAX_SKIP_MS)
        prefs.edit { putLong(KEY_SKIP_OUTRO, value) }
        _globalRule.value = _globalRule.value.copy(skipOutroMs = value)
    }

    fun setGlobalRepeatOneCount(count: Int) {
        val value = count.coerceIn(0, MAX_REPEAT_ONE_COUNT)
        prefs.edit { putInt(KEY_REPEAT_ONE_COUNT, value) }
        _globalRule.value = _globalRule.value.copy(repeatOneCount = value)
    }

    fun setSongRule(songId: String, rule: PlaybackRule?) {
        val updated = _songRules.value.toMutableMap()
        if (rule == null || rule.isEmpty) updated.remove(songId) else updated[songId] = rule
        _songRules.value = updated
        persistRules(KEY_SONG_RULES, updated)
    }

    fun setPlaylistRule(playlistId: String, rule: PlaybackRule?) {
        val updated = _playlistRules.value.toMutableMap()
        if (rule == null || rule.isEmpty) updated.remove(playlistId) else updated[playlistId] = rule
        _playlistRules.value = updated
        persistRules(KEY_PLAYLIST_RULES, updated)
    }

    fun setActivePlaylistId(playlistId: String?) {
        val value = playlistId?.takeIf { it.isNotBlank() }
        if (_activePlaylistId.value == value) return
        prefs.edit { putString(KEY_ACTIVE_PLAYLIST, value) }
        _activePlaylistId.value = value
    }

    /**
     * Song override wins over playlist override, which wins over the global
     * value. Global values are always non-null because they start at zero.
     */
    fun effectiveRule(
        songId: String?,
        playlistId: String? = _activePlaylistId.value
    ): PlaybackRule {
        val global = _globalRule.value
        val playlist = playlistId?.let { _playlistRules.value[it] } ?: PlaybackRule()
        val song = songId?.let { _songRules.value[it] } ?: PlaybackRule()
        return song.inheritFrom(playlist.inheritFrom(global))
    }

    fun hasSongOverride(songId: String): Boolean = _songRules.value.containsKey(songId)
    fun hasPlaylistOverride(playlistId: String): Boolean = _playlistRules.value.containsKey(playlistId)

    private fun persistRules(key: String, rules: Map<String, PlaybackRule>) {
        val root = JSONObject()
        rules.forEach { (id, rule) ->
            val json = JSONObject()
            rule.trackGapMs?.let { json.put("trackGapMs", it) }
            rule.skipIntroMs?.let { json.put("skipIntroMs", it) }
            rule.skipOutroMs?.let { json.put("skipOutroMs", it) }
            rule.repeatOneCount?.let { json.put("repeatOneCount", it) }
            if (json.length() > 0) root.put(id, json)
        }
        prefs.edit { putString(key, root.toString()) }
    }

    private fun decodeRules(raw: String?): Map<String, PlaybackRule> {
        if (raw.isNullOrBlank()) return emptyMap()
        return runCatching {
            val root = JSONObject(raw)
            buildMap {
                val keys = root.keys()
                while (keys.hasNext()) {
                    val id = keys.next()
                    val json = root.optJSONObject(id) ?: continue
                    val rule = PlaybackRule(
                        trackGapMs = json.nullableLong("trackGapMs")?.coerceIn(0L, MAX_TRACK_GAP_MS),
                        skipIntroMs = json.nullableLong("skipIntroMs")?.coerceIn(0L, MAX_SKIP_MS),
                        skipOutroMs = json.nullableLong("skipOutroMs")?.coerceIn(0L, MAX_SKIP_MS),
                        repeatOneCount = json.nullableInt("repeatOneCount")
                            ?.coerceIn(0, MAX_REPEAT_ONE_COUNT)
                    )
                    if (!rule.isEmpty) put(id, rule)
                }
            }
        }.getOrDefault(emptyMap())
    }

    private fun JSONObject.nullableLong(key: String): Long? =
        if (has(key) && !isNull(key)) optLong(key) else null

    private fun JSONObject.nullableInt(key: String): Int? =
        if (has(key) && !isNull(key)) optInt(key) else null
}
