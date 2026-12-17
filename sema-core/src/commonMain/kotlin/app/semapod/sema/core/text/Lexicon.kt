/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.core.text

/**
 * What SemaPod knows of one language's words (S5-47): everything the analysis needs besides the models, in one place,
 * so a language is added or corrected in one entry of [Lexicons]. The phrase fields are regular expressions without
 * word borders ([Lexicons.regex] adds them); an empty one means the rule doesn't exist for this language.
 *
 * Phrases stay specific. A cue that also occurs in conversation ("partner", "offer") costs more than one that is
 * missing: cues decide how sure an ad is, and so what is skipped.
 */
class Lexicon(
    /** Frequent function words: they tell the language, and say nothing about a topic. */
    val function: String,
    /** More everyday words that say nothing about a topic. */
    val filler: String = "",
    /** The title of an ad chapter. */
    val ad: String,
    val ads: AdPhrases = AdPhrases(),
    val people: PeoplePhrases = PeoplePhrases(),
    /** How a model refuses or apologises, at the start of an answer. */
    val refusal: String = "",
    /** "Follow us", "subscribe": not what an episode is about. */
    val follow: String = "",
) {
    val functionWords: Set<String> = split(function)
    val stopWords: Set<String> = functionWords + split(filler)

    private fun split(words: String) = words.split(' ').filter { it.isNotEmpty() }.toSet()
}

/** How ad reads talk ([app.semapod.sema.core.ads.AdCues]). */
class AdPhrases(
    /** "Brought to you by", "today's sponsor". */
    val sponsor: String = "",
    /** "With the code", "promo code". */
    val code: String = "",
    /** "20 % off", "free trial". */
    val offer: String = "",
    /** "Terms apply". */
    val disclaimer: String = "",
    /** A web address as it is spoken ("punto com"), and the country's endings. */
    val url: String = "",
    /** "Write to us at …": an address that is no ad. */
    val contact: String = "",
    /** Chapter titles that name an ad break. */
    val chapter: String = "",
)

/** How notes and speakers introduce people. */
class PeoplePhrases(
    /** Right before a guest's name, in a form that leaves the name in its basic form. */
    val guest: String = "",
    /** Right before a host's name. */
    val host: String = "",
    /** "I am", "my name is", before a name; phrases separated by "|", no regular expression. */
    val self: String = "",
    /** The same only at the start of a turn: "this is", "here is". */
    val opening: String = "",
    /** Single words that welcome the listeners. */
    val welcome: String = "",
    /** A numbered speaker's label: "Speaker 2". */
    val speaker: String = "",
)

/** Phrases → regular expressions. Java's `\b` knows ASCII letters only, so the borders are spelled out. */
internal object Phrases {
    private const val BEFORE = """(?<![\p{L}\p{M}\p{N}])"""
    private const val AFTER = """(?![\p{L}\p{M}\p{N}])"""

    /** Matches any of [phrases] as whole words. Where words run together (no spaces, or Korean particles), anywhere. */
    fun regex(phrases: List<String>): Regex? {
        val (tight, spaced) = phrases.filter { it.isNotEmpty() }.flatMap(::alternatives)
            .partition { p -> p.any { Scripts.spaceless(it) || it in '\uAC00'..'\uD7AF' } }
        val parts = listOfNotNull(
            spaced.takeIf { it.isNotEmpty() }?.let { "$BEFORE(?:${it.joinToString("|")})$AFTER" },
            tight.takeIf { it.isNotEmpty() }?.joinToString("|"),
        )
        return parts.takeIf { it.isNotEmpty() }?.let { Regex(it.joinToString("|"), RegexOption.IGNORE_CASE) }
    }

    /** Splits at the "|" outside brackets. */
    internal fun alternatives(phrase: String): List<String> {
        val out = mutableListOf(StringBuilder())
        var depth = 0
        for (c in phrase) {
            if (c == '(') depth++
            if (c == ')') depth--
            if (c == '|' && depth == 0) out += StringBuilder() else out.last().append(c)
        }
        return out.map { it.toString() }.filter { it.isNotEmpty() }
    }
}
