/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.core.search

import app.semapod.sema.core.text.Scripts

/**
 * Title search for podcasts and episodes, in memory: a library has a few thousand titles, so matching them on every
 * keystroke costs less than a round trip to SQLite, whose LIKE folds ASCII case only ("über" wouldn't find "Über").
 *
 * Every word of the query must occur in the text, case- and accent-insensitive ("ueber" doesn't match "über", but
 * "uber" does). [score] ranks a whole-title start above a word start above a match inside a word.
 */
object TitleMatch {
    /** Score bonus for a query word that starts the text. */
    const val TEXT_START = 3

    /** Score bonus for a query word that starts a word in the text. */
    const val WORD_START = 2

    /** Score for a query word found inside a word. */
    const val INSIDE = 1

    fun words(query: String): List<String> = fold(query).split(SPACE).filter { it.isNotEmpty() }

    /** [words], with those of a script without spaces cut into overlapping pieces ([Scripts.pieces]). */
    fun pieces(text: String): List<String> = words(text).flatMap(Scripts::pieces)

    /** 0 when a query word is missing (or the query is empty); higher is better. */
    fun score(text: String, queryWords: List<String>): Int {
        val folded = fold(text)
        val scores = queryWords.map { w ->
            val at = folded.indexOf(w)
            when {
                at < 0 -> 0
                at == 0 -> TEXT_START
                wordStart(folded, w) -> WORD_START
                else -> INSIDE
            }
        }
        return if (scores.isEmpty() || 0 in scores) 0 else scores.sum()
    }

    private fun wordStart(text: String, word: String): Boolean {
        var at = text.indexOf(word)
        while (at >= 0) {
            if (at == 0 || !text[at - 1].isLetterOrDigit()) return true
            at = text.indexOf(word, at + 1)
        }
        return false
    }

    /** Lower case without diacritics; ß → ss. */
    fun fold(text: String): String = buildString(text.length) {
        text.lowercase().forEach { c ->
            when (c) {
                'ß' -> append("ss")
                else -> append(PLAIN[c] ?: c)
            }
        }
    }

    private val SPACE = Regex("""[\s\p{Punct}–—„“”«»…。、，．！？：；・「」『』（）【】《》؟،؛।]+""")

    private val PLAIN: Map<Char, Char> = buildMap {
        mapOf(
            'a' to "àáâãäåāăą",
            'c' to "çćĉċč",
            'e' to "èéêëēĕėęě",
            'i' to "ìíîïĩīĭįı",
            'n' to "ñńņňŉ",
            'o' to "òóôõöøōŏő",
            'u' to "ùúûüũūŭůűų",
            'y' to "ýÿŷ",
            's' to "śŝşš",
            'z' to "źżž",
            'l' to "ĺļľŀł",
            'r' to "ŕŗř",
            'g' to "ĝğġģ",
            'd' to "ďđ",
            't' to "ţťŧ",
        ).forEach { (plain, marked) -> marked.forEach { put(it, plain) } }
    }
}
