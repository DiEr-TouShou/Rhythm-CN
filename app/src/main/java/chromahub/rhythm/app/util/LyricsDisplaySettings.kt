// SPDX-License-Identifier: GPL-3.0-or-later
package chromahub.rhythm.app.util

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Persists lyrics display-enhancement rules in a dedicated SharedPreferences file and exposes
 * them as a [StateFlow] so every renderer reacts immediately. Deliberately independent from
 * AppSettings/DataStore to keep this feature self-contained.
 */
class LyricsDisplaySettings private constructor(context: Context) {
    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val lock = Any()
    private val _rules = MutableStateFlow(readRules())
    val rules: StateFlow<LyricsDisplayRules> = _rules.asStateFlow()

    val keywordsRaw: String
        get() = prefs.getString(KEY_KEYWORDS, "") ?: ""
    val regexRaw: String
        get() = prefs.getString(KEY_REGEX, "") ?: ""
    val extraTermsRaw: String
        get() = prefs.getString(KEY_EXTRA_TERMS, "") ?: ""

    private fun readRules(): LyricsDisplayRules = LyricsDisplayRules(
        keywords = splitLines(prefs.getString(KEY_KEYWORDS, "") ?: ""),
        regexEnabled = prefs.getBoolean(KEY_REGEX_ENABLED, false),
        regexPatterns = splitLines(prefs.getString(KEY_REGEX, "") ?: ""),
        maskProfanity = prefs.getBoolean(KEY_MASK_PROFANITY, true),
        hideInstrumental = prefs.getBoolean(KEY_HIDE_INSTRUMENTAL, false),
        hideProductionInfo = prefs.getBoolean(KEY_HIDE_PRODUCTION_INFO, false),
        hideEmptyLines = prefs.getBoolean(KEY_HIDE_EMPTY_LINES, true),
        japaneseReadingMode = JapaneseReadingMode.fromKey(
            prefs.getString(KEY_JAPANESE_MODE, JapaneseReadingMode.OFF.key) ?: JapaneseReadingMode.OFF.key
        ),
        extraProfanityTerms = splitLines(prefs.getString(KEY_EXTRA_TERMS, "") ?: "")
    )

    private fun publish() {
        synchronized(lock) {
            _rules.value = readRules()
        }
    }

    fun setKeywords(raw: String) {
        prefs.edit().putString(KEY_KEYWORDS, raw).apply()
        publish()
    }

    fun setRegexPatterns(raw: String) {
        prefs.edit().putString(KEY_REGEX, raw).apply()
        publish()
    }

    fun setRegexEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_REGEX_ENABLED, enabled).apply()
        publish()
    }

    fun setMaskProfanity(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_MASK_PROFANITY, enabled).apply()
        publish()
    }

    fun setHideInstrumental(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_HIDE_INSTRUMENTAL, enabled).apply()
        publish()
    }

    fun setHideProductionInfo(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_HIDE_PRODUCTION_INFO, enabled).apply()
        publish()
    }

    fun setHideEmptyLines(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_HIDE_EMPTY_LINES, enabled).apply()
        publish()
    }

    fun setJapaneseReadingMode(mode: JapaneseReadingMode) {
        prefs.edit().putString(KEY_JAPANESE_MODE, mode.key).apply()
        publish()
    }

    fun setExtraProfanityTerms(raw: String) {
        prefs.edit().putString(KEY_EXTRA_TERMS, raw).apply()
        publish()
    }

    companion object {
        const val PREFS_NAME = "lyrics_display_enhancement"
        private const val KEY_KEYWORDS = "keywords"
        private const val KEY_REGEX = "regex_patterns"
        private const val KEY_REGEX_ENABLED = "regex_enabled"
        private const val KEY_MASK_PROFANITY = "mask_profanity"
        private const val KEY_HIDE_INSTRUMENTAL = "hide_instrumental"
        private const val KEY_HIDE_PRODUCTION_INFO = "hide_production_info"
        private const val KEY_HIDE_EMPTY_LINES = "hide_empty_lines"
        private const val KEY_JAPANESE_MODE = "japanese_reading_mode"
        private const val KEY_EXTRA_TERMS = "extra_profanity_terms"

        @Volatile
        private var instance: LyricsDisplaySettings? = null

        fun getInstance(context: Context): LyricsDisplaySettings =
            instance ?: synchronized(this) {
                instance ?: LyricsDisplaySettings(context).also { instance = it }
            }

        internal fun splitLines(raw: String): List<String> =
            raw.split('\n').map { it.trim() }.filter { it.isNotEmpty() }.distinct()
    }
}
