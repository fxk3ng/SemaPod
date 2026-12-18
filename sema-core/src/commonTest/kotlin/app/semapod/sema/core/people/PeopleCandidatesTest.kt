/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.core.people

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PeopleCandidatesTest {
    @Test
    fun guestsInTitlesAsShowsWriteThem() {
        assertEquals(
            listOf("John Larkin"),
            PeopleCandidates.fromTitle("#360 - Das war nur eins ihrer Spielchen (John Larkin)"),
        )
        assertEquals(
            listOf("Jonas Winterfeld"),
            PeopleCandidates.fromTitle(
                "Schlaflos durch die Nacht (Wetten, dass..?- Spezial mit Jonas Winterfeld)",
            ),
        )
        assertEquals(
            listOf("Dana Amos"),
            PeopleCandidates.fromTitle("#452 – Dana Amos: Robotics CEO on Grippers, Walking & the Future of Work"),
        )
        assertEquals(
            listOf("Anna Schmidt", "Jean-Luc Picard"),
            PeopleCandidates.fromTitle("Folge 12: Raumfahrt mit Anna Schmidt und Jean-Luc Picard"),
        )
        assertEquals(listOf("Ursula von der Leyen"), PeopleCandidates.fromTitle("Interview with Ursula von der Leyen"))
    }

    @Test
    fun titlesWithoutPeopleGiveNone() {
        assertEquals(emptyList(), PeopleCandidates.fromTitle("Wie der Regenmacher die Stadt verändert"))
        assertEquals(emptyList(), PeopleCandidates.fromTitle("The Storm Is Here, and It’s Loud"))
        assertEquals(
            emptyList(),
            PeopleCandidates.fromTitle("Edgar’s Bad Week, Jenna in the Hot Seat, and Nimbus Hits the Brakes"),
        )
        assertEquals(emptyList(), PeopleCandidates.fromTitle("Update mit NASA (Teil 2)"))
    }

    @Test
    fun guestsInShowNotesSkipTheirJobTitle() {
        val notes = "In dieser Folge. Zu Gast ist der Journalist Jonas Winterfeld. Außerdem: Musik."
        assertEquals(listOf("Jonas Winterfeld"), PeopleCandidates.fromNotes(notes))
        assertEquals(
            listOf("Cora Swift", "Sam Gallagher"),
            PeopleCandidates.fromNotes("This week we're joined by Cora Swift and Sam Gallagher, who talk AI."),
        )
        assertEquals(listOf("Jane Doe"), PeopleCandidates.fromNotes("Guest: Dr. Jane Doe"))
        // S5-77: "meets with", "sits down with".
        assertEquals(
            listOf("Lea Sommer"),
            PeopleCandidates.fromNotes(
                "In this episode Ida Lund meets with Lea Sommer, the project's lawyer. Together…",
            ),
        )
        assertEquals(listOf("Tom Reed"), PeopleCandidates.fromNotes("Ida sits down with Tom Reed to talk rivers."))
        assertEquals(listOf("Tom Reed"), PeopleCandidates.fromNotes("Ida Lund trifft sich mit Tom Reed."))
    }

    @Test
    fun feedPersonsComeFirstAndTheAuthorStandsInForMissingHosts() {
        val withFeed = PeopleCandidates.of(
            title = "Folge 3 mit Bernd Meier",
            notes = null,
            episodePersons = listOf(
                FeedPerson("Anna Host", "host", "https://img"),
                FeedPerson("Cutter Person", "editor"),
            ),
            podcastPersons = emptyList(),
            podcastAuthor = "Some Author",
        )
        assertEquals(
            listOf("Anna Host" to PersonRole.HOST, "Bernd Meier" to PersonRole.GUEST),
            withFeed.map {
                it.name to
                    it.role
            },
        )
        assertEquals("https://img", withFeed.first().imageUrl)

        val fromAuthor = PeopleCandidates.of(
            "Max Feldmann: Ask me anything",
            null,
            emptyList(),
            emptyList(),
            "Max Feldmann",
        )
        assertEquals(listOf("Max Feldmann" to PersonRole.HOST), fromAuthor.map { it.name to it.role })

        val showAuthor = PeopleCandidates.of(null, null, emptyList(), emptyList(), "Jung & Naiv")
        assertEquals(emptyList(), showAuthor)
        val twoHosts = PeopleCandidates.of(null, null, emptyList(), emptyList(), "Holger Klein und Katrin Rönicke")
        assertEquals(listOf("Holger Klein", "Katrin Rönicke"), twoHosts.map { it.name })
    }

    @Test
    fun namesAndKeys() {
        assertTrue(PersonNames.looksLikeName("Jean-Luc O’Neil"))
        assertTrue(PersonNames.looksLikeName("J. R. Tolkien"))
        assertFalse(PersonNames.looksLikeName("The New York Times"))
        assertFalse(PersonNames.looksLikeName("NASA Update"))
        assertFalse(PersonNames.looksLikeName("Stefan"))
        assertEquals(PersonNames.key("Jurgen Muller"), PersonNames.key(" Jürgen  Müller "))
    }

    @Test
    fun guestsAddressedAtTheEndOfTheTitle() {
        assertEquals(
            "Wim Martensen",
            PeopleCandidates.addressed("Bist du der Neue im Stadtrat, Wim Martensen? (159)"),
        )
        assertEquals(
            "Carla Winter",
            PeopleCandidates.addressed("Warum verhelfen Sie der Opposition zur Macht, Carla Winter? (161)"),
        )
        assertEquals("Friedrich Merz", PeopleCandidates.addressed("Was nun, Herr Friedrich Merz?"))
        // Not a name after the comma, or no comma before it.
        assertEquals(null, PeopleCandidates.addressed("Schlaflos durch die Nacht (Wetten, dass..?)"))
        assertEquals(null, PeopleCandidates.addressed("Neue Stadtpolizei, Dörfler, Wetten, dass..?"))
        assertEquals(null, PeopleCandidates.addressed("Wie gefährlich ist Donald Trump?"))
    }

    @Test
    fun guestsIntroducedByTheFirstSentenceOfTheNotes() {
        assertEquals(
            "David Marlowe",
            PeopleCandidates.introduced(
                " David Marlowe is an AI researcher, executive director of the Horizon Project, lead author",
            ),
        )
        assertEquals("Anna Weber", PeopleCandidates.introduced("Anna Weber ist Journalistin und lebt in Köln."))
        assertEquals("Jan Berg", PeopleCandidates.introduced("Jan Berg ist der Gründer von Tibber."))
        // Topics, not introductions.
        assertEquals(null, PeopleCandidates.introduced("Friedrich Merz ist unter Druck. Wir sprechen über …"))
        assertEquals(null, PeopleCandidates.introduced("Friedrich Merz ist der Kanzler, aber …"))
        assertEquals(null, PeopleCandidates.introduced("Carla Winter und das Bündnis könnten der Opposition …"))
        assertEquals(null, PeopleCandidates.introduced("N3ON breaks into other people's buildings"))
    }

    @Test
    fun topicListsInTitlesAreNotGuests() {
        // Die Neuen Zeitreisen: the names are what the hosts talk about.
        val c = PeopleCandidates.of(
            title = "Magazin Royal, Wanderdünen, Pohlmann und sein Publikum, Marani und El-Amin, " +
                "Jensen Huang, GTA 6",
            notes = "Wolfram nimmt sich Fabian Schreibers Sendung „Magazin Royal“ vor.",
            episodePersons = emptyList(),
            podcastPersons = emptyList(),
            podcastAuthor = "Stefan Kunze und Wolfram M. Seidel",
        )
        assertEquals(listOf("Stefan Kunze", "Wolfram M. Seidel"), c.map { it.name })
    }

    @Test
    fun theStrongerSourceWinsForANameFoundTwice() {
        val c = PeopleCandidates.of(
            title = "Bist du der Neue im Stadtrat, Wim Martensen? (159)",
            notes = "Wim Martensen ist Symbol des Rechtsrucks im Öffentlich-Rechtlichen Rundfunk.",
            episodePersons = emptyList(),
            podcastPersons = emptyList(),
            podcastAuthor = "Benjamin Scherp und Dominik Steffens",
        )
        val guest = c.single { it.role == PersonRole.GUEST }
        assertEquals("Wim Martensen", guest.name)
        assertEquals(PersonSource.ADDRESSED, guest.source)
        assertTrue(guest.source.strong)
        assertFalse(PersonSource.TITLE.strong)
    }
}
