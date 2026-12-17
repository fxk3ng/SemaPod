/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.core.people

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

class PersonMatcherTest {
    private val journalist =
        WikiHuman("Q1", "Jonas Winterfeld", description = "deutscher Journalist und Medienkritiker", sitelinks = 3)
    private val footballer = WikiHuman("Q2", "Jonas Winterfeld", description = "German footballer", sitelinks = 1)

    @Test
    fun theEpisodesWordsPickAmongNamesakes() {
        val context = "Schlaflos durch die Nacht. Der Medienjournalist spricht über Fernsehen und Medienkritik."
        val match = PersonMatcher.choose("Jonas Winterfeld", listOf(footballer, journalist), context)
        assertEquals(journalist, assertIs<PersonMatch.Accepted>(match).human)
    }

    @Test
    fun namesakesWithoutEvidenceAreAsked() {
        val match = PersonMatcher.choose("Jonas Winterfeld", listOf(footballer, journalist), "Folge 12, viel Spaß")
        assertEquals(setOf("Q1", "Q2"), assertIs<PersonMatch.Ambiguous>(match).options.map { it.qid }.toSet())
    }

    @Test
    fun aLoneMatchNeedsContextOrFame() {
        val obscure = WikiHuman("Q3", "Anna Schmidt", description = "Politikerin", sitelinks = 1)
        assertIs<PersonMatch.Ambiguous>(PersonMatcher.choose("Anna Schmidt", listOf(obscure), "Raumfahrt und Raketen"))
        val famous = WikiHuman("Q4", "Dana Amos", description = "American AI researcher", sitelinks = 2)
        assertIs<PersonMatch.Accepted>(PersonMatcher.choose("Dana Amos", listOf(famous), "Folge 452"))
    }

    /** Wikidata's five John Larkins (2026-12-07); the guest of an episode, an author, is none of them. */
    @Test
    fun theDeadAreNeverTheGuest() {
        val larkins = listOf(
            WikiHuman(
                "Q1381694",
                "John Larkin",
                description = "English naval officer and politician (1656-1720)",
                sitelinks = 10,
            ),
            WikiHuman("Q900009", "John Larkin", description = "American football player", sitelinks = 2),
            WikiHuman(
                "Q6244318",
                "John Larkin",
                description = "English Navy, Army and Air Force Institutes manager",
                sitelinks = 1,
            ),
            WikiHuman("Q900010", "John Larkin", description = "English male midwife (1729–1792)"),
            WikiHuman("Q900011", "John Larkin", description = "(1780-1865) pastoralist and politician in Tasmania"),
        )
        val context = "Das war nur eins ihrer Spielchen. Der Autor über Politiker, Pandemie und Impfstoffe."
        val match = assertIs<PersonMatch.Ambiguous>(PersonMatcher.choose("John Larkin", larkins, context))
        assertEquals(setOf("Q900009", "Q6244318"), match.options.map { it.qid }.toSet())
    }

    @Test
    fun onlyTheExactNameOrAnAliasCounts() {
        val other = WikiHuman("Q5", "Stefan Niggemeyer", description = "Journalist", sitelinks = 40)
        assertEquals(PersonMatch.NotFound, PersonMatcher.choose("Jonas Winterfeld", listOf(other), "Journalist"))
        val alias =
            WikiHuman(
                "Q6",
                "Jürgen Müller",
                aliases = listOf("Juergen Mueller"),
                description = "Physiker",
                sitelinks = 2,
            )
        assertIs<PersonMatch.Accepted>(PersonMatcher.choose("Jurgen Muller", listOf(alias), "Ein Physiker erklärt"))
    }
}
