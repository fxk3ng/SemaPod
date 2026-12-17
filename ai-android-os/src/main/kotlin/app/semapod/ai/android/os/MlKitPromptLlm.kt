/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.ai.android.os

import app.semapod.ai.api.AiUnavailableException
import app.semapod.ai.api.AiUnavailableException.Reason
import app.semapod.ai.api.FinishReason
import app.semapod.ai.api.LanguageTag
import app.semapod.ai.api.LlmEngine
import app.semapod.ai.api.LlmRequest
import app.semapod.ai.api.LlmResult
import app.semapod.ai.api.ProviderTier
import app.semapod.ai.api.Support
import com.google.mlkit.genai.common.FeatureStatus
import com.google.mlkit.genai.common.GenAiException
import com.google.mlkit.genai.common.GenAiException.ErrorCode
import com.google.mlkit.genai.prompt.Candidate
import com.google.mlkit.genai.prompt.Generation
import com.google.mlkit.genai.prompt.GenerativeModel
import com.google.mlkit.genai.prompt.TextPart
import com.google.mlkit.genai.prompt.generateContentRequest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Gemini Nano through the ML Kit GenAI Prompt API (AICore), the OS LLM tier (ADR-002, ADR-004). The model runs in
 * AICore, out of process; prompts and answers stay on the phone. Usage logging goes nowhere (ADR-016).
 *
 * - Available only when AICore reports the model AVAILABLE; this provider never starts a download.
 * - Google validates English and Korean; other languages are DEGRADED, so a bundled model would be tried first
 *   once there is one (ADR-002: Nano got 18/18 in eight languages on a small set).
 * - AICore serves only apps in the foreground: `BACKGROUND_USE_BLOCKED` and `BUSY` become [Reason.BUSY], which
 *   pauses analysis stages until the app is open again.
 * - One question at a time in the whole app: stages that run side by side (S5-42) would make each other BUSY.
 * - Tokens are estimated at [CHARS_PER_TOKEN] instead of asking AICore for every line the chunker measures; the
 *   estimate is on the safe side for German and English, and an oversized request becomes INPUT_TOO_LONG.
 */
class MlKitPromptLlm : LlmEngine {
    override val id = "gemini-nano-mlkit"
    override val tier = ProviderTier.OS

    @Volatile
    private var limit = DEFAULT_TOKEN_LIMIT
    override val maxInputTokens: Int get() = limit

    private val lock = Mutex()
    private var model: GenerativeModel? = null
    private var status: Int? = null
    private var checkedAtMs = 0L

    override suspend fun supports(lang: LanguageTag?): Support = when {
        currentStatus() != FeatureStatus.AVAILABLE -> Support.NONE
        lang == null || lang.language in VALIDATED -> Support.FULL
        else -> Support.DEGRADED
    }

    override suspend fun countTokens(text: String): Int = estimate(text)

    override suspend fun generate(req: LlmRequest): LlmResult {
        val text = listOfNotNull(req.system, req.prompt).joinToString("\n\n")
        val request = generateContentRequest(TextPart(text)) {
            temperature = req.temperature
            topK = 1
            maxOutputTokens = req.maxOutputTokens
        }
        val response = try {
            ANSWERING.withLock { client().generateContent(request) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: GenAiException) {
            throw AiUnavailableException(reason(e.errorCode), "AICore ${e.errorCode}: ${e.message}", e)
        }
        val candidate = response.candidates.firstOrNull()
        val answer = candidate?.text.orEmpty()
        val finish = when {
            candidate?.finishReason == Candidate.FinishReason.MAX_TOKENS -> FinishReason.MAX_TOKENS
            answer.isBlank() -> FinishReason.FILTERED
            else -> FinishReason.STOP
        }
        return LlmResult(answer, finish, id)
    }

    /** AICore's status, asked at most every [STATUS_TTL_MS]; the token limit is read once the model is there. */
    private suspend fun currentStatus(): Int? = lock.withLock {
        val now = System.currentTimeMillis()
        if (status == null || now - checkedAtMs > STATUS_TTL_MS) {
            status = runCatching { clientLocked().checkStatus() }.getOrNull()
            checkedAtMs = now
            if (status == FeatureStatus.AVAILABLE) {
                runCatching { clientLocked().getTokenLimit() }.getOrNull()?.takeIf { it > 0 }?.let { limit = it }
            }
        }
        status
    }

    private suspend fun client(): GenerativeModel = lock.withLock { clientLocked() }

    private fun clientLocked(): GenerativeModel = model ?: try {
        Generation.getClient().also { model = it }
    } catch (e: LinkageError) {
        throw AiUnavailableException(Reason.NOT_SUPPORTED, "ML Kit prompt API missing: ${e.message}", e)
    }

    internal companion object {
        /** ADR-002: the Pixel 10 Pro reported 4,000; read at runtime, this is only the value before that. */
        const val DEFAULT_TOKEN_LIMIT = 4_000
        const val CHARS_PER_TOKEN = 3
        private const val THIRDS_OTHER = 2
        private const val THIRDS_IDEOGRAPHIC = 3
        private const val LATIN_END = '\u0370'
        private const val IDEOGRAPHIC = '\u2E80'

        /**
         * Latin letters three to a token; other alphabets, which a tokenizer splits finer, two thirds of a token a
         * letter; Chinese, Japanese and Korean characters one each (S5-47). On the safe side, not measured.
         */
        internal fun estimate(text: String): Int {
            val thirds = text.sumOf { c -> thirds(c) }
            return (thirds + CHARS_PER_TOKEN - 1) / CHARS_PER_TOKEN
        }

        private fun thirds(c: Char): Int = when {
            c < LATIN_END -> 1
            c < IDEOGRAPHIC -> THIRDS_OTHER
            else -> THIRDS_IDEOGRAPHIC
        }

        const val STATUS_TTL_MS = 60_000L
        val ANSWERING = Mutex()
        val VALIDATED = setOf("en", "ko")

        fun reason(code: Int): Reason = when (code) {
            ErrorCode.BUSY, ErrorCode.BACKGROUND_USE_BLOCKED -> Reason.BUSY

            ErrorCode.PER_APP_BATTERY_USE_QUOTA_EXCEEDED -> Reason.QUOTA_EXHAUSTED

            ErrorCode.REQUEST_TOO_LARGE -> Reason.INPUT_TOO_LONG

            ErrorCode.NOT_AVAILABLE, ErrorCode.NOT_ENOUGH_DISK_SPACE -> Reason.NOT_INSTALLED

            ErrorCode.NOT_SUPPORTED, ErrorCode.AICORE_INCOMPATIBLE,
            ErrorCode.NEEDS_SYSTEM_UPDATE,
            -> Reason.NOT_SUPPORTED

            else -> Reason.INVALID_OUTPUT
        }
    }
}
