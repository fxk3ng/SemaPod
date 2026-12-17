/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.core.speakers

import app.semapod.sema.core.people.PersonNames
import kotlin.math.min

/** A name heard at token [at] of an utterance, [length] tokens long. */
data class Heard(val key: String, val at: Int, val length: Int)

/**
 * S3-03c: finds the people the episode may name in a transcript's words. The recogniser spells names as it hears
 * them, so a part matches with one letter off (two from 8 letters: "Preradović" as "Preradovic", "Gustavs").
 * A full name always counts. A first or last name alone counts only when no other person shares it ("Philipp
 * Glöckler" and "Philipp Klöckner" are never "Philipp") and it isn't a word of the show's title ("Holm" in "Holm ruft
 * an" is the show, not the host).
 */
class NameSpotter(names: List<String>, show: String?) {
    private val showWords = tokens(show.orEmpty()).toSet()
    private val people: List<Pair<String, List<String>>> = names.distinctBy(PersonNames::key).map { n ->
        PersonNames.key(n) to tokens(n).filter { it.length >= MIN_PART }
    }.filter { it.second.isNotEmpty() }

    /** Display names by key. */
    val display: Map<String, String> = names.associateBy(PersonNames::key)

    /** Every person heard in [words] (from [tokens]), in order. */
    fun heard(words: List<String>): List<Heard> {
        val out = mutableListOf<Heard>()
        var i = 0
        while (i < words.size) {
            val hit = full(words, i) ?: single(words[i], i)
            if (hit != null) out += hit
            i += hit?.length ?: 1
        }
        return out
    }

    private fun full(words: List<String>, i: Int): Heard? = people.firstOrNull { (_, parts) ->
        parts.size > 1 && i + parts.size <= words.size && parts.indices.all { close(words[i + it], parts[it]) }
    }?.let { Heard(it.first, i, it.second.size) }

    private fun single(word: String, i: Int): Heard? {
        if (word in showWords) return null
        val owners = people.filter { (_, parts) -> parts.any { close(word, it) } }
        return owners.singleOrNull()?.let { Heard(it.first, i, 1) }
    }

    companion object {
        private const val MIN_PART = 3
        private const val LONG_PART = 8
        private const val SHORT_PART = 5

        /** Folded words: "Jürgen-Müllers," → "jurgen-mullers". Apostrophes stay ("i'm"). */
        fun tokens(text: String): List<String> =
            PersonNames.key(text).split(Regex("""[^\p{L}\p{M}\p{N}'’-]+""")).map { it.trim('-', '\'', '’') }
                .filter { it.isNotEmpty() }

        /** Same word, allowing the recogniser one letter off from 5 letters and two from 8. */
        fun close(a: String, b: String): Boolean {
            if (a == b) return true
            val n = min(a.length, b.length)
            val allowed = when {
                n >= LONG_PART -> 2
                n >= SHORT_PART -> 1
                else -> 0
            }
            return allowed > 0 && kotlin.math.abs(a.length - b.length) <= allowed && distance(a, b) <= allowed
        }

        /** Levenshtein distance. */
        private fun distance(a: String, b: String): Int {
            var prev = IntArray(b.length + 1) { it }
            for (i in 1..a.length) {
                val cur = IntArray(b.length + 1)
                cur[0] = i
                for (j in 1..b.length) {
                    val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                    cur[j] = minOf(prev[j] + 1, cur[j - 1] + 1, prev[j - 1] + cost)
                }
                prev = cur
            }
            return prev[b.length]
        }
    }
}
