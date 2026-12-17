/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.core.ads

import app.semapod.sema.core.text.Lexicons
import app.semapod.sema.core.text.Phrases

/**
 * Sponsor blocks the publisher marked as chapters ("Sponsors, Comments, and Reflections", "Werbung",
 * "Ad break"). They need no analysis, so they also work for streamed episodes, and they cover host-read ads, which
 * SYNC can't find because they're part of the publisher's own audio and transcript (S3-02).
 *
 * A title counts when it's short (at most [MAX_WORDS] words) and names the ad, so a topic chapter like
 * "Warum Werbung im Netz uns alle betrifft" stays. The span is the chapter, to its end or the next chapter.
 */
object SponsorChapters {
    data class Chapter(val startMs: Long, val endMs: Long?, val title: String)

    data class Span(val startMs: Long, val endMs: Long, val title: String)

    private const val MAX_WORDS = 6

    private val AD = Regex(
        """\b(sponsor\w*|werbung|werbepause|werbeblock|werbespot\w*|anzeige|advert\w*|ad ?break|ads|commercial)\b""",
        RegexOption.IGNORE_CASE,
    )

    /** The same in the languages of [Lexicons]; a title is too short to tell which. */
    private val OTHER = checkNotNull(Phrases.regex(Lexicons.anyOf { it.ads.chapter }))

    fun isSponsor(title: String): Boolean = (AD.containsMatchIn(title) || OTHER.containsMatchIn(title)) &&
        title.split(Regex("""\s+""")).count { it.any(Char::isLetter) } <= MAX_WORDS

    /** The sponsor chapters as spans; a last chapter without an end runs to [durationMs], or is dropped. */
    fun find(chapters: List<Chapter>, durationMs: Long? = null): List<Span> {
        val sorted = chapters.sortedBy { it.startMs }
        return sorted.mapIndexedNotNull { i, c ->
            if (!isSponsor(c.title)) return@mapIndexedNotNull null
            val end = c.endMs ?: sorted.getOrNull(i + 1)?.startMs ?: durationMs
            end?.takeIf { it > c.startMs }?.let { Span(c.startMs, it, c.title) }
        }
    }
}
