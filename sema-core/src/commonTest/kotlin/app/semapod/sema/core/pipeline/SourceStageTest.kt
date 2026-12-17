/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.core.pipeline

import app.semapod.ai.api.Word
import app.semapod.sema.core.publisher.PublisherTranscript
import app.semapod.sema.core.publisher.TranscriptSegment
import app.semapod.sema.core.publisher.WordTiming
import app.semapod.sema.core.sem.StageRecord
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SourceStageTest {
    private val segments = listOf(
        TranscriptSegment(0, 4_000, "Welcome to the show", "Anna"),
        TranscriptSegment(4_000, 9_000, "Thanks for having me", "Ben"),
    )
    private val exact = PublisherTranscript(
        segments,
        listOf(
            Word("Welcome", 0, 600, 1f),
            Word("to", 600, 800, 1f),
            Word("the", 800, 1_000, 1f),
            Word("show", 1_000, 1_500, 1f),
            Word("Thanks", 4_100, 4_600, 1f),
            Word("for", 4_600, 4_800, 1f),
            Word("having", 4_800, 5_300, 1f),
            Word("me", 5_300, 5_600, 1f),
        ),
        WordTiming.EXACT,
    )

    @Test
    fun exactPublisherTranscriptReplacesAsrAndAlignment() = runTest {
        val sem = InMemorySem()
        val probe = DownstreamProbe()
        run(sem, SourceInput(exact, durationMs = 10_000), probe)

        assertEquals(TranscriptSource.PUBLISHER_EXACT, probe.seen)
        assertFalse(probe.seen!!.needsAsr || probe.seen!!.needsAlignment)
        val words = sem.load(EP).words
        assertEquals(8, words.size)
        assertEquals(listOf("pub:Anna", "pub:Ben"), words.map { it.speakerId }.distinct())
        assertEquals("pub:Ben", words.first { it.text == "Thanks" }.speakerId)
    }

    @Test
    fun coarseTimingSkipsAsrButStillAligns() = runTest {
        val sem = InMemorySem()
        val probe = DownstreamProbe()
        run(sem, SourceInput(PublisherTranscript.fromSegments(segments), durationMs = 9_500), probe)

        assertEquals(TranscriptSource.PUBLISHER_COARSE, probe.seen)
        assertTrue(!probe.seen!!.needsAsr && probe.seen!!.needsAlignment)
        val words = sem.load(EP).words
        assertEquals(listOf("Welcome", "to", "the", "show", "Thanks", "for", "having", "me"), words.map { it.text })
        assertTrue(words.zipWithNext().all { (a, b) -> a.startMs <= b.startMs && a.endMs <= b.startMs + 1 })
    }

    /** S5-12: without a language on its words, a German episode's LLM stages took it for English. */
    @Test
    fun publisherWordsCarryTheFeedsLanguage() = runTest {
        val sem = InMemorySem()
        val input = SourceInput(PublisherTranscript.fromSegments(segments), durationMs = 9_500, language = "de_de")
        run(sem, input, DownstreamProbe())
        assertEquals(setOf("de-DE"), sem.load(EP).words.map { it.lang }.toSet())
    }

    @Test
    fun noOrTruncatedTranscriptMeansAsr() = runTest {
        val none = InMemorySem()
        val probe = DownstreamProbe()
        run(none, SourceInput(null, durationMs = 60_000), probe)
        assertEquals(TranscriptSource.ASR, probe.seen)
        assertTrue(none.load(EP).words.isEmpty())
        assertEquals("asr", none.stages(EP).getValue("source").modelId)

        // 9 s of transcript for a 60 s episode: a teaser, not the episode.
        assertEquals(TranscriptSource.ASR, SourceStage.decide(SourceInput(exact, durationMs = 60_000)))
        assertEquals(TranscriptSource.PUBLISHER_EXACT, SourceStage.decide(SourceInput(exact, durationMs = null)))
        assertEquals(
            TranscriptSource.ASR,
            SourceStage.decide(SourceInput(PublisherTranscript(emptyList(), emptyList(), WordTiming.EXACT), null)),
        )
    }

    @Test
    fun aTranscriptArrivingLaterRerunsSourceAndEverythingDownstream() = runTest {
        val sem = InMemorySem()
        var input = SourceInput(null, 10_000)
        val source = PublisherTranscriptSource { input }
        val probe = DownstreamProbe()
        val runner = PipelineRunner(listOf(SourceStage(source), probe), sem, InMemoryChunks()) { 1L }
        runner.run(EP)
        assertEquals(TranscriptSource.ASR, probe.seen)

        assertEquals(PipelineOutcome.Done(emptyList(), listOf(StageId.SOURCE, StageId.ASR)), runner.run(EP))

        input = SourceInput(exact, 10_000)
        assertEquals(PipelineOutcome.Done(listOf(StageId.SOURCE, StageId.ASR), emptyList()), runner.run(EP))
        assertEquals(TranscriptSource.PUBLISHER_EXACT, probe.seen)
        assertEquals("skip:publisher", sem.stages(EP).getValue("asr").modelId)
    }

    /** S5-60: the player's exact length, stored on the first play, ran every stage again. */
    @Test
    fun theLengthTheFirstPlayStoresRerunsNothing() = runTest {
        val sem = InMemorySem()
        var input = SourceInput(null, durationMs = 10_000, publisherDurationMs = 10_000)
        val runner = PipelineRunner(listOf(SourceStage { input }, DownstreamProbe()), sem, InMemoryChunks()) { 1L }
        runner.run(EP)
        input = input.copy(durationMs = 10_437)
        assertEquals(PipelineOutcome.Done(emptyList(), listOf(StageId.SOURCE, StageId.ASR)), runner.run(EP))
    }

    /** Records hashed before S5-60, with the feed's or the player's length, stay; so does everything after them. */
    @Test
    fun aRecordHashedTheOldWayStays() = runTest {
        for (old in listOf(10_000L, 10_437L)) {
            val sem = InMemorySem()
            val input = SourceInput(null, durationMs = 10_437, publisherDurationMs = 10_000)
            sem.saveStage(EP, StageRecord("source", "asr", 2, Hashing.fnv1a64Hex("dur=$old;none"), 1))
            val runner = PipelineRunner(listOf(SourceStage { input }, DownstreamProbe()), sem, InMemoryChunks()) { 1L }
            val first = runner.run(EP)
            assertEquals(PipelineOutcome.Done(listOf(StageId.ASR), listOf(StageId.SOURCE)), first)
            assertEquals(Hashing.fnv1a64Hex("dur=$old;none"), sem.stages(EP).getValue("source").inputHash)
        }
        // A transcript that now covers too little is another decision: SOURCE runs.
        val sem = InMemorySem()
        sem.saveStage(EP, StageRecord("source", "publisher-exact", 2, Hashing.fnv1a64Hex("dur=10000;x"), 1))
        val runner = PipelineRunner(
            listOf(SourceStage { SourceInput(exact, 60_000, publisherDurationMs = 10_000) }, DownstreamProbe()),
            sem,
            InMemoryChunks(),
        ) { 1L }
        assertTrue(StageId.SOURCE in (runner.run(EP) as PipelineOutcome.Done).ran)
    }

    private suspend fun run(sem: InMemorySem, input: SourceInput, probe: DownstreamProbe) {
        PipelineRunner(listOf(SourceStage { input }, probe), sem, InMemoryChunks()) { 1L }.run(EP)
    }

    /** Stands in for the ASR stage: reads the decision like S2-04 will, and skips when there's nothing to do. */
    private class DownstreamProbe : PipelineStage {
        override val id = StageId.ASR
        override val version = 1
        var seen: TranscriptSource? = null

        override suspend fun inputHash(ctx: StageContext) = ctx.upstreamHash(StageId.SOURCE)

        override suspend fun run(ctx: StageContext, inputHash: String) {
            seen = ctx.transcriptSource()
            if (seen?.needsAsr == false) {
                ctx.skip(version, inputHash, "publisher")
            } else {
                ctx.sem.saveStage(ctx.episodeId, ctx.stageRecord("fake-asr", version, inputHash))
            }
        }
    }

    private companion object {
        const val EP = 3L
    }
}
