/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.core.pipeline.stages

import app.semapod.ai.api.AsrOptions
import app.semapod.ai.api.AsrQuality
import app.semapod.ai.api.CapabilityRouter
import app.semapod.ai.api.LanguageTag
import app.semapod.ai.api.NoProviderException
import app.semapod.ai.api.PcmSource
import app.semapod.ai.api.TimeRange
import app.semapod.ai.api.Word
import app.semapod.sema.core.pipeline.PART_LISTEN
import app.semapod.sema.core.pipeline.PipelinePaused
import app.semapod.sema.core.pipeline.PipelineStage
import app.semapod.sema.core.pipeline.PublisherTranscriptSource
import app.semapod.sema.core.pipeline.SourceStage
import app.semapod.sema.core.pipeline.StageContext
import app.semapod.sema.core.pipeline.StageId
import app.semapod.sema.core.pipeline.skip
import app.semapod.sema.core.pipeline.timed
import app.semapod.sema.core.pipeline.transcriptSource
import app.semapod.sema.core.sem.AdSegment
import app.semapod.sema.core.sem.AdType
import app.semapod.sema.core.sync.InsertionFinder
import app.semapod.sema.core.sync.SyncMap
import app.semapod.sema.core.sync.TranscriptIndex
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.toList

/**
 * Stage 3b (S2-03b, ADR-015): puts a publisher transcript on this file's timeline. Hosts splice ads into each
 * download, so the publisher's times drift by every ad before them. Short recognizer probes of the file are
 * located in the transcript ([InsertionFinder]); the words move to file time, the inserted stretches become
 * [AdType.DAI] segments the player can skip, and the map is kept as the [SyncMap.ARTIFACT_KEY] artifact for
 * everything else on the publisher's timeline (segments, chapters).
 *
 * Without a recognizer the stage records a skip; the engine's identity is part of the input, so the stage runs
 * once one becomes available (a model download, AICore).
 */
class SyncStage(
    private val router: CapabilityRouter,
    private val pcm: PcmStore,
    private val publisher: PublisherTranscriptSource,
    /** Of the probes (S5-45). */
    private val quality: suspend () -> AsrQuality = { AsrQuality.BEST },
) : PipelineStage {
    override val id = StageId.SYNC
    override val version = 2 // 2: a pre-roll starts at 0

    override suspend fun inputHash(ctx: StageContext): String {
        val input = publisher.load(ctx.episodeId)
        val audio = pcm.fingerprint(ctx.episodeId) ?: throw PipelinePaused(DecodeStage.NO_AUDIO)
        val engine = engineId(language(ctx, input.language))
        return ctx.upstreamHash(
            StageId.SOURCE,
            StageId.LANGID,
            extra = "audio=$audio;feed=${input.publisherDurationMs};lang=${input.language};asr=$engine",
        )
    }

    override suspend fun run(ctx: StageContext, inputHash: String) {
        val source = ctx.transcriptSource()
        val input = publisher.load(ctx.episodeId)
        // Always from the publisher's own times: the stored words may already be on an earlier download's timeline.
        // With the feed's language, as SOURCE stores them (S5-12c: without it, a re-sync left the words untagged).
        val words = input.transcript?.let { SourceStage.words(it, SourceStage.feedLanguage(input)) }.orEmpty()
        val lang = language(ctx, input.language)
        val engine = engineId(lang)
        val skip = when {
            engine == null -> "no recognizer"
            source?.needsAsr != false || words.isEmpty() -> "no publisher transcript"
            else -> null
        }
        if (skip != null || engine == null) {
            ctx.skip(version, inputHash, skip ?: "no recognizer")
            return
        }
        val bar = DecodingProgress(ctx)
        val audio = bar.open(pcm)
        val budget = audio.durationMs * EXPECTED_SHARE
        var heard = 0L
        val map = InsertionFinder(
            TranscriptIndex(words),
            audioMs = audio.durationMs,
            publisherMs = input.publisherDurationMs,
            transcriptEndMs = words.maxOf { it.endMs },
        ) { range ->
            ctx.checkpoint()
            recognize(audio, range, lang).also {
                heard += range.durationMs
                bar.report((heard / budget).toFloat())
            }
        }.find()
        val moved = words.map { w ->
            val d = map.toAudio(w.startMs) - w.startMs
            w.copy(startMs = w.startMs + d, endMs = w.endMs + d)
        }
        val ads = map.ads.map {
            AdSegment(it.adStartMs, it.adEndMs, AdType.DAI, null, if (it.converged) SURE else UNSURE, setOf(SIGNAL))
        }
        ctx.sem.saveSynced(
            ctx.episodeId,
            moved,
            ads,
            SyncMap.ARTIFACT_KEY,
            map.encode(),
            ctx.stageRecord(engine, version, inputHash),
        )
    }

    /** Words heard in [range] of [audio], in file time. */
    private suspend fun recognize(audio: PcmSource, range: TimeRange, lang: LanguageTag?): List<Word> =
        timed(PART_LISTEN) {
            router.transcribe(PcmSlice(audio, range), AsrOptions(language = lang, quality = quality())).filter {
                it.isFinal
            }.toList()
        }
            .flatMap { it.words }
            .map { it.copy(startMs = it.startMs + range.startMs, endMs = it.endMs + range.startMs) }

    private suspend fun engineId(lang: LanguageTag?): String? = try {
        router.asr(lang).id
    } catch (_: NoProviderException) {
        null
    }

    /** LANGID's majority when it ran, else the feed's language. */
    private suspend fun language(ctx: StageContext, feed: String?): LanguageTag? =
        episodeLanguage(LangWindow.decode(ctx.sem.artifact(ctx.episodeId, LangIdStage.KEY)), feed)

    companion object {
        const val SIGNAL = "sync"

        /** Share of the episode the finder typically listens to (ADR-015), for progress. */
        private const val EXPECTED_SHARE = 0.1
        private const val SURE = 0.9f
        private const val UNSURE = 0.5f
    }
}

/** [range] of [source] as a source of its own, starting at 0. */
internal class PcmSlice(private val source: PcmSource, private val range: TimeRange) : PcmSource {
    override val sampleRate: Int get() = source.sampleRate
    override val durationMs: Long get() = range.durationMs

    override suspend fun read(range: TimeRange): FloatArray {
        val start = (this.range.startMs + range.startMs).coerceAtMost(this.range.endMs)
        val end = (this.range.startMs + range.endMs).coerceIn(start, this.range.endMs)
        return source.read(TimeRange(start, end))
    }
}
