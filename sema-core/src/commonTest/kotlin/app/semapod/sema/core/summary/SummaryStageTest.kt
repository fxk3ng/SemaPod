/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.core.summary

import app.semapod.ai.api.AiProviders
import app.semapod.ai.api.DefaultCapabilityRouter
import app.semapod.ai.api.LanguageTag
import app.semapod.ai.api.LlmRequest
import app.semapod.sema.core.llm.InMemoryLlmCache
import app.semapod.sema.core.llm.LlmRunner
import app.semapod.sema.core.llm.ScriptedLlm
import app.semapod.sema.core.llm.ok
import app.semapod.sema.core.pipeline.InMemoryChunks
import app.semapod.sema.core.pipeline.InMemorySem
import app.semapod.sema.core.pipeline.PipelineRunner
import app.semapod.sema.core.publisher.Chapter
import app.semapod.sema.core.publisher.ChapterSource
import app.semapod.sema.core.sem.ChapterNote
import app.semapod.sema.core.sem.KeyQuote
import app.semapod.sema.core.sem.SemSpeaker
import app.semapod.sema.core.sem.SemWord
import app.semapod.sema.core.sem.StageRecord
import app.semapod.sema.core.sem.Utterance
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SummaryStageTest {
    /** Chapter 1: utterances 0–3; chapter 2 (from 60 s): 4–83, too long for one 900-token call; chapter 3: 84–87. */
    private val utterances =
        List(4) { u(it, it * 10_000L, "Welcome to the show, today we talk about sourdough number $it.") } +
            List(80) {
                u(
                    4 + it,
                    60_000L + it * 6_000L,
                    "A long passage about fermentation temperatures and flour types, part $it.",
                )
            } +
            List(4) { u(84 + it, 600_000L + it * 10_000L, "To wrap up, thanks for listening, see you next week $it.") }
    private val aiChapters = listOf(0L, 60_000L, 600_000L).map { Chapter(it, null, "", ChapterSource.AI) }

    private fun u(i: Int, start: Long, text: String) = Utterance(
        if (i % 2 ==
            0
        ) {
            "S0"
        } else {
            "S1"
        },
        start,
        start + 4_000,
        text,
        i,
        i,
    )

    /** Answers by prompt type, quoting the first utterance number it sees, like a well-behaved model. */
    private fun model() = ScriptedLlm("nano", maxInputTokens = 900) { req, _ -> ok(answer(req)) }

    private fun answer(req: LlmRequest): String {
        val first = Regex("""\[(\d+)]""").find(req.prompt)?.groupValues?.get(1)?.toInt()
        return when {
            "Transcript of one chapter" in req.prompt ->
                """{"title": "Topic from $first", "summary": "Gesagt ab $first.", """ +
                    """"quote": ${first!! + 1}}"""

            "Part of a podcast chapter" in req.prompt -> """{"notes": "Notes from $first.", "quote": $first}"""

            "Condense them" in req.prompt -> "Condensed notes."

            "Notes on one chapter" in req.prompt ->
                """{"title": "\"Chapter 2: The long one.\"", "summary": "From the notes.", "quote": $first}"""

            "The chapters of a podcast episode" in req.prompt ->
                """{"tldr": ["- One", "Two\nlines", "Three", "Four"], """ +
                    """"topics": ["Sourdough"], "quotes": [$first, 9999]}"""

            else -> error("unexpected prompt: ${req.prompt.take(80)}")
        }
    }

    private suspend fun run(
        llm: ScriptedLlm,
        chapters: List<Chapter> = aiChapters,
        publisher: List<Chapter> = emptyList(),
        out: LanguageTag? = null,
    ): InMemorySem {
        val sem = InMemorySem()
        val words = listOf(SemWord("Hallo", 0, 300, 0.9f, lang = "de"))
        sem.saveMerged(
            EP,
            words,
            utterances,
            listOf(SemSpeaker("S0", null, "Anna"), SemSpeaker("S1", null)),
            StageRecord("merge", "m", 1, "h", 1),
        )
        sem.saveChapters(EP, ChapterSource.AI, chapters, StageRecord("chapters", "texttiling", 1, "h", 1))
        val router = DefaultCapabilityRouter(AiProviders(llm = listOf(llm)))
        PipelineRunner(
            listOf(
                SummaryStage(LlmRunner(router, InMemoryLlmCache()), {
                    publisher
                }, { out }),
            ),
            sem,
            InMemoryChunks(),
        ) { 1L }.run(EP)
        return sem
    }

    @Test
    fun aiChaptersGetTitlesSummariesAndTheEpisodeATldrWithVerbatimQuotes() = runTest {
        val llm = model()
        val sem = run(llm).load(EP)

        assertEquals(
            listOf(
                Triple(0L, "Topic from 0", "Gesagt ab 0."),
                // Map-reduced; "Chapter 2:", the quotes and the period are cleaned off.
                Triple(60_000L, "The long one", "From the notes."),
                Triple(600_000L, "Topic from 84", "Gesagt ab 84."),
            ),
            sem.chapters.map { Triple(it.startMs, it.title, it.summary) },
        )
        val summary = sem.summary!!
        assertEquals(listOf("One", "Two lines", "Three"), summary.tldr)
        assertEquals(listOf("Sourdough"), summary.keyTopics)
        assertEquals("de", summary.lang)
        // Quote 1 came from chapter 1 (first candidate); 9999 was not a candidate and is dropped.
        assertEquals(listOf(KeyQuote(10_000, 14_000, "S1", utterances[1].text)), summary.quotes)
        assertEquals("nano", sem.stages.getValue("summaries").modelId)

        val prompts = llm.requests.map { it.prompt }
        assertTrue(prompts.count { "Part of a podcast chapter" in it } >= 2, "chapter 2 must be map-reduced")
        assertTrue(llm.requests.all { (it.prompt.length + 3) / 4 <= 900 })
        assertEquals(EXPECTED_FIRST_PROMPT, prompts.first())
    }

    @Test
    fun publisherChaptersKeepTheirTitlesAndGetNotes() = runTest {
        val pub =
            listOf(
                Chapter(0, null, "Intro", ChapterSource.PUBLISHER),
                Chapter(600_000, null, "Outro", ChapterSource.PUBLISHER),
            )
        val sem = run(model(), chapters = emptyList(), publisher = pub).load(EP)
        assertTrue(sem.chapters.isEmpty())
        val notes = sem.summary!!.chapterNotes
        assertEquals(listOf(0L, 600_000L), notes.map(ChapterNote::startMs))
        assertEquals("From the notes.", notes[0].summary) // 0–600 s is long: map-reduced
        assertEquals("Gesagt ab 84.", notes[1].summary)
    }

    @Test
    fun outputCanBeInTheUiLanguage() = runTest {
        val llm = model()
        assertEquals("en-GB", run(llm, out = LanguageTag.of("en-GB")).load(EP).summary!!.lang)
        assertTrue(llm.requests.all { "Write in British English:" in it.prompt || "in British English" in it.prompt })
        val de = model()
        run(de)
        assertTrue(de.requests.first().prompt.contains("Write in German:"))
    }

    @Test
    fun anEpisodeWithoutUtterancesIsSkipped() = runTest {
        val sem = InMemorySem()
        val llm = model()
        PipelineRunner(
            listOf(
                SummaryStage(LlmRunner(DefaultCapabilityRouter(AiProviders(llm = listOf(llm))), InMemoryLlmCache()), {
                    emptyList()
                }),
            ),
            sem,
            InMemoryChunks(),
        ) { 1L }.run(EP)
        assertEquals("skip:empty", sem.stages(EP).getValue("summaries").modelId)
        assertTrue(llm.requests.isEmpty())
        assertNull(sem.load(EP).summary?.tldr?.firstOrNull())
    }

    private companion object {
        const val EP = 5L
        val EXPECTED_FIRST_PROMPT = """
            Transcript of one chapter of a podcast episode. Each line starts with the utterance number in
            brackets and the speaker.

            [0] Anna: Welcome to the show, today we talk about sourdough number 0.
            [1] S1: Welcome to the show, today we talk about sourdough number 1.
            [2] Anna: Welcome to the show, today we talk about sourdough number 2.
            [3] S1: Welcome to the show, today we talk about sourdough number 3.

            Advertising is not content: leave out sponsor messages, product pitches, discount and promo codes, and
            "this episode is brought to you by", even when the hosts read them themselves.

            Write in German:
            - "title": a specific title of at most 8 words naming what is actually discussed. No filler such
              as "Discussion about", "Introduction", "Talk on", no chapter or episode numbers, no quotation marks.
            - "summary": one or two sentences on what is said.
            - "quote": the number of the single most quotable utterance (a complete statement that makes sense
              on its own), or null if there is none.

            Answer as {"title": "...", "summary": "...", "quote": 12}.
        """.trimIndent()
    }
}
