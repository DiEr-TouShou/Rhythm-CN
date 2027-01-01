// SPDX-License-Identifier: GPL-3.0-or-later
package chromahub.rhythm.app.util

/**
 * Offline Japanese reading generator for lyrics display.
 *
 * Primary engine: Kuromoji IPADIC (declared as `com.atilika.kuromoji:kuromoji-ipadic:0.9.0` in
 * the app module dependencies, pure Java, bundled dictionary). It is loaded lazily by class
 * name (reflection only, so this file has no compile-time dependency on the artifact) inside a
 * try/catch, and a missing artifact/dictionary or runtime failure degrades to a kana-only
 * converter instead of crashing the build or the app.
 *
 * Degradation: if Kuromoji is unavailable, kana-only lines are still converted
 * (katakana -> hiragana -> romaji). Lines containing kanji are never guessed and keep
 * their original display fields untouched.
 *
 * Language gating: a line is treated as Japanese only when it contains kana, or when it
 * contains kanji that are unique to Japanese shinjitai (e.g. 気/駅/読/変). Lines with only
 * common Han characters (e.g. pure Chinese lyrics, or kanji-only Japanese lines that cannot be
 * told apart from Chinese) are left untouched to avoid mislabeling Chinese/English lyrics.
 */
object JapaneseReading {
    /** Kanji forms used in Japanese shinjitai that are neither simplified nor traditional Chinese. */
    private val JAPANESE_SPECIFIC_KANJI: Set<Char> = (
        "気楽駅円読売帰続発変対験検権観覚営図団転広応価仮絵巻関歓偽戯拠挙虚峡挟狭響驚暁謹駆勲薫径恵掲渓経継茎蛍軽傾慶鶏撃倹剣険圏献顕厳効恒鉱済砕斎剤雑桟賛児湿実収渋獣縦粛処焼証奨乗浄剰畳縄嬢譲醸粋酔穂髄斉摂専戦践銭繊荘捜挿巣総騒増蔵贈臓帯滝択沢単弾遅鋳庁徴聴逓鉄伝稲闘徳悩脳覇廃拝髪浜払仏塀弁舗歩満黙訳薬揺様謡頼覧竜両猟緑涙塁戻霊齢暦歴労録"
        ).toSet()

    private val tokenizerHolder: Lazy<Any?> = lazy {
        try {
            KuromojiBackend.createTokenizer()
        } catch (_: Throwable) {
            null
        }
    }

    private fun tokenizer(): Any? = try {
        tokenizerHolder.value
    } catch (_: Throwable) {
        null
    }

    /** True when the Kuromoji tokenizer initialized successfully. */
    fun isTokenizerAvailable(): Boolean = tokenizer() != null

    /**
     * Non-blocking variant: true only when the tokenizer has already been initialized (with a
     * usable instance). Safe to call from the main thread; never starts dictionary loading.
     */
    fun isTokenizerInitialized(): Boolean = try {
        tokenizerHolder.isInitialized() && tokenizerHolder.value != null
    } catch (_: Throwable) {
        false
    }

    private fun isKana(c: Char): Boolean =
        c in '\u3041'..'\u3096' || c in '\u309D'..'\u309E' ||
            c in '\u30A1'..'\u30FA' || c in '\u30FD'..'\u30FE'

    private fun isKanji(c: Char): Boolean =
        c in '\u4E00'..'\u9FFF' || c in '\u3400'..'\u4DBF' || c in '\uF900'..'\uFAFF' ||
            c == '々' || c == '〆' || c == 'ヶ'

    /** Conservative per-line Japanese detection. */
    fun isJapaneseText(text: String): Boolean {
        if (text.isBlank()) return false
        var hasUniqueKanji = false
        for (ch in text) {
            if (isKana(ch)) return true
            if (ch in JAPANESE_SPECIFIC_KANJI) hasUniqueKanji = true
        }
        return hasUniqueKanji
    }

    fun containsKanji(text: String): Boolean = text.any { isKanji(it) }

    /** True when [generateReading] can produce a reading for this text in the current runtime. */
    fun canGenerate(text: String): Boolean {
        if (!isJapaneseText(text)) return false
        if (!containsKanji(text)) return true
        return tokenizer() != null
    }

    /**
     * Generates a display reading for [text], or returns null when the line is not Japanese,
     * the mode is OFF, or no reliable reading can be produced (kanji line without Kuromoji).
     */
    fun generateReading(text: String, mode: JapaneseReadingMode): String? {
        if (mode == JapaneseReadingMode.OFF) return null
        if (!isJapaneseText(text)) return null
        val parts = tokenizeReading(text)
        if (!parts.isNullOrEmpty()) {
            return when (mode) {
                JapaneseReadingMode.HIRAGANA ->
                    toHiragana(parts.joinToString("") { it.reading }).trim().takeIf { it.isNotEmpty() }
                JapaneseReadingMode.ROMAJI ->
                    romajiWithWordSpaces(parts).trim().takeIf { it.isNotEmpty() }
                else -> null
            }
        }
        if (containsKanji(text)) return null
        return when (mode) {
            JapaneseReadingMode.HIRAGANA -> toHiragana(text).takeIf { it.isNotBlank() && it.any { c -> isKana(c) } }
            JapaneseReadingMode.ROMAJI -> kanaToRomaji(text).takeIf { it.isNotBlank() }
            else -> null
        }
    }

    private fun tokenizeReading(text: String): List<ReadingPart>? {
        val tk = tokenizer() ?: return null
        return try {
            KuromojiBackend.readingParts(tk, text)
        } catch (_: Throwable) {
            null
        }
    }

    private class RomajiGroup {
        val raw = StringBuilder()
        var hasWord = false
    }

    private fun romajiWithWordSpaces(parts: List<ReadingPart>): String {
        val groups = ArrayList<RomajiGroup>()
        var pendingBoundary = false
        var parenDepth = 0
        var prevPos1 = ""

        for (part in parts) {
            if (part.surface.isBlank()) {
                if (groups.isNotEmpty()) pendingBoundary = true
                continue
            }
            val reading = toHiragana(part.reading)
            if (reading.isBlank()) continue

            if (isPunctuationToken(part.surface)) {
                when {
                    isOpeningPunctuation(part.surface) -> {
                        if (groups.isEmpty() || groups.last().hasWord) {
                            groups.add(RomajiGroup())
                        }
                        groups.last().raw.append(reading)
                        parenDepth++
                        pendingBoundary = false
                    }
                    isClosingPunctuation(part.surface) -> {
                        if (groups.isEmpty()) groups.add(RomajiGroup())
                        groups.last().raw.append(reading)
                        if (parenDepth > 0) parenDepth--
                        pendingBoundary = false
                    }
                    else -> {
                        if (groups.isEmpty()) groups.add(RomajiGroup())
                        groups.last().raw.append(reading)
                        pendingBoundary = false
                    }
                }
                prevPos1 = ""
                continue
            }

            val last = groups.lastOrNull()
            val lastRaw = last?.raw?.toString().orEmpty()
            val attach = last != null && (
                !last.hasWord ||
                    (
                        !pendingBoundary && (
                            parenDepth > 0 ||
                                prevPos1 == "接頭詞" ||
                                part.pos1 == "助動詞" ||
                                part.pos1 == "接尾" ||
                                part.pos2 == "接尾" ||
                                (
                                    part.pos1 == "助詞" &&
                                        part.pos2 == "接続助詞" &&
                                        part.surface in setOf("て", "で") &&
                                        prevPos1 == "動詞"
                                    ) ||
                                lastRaw.endsWith('っ') ||
                                lastRaw.endsWith('ー')
                            )
                        )
                )
            if (!attach) groups.add(RomajiGroup())
            groups.last().raw.append(reading)
            groups.last().hasWord = true
            pendingBoundary = false
            prevPos1 = part.pos1
        }

        return groups.asSequence()
            .map { kanaToRomaji(it.raw.toString()).trim() }
            .filter { it.isNotEmpty() }
            .joinToString(" ")
    }

    private fun isPunctuationToken(surface: String): Boolean =
        surface.isNotEmpty() && surface.none {
            it.isLetterOrDigit() || isKana(it) || it == 'ー' || it == '々' || it == '〆' || it == 'ヶ'
        }

    private val OPENING_PUNCTUATION = setOf(
        '(', '（', '[', '［', '{', '｛', '「', '『', '【', '〈', '《', '〔', '〖'
    )

    private val CLOSING_PUNCTUATION = setOf(
        ')', '）', ']', '］', '}', '｝', '」', '』', '】', '〉', '》', '〕', '〗'
    )

    private fun isOpeningPunctuation(surface: String): Boolean =
        surface.isNotEmpty() && surface.all { it in OPENING_PUNCTUATION }

    private fun isClosingPunctuation(surface: String): Boolean =
        surface.isNotEmpty() && surface.all { it in CLOSING_PUNCTUATION }

    /** Converts katakana letters to hiragana; leaves kanji, ASCII, punctuation and ー untouched. */
    fun toHiragana(text: String): String = buildString(text.length) {
        for (c in text) {
            when {
                c in '\u30A1'..'\u30F6' -> append((c.code - 0x60).toChar())
                c == '\u30F7' -> append('わ')
                c == '\u30F8' -> append('ゐ')
                c == '\u30F9' -> append('ゑ')
                c == '\u30FA' -> append('を')
                else -> append(c)
            }
        }
    }

    private val ROMAJI: Map<String, String> = mapOf(
        "あ" to "a", "い" to "i", "う" to "u", "え" to "e", "お" to "o",
        "か" to "ka", "き" to "ki", "く" to "ku", "け" to "ke", "こ" to "ko",
        "さ" to "sa", "し" to "shi", "す" to "su", "せ" to "se", "そ" to "so",
        "た" to "ta", "ち" to "chi", "つ" to "tsu", "て" to "te", "と" to "to",
        "な" to "na", "に" to "ni", "ぬ" to "nu", "ね" to "ne", "の" to "no",
        "は" to "ha", "ひ" to "hi", "ふ" to "fu", "へ" to "he", "ほ" to "ho",
        "ま" to "ma", "み" to "mi", "む" to "mu", "め" to "me", "も" to "mo",
        "や" to "ya", "ゆ" to "yu", "よ" to "yo",
        "ら" to "ra", "り" to "ri", "る" to "ru", "れ" to "re", "ろ" to "ro",
        "わ" to "wa", "ゐ" to "i", "ゑ" to "e", "を" to "o",
        "が" to "ga", "ぎ" to "gi", "ぐ" to "gu", "げ" to "ge", "ご" to "go",
        "ざ" to "za", "じ" to "ji", "ず" to "zu", "ぜ" to "ze", "ぞ" to "zo",
        "だ" to "da", "ぢ" to "ji", "づ" to "zu", "で" to "de", "ど" to "do",
        "ば" to "ba", "び" to "bi", "ぶ" to "bu", "べ" to "be", "ぼ" to "bo",
        "ぱ" to "pa", "ぴ" to "pi", "ぷ" to "pu", "ぺ" to "pe", "ぽ" to "po",
        "ゔ" to "vu", "ゕ" to "ka", "ゖ" to "ke",
        "ぁ" to "a", "ぃ" to "i", "ぅ" to "u", "ぇ" to "e", "ぉ" to "o",
        "ゃ" to "ya", "ゅ" to "yu", "ょ" to "yo", "ゎ" to "wa",
        "きゃ" to "kya", "きゅ" to "kyu", "きょ" to "kyo",
        "ぎゃ" to "gya", "ぎゅ" to "gyu", "ぎょ" to "gyo",
        "しゃ" to "sha", "しゅ" to "shu", "しょ" to "sho",
        "じゃ" to "ja", "じゅ" to "ju", "じょ" to "jo",
        "ちゃ" to "cha", "ちゅ" to "chu", "ちょ" to "cho",
        "にゃ" to "nya", "にゅ" to "nyu", "にょ" to "nyo",
        "ひゃ" to "hya", "ひゅ" to "hyu", "ひょ" to "hyo",
        "びゃ" to "bya", "びゅ" to "byu", "びょ" to "byo",
        "ぴゃ" to "pya", "ぴゅ" to "pyu", "ぴょ" to "pyo",
        "みゃ" to "mya", "みゅ" to "myu", "みょ" to "myo",
        "りゃ" to "rya", "りゅ" to "ryu", "りょ" to "ryo",
        "しぇ" to "she", "じぇ" to "je", "ちぇ" to "che",
        "てぃ" to "ti", "でぃ" to "di", "とぅ" to "tu", "どぅ" to "du",
        "ふぁ" to "fa", "ふぃ" to "fi", "ふぇ" to "fe", "ふぉ" to "fo",
        "うぃ" to "wi", "うぇ" to "we", "うぉ" to "wo",
        "ゔぁ" to "va", "ゔぃ" to "vi", "ゔぇ" to "ve", "ゔぉ" to "vo"
    )

    /** Simple Hepburn-style kana -> romaji conversion. Non-kana characters pass through. */
    fun kanaToRomaji(input: String): String {
        val hira = toHiragana(input)
        val out = StringBuilder(hira.length * 2)
        var i = 0
        var geminate = false
        while (i < hira.length) {
            val c = hira[i]
            if (c == 'っ') {
                geminate = true
                i++
                continue
            }
            if (c == 'ー' || c == '〜' || c == '～') {
                val last = lastVowel(out)
                if (last != null) out.append(last)
                i++
                continue
            }
            if (c == 'ん') {
                out.append('n')
                geminate = false
                i++
                continue
            }
            if (c == '・' || c == '\u3000') {
                out.append(' ')
                geminate = false
                i++
                continue
            }
            var syllable: String? = null
            var consumed = 0
            if (i + 1 < hira.length) {
                val mapped = ROMAJI[hira.substring(i, i + 2)]
                if (mapped != null) {
                    syllable = mapped
                    consumed = 2
                }
            }
            if (syllable == null) {
                val mapped = ROMAJI[c.toString()]
                if (mapped != null) {
                    syllable = mapped
                    consumed = 1
                }
            }
            if (syllable == null) {
                geminate = false
                out.append(c)
                i++
                continue
            }
            if (geminate) {
                out.append(geminatePrefix(syllable))
                geminate = false
            }
            out.append(syllable)
            i += consumed
        }
        return out.toString()
    }

    private fun geminatePrefix(syllable: String): String {
        if (syllable.startsWith("ch")) return "t"
        val first = syllable.firstOrNull() ?: return ""
        return if (first in "aeiou") "" else first.toString()
    }

    private fun lastVowel(out: StringBuilder): Char? {
        for (idx in out.length - 1 downTo 0) {
            val c = out[idx].lowercaseChar()
            if (c in "aeiou") return c
            if (c.isLetter()) return null
        }
        return null
    }
}

/** One Kuromoji token with the fields needed for display-reading generation. */
private data class ReadingPart(
    val surface: String,
    val reading: String,
    val pos1: String,
    val pos2: String
)

/**
 * Loads Kuromoji purely through reflection: there are no compile-time `com.atilika.*`
 * references in this file, so the module still compiles even if the artifact is absent from a
 * particular build/classpath. When the artifact is on the runtime classpath (it is declared in
 * app/build.gradle.kts), the tokenizer is used normally; otherwise every entry point returns
 * null/empty and [JapaneseReading] falls back to its kana-only converter.
 */
private object KuromojiBackend {
    private const val TOKENIZER_CLASS = "com.atilika.kuromoji.ipadic.Tokenizer"
    private const val BUILDER_CLASS = "com.atilika.kuromoji.ipadic.Tokenizer\$Builder"

    private val tokenizerClass: Class<*>? by lazy {
        try {
            Class.forName(TOKENIZER_CLASS)
        } catch (_: Throwable) {
            null
        }
    }

    fun createTokenizer(): Any? = try {
        val cls = tokenizerClass ?: return null
        val loader = cls.classLoader
        val builderClass = Class.forName(BUILDER_CLASS, true, loader)
        val builder = builderClass.getDeclaredConstructor().newInstance()
        val build = builderClass.getMethod("build")
        build.invoke(builder)
    } catch (_: Throwable) {
        null
    }

    fun readingParts(tokenizer: Any, text: String): List<ReadingPart>? {
        val raw = try {
            synchronized(tokenizer) {
                val tokenize = tokenizer.javaClass.getMethod("tokenize", String::class.java)
                tokenize.invoke(tokenizer, text) as? List<*>
            }
        } catch (_: Throwable) {
            null
        } ?: return null
        if (raw.isEmpty()) return null
        return raw.mapNotNull { token ->
            if (token == null) return@mapNotNull null
            val surface = invokeString(token, "getSurface") ?: ""
            val rawReading = invokeString(token, "getReading")
            // "*" means the dictionary has no reading (e.g. katakana-only unknown words, symbols);
            // keep the original surface rather than inventing a reading.
            val reading = if (!rawReading.isNullOrBlank() && rawReading != "*") rawReading else surface
            ReadingPart(
                surface = surface,
                reading = reading,
                pos1 = invokeString(token, "getPartOfSpeechLevel1") ?: "",
                pos2 = invokeString(token, "getPartOfSpeechLevel2") ?: ""
            )
        }
    }

    /** Calls a no-arg String getter on [target], walking superclasses like Java's getMethod. */
    private fun invokeString(target: Any, getter: String): String? {
        var cls: Class<*>? = target.javaClass
        while (cls != null) {
            try {
                val method = cls.getMethod(getter)
                return method.invoke(target) as? String
            } catch (_: NoSuchMethodException) {
                cls = cls.superclass
            } catch (_: Throwable) {
                return null
            }
        }
        return null
    }
}
