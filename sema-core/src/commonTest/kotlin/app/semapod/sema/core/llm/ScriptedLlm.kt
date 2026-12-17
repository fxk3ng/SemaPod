/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.core.llm

import app.semapod.ai.api.AiUnavailableException
import app.semapod.ai.api.FinishReason
import app.semapod.ai.api.LanguageTag
import app.semapod.ai.api.LlmEngine
import app.semapod.ai.api.LlmRequest
import app.semapod.ai.api.LlmResult
import app.semapod.ai.api.ProviderTier
import app.semapod.ai.api.Support

/**
 * An engine that answers from a script: [answer] gets the request and the call number. Tokens are 4 chars, like the
 * ai-fake LLM. [quotaAfter] successful calls, it reports QUOTA_EXHAUSTED like AICore does.
 */
class ScriptedLlm(
    override val id: String,
    override val tier: ProviderTier = ProviderTier.BUNDLED_CPU,
    override val maxInputTokens: Int = 4_000,
    private val quotaAfter: Int = Int.MAX_VALUE,
    private val answer: (LlmRequest, Int) -> Pair<String, FinishReason>,
) : LlmEngine {
    val requests = mutableListOf<LlmRequest>()

    override suspend fun supports(lang: LanguageTag?) = Support.FULL

    override suspend fun countTokens(text: String) = (text.length + 3) / 4

    override suspend fun generate(req: LlmRequest): LlmResult {
        if (requests.size >= quotaAfter) throw AiUnavailableException(AiUnavailableException.Reason.QUOTA_EXHAUSTED)
        requests += req
        val (text, finish) = answer(req, requests.size)
        return LlmResult(text, finish, id)
    }
}

fun ok(text: String) = text to FinishReason.STOP
