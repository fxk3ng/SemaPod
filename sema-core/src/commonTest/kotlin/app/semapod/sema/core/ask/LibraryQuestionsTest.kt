/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.core.ask

import app.semapod.ai.api.AiProviders
import app.semapod.ai.api.DefaultCapabilityRouter
import app.semapod.ai.api.FinishReason
import app.semapod.ai.api.LanguageTag
import app.semapod.ai.api.LlmRequest
import app.semapod.sema.core.llm.InMemoryLlmCache
import app.semapod.sema.core.llm.LlmRunner
import app.semapod.sema.core.llm.ScriptedLlm
import app.semapod.sema.core.llm.ok
import app.semapod.sema.core.publisher.Chapter
import app.semapod.sema.core.publisher.ChapterSource
import app.semapod.sema.core.search.SearchHit
import app.semapod.sema.core.search.SearchIndex
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LibraryQuestionsTest {
    private val german = LanguageTag.of("de")

    /** One line each 30 s per episode; every episode has a chapter each two minutes. */
    private val said = mapOf(
        1L to listOf("Guten Tag", "Das Wetter heute", "", "", "Roggen braucht mehr Wasser", "Der Teig ruht lange"),
        2L to listOf("Das Wetter und das Wasser", "Wasser überall"),
        3L to listOf("Das Wetter in den Bergen", "Noch mehr Wetter und Wasser"),
        4L to listOf("Ein Segelschiff " + "auf hoher See ".repeat(400)),
    )

    private val index = object : SearchIndex {
        override suspend fun lexical(match: String, limit: Int, person: String?): List<SearchHit> {
            val stem = match.trim('"', '*')
            return said.flatMap { (id, lines) ->
                lines.mapIndexedNotNull { i, l ->
                    SearchHit(id, i * 30_000L, (i + 1) * 30_000L, l).takeIf { stem in l.lowercase() }
                }
            }
        }

        override suspend fun semantic(
            query: FloatArray,
            modelId: String,
            limit: Int,
            minScore: Float,
            person: String?,
        ) = emptyList<SearchHit>()

        override suspend fun chapters(episodeId: Long) =
            listOf(0L, 120_000L).map { Chapter(it, null, "K$it", ChapterSource.AI) }
    }

    private val spoken = SpokenText { id, from, to ->
        said.getValue(id).filterIndexed { i, _ -> (i + 1) * 30_000L > from && i * 30_000L < to }.joinToString("\n")
    }

    private fun questions(
        maxInput: Int = 4_000,
        answer: (LlmRequest, Int) -> Pair<String, FinishReason>,
    ): Pair<LibraryQuestions, ScriptedLlm> {
        val llm = ScriptedLlm("fake", maxInputTokens = maxInput, answer = answer)
        val router = DefaultCapabilityRouter(AiProviders(llm = listOf(llm)))
        return LibraryQuestions(index, spoken, LlmRunner(router, InMemoryLlmCache())) to llm
    }

    @Test
    fun theAnswerNamesItsPassage() = runTest {
        val (q, llm) = questions { _, _ -> ok("""{"answer":"Mehr Wasser.","sources":[1]}""") }
        val a = q.ask("Was ist mit Roggen und wieviel Wasser braucht der?", german)
        assertEquals("Mehr Wasser.", a.text)
        assertEquals(
            listOf(Triple(1L, "K120000", 120_000L)),
            a.sources.map {
                Triple(it.episodeId, it.chapterTitle, it.startMs)
            },
        )
        assertTrue(a.others.isNotEmpty() && a.sources.single() !in a.others)
        val prompt = llm.requests.single().prompt
        assertTrue("[1] (K120000) Roggen braucht mehr Wasser Der Teig ruht lange" in prompt, prompt)
        assertTrue("in German" in prompt)
    }

    @Test
    fun anAnswerFromNowhereIsNotShown() = runTest {
        val (q, llm) = questions { _, _ -> ok("""{"answer":"Das weiß ich auch so.","sources":[]}""") }
        val a = q.ask("Roggen?", german)
        assertNull(a.text)
        assertEquals(1, a.others.size)
        assertEquals(LlmRunner.DEFAULT_RETRIES + 1, llm.requests.size)
        assertNull(questions { _, _ -> ok("""{"answer":"Ja.","sources":[9]}""") }.first.ask("Roggen?", german).text)
    }

    @Test
    fun nothingFoundAsksNobody() = runTest {
        val (q, llm) = questions { _, _ -> error("must not be asked") }
        assertEquals(LibraryAnswer("", emptyList(), emptyList()), q.ask("Quantenphysik?", german))
        assertEquals(0, llm.requests.size)
    }

    @Test
    fun noAnswerInThePassagesKeepsThePassages() = runTest {
        val a = questions { _, _ -> ok("""{"answer":"","sources":[]}""") }.first.ask("Roggen?", german)
        assertEquals("" to 1, a.text to a.others.size)
    }

    @Test
    fun withoutAModelThePassagesStand() = runTest {
        val none = LlmRunner(DefaultCapabilityRouter(AiProviders()), InMemoryLlmCache())
        val a = LibraryQuestions(index, spoken, none).ask("Roggen?", german)
        assertNull(a.text)
        assertEquals(listOf(120_000L), a.others.map { it.startMs })
    }

    @Test
    fun longPassagesAreShortenedToTheModelsBudget() = runTest {
        val (q, llm) = questions(maxInput = 600) { _, _ -> ok("""{"answer":"","sources":[]}""") }
        q.ask("Segelschiff?", german)
        val prompt = llm.requests.single().let { it.prompt + it.system }
        assertTrue("Ein Segelschiff auf hoher See" in prompt && "…" in prompt)
        assertTrue(llm.countTokens(prompt) <= 600, "${llm.countTokens(prompt)} tokens")
    }
}
