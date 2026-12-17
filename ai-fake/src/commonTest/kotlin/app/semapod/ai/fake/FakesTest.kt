/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.ai.fake

import app.semapod.ai.api.AiUnavailableException.Reason
import app.semapod.ai.api.AsrOptions
import app.semapod.ai.api.DefaultCapabilityRouter
import app.semapod.ai.api.FinishReason
import app.semapod.ai.api.LanguageTag
import app.semapod.ai.api.LlmRequest
import app.semapod.ai.api.ProviderTier
import app.semapod.ai.api.RegionKind
import app.semapod.ai.api.Support
import app.semapod.ai.api.TimeRange
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class FakesTest {
    private val ep = FakeProviders.sampleEpisode
    private val audio = SilentPcmSource(ep.durationMs)
    private val en = LanguageTag.of("en")

    @Test
    fun fixtureParses() {
        assertEquals(24, ep.words.size)
        assertEquals(6, ep.segmentWords)
        assertEquals(setOf("anna", "ben"), ep.turns.map { it.speaker }.toSet())
    }

    @Test
    fun asrReplaysWordsInSegmentsAndResumes() = runTest {
        val asr = FakeAsrEngine(ep)
        val all = asr.transcribe(audio, AsrOptions(en)).toList()
        assertEquals(4, all.size)
        assertEquals("welcome to the show i'm anna", all.first().text)
        val resumed = asr.transcribe(audio, AsrOptions(en, resumeFromMs = 40_000)).toList()
        assertEquals("so let's talk about alpine ridges", resumed.single().text)
        assertEquals(Support.FULL, asr.supports(en))
        assertEquals(Support.NONE, asr.supports(LanguageTag.of("de")))
    }

    @Test
    fun vadLangIdAndDiarizerReplayFixture() = runTest {
        val regions = FakeVad(ep).regions(audio).toList()
        assertEquals(RegionKind.MUSIC, regions.first().kind)
        assertEquals(en, FakeLangId(ep).detect(audio, TimeRange(0, 10_000)))
        val d = FakeDiarizer(ep).diarize(audio, regions)
        assertEquals(4, d.turns.size)
        assertEquals(FakeDiarizer.EMBEDDING_DIM, d.embeddings.values.first().size)
        val again = FakeDiarizer(ep).diarize(audio, regions)
        assertContentEquals(d.embeddings.values.first(), again.embeddings.values.first())
    }

    @Test
    fun alignerFillsMissingEndTimes() = runTest {
        val segs = FakeAsrEngine(ep).transcribe(audio, AsrOptions(en)).toList()
        val zeroEnds = segs.map { s -> s.copy(words = s.words.map { it.copy(endMs = it.startMs) }) }
        val words = FakeAligner().align(audio, zeroEnds)
        assertEquals(ep.words[1].s, words[0].endMs) // filled from the next word's start
    }

    @Test
    fun llmFollowsRulesAndLimits() = runTest {
        val llm = FakeLlmEngine(ep, maxInputTokens = 50)
        assertEquals(
            """{"label": "ad", "confidence": 0.97}""",
            llm.generate(LlmRequest("... sponsored by lumora ...")).text,
        )
        assertEquals(ep.llmDefault, llm.generate(LlmRequest("hiking story")).text)
        val short = llm.generate(LlmRequest("chapter title please", maxOutputTokens = 2))
        assertEquals(FinishReason.MAX_TOKENS, short.finishReason)
        assertEquals(3, llm.countTokens("123456789"))
    }

    @Test
    fun embedderIsDeterministicAndSimilarityIsMeaningful() = runTest {
        val e = FakeEmbedder()
        val (a, b, c) = e.embed(listOf("alpine ridges and hiking", "hiking on alpine ridges", "sponsored by lumora"))
        fun cos(x: FloatArray, y: FloatArray) = x.indices.sumOf { (x[it] * y[it]).toDouble() }
        assertTrue(abs(cos(a, a) - 1.0) < 1e-5)
        assertTrue(cos(a, b) > cos(a, c), "related texts must be closer")
        assertContentEquals(a, e.embed(listOf("alpine ridges and hiking")).single())
    }

    @Test
    fun behaviorInjectsFailuresAfterNCalls() = runTest {
        val llm =
            FakeLlmEngine(
                ep,
                behavior = FakeBehavior("nano", ProviderTier.OS, failWith = Reason.QUOTA_EXHAUSTED, failAfter = 1),
            )
        llm.generate(LlmRequest("first works"))
        val e = runCatching { llm.generate(LlmRequest("second fails")) }.exceptionOrNull()
        assertTrue(e is app.semapod.ai.api.AiUnavailableException && e.reason == Reason.QUOTA_EXHAUSTED)
    }

    @Test
    fun routerWithFakesFallsBackFromOsAsrMidEpisode() = runTest {
        val os =
            FakeAsrEngine(
                ep,
                FakeBehavior("mlkit", ProviderTier.OS, setOf("en"), failWith = Reason.THERMAL, failAfter = 2),
            )
        val cpu = FakeAsrEngine(ep, FakeBehavior("whisper", ProviderTier.BUNDLED_CPU, setOf("en")))
        val router = DefaultCapabilityRouter(FakeProviders.forFixture(ep).copy(asr = listOf(cpu, os)))
        val text = router.transcribe(audio, AsrOptions(en)).toList().filter { it.isFinal }.joinToString(" ") { it.text }
        assertEquals(ep.words.joinToString(" ") { it.w }, text)
    }

    @Test
    fun emulatorReportHasNoOsAi() = runTest {
        val r = FakeDeviceCapabilities().probe()
        assertTrue(r.osAi.values.all { it == Support.NONE })
    }
}
