/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.ai.fake

import app.semapod.ai.api.Accelerator
import app.semapod.ai.api.AiProviders
import app.semapod.ai.api.CapabilityReport
import app.semapod.ai.api.DeviceCapabilities
import app.semapod.ai.api.PcmSource
import app.semapod.ai.api.Support
import app.semapod.ai.api.ThermalState
import app.semapod.ai.api.TimeRange

/** One-call setup for tests and the emulator build: every task served by a fake, from one fixture. */
object FakeProviders {
    const val ID: String = "fake"

    fun forFixture(fixture: EpisodeFixture): AiProviders = AiProviders(
        asr = listOf(FakeAsrEngine(fixture)),
        aligners = listOf(FakeAligner()),
        vad = listOf(FakeVad(fixture)),
        taggers = listOf(FakeAudioTagger()),
        enhancers = listOf(FakeSpeechEnhancer()),
        langId = listOf(FakeLangId(fixture)),
        diarizers = listOf(FakeDiarizer(fixture)),
        llm = listOf(FakeLlmEngine(fixture)),
        embedders = listOf(FakeEmbedder()),
    )

    /** A small built-in episode: 2 speakers, intro, a host-read ad, and a topic segment. */
    val sampleEpisode: EpisodeFixture by lazy { EpisodeFixture.parse(SAMPLE_JSON) }
}

class FakeDeviceCapabilities(private val report: CapabilityReport = EMULATOR) : DeviceCapabilities {
    override suspend fun probe(): CapabilityReport = report

    companion object {
        /** What an emulator looks like: no OS AI, CPU only (CLAUDE.md "Real-device limits"). */
        val EMULATOR = CapabilityReport(
            deviceModel = "emulator",
            socModel = "virtual",
            totalRamMb = 4096,
            cpuCores = 4,
            accelerators = setOf(Accelerator.CPU),
            thermal = ThermalState.NONE,
            osAi = mapOf("gemini-nano-prompt" to Support.NONE, "mlkit-speech-basic" to Support.NONE),
        )
    }
}

/** Silent audio of a given length; fakes never look at samples. */
class SilentPcmSource(override val durationMs: Long, override val sampleRate: Int = SAMPLE_RATE) : PcmSource {
    override suspend fun read(range: TimeRange): FloatArray {
        val start = range.startMs.coerceIn(0, durationMs)
        val end = range.endMs.coerceIn(start, durationMs)
        return FloatArray(((end - start) * sampleRate / MS_PER_S).toInt())
    }

    private companion object {
        const val SAMPLE_RATE = 16_000
        const val MS_PER_S = 1000L
    }
}

private const val SAMPLE_JSON = """
{
  "language": "en",
  "durationMs": 60000,
  "segmentWords": 6,
  "words": [
    {"w": "welcome", "s": 1000, "e": 1400}, {"w": "to", "s": 1400, "e": 1550}, {"w": "the", "s": 1550, "e": 1700},
    {"w": "show", "s": 1700, "e": 2100}, {"w": "i'm", "s": 2300, "e": 2500}, {"w": "anna", "s": 2500, "e": 2900},
    {"w": "and", "s": 3200, "e": 3350}, {"w": "i'm", "s": 3350, "e": 3500}, {"w": "ben", "s": 3500, "e": 3900},
    {"w": "this", "s": 20000, "e": 20200}, {"w": "episode", "s": 20200, "e": 20600}, {"w": "is", "s": 20600, "e": 20700},
    {"w": "sponsored", "s": 20700, "e": 21200}, {"w": "by", "s": 21200, "e": 21300}, {"w": "lumora", "s": 21300, "e": 21800},
    {"w": "use", "s": 22000, "e": 22200}, {"w": "code", "s": 22200, "e": 22500}, {"w": "pod20", "s": 22500, "e": 23000},
    {"w": "so", "s": 40000, "e": 40200}, {"w": "let's", "s": 40200, "e": 40500}, {"w": "talk", "s": 40500, "e": 40800},
    {"w": "about", "s": 40800, "e": 41100}, {"w": "alpine", "s": 41100, "e": 41600}, {"w": "ridges", "s": 41600, "e": 42200}
  ],
  "regions": [
    {"s": 0, "e": 1000, "kind": "music"}, {"s": 1000, "e": 4000, "kind": "speech"},
    {"s": 4000, "e": 20000, "kind": "silence"}, {"s": 20000, "e": 23000, "kind": "speech"},
    {"s": 23000, "e": 40000, "kind": "silence"}, {"s": 40000, "e": 60000, "kind": "speech"}
  ],
  "turns": [
    {"s": 1000, "e": 3000, "speaker": "anna"}, {"s": 3000, "e": 4000, "speaker": "ben"},
    {"s": 20000, "e": 23000, "speaker": "anna"}, {"s": 40000, "e": 60000, "speaker": "ben"}
  ],
  "llm": [
    {"match": "sponsored by", "response": "{\"label\": \"ad\", \"confidence\": 0.97}"},
    {"match": "chapter title", "response": "{\"title\": \"Alpine ridges\"}"}
  ],
  "llmDefault": "{\"label\": \"content\", \"confidence\": 0.8}"
}
"""
