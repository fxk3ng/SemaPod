/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.core.acoustic

import app.semapod.ai.api.AiProviders
import app.semapod.ai.api.DefaultCapabilityRouter
import app.semapod.ai.api.PcmSource
import app.semapod.ai.api.TimeRange
import app.semapod.ai.fake.FakeAudioTagger
import app.semapod.sema.core.pipeline.InMemoryChunks
import app.semapod.sema.core.pipeline.InMemorySem
import app.semapod.sema.core.pipeline.PipelineOutcome
import app.semapod.sema.core.pipeline.PipelineRunner
import app.semapod.sema.core.pipeline.StageId
import app.semapod.sema.core.pipeline.stages.PcmStore
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AcousticsTest {
    private val fs = 16_000

    /** 0.1 full-scale noise-free tone, with digital silence in [quiet]. */
    private fun source(durationMs: Long, quiet: List<TimeRange>) = object : PcmSource {
        override val sampleRate = fs
        override val durationMs = durationMs

        override suspend fun read(range: TimeRange) = FloatArray(((range.endMs - range.startMs) * fs / 1_000).toInt()) {
            val t = range.startMs + it * 1_000L / fs
            if (quiet.any { q -> t >= q.startMs && t < q.endMs }) {
                0f
            } else if (it % 2 == 0) {
                0.1f
            } else {
                -0.1f
            }
        }
    }

    @Test
    fun silencesAreRunsBelowTheFloorOfAtLeastTheMinimumLength() = runTest {
        val quiet = listOf(TimeRange(10_000, 11_500), TimeRange(30_000, 30_200), TimeRange(70_000, 70_400))
        val found = Silences.of(source(90_000, quiet))
        assertEquals(listOf(TimeRange(10_000, 11_500), TimeRange(70_000, 70_400)), found) // 200 ms is too short
    }

    @Test
    fun probabilitiesSurviveStorageToAByteStep() {
        val a =
            Acoustics(480, 975, floatArrayOf(0f, 0.5f, 1f), floatArrayOf(0.1f, 0.9f, 0.33f), listOf(TimeRange(5, 900)))
        val b = assertNotNull(Acoustics.decode(Acoustics.encode(a)))
        assertEquals(listOf(480L, 975L), listOf(b.hopMs, b.frameMs))
        a.music.indices.forEach {
            assertEquals(a.music[it], b.music[it], 0.51f / 255)
            assertEquals(a.speech[it], b.speech[it], 0.51f / 255)
        }
        assertEquals(a.silences, b.silences)
        assertNull(Acoustics.decode("{broken"))
        assertNull(Acoustics.decode(null))
    }

    @Test
    fun theStageStoresTaggerFramesAndSilencesAndIsSkippedWithoutATagger() = runTest {
        val quiet = listOf(TimeRange(20_000, 21_200))
        val pcm = object : PcmStore {
            override val decoderId = "fake"

            override suspend fun fingerprint(episodeId: Long) = "fp"

            override suspend fun open(episodeId: Long) = source(60_000, quiet)

            override suspend fun release(episodeId: Long) = Unit
        }
        val tagger = FakeAudioTagger { t -> if (t in 30_000L..45_000L) 0.9f to 0.6f else 1f to 0f }
        val sem = InMemorySem()
        val router = DefaultCapabilityRouter(AiProviders(taggers = listOf(tagger)))
        assertIs<PipelineOutcome.Done>(
            PipelineRunner(listOf(AcousticStage(router, pcm)), sem, InMemoryChunks()) {
                1L
            }.run(EP),
        )
        val a = assertNotNull(Acoustics.decode(sem.artifact(EP, Acoustics.ARTIFACT_KEY)))
        assertEquals((60_000 - 975) / 480 + 1, a.size)
        assertEquals(0.6f, a.music[31_200 / 480], 0.01f)
        assertEquals(0f, a.music[10_080 / 480])
        assertEquals(quiet, a.silences)

        val bare = InMemorySem()
        val none = DefaultCapabilityRouter(AiProviders())
        assertIs<PipelineOutcome.Done>(
            PipelineRunner(listOf(AcousticStage(none, pcm)), bare, InMemoryChunks()) {
                1L
            }.run(EP),
        )
        assertNull(bare.artifact(EP, Acoustics.ARTIFACT_KEY))
        assertTrue(bare.load(EP).stages.getValue(StageId.ACOUSTIC.key).modelId.startsWith("skip"))
    }

    private companion object {
        const val EP = 3L
    }
}
