/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.core.people

import app.semapod.sema.core.sem.SemWord
import kotlin.test.Test
import kotlin.test.assertEquals

/** S5-60: the opening names who presents the episode; the feed's author may be off that day. */
class SpokenOpeningTest {
    private val show = "Kettle & Morgenbrot"

    /** Words 400 ms apart from [startMs]. */
    private fun words(text: String, startMs: Long = 2_000) = text.split(' ').mapIndexed { i, w ->
        SemWord(w, startMs + i * 400L, startMs + i * 400L + 300, 0.9f)
    }

    private fun hosts(text: String, startMs: Long = 2_000) = SpokenOpening.hosts(words(text, startMs), show)

    @Test
    fun theJingleNamesTheDaysPresenters() {
        assertEquals(
            listOf("Dana Amos", "Tom Reed"),
            hosts(
                "Es ist Dienstag. Kettle und Morgenbrot, die frischen Schlagzeilen des Tages mit Dana Amos und " +
                    "Tom Reed. Einen guten Morgen!",
            ),
        )
        // The recognizer's spelling: the show's name off by a few letters, a surname in lower case.
        assertEquals(
            listOf("Ida Jung"),
            hosts("Und morgenbrott? Die Schlagzeilen des Tages mit Ida jung Einen schönen Montag"),
        )
        assertEquals(
            listOf("Ida M'berg"),
            hosts("Kettle! Und Morgenbrot? Das Gespräch am Sonntag. Mit Ida m'berg. Sie arbeitet"),
        )
    }

    @Test
    fun guestsAndTalkAreNoPresenters() {
        assertEquals(
            emptyList(),
            hosts("Willkommen bei Kettle und Morgenbrot, heute spreche ich mit Anna Berg über Brot."),
        )
        assertEquals(emptyList(), hosts("Willkommen bei Kettle und Morgenbrot mit Anna Berg als Gast."))
        assertEquals(emptyList(), hosts("Herzlich willkommen zu Morgenbrot mit der Wochenendbeilage und Anna Berg"))
        assertEquals(emptyList(), hosts("Kettle und Morgenbrot mit meinem Gast Anna Berg"))
        // Too late for an opening, or no show's name before it.
        assertEquals(emptyList(), hosts("Kettle und Morgenbrot mit Dana Amos", startMs = SpokenOpening.OPENING_MS))
        assertEquals(emptyList(), hosts("Heute mit Dana Amos und Tom Reed"))
        assertEquals(emptyList(), SpokenOpening.hosts(words("Der Podcast mit Dana Amos"), "Der Podcast"))
    }

    @Test
    fun theOpeningReplacesTheAuthorButNotAGuestOrTheEpisodesOwnHosts() {
        val info = EpisodeInfo(
            podcastId = 1,
            show = show,
            title = "Brot und Spiele (mit Anna Berg)",
            notes = "Die Themen: Brot, Spiele.",
            episodePersons = emptyList(),
            podcastPersons = emptyList(),
            author = "Carl Dorn",
        )
        val plain = CastEvidence.decide(CastMaterial(info, emptyList()), null)
        assertEquals(listOf("Carl Dorn"), plain.hosts)
        val spoken = CastEvidence.decide(CastMaterial(info, emptyList(), spokenHosts = listOf("Dana Amos")), null)
        assertEquals(listOf("Dana Amos"), spoken.hosts)
        assertEquals(listOf("Anna Berg"), spoken.guests)
        assertEquals("opening", spoken.why["Dana Amos"])
        // The title's guest, said after "mit": still the guest.
        val guest = CastEvidence.decide(CastMaterial(info, emptyList(), spokenHosts = listOf("Anna Berg")), null)
        assertEquals(listOf("Carl Dorn"), guest.hosts)
        // The episode's own feed entry names its host: kept beside the opening's.
        val own = info.copy(episodePersons = listOf(FeedPerson("Eva Fink", "host")))
        val both = CastEvidence.decide(CastMaterial(own, emptyList(), spokenHosts = listOf("Dana Amos")), null)
        assertEquals(listOf("Dana Amos", "Eva Fink"), both.hosts)
    }

    /** The recognizer spells a presenter differently each day; the show's recent episodes say how. */
    @Test
    fun aPresenterKeepsTheSpellingOfEarlierEpisodes() {
        val info = EpisodeInfo(1, show, "Brot", "Die Themen: Brot.", emptyList(), emptyList(), "Carl Dorn")
        val recent =
            listOf(EpisodeCast(listOf("Ida M'berg"), emptyList()), EpisodeCast(listOf("Carl Dorn"), emptyList()))
        fun hosts(heard: String, earlier: String) = CastEvidence.decide(
            CastMaterial(
                info,
                listOf(EpisodeCast(listOf(earlier), emptyList())),
                spokenHosts = listOf(heard, "Ida Lund"),
            ),
            null,
        ).hosts
        // Whichever episode comes first, both end with the same spelling.
        assertEquals(listOf("Ida M'berg", "Ida Lund"), hosts("Ida Mberg", "Ida M'berg"))
        assertEquals(listOf("Ida M'berg", "Ida Lund"), hosts("Ida M'berg", "Ida Mberg"))
        // The feed spells it: that's how it is spelled.
        val noted = info.copy(podcastPersons = listOf(FeedPerson("Ida Mbergh", "host"), FeedPerson("Tom Reed", "host")))
        val cast = CastEvidence.decide(CastMaterial(noted, emptyList(), spokenHosts = listOf("Ida Mberg")), null)
        assertEquals(listOf("Ida Mbergh"), cast.hosts)
    }
}
