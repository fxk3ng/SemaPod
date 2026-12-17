/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.core.text

/**
 * What follows from a text's script alone (S5-47): its language, where only one or a few use the script, and whether
 * it writes spaces between words. Chinese, Japanese, Thai, Lao, Khmer and Burmese don't, so "words" there are cut into
 * short overlapping pieces, which is how search engines index them without a dictionary.
 */
object Scripts {
    private const val HAN = "zh"
    private const val KANA = "ja"

    /** Unicode blocks of the scripts that (nearly) name a language, as that language. */
    private val BLOCKS: List<Pair<CharRange, String>> = listOf(
        'Ͱ'..'Ͽ' to "el",
        '԰'..'֏' to "hy",
        '֐'..'׿' to "he",
        '؀'..'ۿ' to "ar",
        'ऀ'..'ॿ' to "hi",
        'ঀ'..'৿' to "bn",
        '਀'..'੿' to "pa",
        '઀'..'૿' to "gu",
        '஀'..'௿' to "ta",
        'ఀ'..'౿' to "te",
        'ಀ'..'೿' to "kn",
        'ഀ'..'ൿ' to "ml",
        '඀'..'෿' to "si",
        '฀'..'๿' to "th",
        '຀'..'໿' to "lo",
        'က'..'႟' to "my",
        'Ⴀ'..'ჿ' to "ka",
        'ሀ'..'፿' to "am",
        'ក'..'៿' to "km",
        '぀'..'ヿ' to KANA,
        '㐀'..'鿿' to HAN,
        '가'..'힯' to "ko",
    )

    /** Other languages in the same script: a feed that says "fa" is right, though the letters only say Arabic. */
    private val SHARED = mapOf(
        "ar" to setOf("fa", "ur", "ps", "ckb", "sd", "ug"),
        "hi" to setOf("mr", "ne", "sa", "kok"),
        "bn" to setOf("as"),
        "am" to setOf("ti"),
        "he" to setOf("yi"),
        "zh" to setOf("yue", "cmn", "ja"),
    )

    private val SPACELESS = setOf(KANA, HAN, "th", "lo", "km", "my")
    private const val KANA_SHARE = 0.05
    private const val LATIN = ""

    private fun scriptOf(c: Char): String =
        if (c < 'Ͱ') LATIN else BLOCKS.firstOrNull { c in it.first }?.second ?: LATIN

    /** Letters per script; "" holds the Latin, Cyrillic and other ones that many languages share. */
    private fun letters(text: String): Map<String, Int> {
        val counts = mutableMapOf<String, Int>()
        for (c in text) if (c.isLetter()) scriptOf(c).let { counts[it] = (counts[it] ?: 0) + 1 }
        return counts
    }

    /** The language most of [text]'s letters name, null for Latin or Cyrillic text. */
    fun language(text: String, minLetters: Int = 1): String? {
        val counts = letters(text)
        val kana = counts[KANA] ?: 0
        val cjk = kana + (counts[HAN] ?: 0)
        val ranked = (counts - KANA - HAN).toMutableMap()
        // Japanese mixes Han characters with kana; Chinese has none.
        if (cjk > 0) ranked[if (kana >= cjk * KANA_SHARE) KANA else HAN] = cjk
        val best = ranked.maxByOrNull { it.value } ?: return null
        return best.key.takeIf { it != LATIN && best.value >= minLetters && best.value * 2 >= counts.values.sum() }
    }

    /** Whether text in [a]'s script could be [b]. */
    fun compatible(a: String, b: String): Boolean = a == b || b in SHARED[a].orEmpty() || a in SHARED[b].orEmpty()

    /** The languages [language] can name. */
    val known: Set<String> = BLOCKS.map { it.second }.toSet()

    /** A letter of a script that writes words without spaces. */
    fun spaceless(c: Char): Boolean = c >= '฀' && scriptOf(c) in SPACELESS

    /** Chinese characters and kana carry about a word each; the others spell. */
    fun ideographic(c: Char): Boolean = scriptOf(c).let { it == HAN || it == KANA }

    /** Words → text: spaces only where the script has them. */
    fun join(words: List<String>): String = buildString {
        for (w in words) {
            if (w.isEmpty()) continue
            if (isNotEmpty() && !(tight(last()) && tight(w.first()))) append(' ')
            append(w)
        }
    }

    private fun tight(c: Char) = spaceless(c) || c in "。、，！？：；「」『』（）…ー"

    /**
     * [word] itself, or overlapping pieces of it where its script has no spaces, so that two recognisers that cut a
     * sentence differently still agree: two characters of Chinese or Japanese, four letters of Thai.
     */
    fun pieces(word: String): List<String> {
        val first = word.firstOrNull { it.isLetter() }
        val size = when {
            first == null || !spaceless(first) -> word.length
            ideographic(first) -> 2
            else -> SPELLED
        }
        return if (word.length <= size) listOf(word) else word.windowed(size)
    }

    private const val SPELLED = 4
}
