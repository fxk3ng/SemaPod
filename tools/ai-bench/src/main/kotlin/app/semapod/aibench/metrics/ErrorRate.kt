/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.aibench.metrics

import java.text.Normalizer
import java.util.Locale

/**
 * Word error rate (or character error rate for scripts without word spacing, e.g. Japanese).
 * Both sides are normalized the same way: NFKC, lower case, punctuation/symbols removed,
 * whitespace collapsed. rate = (S + D + I) / N, N = reference tokens.
 */
data class ErrorRate(
    val unit: Unit,
    val substitutions: Int,
    val deletions: Int,
    val insertions: Int,
    val referenceTokens: Int,
) {
    enum class Unit { WORD, CHAR }

    val errors: Int get() = substitutions + deletions + insertions
    val rate: Double get() = if (referenceTokens == 0) 0.0 else errors.toDouble() / referenceTokens

    companion object {
        private val CHAR_LEVEL_LANGS = setOf("ja", "zh", "th", "lo", "km", "my")
        private val PUNCT = Regex("[\\p{P}\\p{S}]")
        private val SPACES = Regex("\\s+")

        fun unitFor(lang: String): Unit = if (lang.substringBefore('-').lowercase(Locale.ROOT) in
            CHAR_LEVEL_LANGS
        ) {
            Unit.CHAR
        } else {
            Unit.WORD
        }

        fun normalize(text: String): String = Normalizer.normalize(text, Normalizer.Form.NFKC)
            .lowercase(Locale.ROOT)
            .replace(PUNCT, " ")
            .replace(SPACES, " ")
            .trim()

        fun tokens(text: String, unit: Unit): List<String> {
            val norm = normalize(text)
            return when (unit) {
                Unit.WORD -> if (norm.isEmpty()) emptyList() else norm.split(' ')
                Unit.CHAR -> norm.replace(" ", "").codePoints().toArray().map { String(Character.toChars(it)) }
            }
        }

        fun compute(reference: String, hypothesis: String, lang: String): ErrorRate {
            val unit = unitFor(lang)
            return align(tokens(reference, unit), tokens(hypothesis, unit), unit)
        }

        /** Levenshtein alignment with backtrace to split the distance into S/D/I. O(n·m) memory: fine for ≤ 10 min. */
        @Suppress("CyclomaticComplexMethod") // textbook DP + backtrace; splitting it obscures the tie-breaking order
        fun align(ref: List<String>, hyp: List<String>, unit: Unit): ErrorRate {
            val n = ref.size
            val m = hyp.size
            val d = Array(n + 1) { IntArray(m + 1) }
            for (i in 0..n) d[i][0] = i
            for (j in 0..m) d[0][j] = j
            for (i in 1..n) {
                for (j in 1..m) {
                    val sub = d[i - 1][j - 1] + if (ref[i - 1] == hyp[j - 1]) 0 else 1
                    d[i][j] = minOf(sub, d[i - 1][j] + 1, d[i][j - 1] + 1)
                }
            }
            var i = n
            var j = m
            var s = 0
            var del = 0
            var ins = 0
            while (i > 0 || j > 0) {
                when {
                    i > 0 && j > 0 && d[i][j] == d[i - 1][j - 1] + (if (ref[i - 1] == hyp[j - 1]) 0 else 1) -> {
                        if (ref[i - 1] != hyp[j - 1]) s++
                        i--
                        j--
                    }

                    i > 0 && d[i][j] == d[i - 1][j] + 1 -> {
                        del++
                        i--
                    }

                    else -> {
                        ins++
                        j--
                    }
                }
            }
            return ErrorRate(unit, s, del, ins, n)
        }
    }
}
