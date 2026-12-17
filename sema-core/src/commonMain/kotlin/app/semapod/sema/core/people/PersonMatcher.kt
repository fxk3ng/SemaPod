/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.core.people

import kotlin.math.ln

/** A human on Wikidata (the search asked for P31 = Q5), with what the choice needs. */
data class WikiHuman(
    val qid: String,
    val label: String,
    val aliases: List<String> = emptyList(),
    /** In the listener's language and English, joined: both may overlap the episode's words. */
    val description: String? = null,
    /** Wikipedia editions with an article: a prominence prior. */
    val sitelinks: Int = 0,
)

sealed interface PersonMatch {
    data class Accepted(val human: WikiHuman) : PersonMatch

    /** More than one fits, or one fits without evidence: the listener picks (or says none). */
    data class Ambiguous(val options: List<WikiHuman>) : PersonMatch

    data object NotFound : PersonMatch
}

/**
 * Picks the Wikidata human an episode means (S4-06a). The name must equal the label or an alias (accents and case
 * folded). Among those, the description's words found in the episode's text decide; prominence (articles in many
 * Wikipedias) breaks near-ties and lets a lone, well-known match through without context. Never guesses between
 * strangers: without evidence the listener is asked.
 */
object PersonMatcher {
    fun choose(name: String, humans: List<WikiHuman>, context: String): PersonMatch {
        val key = PersonNames.key(name)
        // A host or guest is alive: "English naval officer (1656-1720)" is a namesake, never the one speaking.
        val named = humans.filter { h ->
            PersonNames.key(h.label) == key || h.aliases.any { PersonNames.key(it) == key }
        }.filterNot { LIFESPAN.containsMatchIn(it.description.orEmpty()) }
        if (named.isEmpty()) return PersonMatch.NotFound
        val contextWords = words(context)
        val scored = named.map { h ->
            val overlap = overlap(words(h.description.orEmpty()), contextWords)
            Scored(h, overlap, overlap * OVERLAP_WEIGHT + ln(1.0 + h.sitelinks) * PROMINENCE_WEIGHT)
        }.sortedByDescending { it.score }
        val best = scored.first()
        val second = scored.getOrNull(1)
        val confident = when {
            second == null -> best.overlap > 0 || best.human.sitelinks >= WELL_KNOWN
            else -> best.overlap > 0 && best.score - second.score >= MARGIN
        }
        return if (confident) {
            PersonMatch.Accepted(best.human)
        } else {
            PersonMatch.Ambiguous(
                scored.take(OPTIONS).map {
                    it.human
                },
            )
        }
    }

    /** Description words in the context: exact, or sharing a 6-letter stem ("journalist" ~ "journalismus"). */
    internal fun overlap(description: Set<String>, context: Set<String>): Int {
        val stems = context.filter { it.length >= STEM }.map { it.take(STEM) }.toSet()
        return description.count { it in context || (it.length >= STEM && it.take(STEM) in stems) }
    }

    internal fun words(text: String): Set<String> = text.lowercase().split(NON_WORD)
        .filter { it.length >= MIN_WORD && it !in STOP && !it.all(Char::isDigit) }
        .map { PersonNames.key(it) }
        .toSet()

    private class Scored(val human: WikiHuman, val overlap: Int, val score: Double)

    private const val OVERLAP_WEIGHT = 2.0
    private const val PROMINENCE_WEIGHT = 0.5
    private const val MARGIN = 1.0

    /** Wikipedias for a lone namesake to count as the one meant without context ("Not this person" undoes it). */
    private const val WELL_KNOWN = 2
    private const val OPTIONS = 5
    private const val STEM = 6
    private const val MIN_WORD = 4
    private val NON_WORD = Regex("""[^\p{L}\p{N}]+""")
    private val LIFESPAN = Regex("""\b1\d{3}\s*[-–]\s*(?:1\d{3}|20\d{2})\b""")

    /** Description filler that says nothing about which person it is. */
    private val STOP = setOf(
        "born", "geboren", "from", "with", "und", "and", "the", "der", "die", "das", "eine", "einer", "ein", "of",
        "person", "people", "human", "mensch", "mann", "frau", "male", "female", "deutscher", "deutsche",
        "american", "amerikanischer", "amerikanische", "british", "britischer", "britische", "this", "that",
    )
}
