/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.core.journal

import app.semapod.sema.core.people.PersonNames
import app.semapod.sema.core.text.Lexicon
import app.semapod.sema.core.text.Lexicons
import app.semapod.sema.core.text.Phrases
import app.semapod.sema.core.text.Scripts
import app.semapod.sema.core.text.TextLanguage

/**
 * The few sentences the Journal prints under a headline (S1-22). The analysis' summary when there is one; else the
 * show notes without what isn't about the episode: markup, links, timestamps, sponsor and subscription lines, and
 * the title repeated as the first line.
 */
object Teaser {
    data class Text(val text: String, val fromAnalysis: Boolean)

    fun of(title: String?, aiSummary: String?, aiTldr: String?, notes: String?, maxChars: Int = MAX_CHARS): Text? {
        val ai = aiSummary?.trim()?.takeIf { it.isNotEmpty() }
            ?: aiTldr?.lines()?.map { it.trim().trimStart('-', '•', '*', ' ') }?.filter { it.isNotEmpty() }
                ?.take(TLDR_LINES)?.joinToString(" ")?.takeIf { it.isNotEmpty() }
        if (ai != null) return Text(clip(sentences(ai), maxChars), fromAnalysis = true)
        val text = plain(notes.orEmpty())
        val sponsors = SPONSOR_NAME.findAll(text).map {
            Regex("""(?i)\b${Regex.escape(it.groupValues[1])}\b""")
        }.toList()
        val other = otherNoise(text)
        val kept = sentences(text).filterNot { s ->
            isNoise(s) || other?.containsMatchIn(s) == true || repeats(s, title.orEmpty()) || s.endsWith(':') ||
                sponsors.any { it.containsMatchIn(s) }
        }
        return clip(kept, maxChars).takeIf {
            it.length >= MIN_CHARS || weight(it) >= MIN_CHARS
        }?.let { Text(it, fromAnalysis = false) }
    }

    /** Markup out, entities decoded, links and timestamps removed, whitespace collapsed. */
    internal fun plain(html: String): String = html
        .replace(BREAKS, "\n")
        .replace(TAGS, " ")
        .let(::decode)
        .replace(LINKS, "\n") // a link ends what came before it
        .replace(TIMESTAMPS, " ")
        .replace(H_SPACE, " ")
        .trim()

    internal fun sentences(text: String): List<String> =
        text.split(SENTENCE_END).map { it.trim().trim('|', '–', '-', '·', ' ') }.filter { it.isNotEmpty() }

    private fun isNoise(sentence: String) = NOISE.containsMatchIn(sentence) ||
        weight(sentence) < MIN_WORDS

    /** Letters; a Chinese, Japanese or Korean character says about as much as two. */
    private fun weight(text: String): Int = text.sumOf { c ->
        if (!c.isLetter()) {
            0
        } else if (Scripts.ideographic(c)) {
            2
        } else {
            1
        }
    }

    /** The notes often open with the title again (or the title's list of topics). */
    private fun repeats(sentence: String, title: String): Boolean {
        val words = words(sentence)
        if (words.isEmpty()) return true
        val titleWords = words(title)
        return words.count { it in titleWords } >= words.size * TITLE_SHARE
    }

    private fun words(text: String) = text.split(NON_WORD).filter { it.length > 2 }.map(PersonNames::key).toSet()

    /** Whole sentences up to [max] characters; a first sentence that is longer is cut at a word, with "…". */
    private fun clip(sentences: List<String>, max: Int): String {
        val out = StringBuilder()
        for (s in sentences) {
            val next = if (out.isEmpty()) s else "$out $s"
            if (next.length > max) break
            out.clear().append(next)
        }
        if (out.isEmpty() && sentences.isNotEmpty()) {
            val first = sentences.first()
            val cut = first.take(max).substringBeforeLast(' ').trimEnd(',', ';', ':', ' ')
            out.append(cut).append('…')
        }
        return out.toString()
    }

    private fun decode(s: String): String = ENTITY.replace(s) { m ->
        val e = m.groupValues[1]
        when {
            e.startsWith("#x") || e.startsWith("#X") -> e.drop(2).toIntOrNull(HEX)?.let(::codePoint)
            e.startsWith("#") -> e.drop(1).toIntOrNull()?.let(::codePoint)
            else -> NAMED[e]
        } ?: m.value
    }

    /** Characters of the Basic Multilingual Plane; others (emoji) stay as written. */
    private fun codePoint(cp: Int): String? = if (cp in 0..Char.MAX_VALUE.code) cp.toChar().toString() else null

    private const val MAX_CHARS = 320
    private const val LANGUAGE_CHARS = 1_000
    private const val LANGUAGE_HITS = 3
    private const val MIN_CHARS = 30
    private const val MIN_WORDS = 12
    private const val TLDR_LINES = 2
    private const val TITLE_SHARE = 0.7
    private const val HEX = 16
    private val BREAKS = Regex("""(?i)<\s*(br|/p|/li|/h\d|li)\b[^>]*>""")
    private val TAGS = Regex("""<[^>]+>""")
    private val ENTITY = Regex("""&(#?[A-Za-z0-9]{1,8});""")
    private val NAMED = mapOf(
        "amp" to "&", "lt" to "<", "gt" to ">", "quot" to "\"", "apos" to "'", "nbsp" to " ", "ndash" to "–",
        "mdash" to "—", "hellip" to "…", "auml" to "ä", "ouml" to "ö", "uuml" to "ü", "Auml" to "Ä", "Ouml" to "Ö",
        "Uuml" to "Ü", "szlig" to "ß", "bdquo" to "„", "ldquo" to "“", "rdquo" to "”", "rsquo" to "’",
    )
    private val LINKS = Regex(
        """(?i)\b(?:https?://\S+|www\.\S+|""" +
            """[a-z0-9-]+(?:\.[a-z0-9-]+)*\.(?:com|de|io|fm|org|net|page|gy|ly|me|at|ch)(?:/\S*)?)""",
    )
    private val TIMESTAMPS = Regex("""\(?\b\d{1,2}:\d{2}(?::\d{2})?\b\)?""")
    private val H_SPACE = Regex("""[ \t ]+""")

    /** After . ! ? … only when a new sentence starts ("Wetten, dass..? und" goes on); and at line breaks. */
    private val SENTENCE_END =
        Regex("""(?<=[.!?…])\s+(?=[\p{Lu}\p{Lo}\p{N}„"“'«¿¡(])|(?<=[。！？])\s*|\s*\n+\s*""")
    private val NON_WORD = Regex("""[^\p{L}\p{N}]+""")

    /** "Präsentiert von Datafix": every sentence naming Datafix is part of the read. */
    private val SPONSOR_NAME = Regex(
        """(?i)(?:präsentiert von|presented by|sponsored by|unterstützt von|brought to you by|werbepartner:?)\s+""" +
            """(\p{Lu}[\p{L}\p{N}&-]{2,})""",
    )

    /** [NOISE] in the languages of [Lexicons] (S5-47); only the notes' own is searched, all of them take too long. */
    private val OTHER_NOISE: Map<Lexicon, Lazy<Regex?>> =
        Lexicons.every.associateWith { lazy { Phrases.regex(listOf(it.ads.sponsor, it.follow)) } }

    private fun otherNoise(text: String): Regex? =
        Lexicons.of(TextLanguage.of(text.take(LANGUAGE_CHARS), LANGUAGE_HITS))?.let { OTHER_NOISE.getValue(it).value }

    /** Sponsor reads, calls to subscribe or follow, and the hosting platform's boilerplate. */
    private val NOISE = Regex(
        """(?i)präsentiert von|presented by|sponsored by|\bsponsor|\bwerbung\b|\banzeige\b|rabatt|gutschein|""" +
            """\bcode\b|promo|ad ?choices|werbepartner|werbemöglichkeit|\bsteady\b|patreon|unterstütz|""" +
            """support (?:the|this|our) show|\babo\b|\babonnier|newsletter|folgt uns|follow us|instagram|tiktok|""" +
            """discord|shownotes|show notes|alle infos|hier findest du|learn more|check out our|""" +
            """thank you for listening|tickets|mehr infos|privacy policy|datenschutz|impressum""",
    )
}

/** The feed's categories, and the one a show is filed under (S1-22). */
object PodcastCategories {
    /** Apple's top-level podcast categories (2026), which most feeds use. */
    val TOP_LEVEL = listOf(
        "Arts", "Business", "Comedy", "Education", "Fiction", "Government", "Health & Fitness", "History",
        "Kids & Family", "Leisure", "Music", "News", "Religion & Spirituality", "Science", "Society & Culture",
        "Sports", "Technology", "True Crime", "TV & Film",
    )
    private val byKey = TOP_LEVEL.associateBy { it.lowercase() }

    fun parse(stored: String?): List<String> = stored.orEmpty().lines().map(String::trim).filter { it.isNotEmpty() }

    /** The first Apple top-level category in the feed, spelled as Apple does; else the feed's first category. */
    fun main(stored: String?): String? {
        val all = parse(stored)
        return all.firstNotNullOfOrNull { byKey[it.lowercase()] } ?: all.firstOrNull()
    }
}
