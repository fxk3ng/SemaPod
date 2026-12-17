/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.core.journal

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Show notes as they arrive from feeds, with invented texts. */
class TeaserTest {
    @Test
    fun theAnalysisSummaryWinsOverTheNotes() {
        val t = Teaser.of(
            "T",
            aiSummary = "Die Hosts sprechen über Wetten, dass..? Danach geht es um den BND.",
            null,
            "x",
        )
        assertEquals(Teaser.Text("Die Hosts sprechen über Wetten, dass..? Danach geht es um den BND.", true), t)
        val bullets = Teaser.of("T", null, aiTldr = "- Erster Punkt der Folge.\n- Zweiter Punkt.\n- Dritter.", "x")
        assertEquals("Erster Punkt der Folge. Zweiter Punkt.", bullets?.text)
    }

    @Test
    fun sponsorReadsAndLinksAreLeftOut() {
        val notes = "Präsentiert von Datafix. Räum dein Telefon auf mit Datafix! Nutzt den Code " +
            "ZEITREISEN über den Link unten: datafix.com/zeitreisen Wolfram nimmt sich Fabian Schreibers " +
            "Sendung „Magazin Royal“ vor. Stefan zeigt, wie Nachrichten früher klangen."
        val t = Teaser.of("Magazin Royal, Wehrdienst, Pohlmann", null, null, notes)!!
        assertFalse(t.fromAnalysis)
        assertFalse("Datafix" in t.text, t.text)
        assertFalse("datafix.com" in t.text, t.text)
        assertTrue(t.text.startsWith("Wolfram nimmt sich Fabian Schreibers"), t.text)
    }

    @Test
    fun theTitleRepeatedAtTheTopAndTimestampsGo() {
        val title = "Lob der Dünen, Warum die Zukunft langsam ist, Die Woche…"
        val html = "<p>Lob der Dünen, Warum die Zukunft langsam ist, Die Woche danach, Leuchttürme.</p>" +
            "<p>Live-Termine 2027: https://steady.page/de/beispiel/posts/c18f</p>" +
            "<p>00:00:00 Vor der Sendung geht es um &bdquo;Wetten, dass..?&ldquo; und den BND.</p>"
        val t = Teaser.of(title, null, null, html)!!
        assertEquals("Vor der Sendung geht es um „Wetten, dass..?“ und den BND.", t.text)
    }

    @Test
    fun aLongFirstSentenceIsCutAtAWord() {
        val long = "David Marlowe is an AI researcher, " + "executive director and co-author ".repeat(20) + "end."
        val t = Teaser.of("Threat of Superintelligent AI", null, null, long, maxChars = 120)!!
        assertTrue(t.text.endsWith("…"))
        assertTrue(t.text.length <= 121, t.text)
    }

    @Test
    fun notesWithNothingLeftGiveNoTeaser() {
        assertNull(Teaser.of("T", null, null, "Learn more about your ad choices. Visit podcastchoices.com/adchoices"))
        assertNull(Teaser.of("T", null, null, null))
    }

    @Test
    fun theMainCategoryIsTheFirstAppleTopLevel() {
        assertEquals("News", PodcastCategories.main("Daily News\nNews\nPolitics"))
        assertEquals("Society & Culture", PodcastCategories.main("society & culture\nDocumentary"))
        assertEquals("Wirtschaft", PodcastCategories.main("Wirtschaft\nFinanzen"))
        assertNull(PodcastCategories.main(null))
        assertEquals(listOf("A", "B"), PodcastCategories.parse(listOf("A", "", " B ", "").joinToString("\n")))
    }

    @Test
    fun aQuestionMarkInsideATitleDoesNotEndTheSentence() {
        val t = Teaser.of(
            "T",
            null,
            null,
            "Wir sprechen über die Rückkehr von Wetten, dass..? und den BND. Dann: Sport.",
        )
        assertEquals("Wir sprechen über die Rückkehr von Wetten, dass..? und den BND.", t?.text)
    }

    /** S5-47 */
    @Test
    fun sponsorReadsInOtherLanguagesAreLeftOutToo() {
        val fr = Teaser.of(
            "T",
            null,
            null,
            "Cet épisode est sponsorisé par Solfromage, le fromage du matin. Nous parlons avec une astronome des " +
                "étoiles et de ce que les gens y voient. Abonnez-vous à notre chaîne sur toutes les plateformes.",
        )
        assertEquals("Nous parlons avec une astronome des étoiles et de ce que les gens y voient.", fr?.text)
        val ja = Teaser.of(
            "T",
            null,
            null,
            "この番組は太陽チーズの提供でお送りします。今日は来年の春に完成する新しい橋の話をします。市長も来ています。どうぞお楽しみに。",
        )
        assertEquals(true, ja?.text?.startsWith("今日は来年の春"), ja?.text)
    }
}
