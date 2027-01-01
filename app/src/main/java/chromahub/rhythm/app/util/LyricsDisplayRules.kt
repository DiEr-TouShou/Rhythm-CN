// SPDX-License-Identifier: GPL-3.0-or-later
package chromahub.rhythm.app.util

/**
 * Display-only lyrics enhancement rules (keyword / regex line filtering, profanity masking,
 * instrumental & credit line hiding, offline Japanese reading generation).
 *
 * These rules are applied by [LyricsDisplayPipeline] on already-parsed display objects and on
 * plain text at render time only. Source lyrics, parsed source data, editors, sharing and exports
 * must never go through this pipeline.
 */
enum class JapaneseReadingMode(val key: String, val label: String) {
    OFF("off", "关闭"),
    HIRAGANA("hiragana", "平假名"),
    ROMAJI("romaji", "罗马字");

    companion object {
        fun fromKey(raw: String?): JapaneseReadingMode =
            values().firstOrNull { it.key.equals(raw?.trim(), ignoreCase = true) } ?: OFF
    }
}

data class LyricsDisplayRules(
    val keywords: List<String> = emptyList(),
    val regexEnabled: Boolean = false,
    val regexPatterns: List<String> = emptyList(),
    val maskProfanity: Boolean = true,
    val hideInstrumental: Boolean = false,
    val hideProductionInfo: Boolean = false,
    val hideEmptyLines: Boolean = true,
    val japaneseReadingMode: JapaneseReadingMode = JapaneseReadingMode.OFF,
    val extraProfanityTerms: List<String> = emptyList()
) {
    /** True when at least one whole-line filter is configured. */
    val filtersRows: Boolean
        get() = keywords.isNotEmpty() || (regexEnabled && regexPatterns.isNotEmpty()) ||
            hideInstrumental || hideProductionInfo || hideEmptyLines
}
