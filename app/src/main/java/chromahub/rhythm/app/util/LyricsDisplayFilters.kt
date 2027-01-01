// SPDX-License-Identifier: GPL-3.0-or-later
package chromahub.rhythm.app.util

import java.util.Locale

/**
 * Profanity masking table. Chinese terms are replaced as plain (case-insensitive) substrings,
 * English terms are replaced on ASCII letter boundaries (case-insensitive), and every match is
 * replaced by an equal number of '*' characters so parsing / timing offsets stay untouched.
 *
 * The table is intentionally short and maintainable. Custom terms added by the user in lyrics
 * display settings are applied with the same rules (ASCII word terms use word boundaries).
 */
object ProfanityFilter {
    /** Chinese terms that are safe to replace wherever they appear. */
    private val DIRECT_TERMS: List<String> = listOf(
        "他妈的", "他娘的", "他妈", "操你妈", "操你祖宗", "操你大爷", "操你",
        "卧槽", "我操", "尼玛", "你妈的", "妈的", "去你妈的", "滚你妈", "妈了个巴子",
        "傻逼", "傻b", "傻比", "煞笔", "沙比", "装逼",
        "狗日的", "狗日", "王八蛋", "混蛋", "贱人", "贱货", "婊子", "杂种", "畜生",
        "鸡巴", "屌丝", "屌", "放屁"
    )

    /**
     * Single-character Chinese profanity with context guards so ordinary words such as
     * 体操 / 操场 / 操作 / 情操 / 节操 / 曹操 are not damaged.
     */
    private val GUARDED_CHINESE_EXCLUDE = "体操作演练场控心办持行劳守兵盘纵情节曹间健早典课"

    private val GUARDED_CHINESE_REGEXES: List<Regex> = listOf(
        Regex("(?<![$GUARDED_CHINESE_EXCLUDE])操(?![$GUARDED_CHINESE_EXCLUDE])")
    )

    /** English terms matched case-insensitively on ASCII word boundaries. */
    private val ENGLISH_TERMS: List<String> = listOf(
        "fuck", "fucks", "fucked", "fucker", "fuckers", "fucking",
        "motherfucker", "motherfuckers", "motherfucking",
        "fuckboy", "fuckboys", "fuckface", "fuckhead",
        "shit", "shits", "shitty", "shitting", "bullshit", "shithead",
        "bitch", "bitches", "bitchy",
        "asshole", "assholes", "bastard", "bastards",
        "cunt", "cunts", "dick", "dicks", "dickhead", "dickheads",
        "pussy", "pussies", "whore", "whores", "slut", "sluts", "twat", "twats",
        "nigger", "niggers", "nigga", "niggas", "faggot", "faggots"
    )

    private val directRegexes: List<Regex> by lazy {
        DIRECT_TERMS.map { Regex(Regex.escape(it), RegexOption.IGNORE_CASE) }
    }

    private val englishRegexes: List<Regex> by lazy {
        ENGLISH_TERMS.map { englishBoundaryRegex(it) }
    }

    private fun englishBoundaryRegex(term: String): Regex =
        Regex("(?<![A-Za-z])${Regex.escape(term)}(?![A-Za-z])", RegexOption.IGNORE_CASE)

    private fun isAsciiWordLike(term: String): Boolean =
        term.isNotEmpty() && term.all { it.code < 128 && (it.isLetter() || it == '\'') } && term.any { it.isLetter() }

    /**
     * Masks profanity in [text]. Never throws: individual rule failures are ignored.
     * The returned string always has the same length as [text].
     */
    fun mask(text: String, extraTerms: List<String> = emptyList()): String {
        if (text.isEmpty()) return text
        var result = text
        result = maskWithAll(result, directRegexes)
        result = maskWithAll(result, englishRegexes)
        result = maskWithAll(result, GUARDED_CHINESE_REGEXES)
        if (extraTerms.isNotEmpty()) {
            for (raw in extraTerms) {
                val term = raw.trim()
                if (term.isEmpty()) continue
                val regex = try {
                    if (isAsciiWordLike(term)) englishBoundaryRegex(term) else Regex(Regex.escape(term), RegexOption.IGNORE_CASE)
                } catch (_: Exception) {
                    null
                }
                if (regex != null) {
                    result = try {
                        regex.replace(result) { match -> "*".repeat(match.value.length) }
                    } catch (_: Throwable) {
                        result
                    }
                }
            }
        }
        return result
    }

    private fun maskWithAll(text: String, regexes: List<Regex>): String {
        var result = text
        for (regex in regexes) {
            result = try {
                regex.replace(result) { match -> "*".repeat(match.value.length) }
            } catch (_: Throwable) {
                result
            }
        }
        return result
    }
}

/**
 * Whole-line matchers for non-vocal / production-credit lines. These are deliberately simple
 * heuristics (exposed as independent display toggles, both off by default except empty lines).
 */
object LyricsDisplayFilters {
    private val INSTRUMENTAL_MARKERS: List<String> = listOf(
        "纯音乐", "纯伴奏", "纯人声", "前奏", "间奏", "尾奏", "伴奏带",
        "instrumental", "no vocals", "no vocal", "without vocals", "music only", "no lyrics",
        "accompaniment", "♪", "♫"
    )

    private val TRIMMABLE_BRACKETS: CharArray = charArrayOf(
        '[', ']', '(', ')', '（', '）', '【', '】', '〔', '〕', '「', '」', '『', '』', '《', '》',
        '<', '>', ' ', '\t', '\u3000', '-', '—', '~', '～', '·'
    )

    private const val ZH_ROLE = "作词|作曲|编曲|填词|制作人|监制|出品人|出品|发行|混音|母带|录音|和声|配唱|统筹|企划|策划|词|曲"
    private const val ZH_ROLE_LONG = "作词|作曲|编曲|填词|制作人|监制|出品人|出品|发行|混音|母带|录音|和声|配唱|统筹|企划|策划"

    private val PRODUCTION_REGEXES: List<Regex> = listOf(
        // 作词：张三 / 作曲: 李四 / 词：王五
        Regex("^\\s*(?:$ZH_ROLE)\\s*[:：]\\s*\\S.*$", RegexOption.IGNORE_CASE),
        // 作词 张三 (space separated, only unambiguous multi-character roles)
        Regex("^\\s*(?:$ZH_ROLE_LONG)\\s+\\S.{0,30}$", RegexOption.IGNORE_CASE),
        // OP: ... / OP/SP: ...
        Regex("^\\s*(?:OP|SP)(?:\\s*/\\s*(?:OP|SP))?\\s*[:：]\\s*.*$", RegexOption.IGNORE_CASE),
        // Lyrics by ... / Producer: ... / Composer: ...
        Regex(
            "^\\s*(?:lyrics?|lyricist|composer?|music|arranger?|producer?|produced|mixed|mixing|mastered|mastering|recording|recorded|engineer|engineered|vocals?|written)\\s*(?:by\\s*)?[:：/|]\\s*.*$",
            RegexOption.IGNORE_CASE
        ),
        // Written by ... / Produced by ...
        Regex(
            "^\\s*(?:written|produced|arranged|composed|mixed|mastered|recorded|performed)\\s+by\\s+\\S.*$",
            RegexOption.IGNORE_CASE
        ),
        // ℗ / © copyright lines
        Regex("^\\s*(?:℗|©).*$"),
        // Standalone credit header
        Regex("^\\s*[\\[【（(]?\\s*(?:制作信息|制作名单|制作人员|credits?|staff)\\s*[\\]】）)]?\\s*[:：]?\\s*$", RegexOption.IGNORE_CASE)
    )

    /** True when the line looks like an instrumental / interlude marker. */
    fun isInstrumentalLine(text: String): Boolean {
        val normalized = text.trim().lowercase(Locale.ROOT)
        if (normalized.isEmpty()) return false
        if (INSTRUMENTAL_MARKERS.any { normalized.contains(it) }) return true
        val stripped = normalized.trim(*TRIMMABLE_BRACKETS)
        return stripped == "伴奏" || stripped == "inst" || stripped == "inst." ||
            stripped == "instrumental music"
    }

    /** True when the line looks like a lyricist / composer / producer credit line. */
    fun isProductionInfoLine(text: String): Boolean {
        if (text.isBlank()) return false
        for (regex in PRODUCTION_REGEXES) {
            val matched = try {
                regex.containsMatchIn(text)
            } catch (_: Throwable) {
                false
            }
            if (matched) return true
        }
        return false
    }
}
