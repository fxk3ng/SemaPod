/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.core.people

import app.semapod.ai.api.LlmRequest
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The four Stefan Kunzees Wikidata offered for Die Neuen Zeitreisen (2026-12-08), descriptions as stored. */
class PersonPlausibilityTest {
    private val politician = WikiHuman("Q900003", "Stefan Kunze", description = "deutscher Politiker, MdHB")
    private val chemist = WikiHuman("Q900004", "Stefan Kunze", description = "deutscher Chemiker")
    private val rower = WikiHuman("Q900005", "Stefan Kunze", description = "deutscher Ruderer")
    private val sociologist = WikiHuman("Q900002", "Stefan Kunze", description = "deutscher Soziologe")
    private val options = listOf(politician, chemist, rower, sociologist)
    private val ctx = PersonContext(
        podcastTitle = "Die Neuen Zeitreisen",
        episodeTitle = "Magazin Royal, Wanderdünen, Pohlmann und sein Publikum",
        notes = "Wolfram nimmt sich Fabian Schreibers Sendung vor.",
        others = listOf("Wolfram M. Seidel"),
    )

    private class Fake(
        val presenters: Set<String> = emptySet(),
        val coMentions: Map<String, Set<String>> = emptyMap(),
        val occupations: Map<String, Set<String>> = emptyMap(),
        val answer: String? = null,
        /** The answer to the same question with the options in reverse order. */
        val second: String? = answer,
    ) : PeopleEvidence {
        val calls = mutableListOf<String>()

        override suspend fun presenters(podcastTitle: String) = presenters.also { calls += "presenters:$podcastTitle" }

        override suspend fun coMentioned(name: String, other: String) =
            coMentions[other].orEmpty().also { calls += "co:$other" }

        override suspend fun occupations(qids: List<String>) = occupations.also { calls += "jobs" }

        override suspend fun ask(request: LlmRequest): String? = (if ("llm" in calls) second else answer).also {
            calls += "llm"
        }
    }

    @Test
    fun theShowsOwnItemSettlesItWithoutFurtherQuestions() = runTest {
        val fake = Fake(presenters = setOf("Q900006", "Q900002"))
        val p = PersonPlausibility(fake).decide("Stefan Kunze", PersonRole.HOST, options, ctx)
        assertEquals(Plausible("Q900002", PersonPlausibility.Evidence.PRESENTER), p)
        assertEquals(listOf("presenters:Die Neuen Zeitreisen"), fake.calls)
    }

    @Test
    fun aWikipediaArticleNamingBothHostsIsNext() = runTest {
        // Live search "Stefan Kunze" "Wolfram M. Seidel" on de.wikipedia: both hosts and a campaign page.
        val fake = Fake(coMentions = mapOf("Wolfram M. Seidel" to setOf("Q900002", "Q900006", "Q900008")))
        val p = PersonPlausibility(fake).decide("Stefan Kunze", PersonRole.HOST, options, ctx)
        assertEquals(Plausible("Q900002", PersonPlausibility.Evidence.CO_MENTION), p)
        assertEquals(listOf("presenters:Die Neuen Zeitreisen", "co:Wolfram M. Seidel"), fake.calls)
    }

    @Test
    fun aHostIsTheOneNamesakeWorkingInMedia() = runTest {
        val fake = Fake(
            occupations = mapOf(
                "Q900003" to setOf("Q82955"), // politician
                "Q900002" to setOf("Q1930187", "Q15077007"), // journalist, podcaster
            ),
        )
        val p = PersonPlausibility(fake).decide("Stefan Kunze", PersonRole.HOST, options, ctx)
        assertEquals(Plausible("Q900002", PersonPlausibility.Evidence.OCCUPATION), p)
        assertEquals("llm" !in fake.calls, true)
    }

    @Test
    fun aGuestIsNotJudgedByOccupation() = runTest {
        // A politician can be the guest; only the LLM is asked, and it may say none.
        val fake = Fake(occupations = mapOf("Q900002" to setOf("Q1930187")), answer = """{"choice":0}""")
        assertNull(PersonPlausibility(fake).decide("Stefan Kunze", PersonRole.GUEST, options, ctx))
        assertTrue("jobs" !in fake.calls)
        assertEquals("llm", fake.calls.last())
    }

    @Test
    fun theLlmComesLastAndOnlyANumberInRangeCounts() = runTest {
        val fake = Fake(answer = """{"choice":4}""", second = """{"choice":1}""")
        val p = PersonPlausibility(fake).decide("Stefan Kunze", PersonRole.GUEST, options, ctx)
        assertEquals(Plausible("Q900002", PersonPlausibility.Evidence.LLM), p)
        assertNull(PersonPrompt.parse("""{"choice":9}""", options))
        assertNull(PersonPrompt.parse("I am not sure.", options))
        assertEquals("Q900004", PersonPrompt.parse("2", options))
        assertNull(PersonPlausibility(Fake()).decide("Stefan Kunze", PersonRole.GUEST, options, ctx))
    }

    /** S5-59: the same place in the list, not the same person. */
    @Test
    fun anLlmThatPicksByPlaceDecidesNothing() = runTest {
        val fake = Fake(answer = """{"choice":1}""")
        assertNull(PersonPlausibility(fake).decide("Stefan Kunze", PersonRole.GUEST, options, ctx))
        assertEquals(2, fake.calls.count { it == "llm" })
    }

    @Test
    fun theLlmIsNotAskedWhoHosts() = runTest {
        val fake = Fake(answer = """{"choice":4}""", second = """{"choice":1}""")
        assertNull(PersonPlausibility(fake).decide("Stefan Kunze", PersonRole.HOST, options, ctx))
        assertTrue("llm" !in fake.calls)
    }

    @Test
    fun twoFittingNamesakesDecideNothing() = runTest {
        val fake = Fake(presenters = setOf("Q900003", "Q900002"))
        assertNull(PersonPlausibility(fake).decide("Stefan Kunze", PersonRole.GUEST, options, ctx))
    }

    @Test
    fun thePromptListsTheOptionsAndTheEpisode() {
        val r = PersonPrompt.request("Stefan Kunze", PersonRole.HOST, options, ctx)
        assertTrue("4. Stefan Kunze: deutscher Soziologe" in r.prompt, r.prompt)
        assertTrue("Also in the episode: Wolfram M. Seidel" in r.prompt)
        assertTrue("Podcast: Die Neuen Zeitreisen" in r.prompt)
        assertEquals(0f, r.temperature)
    }
}
