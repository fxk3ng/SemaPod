/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.core.llm

import app.semapod.ai.api.AiProviders
import app.semapod.ai.api.AiUnavailableException
import app.semapod.ai.api.DefaultCapabilityRouter
import app.semapod.ai.api.FinishReason
import app.semapod.ai.api.LanguageTag
import app.semapod.ai.api.NoProviderException
import app.semapod.ai.api.ProviderTier
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class LlmRunnerTest {
    private val de = LanguageTag.of("de")
    private val template = PromptTemplate("chapters", 1, "en", "You find chapters.", "Chapters in:\n{{text}}")
    private val prompt = template.render(mapOf("text" to "Hallo und willkommen"))
    private val decode = { e: kotlinx.serialization.json.JsonElement ->
        e.jsonObject.getValue("chapters").jsonArray.map {
            it.jsonObject.getValue("title").jsonPrimitive.content to
                it.jsonObject.getValue("start").jsonPrimitive.int
        }
    }

    private fun runner(vararg engines: ScriptedLlm, cache: LlmCache = InMemoryLlmCache()) =
        LlmRunner(DefaultCapabilityRouter(AiProviders(llm = engines.toList())), cache)

    private suspend fun LlmRunner.chapters() =
        json("chapters", prompt, JsonSchemaCheckTest.SCHEMA, de, 200, decode = decode)

    @Test
    fun malformedJsonIsRetriedWithTheProblemStated() = runTest {
        val llm = ScriptedLlm("bundled") { _, n ->
            when (n) {
                1 -> ok("Here are the chapters: chapters = Intro at 0")

                2 -> ok("""{"chapters":[{"title":"Intro"}]}""")

                else -> ok(
                    """```json
                    {"chapters":[{"title":"Intro","start":0},],}
                    ```""",
                )
            }
        }
        assertEquals(listOf("Intro" to 0), runner(llm).chapters())
        assertEquals(3, llm.requests.size)
        assertTrue(
            llm.requests[1].prompt.endsWith(
                "could not be used: not valid JSON. Reply again with only the JSON object, " +
                    "following the schema exactly.",
            ),
        )
        assertTrue("$.chapters[0]: missing \"start\"" in llm.requests[2].prompt)
        assertTrue(
            llm.requests.all {
                it.jsonSchema == JsonSchemaCheckTest.SCHEMA && it.language == de &&
                    it.system == "You find chapters."
            },
        )
    }

    @Test
    fun truncatedAnswersAreRepairedOrRetriedWithMoreRoom() = runTest {
        val cut = ScriptedLlm("bundled") { _, _ ->
            """{"chapters":[{"title":"Intro","start":0},{"title":"Saue""" to
                FinishReason.MAX_TOKENS
        }
        assertEquals(listOf("Intro" to 0), runner(cut).chapters()) // finished elements kept, no retry
        assertEquals(1, cut.requests.size)

        val empty = ScriptedLlm("bundled") { req, _ ->
            if (req.maxOutputTokens <
                400
            ) {
                """{"chapters":[{"title":"Int""" to FinishReason.MAX_TOKENS
            } else {
                ok("""{"chapters":[]}""")
            }
        }
        assertEquals(emptyList(), runner(empty).chapters())
        assertEquals(listOf(200, 400), empty.requests.map { it.maxOutputTokens })
    }

    @Test
    fun aModelThatNeverComplysHandsOverToTheNextAndFinallyFailsAsOutput() = runTest {
        val os = ScriptedLlm("os", ProviderTier.OS) { _, _ -> ok("no") }
        val bundled = ScriptedLlm("bundled") { _, _ -> ok("""{"chapters":[{"title":"Intro","start":0}]}""") }
        assertEquals(listOf("Intro" to 0), runner(os, bundled).chapters())
        assertEquals(LlmRunner.DEFAULT_RETRIES + 1, os.requests.size)

        val stubborn = ScriptedLlm("bundled") { _, _ -> ok("{}") }
        assertFailsWith<LlmOutputException> { runner(stubborn).chapters() }
    }

    @Test
    fun resultsAreCachedPerStageModelAndExactInput() = runTest {
        val cache = InMemoryLlmCache()
        val llm = ScriptedLlm("bundled") { _, n -> ok("""{"chapters":[{"title":"T$n","start":0}]}""") }
        val r = runner(llm, cache = cache)
        assertEquals(listOf("T1" to 0), r.chapters())
        assertEquals(listOf("T1" to 0), r.chapters())
        assertEquals(1, llm.requests.size)
        // Same text, new template version: a new question.
        val v2 = PromptTemplate(
            "chapters",
            2,
            "en",
            "You find chapters.",
            "Chapters in:\n{{text}}",
        ).render(mapOf("text" to "Hallo und willkommen"))
        assertEquals(listOf("T2" to 0), r.json("chapters", v2, JsonSchemaCheckTest.SCHEMA, de, 200, decode = decode))
        // Another model never sees the first model's answers.
        val other = ScriptedLlm("other") { _, _ -> ok("""{"chapters":[{"title":"O","start":0}]}""") }
        assertEquals(listOf("O" to 0), runner(other, cache = cache).chapters())
    }

    @Test
    fun anOsQuotaMidMapMovesTheRestToTheBundledModel() = runTest {
        val os = ScriptedLlm("os", ProviderTier.OS, quotaAfter = 2) { req, _ -> ok("os:" + req.prompt.takeLast(2)) }
        val bundled = ScriptedLlm("bundled") { req, _ -> ok("b:" + req.prompt.takeLast(2)) }
        val r = runner(os, bundled)
        val out = (10 until 15).map { r.text("map", template.render(mapOf("text" to "chunk $it")), de, 50) }
        assertEquals(listOf("os:10", "os:11", "b:12", "b:13", "b:14"), out)
        assertEquals(3, bundled.requests.size) // the OS provider is cooled down after its quota, not retried per call
    }

    @Test
    fun afterAQuotaWithNoFallbackARetryResumesFromTheCache() = runTest {
        val cache = InMemoryLlmCache()
        val prompts = (0 until 5).map { template.render(mapOf("text" to "chunk $it")) }
        val first = ScriptedLlm("os", ProviderTier.OS, quotaAfter = 2) { _, n -> ok("r$n") }
        val e =
            assertFailsWith<NoProviderException> {
                prompts.map { runner(first, cache = cache).text("map", it, de, 50) }
            }
        assertEquals(AiUnavailableException.Reason.QUOTA_EXHAUSTED, e.attempts.single().reason)

        // Later (quota refilled, new process): the two finished chunks come from the cache.
        val later = ScriptedLlm("os", ProviderTier.OS) { _, n -> ok("s$n") }
        assertEquals(
            listOf("r1", "r2", "s1", "s2", "s3"),
            prompts.map {
                runner(later, cache = cache).text("map", it, de, 50)
            },
        )
        assertEquals(3, later.requests.size)
    }

    @Test
    fun contentBudgetLeavesRoomForThePrompt() = runTest {
        val llm = ScriptedLlm("bundled", maxInputTokens = 1_000) { _, _ -> ok("") }
        val budget = runner(llm).contentBudget(template, emptyMap(), de)
        val overhead = llm.countTokens("Chapters in:\n") + llm.countTokens("You find chapters.")
        assertEquals(((1_000 - overhead) * 0.85).toInt(), budget)
    }
}
