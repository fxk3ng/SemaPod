/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.core.search

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class TitleMatchTest {
    private fun score(text: String, query: String) = TitleMatch.score(text, TitleMatch.words(query))

    @Test
    fun everyWordMustOccurInAnyOrder() {
        assertTrue(score("Max Feldmann Podcast", "podcast max") > 0)
        assertEquals(0, score("Max Feldmann Podcast", "max muster"))
        assertEquals(0, score("Anything", ""))
        assertEquals(0, score("Anything", "  –  "))
    }

    @Test
    fun caseAndAccentsAreIgnored() {
        assertTrue(score("Über Deutschland", "über") > 0)
        assertTrue(score("Über Deutschland", "uber") > 0)
        assertTrue(score("Straße der Hoffnung", "strasse") > 0)
        assertTrue(score("Café Crème", "CAFE creme") > 0)
        assertEquals(0, score("Über", "ueber"))
    }

    @Test
    fun startsRankAboveWordStartsAboveInsideMatches() {
        val start = score("Putin eröffnet ein Schlachtfeld", "putin")
        val word = score("Die Warnung vor Putins Angriff", "putin")
        val inside = score("Rasputin", "putin")
        assertEquals(TitleMatch.TEXT_START, start)
        assertEquals(TitleMatch.WORD_START, word)
        assertEquals(TitleMatch.INSIDE, inside)
    }

    @Test
    fun aLaterWordStartCountsWhenTheFirstHitIsInsideAWord() {
        assertEquals(TitleMatch.WORD_START, score("Rasputin and Putin", "putin"))
    }

    @Test
    fun punctuationSplitsQueryWords() {
        assertEquals(listOf("all", "in", "chamath"), TitleMatch.words("All-In: Chamath"))
    }
}
