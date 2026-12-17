/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.core.pipeline.stages

import app.semapod.ai.api.AiProviders
import app.semapod.ai.api.AsrEngine
import app.semapod.ai.api.AsrOptions
import app.semapod.ai.api.AsrSegment
import app.semapod.ai.api.DefaultCapabilityRouter
import app.semapod.ai.api.LanguageTag
import app.semapod.ai.api.PcmSource
import app.semapod.ai.api.ProviderTier
import app.semapod.ai.api.Support
import app.semapod.ai.api.TimeRange
import app.semapod.ai.api.Word
import app.semapod.sema.core.pipeline.InMemoryChunks
import app.semapod.sema.core.pipeline.InMemorySem
import app.semapod.sema.core.pipeline.PipelineOutcome
import app.semapod.sema.core.pipeline.PipelineRunner
import app.semapod.sema.core.pipeline.PublisherTranscriptSource
import app.semapod.sema.core.pipeline.SourceInput
import app.semapod.sema.core.pipeline.SourceStage
import app.semapod.sema.core.publisher.PublisherTranscript
import app.semapod.sema.core.publisher.TranscriptSegment
import app.semapod.sema.core.sem.AdType
import app.semapod.sema.core.sync.SyncMap
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.runTest
import kotlin.math.abs
import kotlin.math.pow
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class SyncStageTest {
    /** 20 minutes of speech, a word every 400 ms, in 10-word segments (the publisher's cues). */
    private val texts = Random(4).let { r -> List(WORDS) { "w${(1_500.0.pow(r.nextDouble()) - 1).toInt()}x" } }
    private val segments = texts.chunked(CUE).mapIndexed { c, cue ->
        val start = c * CUE * WORD_MS
        TranscriptSegment(start, start + cue.size * WORD_MS, cue.joinToString(" "), "Host")
    }
    private val publisher = PublisherTranscript.fromSegments(segments)
    private val contentMs = WORDS * WORD_MS

    /** A 30 s pre-roll and a 60 s mid-roll at 10:00.4 (a cue boundary) spliced into this download. */
    private val ads = listOf(0L to 30_000L, 600_400L to 60_000L)

    private fun toAudio(c: Long) = c + ads.filter { it.first <= c }.sumOf { it.second }
    private val audioMs = toAudio(contentMs)

    private fun input(feedMs: Long? = contentMs) =
        PublisherTranscriptSource { SourceInput(publisher, audioMs, publisherDurationMs = feedMs, language = "de") }

    @Test
    fun publisherWordsMoveToFileTimeAndInsertedAdsAreFound() = runTest {
        val sem = InMemorySem()
        val asr = TruthAsr()
        val outcome = runner(sem, input(), asr).run(EP)
        assertIs<PipelineOutcome.Done>(outcome)

        val found = sem.load(EP).ads
        assertEquals(listOf(AdType.DAI, AdType.DAI), found.map { it.type })
        val truth = ads.map { (c, d) -> toAudio(c) - d to toAudio(c) }
        truth.zip(found).forEach { (want, got) ->
            assertTrue(want.first - got.startMs in -3_500..1_000, "start ${got.startMs} vs ${want.first}")
            assertTrue(got.endMs - want.second in -3_500..1_000, "end ${got.endMs} vs ${want.second}")
            assertEquals(setOf(SyncStage.SIGNAL), got.signals)
        }
        val words = sem.load(EP).words
        val expected = publisher.words.map { toAudio(it.startMs) }
        assertTrue(words.zip(expected).all { (w, e) -> abs(w.startMs - e) <= 1_000 }, "words on the file's timeline")
        assertTrue(SyncMap.decode(sem.artifact(EP, SyncMap.ARTIFACT_KEY))!!.insertions.isNotEmpty())
        assertEquals("truth-asr", sem.stages(EP).getValue("sync").modelId)
        assertTrue(asr.heardMs < audioMs * 0.3, "listened to ${asr.heardMs} of $audioMs ms")
    }

    @Test
    fun aRerunStartsFromThePublisherTimesNotTheMovedWords() = runTest {
        val sem = InMemorySem()
        runner(sem, input(), TruthAsr()).run(EP)
        val first = sem.load(EP).words
        // A new download (different fingerprint) runs SYNC again: the result must not shift twice.
        runner(sem, input(), TruthAsr(), fingerprint = "fp-2").run(EP)
        assertEquals(first.map { it.startMs }, sem.load(EP).words.map { it.startMs })
    }

    @Test
    fun withoutARecognizerTheStageSkipsAndTimesStay() = runTest {
        val sem = InMemorySem()
        val outcome = runner(sem, input(), asr = null).run(EP)
        assertIs<PipelineOutcome.Done>(outcome)
        assertEquals("skip:no recognizer", sem.stages(EP).getValue("sync").modelId)
        assertEquals(publisher.words.map { it.startMs }, sem.load(EP).words.map { it.startMs })
        assertTrue(sem.load(EP).ads.isEmpty())
    }

    @Test
    fun aSliceIsItsOwnTimeline() = runTest {
        val slice = PcmSlice(TimeCodedPcm(audioMs), TimeRange(10_000, 22_000))
        assertEquals(12_000, slice.durationMs)
        assertEquals(10_500f, slice.read(TimeRange(500, 600))[0])
        assertEquals(22_000f, slice.read(TimeRange(50_000, 60_000))[0]) // clamped to the slice
    }

    private fun runner(
        sem: InMemorySem,
        source: PublisherTranscriptSource,
        asr: AsrEngine?,
        fingerprint: String = "fp-1",
    ) = PipelineRunner(
        listOf(
            SourceStage(source),
            SyncStage(
                DefaultCapabilityRouter(AiProviders(asr = listOfNotNull(asr))),
                TimeCodedStore(audioMs, fingerprint),
                source,
            ),
        ),
        sem,
        InMemoryChunks(),
    ) { 1L }

    /** Hears exactly what is in the file at the slice's absolute time: content words and ad speech. */
    private inner class TruthAsr : AsrEngine {
        override val id = "truth-asr"
        override val tier = ProviderTier.OS
        var heardMs = 0L

        override suspend fun supports(lang: LanguageTag?) = Support.FULL

        override fun transcribe(audio: PcmSource, opts: AsrOptions): Flow<AsrSegment> = flow {
            val from = audio.read(TimeRange(0, 1))[0].toLong()
            val to = from + audio.durationMs
            heardMs += audio.durationMs
            val r = Random(from)
            val content = publisher.words.map { it.text to toAudio(it.startMs) }
            val adSpeech = ads.flatMap { (c, d) ->
                (toAudio(c) - d until toAudio(c) step WORD_MS).map {
                    "ad${r.nextInt(99)}" to
                        it
                }
            }
            val words = (content + adSpeech).filter { it.second in from until to }.sortedBy { it.second }
                .filter { r.nextDouble() > DROP }
                .map { (t, at) -> Word(t, at - from, at - from + WORD_MS - 100, 0.9f) }
            emit(AsrSegment(words, LanguageTag.of("de"), isFinal = true))
        }
    }

    /** Sample 0 of any read is the absolute start time in ms, so a recognizer can tell where a slice sits. */
    private class TimeCodedPcm(override val durationMs: Long) : PcmSource {
        override val sampleRate = 16_000

        override suspend fun read(range: TimeRange) = floatArrayOf(range.startMs.toFloat())
    }

    private class TimeCodedStore(private val durationMs: Long, private val fingerprint: String) : PcmStore {
        override val decoderId = "time-coded"

        override suspend fun fingerprint(episodeId: Long) = fingerprint

        override suspend fun open(episodeId: Long): PcmSource = TimeCodedPcm(durationMs)

        override suspend fun release(episodeId: Long) = Unit
    }

    private companion object {
        const val EP = 3L
        const val WORDS = 3_000
        const val CUE = 10
        const val WORD_MS = 400L
        const val DROP = 0.15
    }
}
