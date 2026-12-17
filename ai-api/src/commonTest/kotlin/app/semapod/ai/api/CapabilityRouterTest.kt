/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.ai.api

import app.semapod.ai.api.AiUnavailableException.Reason
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

private val DE = LanguageTag.of("de")
private val EN = LanguageTag.of("en")

/** Minimal LLM stub: support per language, scripted failures per call. */
private class StubLlm(
    override val id: String,
    override val tier: ProviderTier,
    private val support: Map<String, Support> = mapOf("en" to Support.FULL, "de" to Support.FULL),
    override val maxInputTokens: Int = 4000,
    var failWith: Reason? = null,
    var supportThrows: Reason? = null,
) : LlmEngine {
    var calls = 0

    override suspend fun supports(lang: LanguageTag?): Support {
        supportThrows?.let { throw AiUnavailableException(it) }
        return support[lang?.language] ?: Support.NONE
    }

    override suspend fun countTokens(text: String) = text.length / 4

    override suspend fun generate(req: LlmRequest): LlmResult {
        calls++
        failWith?.let { throw AiUnavailableException(it) }
        if (countTokens(req.prompt) > maxInputTokens) throw AiUnavailableException(Reason.INPUT_TOO_LONG)
        return LlmResult("ok from $id", FinishReason.STOP, id)
    }
}

private class FakeClock(var now: Long = 0) {
    val fn: () -> Long = { now }
}

class CapabilityRouterTest {
    private fun router(vararg llms: StubLlm, clock: FakeClock = FakeClock()) =
        DefaultCapabilityRouter(AiProviders(llm = llms.toList()), clockMs = clock.fn)

    private suspend fun CapabilityRouter.answer(lang: LanguageTag = EN, prompt: String = "hi") =
        withLlm(lang) { it.generate(LlmRequest(prompt)) }.providerId

    @Test
    fun tierOrderIsOsThenAcceleratedThenCpu() = runTest {
        val r = router(
            StubLlm("cpu", ProviderTier.BUNDLED_CPU),
            StubLlm("npu", ProviderTier.BUNDLED_ACCELERATED),
            StubLlm("nano", ProviderTier.OS),
        )
        assertEquals("nano", r.llm(EN).id)
    }

    @Test
    fun registrationOrderBreaksTiesWithinATier() = runTest {
        val r =
            router(
                StubLlm("gpu-a", ProviderTier.BUNDLED_ACCELERATED),
                StubLlm("gpu-b", ProviderTier.BUNDLED_ACCELERATED),
            )
        assertEquals("gpu-a", r.llm(EN).id)
    }

    @Test
    fun fullSupportBeatsDegradedOsProvider() = runTest {
        // Gemini Nano is validated for EN/KO only (ADR-002): DE is DEGRADED there, FULL on the bundled model.
        val nano = StubLlm("nano", ProviderTier.OS, mapOf("en" to Support.FULL, "de" to Support.DEGRADED))
        val r = router(nano, StubLlm("qwen", ProviderTier.BUNDLED_CPU, mapOf("de" to Support.FULL)))
        assertEquals("qwen", r.llm(DE).id)
        assertEquals("nano", r.llm(EN).id)
    }

    @Test
    fun degradedIsUsedWhenNothingIsFull() = runTest {
        val r = router(StubLlm("nano", ProviderTier.OS, mapOf("de" to Support.DEGRADED)))
        assertEquals("nano", r.llm(DE).id)
    }

    @Test
    fun aProviderCoolingDownIsListedWithItsReason() = runTest {
        // S2-14: the caller must tell "out of quota for now" from "no model on this phone".
        val clock = FakeClock()
        val nano = StubLlm("nano", ProviderTier.OS, failWith = Reason.QUOTA_EXHAUSTED)
        val r = router(nano, clock = clock)
        assertFailsWith<NoProviderException> { r.answer() }
        val e = assertFailsWith<NoProviderException> { r.answer() }
        assertEquals(listOf(NoProviderException.Attempt("nano", Reason.QUOTA_EXHAUSTED)), e.attempts)
        assertEquals(1, nano.calls, "cooling down: not asked again")
        val best = assertFailsWith<NoProviderException> { r.llm(EN) }
        assertEquals(e.attempts, best.attempts)
    }

    @Test
    fun aProviderOutForGoodIsNotListed() = runTest {
        val r = router(StubLlm("nano", ProviderTier.OS, failWith = Reason.NOT_SUPPORTED))
        assertFailsWith<NoProviderException> { r.answer() }
        assertEquals(emptyList(), assertFailsWith<NoProviderException> { r.answer() }.attempts)
    }

    @Test
    fun noProviderListsWhatWasTried() = runTest {
        val r = router(StubLlm("nano", ProviderTier.OS, failWith = Reason.NOT_INSTALLED))
        val e = assertFailsWith<NoProviderException> { r.answer() }
        assertEquals(listOf(NoProviderException.Attempt("nano", Reason.NOT_INSTALLED)), e.attempts)
        assertFailsWith<NoProviderException> { router().llm(EN) }
    }

    @Test
    fun quotaExhaustedFallsBackAndCoolsDownForAnHour() = runTest {
        val clock = FakeClock()
        val nano = StubLlm("nano", ProviderTier.OS, failWith = Reason.QUOTA_EXHAUSTED)
        val cpu = StubLlm("cpu", ProviderTier.BUNDLED_CPU)
        val r = router(nano, cpu, clock = clock)

        assertEquals("cpu", r.answer())
        nano.failWith = null
        clock.now = 59 * 60_000L
        assertEquals("cpu", r.answer()) // still cooling down: nano not even asked
        assertEquals(1, nano.calls)
        clock.now = 60 * 60_000L
        assertEquals("nano", r.answer())
    }

    @Test
    fun thermalCoolsDownForFiveMinutes() = runTest {
        val clock = FakeClock()
        val npu = StubLlm("npu", ProviderTier.BUNDLED_ACCELERATED, failWith = Reason.THERMAL)
        val r = router(npu, StubLlm("cpu", ProviderTier.BUNDLED_CPU), clock = clock)
        assertEquals("cpu", r.answer())
        npu.failWith = null
        clock.now = 4 * 60_000L
        assertEquals("cpu", r.answer())
        clock.now = 5 * 60_000L
        assertEquals("npu", r.answer())
    }

    @Test
    fun notSupportedIsPermanentForTheSession() = runTest {
        val clock = FakeClock()
        val npu = StubLlm("npu", ProviderTier.BUNDLED_ACCELERATED, failWith = Reason.NOT_SUPPORTED)
        val r = router(npu, StubLlm("cpu", ProviderTier.BUNDLED_CPU), clock = clock)
        assertEquals("cpu", r.answer())
        npu.failWith = null
        clock.now = Long.MAX_VALUE / 2
        assertEquals("cpu", r.answer())
    }

    @Test
    fun perCallReasonsFallBackWithoutCooldown() = runTest {
        for (reason in listOf(Reason.LANGUAGE_UNSUPPORTED, Reason.NOT_INSTALLED, Reason.BUSY)) {
            val nano = StubLlm("nano", ProviderTier.OS, failWith = reason)
            val r = router(nano, StubLlm("cpu", ProviderTier.BUNDLED_CPU))
            assertEquals("cpu", r.answer(), "fallback for $reason")
            nano.failWith = null
            assertEquals("nano", r.answer(), "no cool-down for $reason")
        }
    }

    @Test
    fun inputTooLongFallsBackToLargerContext() = runTest {
        val r = router(
            StubLlm("nano", ProviderTier.OS, maxInputTokens = 10),
            StubLlm("big", ProviderTier.BUNDLED_CPU, maxInputTokens = 1000),
        )
        assertEquals("big", r.answer(prompt = "x".repeat(400)))
        assertEquals("nano", r.answer(prompt = "short"))
    }

    @Test
    fun supportCheckFailureSkipsProvider() = runTest {
        val r =
            router(
                StubLlm("nano", ProviderTier.OS, supportThrows = Reason.NOT_SUPPORTED),
                StubLlm("cpu", ProviderTier.BUNDLED_CPU),
            )
        assertEquals("cpu", r.llm(EN).id)
    }

    @Test
    fun externallyReportedQuotaIsHonoured() = runTest {
        val r = router(StubLlm("nano", ProviderTier.OS), StubLlm("cpu", ProviderTier.BUNDLED_CPU))
        r.reportUnavailable("nano", Reason.QUOTA_EXHAUSTED)
        assertEquals("cpu", r.answer())
    }

    @Test
    fun otherExceptionsAreBugsAndPropagate() = runTest {
        val r = router(StubLlm("nano", ProviderTier.OS), StubLlm("cpu", ProviderTier.BUNDLED_CPU))
        assertFailsWith<IllegalStateException> { r.withLlm(EN) { error("boom") } }
    }

    // ---- ASR streaming fallback -----------------------------------------------------------------

    private class StubAsr(
        override val id: String,
        override val tier: ProviderTier,
        private val failAfterFinals: Int? = null,
        /** Engines restart at a chunk boundary, possibly before resumeFrom. */
        private val chunkMs: Long = 1000,
    ) : AsrEngine {
        val resumedFrom = mutableListOf<Long>()

        override suspend fun supports(lang: LanguageTag?) = Support.FULL

        override fun transcribe(audio: PcmSource, opts: AsrOptions): Flow<AsrSegment> = flow {
            resumedFrom += opts.resumeFromMs
            var finals = 0
            var t = opts.resumeFromMs / chunkMs * chunkMs
            while (t < audio.durationMs) {
                if (failAfterFinals != null && finals == failAfterFinals) throw AiUnavailableException(Reason.THERMAL)
                emit(AsrSegment(listOf(Word("w$t", t, t + chunkMs / 2, 0.9f)), EN, isFinal = false))
                emit(AsrSegment(listOf(Word("w$t", t, t + chunkMs, 0.9f)), EN, isFinal = true))
                finals++
                t += chunkMs
            }
        }
    }

    private object FiveSeconds : PcmSource {
        override val sampleRate = 16_000
        override val durationMs = 5_000L

        override suspend fun read(range: TimeRange) = FloatArray(0)
    }

    @Test
    fun transcriptionResumesOnNextEngineWithoutDuplicates() = runTest {
        val first = StubAsr("mlkit", ProviderTier.OS, failAfterFinals = 2)
        val second = StubAsr("whisper", ProviderTier.BUNDLED_CPU)
        val r = DefaultCapabilityRouter(AiProviders(asr = listOf(first, second)))
        val finals = r.transcribe(FiveSeconds, AsrOptions(EN)).toList().filter { it.isFinal }
        assertEquals(listOf("w0", "w1000", "w2000", "w3000", "w4000"), finals.map { it.text })
        assertEquals(listOf(2000L), second.resumedFrom)
    }

    @Test
    fun transcriptionFailsWhenAllEnginesFail() = runTest {
        val r = DefaultCapabilityRouter(
            AiProviders(asr = listOf(StubAsr("a", ProviderTier.OS, 0), StubAsr("b", ProviderTier.BUNDLED_CPU, 1))),
        )
        val e = assertFailsWith<NoProviderException> { r.transcribe(FiveSeconds, AsrOptions(EN)).toList() }
        assertEquals(listOf("a", "b"), e.attempts.map { it.providerId })
        assertTrue(e.attempts.all { it.reason == Reason.THERMAL })
    }
}
