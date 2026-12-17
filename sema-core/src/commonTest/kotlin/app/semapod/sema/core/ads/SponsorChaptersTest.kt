/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.core.ads

import app.semapod.sema.core.ads.SponsorChapters.Chapter
import app.semapod.sema.core.ads.SponsorChapters.Span
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SponsorChaptersTest {
    @Test
    fun sponsorAndAdChaptersCount() {
        listOf("Sponsors, Comments, and Reflections", "Sponsor", "Werbung", "Werbepause", "Ad break", "Anzeige", "Ads")
            .forEach { assertTrue(SponsorChapters.isSponsor(it), it) }
    }

    @Test
    fun topicsAndLookalikesDoNot() {
        listOf(
            "Warum Werbung im Netz uns alle betrifft und was man tun kann",
            "Advanced math",
            "Adam and Eve",
            "Introduction",
            "Leaving OpenAI",
            "Werbeverbot",
        ).forEach { assertFalse(SponsorChapters.isSponsor(it), it) }
    }

    @Test
    fun spansRunToTheChapterEndOrTheNextChapter() {
        val lex = listOf(
            Chapter(0, 146_000, "Introduction"),
            Chapter(146_000, 635_000, "Sponsors, Comments, and Reflections"),
            Chapter(635_000, 2_361_000, "Details of AI swarm attack"),
        )
        assertEquals(listOf(Span(146_000, 635_000, "Sponsors, Comments, and Reflections")), SponsorChapters.find(lex))
        val open = listOf(Chapter(0, null, "Intro"), Chapter(60_000, null, "Werbung"), Chapter(120_000, null, "Talk"))
        assertEquals(listOf(Span(60_000, 120_000, "Werbung")), SponsorChapters.find(open))
        assertEquals(emptyList(), SponsorChapters.find(listOf(Chapter(60_000, null, "Werbung"))))
        assertEquals(1, SponsorChapters.find(listOf(Chapter(60_000, null, "Werbung")), durationMs = 90_000).size)
    }
}
