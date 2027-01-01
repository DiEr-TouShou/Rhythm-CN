// SPDX-License-Identifier: GPL-3.0-or-later
package chromahub.rhythm.app.shared.presentation.components.lyrics

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import chromahub.rhythm.app.util.EnhancedLyricLine
import chromahub.rhythm.app.util.JapaneseReadingMode
import chromahub.rhythm.app.util.LyricLine
import chromahub.rhythm.app.util.LyricsDisplayPipeline
import chromahub.rhythm.app.util.LyricsDisplayRules
import chromahub.rhythm.app.util.LyricsDisplaySettings
import chromahub.rhythm.app.util.WordByWordLyricLine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Compose glue around [LyricsDisplayPipeline]: observes the display rules StateFlow and applies
 * them to already parsed, display-only lyric objects. Source lyrics and parser output cached in
 * view models / repositories are never mutated.
 */
@Composable
internal fun rememberLyricsDisplayRules(): LyricsDisplayRules {
    val context = LocalContext.current
    val settings = remember(context) { LyricsDisplaySettings.getInstance(context.applicationContext) }
    val rules by settings.rules.collectAsState()
    return rules
}

@Composable
internal fun rememberDisplayLyricLines(
    input: List<LyricLine>,
    key: Any?,
    rules: LyricsDisplayRules
): List<LyricLine> = rememberDisplayFiltered(input, key, rules, LyricsDisplayPipeline::filterLyricLines)

@Composable
internal fun rememberDisplayWordLines(
    input: List<WordByWordLyricLine>,
    key: Any?,
    rules: LyricsDisplayRules
): List<WordByWordLyricLine> = rememberDisplayFiltered(input, key, rules, LyricsDisplayPipeline::filterWordByWordLines)

@Composable
internal fun rememberDisplayEnhancedLines(
    input: List<EnhancedLyricLine>,
    key: Any?,
    rules: LyricsDisplayRules
): List<EnhancedLyricLine> = rememberDisplayFiltered(input, key, rules, LyricsDisplayPipeline::filterEnhancedLines)

/**
 * When Japanese reading is off every rule is cheap (string / regex filtering), so the result is
 * computed synchronously during `remember`. When a reading mode is active the Kuromoji tokenizer
 * may initialize, so filtering runs on Dispatchers.Default and publishes through a holder.
 */
@Composable
private fun <T> rememberDisplayFiltered(
    input: List<T>,
    key: Any?,
    rules: LyricsDisplayRules,
    filter: (List<T>, LyricsDisplayRules) -> List<T>
): List<T> {
    val holder = remember(input, key, rules) {
        mutableStateOf(
            if (rules.japaneseReadingMode == JapaneseReadingMode.OFF) filter(input, rules) else input
        )
    }
    LaunchedEffect(holder) {
        if (rules.japaneseReadingMode != JapaneseReadingMode.OFF) {
            val filtered = withContext(Dispatchers.Default) { filter(input, rules) }
            holder.value = filtered
        }
    }
    return holder.value
}
