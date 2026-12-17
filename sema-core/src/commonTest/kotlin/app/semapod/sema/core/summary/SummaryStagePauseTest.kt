/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.core.summary

import app.semapod.ai.api.AiProviders
import app.semapod.ai.api.AiUnavailableException
import app.semapod.ai.api.AiUnavailableException.Reason
import app.semapod.ai.api.DefaultCapabilityRouter
import app.semapod.ai.api.LlmRequest
import app.semapod.sema.core.llm.InMemoryLlmCache
import app.semapod.sema.core.llm.LlmRunner
import app.semapod.sema.core.llm.ScriptedLlm
import app.semapod.sema.core.llm.ok
import app.semapod.sema.core.pipeline.InMemoryChunks
import app.semapod.sema.core.pipeline.InMemorySem
import app.semapod.sema.core.pipeline.LlmPause
import app.semapod.sema.core.pipeline.PipelineOutcome
import app.semapod.sema.core.pipeline.PipelineRunner
import app.semapod.sema.core.pipeline.StageId
import app.semapod.sema.core.publisher.Chapter
import app.semapod.sema.core.publisher.ChapterSource
import app.semapod.sema.core.sem.AdSegment
import app.semapod.sema.core.sem.AdType
import app.semapod.sema.core.sem.SemSpeaker
import app.semapod.sema.core.sem.SemWord
import app.semapod.sema.core.sem.StageRecord
import app.semapod.sema.core.sem.Utterance
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * S2-14: Kettle and two more episodes got "Chapter 1, Chapter 2 …": AICore refused the last chapter's title because
 * the app had gone to the background, and the stage saved that as "no model on this phone", for good.
 */
class SummaryStagePauseTest {
    private val sem = InMemorySem()
    private val cache = InMemoryLlmCache()

    /** Chapter 1: utterances 0–1; chapter 2 (from 60 s): 2–3. */
    private val utterances = listOf(
        Utterance("S0", 0, 4_000, "Welcome, today it is sourdough.", 0, 0),
        Utterance("S0", 10_000, 14_000, "Sourdough needs a starter.", 1, 1),
        Utterance("S0", 60_000, 64_000, "To wrap up, thanks for listening.", 2, 2),
        Utterance("S0", 70_000, 74_000, "See you next week.", 3, 3),
    )

    private fun answer(req: LlmRequest): String = when {
        "Transcript of one chapter" in req.prompt -> {
            val first = Regex("""\[(\d+)]""").find(req.prompt)!!.groupValues[1]
            """{"title": "Topic from $first", "summary": "What is said from $first."}"""
        }

        else -> """{"tldr": ["One"]}"""
    }

    private suspend fun run(llm: ScriptedLlm): PipelineOutcome {
        if (sem.load(EP).utterances.isEmpty()) {
            sem.saveMerged(
                EP,
                emptyList(),
                utterances,
                listOf(SemSpeaker("S0", null)),
                StageRecord("merge", "m", 1, "h", 1),
            )
            sem.saveChapters(
                EP,
                ChapterSource.AI,
                listOf(0L, 60_000L).map { Chapter(it, null, "", ChapterSource.AI) },
                StageRecord("chapters", "texttiling", 1, "h", 1),
            )
        }
        val router = DefaultCapabilityRouter(AiProviders(llm = listOf(llm)))
        return PipelineRunner(listOf(SummaryStage(LlmRunner(router, cache), { emptyList() })), sem, InMemoryChunks()) {
            1L
        }.run(EP)
    }

    @Test
    fun aModelBusyInTheBackgroundPausesAndTheTitlesComeLater() = runTest {
        val background = ScriptedLlm("nano") { req, _ ->
            if ("To wrap up" in req.prompt) throw AiUnavailableException(Reason.BUSY, "BACKGROUND_USE_BLOCKED")
            ok(answer(req))
        }
        assertEquals(PipelineOutcome.Paused(StageId.SUMMARIES, LlmPause.REASON), run(background))
        assertNull(sem.stages(EP)["summaries"], "a pause must not be saved as a result")

        val front = ScriptedLlm("nano") { req, _ -> ok(answer(req)) }
        run(front)
        assertEquals(listOf("Topic from 0", "Topic from 2"), sem.load(EP).chapters.map { it.title })
        assertEquals("nano", sem.stages(EP).getValue("summaries").modelId)
        // The first chapter's title came from the cache: only chapter 2 and the episode were asked again.
        assertEquals(2, front.requests.size)
    }

    @Test
    fun aModelOutOfQuotaPausesToo() = runTest {
        val tired = ScriptedLlm("nano", quotaAfter = 1) { req, _ -> ok(answer(req)) }
        assertEquals(PipelineOutcome.Paused(StageId.SUMMARIES, LlmPause.REASON), run(tired))
    }

    /** S5-12: no model on the phone, the chapters get keyword titles where a word stands out ("" otherwise). */
    @Test
    fun noModelOnThePhoneTitlesByKeywords() = runTest {
        val none = ScriptedLlm("nano") { _, _ -> throw AiUnavailableException(Reason.NOT_SUPPORTED) }
        run(none)
        assertEquals("skip:no llm", sem.stages(EP).getValue("summaries").modelId)
        assertEquals(listOf("Sourdough", ""), sem.load(EP).chapters.map { it.title })
    }

    /**
     * S5-12: Gemini Nano gave no usable answer for one chapter of a German episode; the whole analysis failed and
     * every chapter stayed "Kapitel N". Now that chapter asks for a title alone and the rest is kept.
     */
    @Test
    fun anUnusableAnswerCostsOneSummaryNotTheTitles() = runTest {
        val picky = ScriptedLlm("nano") { req, _ ->
            when {
                "Transcript of one chapter" in req.prompt && "To wrap up" in req.prompt -> ok("I can't help with that.")
                "Part of the transcript" in req.prompt -> ok("\"Saying goodbye\"")
                else -> ok(answer(req))
            }
        }
        assertTrue(run(picky) is PipelineOutcome.Done)
        assertEquals(listOf("Topic from 0", "Saying goodbye"), sem.load(EP).chapters.map { it.title })
        assertEquals("nano (1 unusable)", sem.stages(EP).getValue("summaries").modelId)
    }

    @Test
    fun withNoUsableAnswerAtAllTheKeywordsTitleTheChapters() = runTest {
        val refusing = ScriptedLlm("nano") { _, _ -> ok("Sorry.") }
        assertTrue(run(refusing) is PipelineOutcome.Done)
        assertEquals(listOf("Sourdough", ""), sem.load(EP).chapters.map { it.title })
        assertNotNull(sem.stages(EP)["summaries"])
    }

    /**
     * S5-12b: Kettle's chapters were titled after its sponsors and the TL;DR sold their products. A chapter that is
     * mostly ad is labelled, not summarised, and nothing of it reaches the model.
     */
    @Test
    fun adsAreLabelledAndNeverSummarised() = runTest {
        sem.saveAds(
            EP,
            listOf(AdSegment(60_000, 75_000, AdType.HOST_READ, "Shopify", 0.9f)),
            StageRecord("ads", "m", 1, "h", 1),
        )
        val seen = mutableListOf<String>()
        val llm = ScriptedLlm("nano") { req, _ ->
            seen += req.prompt
            ok(answer(req))
        }
        run(llm)
        assertEquals(listOf("Topic from 0", "Ad: Shopify"), sem.load(EP).chapters.map { it.title })
        assertTrue(seen.none { "To wrap up" in it || "See you next week" in it }, "ad text reached the model")
    }

    /**
     * S5-12c: for a German episode Gemini Nano answered in English; the answer goes back with a complaint and the
     * German one is kept. The language comes from the transcript, not from tags it may lack.
     */
    @Test
    fun anAnswerInTheWrongLanguageIsAskedAgain() = runTest {
        val german = GERMAN_LINES.mapIndexed { i, text ->
            Utterance("S0", i * 10_000L, i * 10_000L + 4_000, text, i, i)
        }
        val words = german.flatMap { u -> u.text.split(' ').map { SemWord(it, u.startMs, u.endMs, 1f) } }
        sem.saveMerged(
            EP,
            words + words + words,
            german,
            listOf(SemSpeaker("S0", null)),
            StageRecord("merge", "m", 1, "h", 1),
        )
        sem.saveChapters(
            EP,
            ChapterSource.AI,
            listOf(Chapter(0, null, "", ChapterSource.AI)),
            StageRecord("chapters", "t", 1, "h", 1),
        )
        val llm = ScriptedLlm("nano") { req, _ ->
            val retry = "could not be used" in req.prompt
            when {
                "Transcript of one chapter" in req.prompt && !retry -> ok(ENGLISH)
                "Transcript of one chapter" in req.prompt -> ok(GERMAN)
                else -> ok("""{"tldr": ["Die Regierung und das Geld sind ein Problem für die Leute."]}""")
            }
        }
        assertTrue(run(llm) is PipelineOutcome.Done)
        assertEquals(listOf("Das Geld der Regierung"), sem.load(EP).chapters.map { it.title })
        assertTrue(llm.requests.any { "Write in German" in it.prompt })
    }

    private companion object {
        const val ENGLISH = """{"title": "Government money", "summary": "The hosts say that the government """ +
            """does not spend the money well."}"""
        const val GERMAN = """{"title": "Das Geld der Regierung", "summary": "Die beiden sagen, dass die """ +
            """Regierung das Geld nicht gut ausgibt."}"""
        const val EP = 7L
        val GERMAN_LINES = listOf(
            "Und dann ist es so, dass wir nicht wissen, was die Regierung mit dem Geld macht.",
            "Ich glaube, das ist auch eine Frage, die wir uns schon lange stellen.",
            "Aber es hat sich nichts getan, und das ist nicht gut für die Leute hier.",
            "Wenn man sich das anschaut, dann ist das schon ein Problem für uns alle.",
        )
    }
}
