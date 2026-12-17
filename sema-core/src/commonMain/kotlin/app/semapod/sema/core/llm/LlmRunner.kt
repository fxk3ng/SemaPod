/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.core.llm

import app.semapod.ai.api.AiUnavailableException
import app.semapod.ai.api.CapabilityRouter
import app.semapod.ai.api.FinishReason
import app.semapod.ai.api.LanguageTag
import app.semapod.ai.api.LlmEngine
import app.semapod.ai.api.LlmRequest
import app.semapod.ai.api.NoProviderException
import app.semapod.sema.core.pipeline.Hashing
import app.semapod.sema.core.pipeline.PART_MODEL
import app.semapod.sema.core.pipeline.timed
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonElement

/**
 * LLM results by (stage, modelId, inputHash). Content-addressed: the hash covers the template id and version,
 * the rendered prompt, the schema and the sampling settings, so a cached answer is only reused for exactly the
 * same question to the same model. Survives process death in the app (Room), so a map-reduce interrupted by a
 * quota or a reboot resumes where it stopped.
 */
interface LlmCache {
    suspend fun get(stage: String, modelId: String, inputHash: String): String?

    suspend fun put(stage: String, modelId: String, inputHash: String, value: String)
}

class InMemoryLlmCache : LlmCache {
    private val mutex = Mutex()
    private val map = mutableMapOf<Triple<String, String, String>, String>()

    override suspend fun get(stage: String, modelId: String, inputHash: String) =
        mutex.withLock { map[Triple(stage, modelId, inputHash)] }

    override suspend fun put(stage: String, modelId: String, inputHash: String, value: String) =
        mutex.withLock { map[Triple(stage, modelId, inputHash)] = value }
}

/** Every provider in the chain answered, but none in the requested format. Stages fall back to heuristics. */
class LlmOutputException(val stage: String, message: String, cause: Throwable? = null) : Exception(message, cause)

/**
 * The one way sema-core asks an LLM (PLAN S2-06): routing with fallback (an OS quota moves the call to the
 * bundled model), the result cache, JSON parsing with repair, schema checking, and retries that tell the model
 * what was wrong.
 */
class LlmRunner(
    private val router: CapabilityRouter,
    private val cache: LlmCache,
    private val retries: Int = DEFAULT_RETRIES,
) {
    /** Tokens available for content in [template] (rendered with [vars], content left empty) on the best engine. */
    suspend fun contentBudget(template: PromptTemplate, vars: Map<String, String>, lang: LanguageTag): Int {
        val engine = router.llm(lang)
        val empty = template.render(template.variables.associateWith { vars[it].orEmpty() })
        val overhead = engine.countTokens(empty.user) + (empty.system?.let { engine.countTokens(it) } ?: 0)
        return ((engine.maxInputTokens - overhead) * BUDGET_FILL).toInt().coerceAtLeast(MIN_BUDGET)
    }

    /** The token counter of the engine that will serve [lang], for [Chunker]. */
    suspend fun tokenCounter(lang: LanguageTag): suspend (String) -> Int {
        val engine = router.llm(lang)
        return { engine.countTokens(it) }
    }

    /** [onProvider] gets the id of the model whose answer is returned (also on a cache hit), for provenance. */
    suspend fun text(
        stage: String,
        prompt: RenderedPrompt,
        lang: LanguageTag,
        maxOutputTokens: Int,
        onProvider: (String) -> Unit = {},
    ): String = run(stage, prompt, null, lang, maxOutputTokens, onProvider) { text ->
        text.trim().takeIf { it.isNotEmpty() } to "empty answer"
    }

    /**
     * Asks for JSON following [schema] and decodes it with [decode] (which may throw to reject the value; the
     * message goes back to the model).
     */
    suspend fun <T> json(
        stage: String,
        prompt: RenderedPrompt,
        schema: String,
        lang: LanguageTag,
        maxOutputTokens: Int,
        onProvider: (String) -> Unit = {},
        decode: (JsonElement) -> T,
    ): T {
        val check = JsonSchemaCheck(schema)
        val raw =
            run(stage, prompt, schema, lang, maxOutputTokens, onProvider) { text -> validJson(text, check, decode) }
        return decode(checkNotNull(JsonRepair.parse(raw)) { "validated answer no longer parses" })
    }

    private fun <T> validJson(text: String, check: JsonSchemaCheck, decode: (JsonElement) -> T): Pair<String?, String> {
        val value = JsonRepair.parse(text) ?: return null to "not valid JSON"
        val problems = check.problems(value)
        return when {
            problems.isNotEmpty() -> null to problems.take(MAX_PROBLEMS).joinToString("; ")

            else -> runCatching { decode(value) }.fold(
                onSuccess = { value.toString() to "" },
                onFailure = { null to (it.message ?: "unusable value") },
            )
        }
    }

    /** [accept] returns the value to cache, or null and the complaint for the retry prompt. */
    @Suppress("LongParameterList") // private plumbing of the two public entry points
    private suspend fun run(
        stage: String,
        prompt: RenderedPrompt,
        schema: String?,
        lang: LanguageTag,
        maxOutputTokens: Int,
        onProvider: (String) -> Unit,
        accept: (String) -> Pair<String?, String>,
    ): String {
        val key = Hashing.fnv1a64Hex(
            listOf(prompt.templateId, prompt.version, prompt.lang, prompt.system, prompt.user, schema, maxOutputTokens)
                .joinToString(KEY_SEPARATOR),
        )
        val preferred = runCatching { router.llm(lang).id }.getOrNull()
        val hit = preferred?.let { id -> cache.get(stage, id, key)?.takeIf { accept(it).first != null } }
        if (hit != null) {
            onProvider(preferred)
            return hit
        }
        return try {
            router.withLlm(lang) { engine ->
                val answer = cache.get(stage, engine.id, key)?.takeIf { accept(it).first != null }
                    ?: ask(engine, prompt, schema, lang, maxOutputTokens, accept).also {
                        cache.put(stage, engine.id, key, it)
                    }
                onProvider(engine.id)
                answer
            }
        } catch (e: NoProviderException) {
            if (e.attempts.isNotEmpty() &&
                e.attempts.all { it.reason == AiUnavailableException.Reason.INVALID_OUTPUT }
            ) {
                throw LlmOutputException(stage, e.message.orEmpty(), e)
            }
            throw e
        }
    }

    private suspend fun ask(
        engine: LlmEngine,
        prompt: RenderedPrompt,
        schema: String?,
        lang: LanguageTag,
        maxOutputTokens: Int,
        accept: (String) -> Pair<String?, String>,
    ): String {
        var user = prompt.user
        var maxOut = maxOutputTokens
        var complaint = ""
        repeat(retries + 1) {
            val request = LlmRequest(user, prompt.system, maxOut, jsonSchema = schema, language = lang)
            val result = timed(PART_MODEL) { engine.generate(request) }
            if (result.finishReason == FinishReason.FILTERED) {
                throw AiUnavailableException(AiUnavailableException.Reason.INVALID_OUTPUT, "filtered")
            }
            val (value, why) = accept(result.text)
            if (value != null) return value
            complaint = why
            // A cut-off answer gets more room; any bad answer gets told what was wrong.
            if (result.finishReason == FinishReason.MAX_TOKENS) maxOut = minOf(maxOut * 2, MAX_OUTPUT_CAP)
            user = prompt.user + REPAIR_PREFIX + why + if (schema != null) REPAIR_JSON else REPAIR_TEXT
        }
        throw AiUnavailableException(AiUnavailableException.Reason.INVALID_OUTPUT, "${engine.id}: $complaint")
    }

    companion object {
        const val DEFAULT_RETRIES = 2
        private const val MAX_PROBLEMS = 3
        private const val MAX_OUTPUT_CAP = 1_024
        private const val MIN_BUDGET = 64

        /** Headroom for tokenizer non-additivity and the repair suffix. */
        private const val BUDGET_FILL = 0.85
        private const val KEY_SEPARATOR = "\u0001"
        private const val REPAIR_PREFIX = "\n\nYour previous answer could not be used: "
        private const val REPAIR_JSON = ". Reply again with only the JSON object, following the schema exactly."
        private const val REPAIR_TEXT = ". Reply again."
    }
}
