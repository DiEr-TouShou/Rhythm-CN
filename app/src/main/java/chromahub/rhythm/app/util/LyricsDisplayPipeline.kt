// SPDX-License-Identifier: GPL-3.0-or-later
package chromahub.rhythm.app.util

/**
 * Pure-Kotlin, display-layer lyrics processor.
 *
 * Input objects come from the shared parsers (which are also reused by editors, saving and
 * exports). This pipeline must only be invoked from render paths, on freshly parsed display
 * objects, never on source [chromahub.rhythm.app.shared.data.model.LyricsData] and never before
 * writing lyrics back to storage.
 *
 * Processing order per line:
 *  1. Whole-line filters (empty line, instrumental marker, production credit, keywords, regex)
 *     drop the line completely. Dropped lines take part in no timeline and no word-by-word state.
 *  2. Profanity masking replaces characters with an equal number of '*', keeping word/character
 *     spans (and therefore sweep animations) intact.
 *  3. Japanese reading generation overwrites the display `romanization` field for Japanese lines
 *     only. Source objects are not touched; returned lines are copies when changed.
 */
object LyricsDisplayPipeline {
    data class DisplayText(
        val text: String,
        val translation: String?,
        val romanization: String?,
        val textChangedByMask: Boolean,
        val readingGenerated: Boolean
    )

    private class CompiledRules(
        val rules: LyricsDisplayRules,
        val keywords: List<String>,
        val regexes: List<Regex>
    )

    private fun compile(rules: LyricsDisplayRules): CompiledRules {
        val keywords = rules.keywords.map { it.trim() }.filter { it.isNotEmpty() }
        val regexes = if (rules.regexEnabled) {
            rules.regexPatterns.mapNotNull { raw ->
                val pattern = raw.trim()
                if (pattern.isEmpty()) {
                    null
                } else {
                    try {
                        Regex(pattern, RegexOption.IGNORE_CASE)
                    } catch (_: Exception) {
                        null // invalid user regex: silently skip
                    } catch (_: Throwable) {
                        null
                    }
                }
            }
        } else {
            emptyList()
        }
        return CompiledRules(rules, keywords, regexes)
    }

    private fun shouldDrop(text: String, compiled: CompiledRules): Boolean {
        val rules = compiled.rules
        if (rules.hideEmptyLines && text.isBlank()) return true
        if (rules.hideInstrumental && LyricsDisplayFilters.isInstrumentalLine(text)) return true
        if (rules.hideProductionInfo && LyricsDisplayFilters.isProductionInfoLine(text)) return true
        if (compiled.keywords.isNotEmpty()) {
            for (keyword in compiled.keywords) {
                val matched = try {
                    text.contains(keyword, ignoreCase = true)
                } catch (_: Throwable) {
                    false
                }
                if (matched) return true
            }
        }
        if (compiled.regexes.isNotEmpty()) {
            for (regex in compiled.regexes) {
                val matched = try {
                    regex.containsMatchIn(text)
                } catch (_: Throwable) {
                    false // pathological pattern: treat as non-matching, never crash
                }
                if (matched) return true
            }
        }
        return false
    }

    private fun transform(text: String, translation: String?, romanization: String?, compiled: CompiledRules): DisplayText? {
        if (shouldDrop(text, compiled)) return null
        val rules = compiled.rules
        val masked = if (rules.maskProfanity) ProfanityFilter.mask(text, rules.extraProfanityTerms) else text
        var outRomanization = romanization
        var readingGenerated = false
        if (rules.japaneseReadingMode != JapaneseReadingMode.OFF && JapaneseReading.isJapaneseText(text)) {
            val reading = JapaneseReading.generateReading(text, rules.japaneseReadingMode)
            if (!reading.isNullOrBlank()) {
                outRomanization = reading
                readingGenerated = true
            }
        }
        return DisplayText(
            text = masked,
            translation = translation,
            romanization = outRomanization,
            textChangedByMask = masked != text,
            readingGenerated = readingGenerated
        )
    }

    /** Filters & transforms line-synced lyrics. Dropped lines are removed (no index holes). */
    fun filterLyricLines(lines: List<LyricLine>, rules: LyricsDisplayRules): List<LyricLine> {
        if (lines.isEmpty()) return emptyList()
        val compiled = compile(rules)
        return lines.mapNotNull { line ->
            val transformed = transform(line.text, line.translation, line.romanization, compiled)
                ?: return@mapNotNull null
            if (!transformed.textChangedByMask && transformed.romanization == line.romanization) {
                line
            } else {
                line.copy(
                    text = transformed.text,
                    romanization = transformed.romanization
                )
            }
        }
    }

    /** Enhanced LRC lines: filters at line level and masks text across the line's word list. */
    fun filterEnhancedLines(lines: List<EnhancedLyricLine>, rules: LyricsDisplayRules): List<EnhancedLyricLine> {
        if (lines.isEmpty()) return emptyList()
        val compiled = compile(rules)
        return lines.mapNotNull { line ->
            val proxyWords = line.words.map { WordByWordWord(it.text, it.isPart, it.timestamp, it.endtime) }
            val rawLineText = WordByWordLyricsPolicy.formatLineText(proxyWords)
            val transformed = transform(rawLineText, line.translation, line.romanization, compiled)
                ?: return@mapNotNull null
            val newWords = if (rules.maskProfanity && transformed.text != rawLineText) {
                val maskedTexts = maskWordTexts(proxyWords, transformed.text, rules.extraProfanityTerms)
                line.words.mapIndexed { index, word ->
                    val maskedWordText = maskedTexts.getOrElse(index) { word.text }
                    val maskedSyllables = word.syllables?.map { syllable ->
                        val maskedSyllable = ProfanityFilter.mask(syllable.text, rules.extraProfanityTerms)
                        if (maskedSyllable == syllable.text) syllable else syllable.copy(text = maskedSyllable)
                    }
                    if (maskedWordText == word.text && maskedSyllables == word.syllables) {
                        word
                    } else {
                        word.copy(text = maskedWordText, syllables = maskedSyllables)
                    }
                }
            } else {
                line.words
            }
            if (newWords == line.words && transformed.romanization == line.romanization) {
                line
            } else {
                line.copy(words = newWords, romanization = transformed.romanization)
            }
        }
    }

    /** Word-by-word lines: filters at line level and masks text across the line's word list. */
    fun filterWordByWordLines(lines: List<WordByWordLyricLine>, rules: LyricsDisplayRules): List<WordByWordLyricLine> {
        if (lines.isEmpty()) return emptyList()
        val compiled = compile(rules)
        return lines.mapNotNull { line ->
            val rawLineText = WordByWordLyricsPolicy.formatLineText(line.words)
            val transformed = transform(rawLineText, line.translation, line.romanization, compiled)
                ?: return@mapNotNull null
            val newWords = if (rules.maskProfanity && transformed.text != rawLineText) {
                val maskedTexts = maskWordTexts(line.words, transformed.text, rules.extraProfanityTerms)
                line.words.mapIndexed { index, word ->
                    val maskedWordText = maskedTexts.getOrElse(index) { word.text }
                    if (maskedWordText == word.text) word else word.copy(text = maskedWordText)
                }
            } else {
                line.words
            }
            if (newWords == line.words && transformed.romanization == line.romanization) {
                line
            } else {
                line.copy(words = newWords, romanization = transformed.romanization)
            }
        }
    }

    /**
     * Plain-text renderer support. Each line is filtered / masked; for Japanese lines in a
     * non-OFF reading mode, the generated reading is appended as an extra following line.
     */
    fun filterPlainText(text: String, rules: LyricsDisplayRules): String {
        if (text.isEmpty()) return text
        val compiled = compile(rules)
        val output = ArrayList<String>()
        for (rawLine in text.split('\n')) {
            val line = rawLine.trimEnd('\r')
            if (shouldDrop(line, compiled)) continue
            val masked = if (rules.maskProfanity) ProfanityFilter.mask(line, rules.extraProfanityTerms) else line
            output += masked
            if (rules.japaneseReadingMode != JapaneseReadingMode.OFF && JapaneseReading.isJapaneseText(line)) {
                val reading = JapaneseReading.generateReading(line, rules.japaneseReadingMode)
                if (!reading.isNullOrBlank()) {
                    output += reading
                }
            }
        }
        return output.joinToString("\n")
    }

    /**
     * Whether a renderer should show the line's `romanization` field. Original toggle decides
     * normal romanization; when Japanese reading mode is active, generated readings are shown
     * for Japanese lines even if the original romanization toggle is off.
     */
    fun shouldShowRomanization(
        text: String,
        romanization: String?,
        showRomanization: Boolean,
        rules: LyricsDisplayRules
    ): Boolean {
        if (romanization.isNullOrBlank()) return false
        if (showRomanization) return true
        if (rules.japaneseReadingMode == JapaneseReadingMode.OFF) return false
        if (!JapaneseReading.isJapaneseText(text)) return false
        // Kana-only lines are converted without the tokenizer. Kanji lines only count as having a
        // generated reading once the background tokenizer has been initialized; checking that here
        // is non-blocking, so composition never triggers Kuromoji dictionary loading on the UI thread.
        return !JapaneseReading.containsKanji(text) || JapaneseReading.isTokenizerInitialized()
    }

    /**
     * Masks profanity inside a display line while keeping every word's original length so that
     * timing/character offsets stay aligned. Because every replacement is an equal-length '*',
     * the masked full-line text is sliced back using the policy's character spans.
     */
    private fun maskWordTexts(
        words: List<WordByWordWord>,
        maskedLine: String,
        extraTerms: List<String>
    ): List<String> {
        if (words.isEmpty()) return emptyList()
        val segments = WordByWordLyricsPolicy.buildWordRenderSegments(words)
        return words.mapIndexed { index, word ->
            val segment = segments.getOrNull(index)
            val fromLine = if (segment != null &&
                segment.index == index &&
                segment.startCharIndex in 0..segment.endCharIndex &&
                segment.endCharIndex <= maskedLine.length &&
                segment.endCharIndex - segment.startCharIndex == word.text.length
            ) {
                maskedLine.substring(segment.startCharIndex, segment.endCharIndex)
            } else {
                null
            }
            fromLine ?: ProfanityFilter.mask(word.text, extraTerms)
        }
    }
}
