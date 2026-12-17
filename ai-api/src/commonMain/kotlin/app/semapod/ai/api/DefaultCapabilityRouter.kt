/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.ai.api

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.time.TimeSource

/**
 * Default [CapabilityRouter]. Stateless apart from provider cool-downs, which live in memory only:
 * after an app restart every provider gets a fresh chance.
 *
 * @param clockMs monotonic milliseconds; injectable for tests.
 */
@Suppress("TooManyFunctions") // implements the per-task facade of CapabilityRouter
class DefaultCapabilityRouter(
    providers: AiProviders,
    policy: RouterPolicy = RouterPolicy(),
    clockMs: () -> Long = monotonicClock(),
) : CapabilityRouter {
    private val health = ProviderHealth(policy, clockMs)
    private val asrChain = ProviderChain("asr", providers.asr, health)
    private val alignerChain = ProviderChain("aligner", providers.aligners, health)
    private val vadChain = ProviderChain("vad", providers.vad, health)
    private val taggerChain = ProviderChain("tagger", providers.taggers, health)
    private val enhancerChain = ProviderChain("speech enhancer", providers.enhancers, health)
    private val langIdChain = ProviderChain("langId", providers.langId, health)
    private val diarizerChain = ProviderChain("diarizer", providers.diarizers, health)
    private val llmChain = ProviderChain("llm", providers.llm, health)
    private val embedderChain = ProviderChain("embedder", providers.embedders, health)

    override suspend fun asr(lang: LanguageTag?): AsrEngine = asrChain.best(lang)

    override suspend fun aligner(lang: LanguageTag?): Aligner = alignerChain.best(lang)

    override suspend fun vad(): Vad = vadChain.best(null)

    override suspend fun tagger(): AudioTagger = taggerChain.best(null)

    override suspend fun speechEnhancer(): SpeechEnhancer = enhancerChain.best(null)

    override suspend fun langId(): LangId = langIdChain.best(null)

    override suspend fun diarizer(): Diarizer = diarizerChain.best(null)

    override suspend fun llm(lang: LanguageTag): LlmEngine = llmChain.best(lang)

    override suspend fun embedder(): Embedder = embedderChain.best(null)

    override suspend fun <T> withLlm(lang: LanguageTag, block: suspend (LlmEngine) -> T): T = llmChain.run(lang, block)

    override suspend fun <T> withDiarizer(block: suspend (Diarizer) -> T): T = diarizerChain.run(null, block)

    override suspend fun <T> withEmbedder(block: suspend (Embedder) -> T): T = embedderChain.run(null, block)

    override suspend fun reportUnavailable(providerId: String, reason: AiUnavailableException.Reason) =
        health.report(providerId, reason)

    override fun transcribe(audio: PcmSource, opts: AsrOptions): Flow<AsrSegment> = flow {
        var resumeFrom = opts.resumeFromMs
        val tried = mutableSetOf<String>()
        val attempts = mutableListOf<NoProviderException.Attempt>()
        while (true) {
            val engine = asrChain.candidates(opts.language).firstOrNull { it.id !in tried }
                ?: throw NoProviderException("asr", opts.language, attempts)
            tried += engine.id
            var failure: AiUnavailableException? = null
            engine.transcribe(audio, opts.copy(resumeFromMs = resumeFrom))
                // catch() only sees upstream (engine) errors, never the collector's: exception transparency holds.
                .catch { e -> if (e is AiUnavailableException) failure = e else throw e }
                .collect { seg ->
                    if (tried.size > 1 && seg.isAlreadyCovered(resumeFrom)) return@collect
                    emit(seg)
                    val end = seg.endMs
                    if (seg.isFinal && end != null) resumeFrom = maxOf(resumeFrom, end)
                }
            val f = failure ?: return@flow
            health.report(engine.id, f.reason)
            attempts += NoProviderException.Attempt(engine.id, f.reason)
        }
    }

    /** A replacement engine may restart at a chunk boundary before resumeFrom: its overlap is a duplicate. */
    private fun AsrSegment.isAlreadyCovered(resumeFrom: Long): Boolean {
        val end = endMs ?: return false
        return isFinal && end <= resumeFrom
    }

    companion object {
        fun monotonicClock(): () -> Long {
            val start = TimeSource.Monotonic.markNow()
            return { start.elapsedNow().inWholeMilliseconds }
        }
    }
}

/** Ordered providers for one task plus the fallback loop. */
internal class ProviderChain<E : AiProvider>(
    private val task: String,
    providers: List<E>,
    private val health: ProviderHealth,
) {
    // sortedBy is stable: within a tier, registration order decides.
    private val ordered = providers.sortedBy { it.tier.ordinal }

    /** Usable providers for [lang]: all FULL ones in tier order, then all DEGRADED ones in tier order. */
    suspend fun candidates(lang: LanguageTag?): List<E> {
        val rated = ordered.filter { health.isUsable(it.id) }.map { it to rate(it, lang) }
        return rated.filter { it.second == Support.FULL }.map { it.first } +
            rated.filter { it.second == Support.DEGRADED }.map { it.first }
    }

    suspend fun best(lang: LanguageTag?): E =
        candidates(lang).firstOrNull() ?: throw NoProviderException(task, lang, cooling())

    suspend fun <T> run(lang: LanguageTag?, block: suspend (E) -> T): T {
        // A provider still cooling down counts as an attempt with its reason: a caller can then tell "busy or out of
        // quota for now" from "no model on this phone" (S2-14).
        val attempts = cooling().toMutableList()
        for (provider in candidates(lang)) {
            try {
                return block(provider)
            } catch (e: AiUnavailableException) {
                health.report(provider.id, e.reason)
                attempts += NoProviderException.Attempt(provider.id, e.reason)
            }
        }
        throw NoProviderException(task, lang, attempts)
    }

    /** Providers out for a while (quota, heat), not for good: a NOT_SUPPORTED one never comes back. */
    private suspend fun cooling(): List<NoProviderException.Attempt> = ordered.mapNotNull { p ->
        health.coolingReason(p.id)?.takeIf { it != AiUnavailableException.Reason.NOT_SUPPORTED }
            ?.let { NoProviderException.Attempt(p.id, it) }
    }

    private suspend fun rate(provider: E, lang: LanguageTag?): Support = try {
        provider.supports(lang)
    } catch (e: AiUnavailableException) {
        health.report(provider.id, e.reason)
        Support.NONE
    }
}

/** In-memory cool-downs per provider id. */
internal class ProviderHealth(private val policy: RouterPolicy, private val clockMs: () -> Long) {
    private val mutex = Mutex()
    private val blockedUntil = mutableMapOf<String, Long>()
    private val blockedFor = mutableMapOf<String, AiUnavailableException.Reason>()

    suspend fun isUsable(id: String): Boolean = mutex.withLock {
        val until = blockedUntil[id] ?: return@withLock true
        if (clockMs() >= until) {
            blockedUntil.remove(id)
            blockedFor.remove(id)
            true
        } else {
            false
        }
    }

    suspend fun report(id: String, reason: AiUnavailableException.Reason) {
        val cooldown = policy.cooldownMs(reason)
        if (cooldown <= 0) return
        val now = clockMs()
        val until = if (cooldown == Long.MAX_VALUE ||
            now > Long.MAX_VALUE - cooldown
        ) {
            Long.MAX_VALUE
        } else {
            now + cooldown
        }
        mutex.withLock {
            if (until >= (blockedUntil[id] ?: 0)) {
                blockedUntil[id] = until
                blockedFor[id] = reason
            }
        }
    }

    /** Why [id] is cooling down, or null when it is usable. */
    suspend fun coolingReason(id: String): AiUnavailableException.Reason? =
        if (isUsable(id)) null else mutex.withLock { blockedFor[id] }
}
