/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.ai.api

import kotlinx.coroutines.flow.Flow

/**
 * Picks the provider for each AI task: highest support level first (FULL before DEGRADED), then
 * [ProviderTier] order OS → bundled NPU/GPU → bundled CPU, skipping providers in cool-down.
 * The selecting methods return the current best engine; the run methods also fall back when a call
 * fails with [AiUnavailableException]. Feature code should prefer the run methods.
 */
@Suppress("TooManyFunctions") // one entry per AI task by design (PLAN S0-04); grows with the task list
interface CapabilityRouter {
    suspend fun asr(lang: LanguageTag?): AsrEngine

    suspend fun aligner(lang: LanguageTag?): Aligner

    suspend fun vad(): Vad

    suspend fun tagger(): AudioTagger

    /** S3-06a: speech enhancement for playback. */
    suspend fun speechEnhancer(): SpeechEnhancer

    suspend fun langId(): LangId

    suspend fun diarizer(): Diarizer

    suspend fun llm(lang: LanguageTag): LlmEngine

    suspend fun embedder(): Embedder

    /** Transcribes with fallback. A replacement engine resumes after the last final segment. */
    fun transcribe(audio: PcmSource, opts: AsrOptions): Flow<AsrSegment>

    /** Runs [block] on the best LLM for [lang], moving down the chain on [AiUnavailableException]. */
    suspend fun <T> withLlm(lang: LanguageTag, block: suspend (LlmEngine) -> T): T

    suspend fun <T> withDiarizer(block: suspend (Diarizer) -> T): T

    suspend fun <T> withEmbedder(block: suspend (Embedder) -> T): T

    /** For failures detected outside the router (e.g. an OS callback reporting quota exhaustion). */
    suspend fun reportUnavailable(providerId: String, reason: AiUnavailableException.Reason)
}

/** All registered providers, any order: the router sorts them. */
data class AiProviders(
    val asr: List<AsrEngine> = emptyList(),
    val aligners: List<Aligner> = emptyList(),
    val vad: List<Vad> = emptyList(),
    val taggers: List<AudioTagger> = emptyList(),
    val enhancers: List<SpeechEnhancer> = emptyList(),
    val langId: List<LangId> = emptyList(),
    val diarizers: List<Diarizer> = emptyList(),
    val llm: List<LlmEngine> = emptyList(),
    val embedders: List<Embedder> = emptyList(),
)

/** Cool-down after a provider reports [AiUnavailableException.Reason]; 0 = skip only for the failing call. */
data class RouterPolicy(
    val quotaCooldownMs: Long = HOUR_MS,
    val thermalCooldownMs: Long = FIVE_MIN_MS,
    val busyCooldownMs: Long = 0,
) {
    fun cooldownMs(reason: AiUnavailableException.Reason): Long = when (reason) {
        AiUnavailableException.Reason.NOT_SUPPORTED -> Long.MAX_VALUE

        AiUnavailableException.Reason.QUOTA_EXHAUSTED -> quotaCooldownMs

        AiUnavailableException.Reason.THERMAL -> thermalCooldownMs

        AiUnavailableException.Reason.BUSY -> busyCooldownMs

        AiUnavailableException.Reason.NOT_INSTALLED,
        AiUnavailableException.Reason.LANGUAGE_UNSUPPORTED,
        AiUnavailableException.Reason.INPUT_TOO_LONG,
        AiUnavailableException.Reason.INVALID_OUTPUT,
        -> 0
    }

    private companion object {
        const val HOUR_MS = 60L * 60 * 1000
        const val FIVE_MIN_MS = 5L * 60 * 1000
    }
}
