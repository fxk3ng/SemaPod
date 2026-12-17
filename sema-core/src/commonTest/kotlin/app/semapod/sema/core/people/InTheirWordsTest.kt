/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.core.people

import app.semapod.sema.core.publisher.Chapter
import app.semapod.sema.core.publisher.ChapterSource
import app.semapod.sema.core.sem.EpisodeSummary
import app.semapod.sema.core.sem.KeyQuote
import app.semapod.sema.core.sem.SemSpeaker
import app.semapod.sema.core.sem.SemanticEpisodeModel
import app.semapod.sema.core.sem.Utterance
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class InTheirWordsTest {
    private fun said(speaker: String, fromS: Int, toS: Int) =
        Utterance(speaker, fromS * 1_000L, toS * 1_000L, "…", 0, 0)

    private val chapters = listOf("Mehl", "Wasser", "Ofen", "").mapIndexed { i, t ->
        Chapter(i * 100_000L, null, t, ChapterSource.AI)
    }
    private val sem = SemanticEpisodeModel(
        episodeId = 1,
        utterances = listOf(
            said("S0", 0, 40),
            said("S1", 40, 90),
            said("S2", 110, 150), // the same person, split by the diarizer
            said("S0", 150, 195),
            said("S1", 210, 215), // a word in passing
            said("S1", 310, 390), // a chapter without a title
        ),
        speakers = listOf(
            SemSpeaker("S0", null, "Anna Berg", talkTimeMs = 80_000),
            SemSpeaker("S1", null, "Ben Krüger", talkTimeMs = 130_000),
            SemSpeaker("S2", null, "ben kruger", talkTimeMs = 40_000),
        ),
        summary = EpisodeSummary(
            emptyList(),
            null,
            emptyList(),
            "de",
            quotes = listOf(KeyQuote(0, 5_000, "S0", "Hallo."), KeyQuote(41_000, 45_000, "S1", "Mehl lebt.")),
        ),
    )

    @Test
    fun timeTopicsAndQuotesAreTheirs() {
        val ben = InTheirWords.of(PersonNames.key("Ben Krüger"), sem, chapters)!!
        assertEquals(170_000L to 250_000L, ben.talkMs to ben.totalMs)
        assertEquals(
            listOf(SpokenTopic("Mehl", 40_000, 50_000), SpokenTopic("Wasser", 110_000, 40_000)),
            ben.topics,
        )
        assertEquals(listOf("Mehl lebt."), ben.quotes.map { it.text })
    }

    @Test
    fun withoutMeasuredTimeTheLinesCount() {
        val plain = sem.copy(speakers = sem.speakers.map { it.copy(talkTimeMs = 0) })
        val anna = InTheirWords.of("anna berg", plain, emptyList())!!
        assertEquals(85_000L to 260_000L, anna.talkMs to anna.totalMs)
        assertEquals(emptyList(), anna.topics)
    }

    @Test
    fun someoneOnlyTalkedAboutHasNoPart() {
        assertNull(InTheirWords.of("carla meer", sem, chapters))
    }

    @Test
    fun wikidataIdsAreReadFromWhatIsPasted() {
        assertEquals("Q42", wikidataId(" q42 "))
        assertEquals("Q42", wikidataId("https://www.wikidata.org/wiki/Q42"))
        listOf("Anna Berg", "Q0", "Q42 Anna", "https://a.example/wiki/Q42").forEach { assertNull(wikidataId(it), it) }
    }
}
