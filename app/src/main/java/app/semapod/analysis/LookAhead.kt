/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.analysis

import android.content.Context
import android.util.Log
import app.semapod.player.library.EpisodeAudioFile
import app.semapod.player.playback.StreamCache
import app.semapod.sema.analysis.AutoAnalysisGate
import app.semapod.sema.analysis.audio.GrowingPcm
import app.semapod.sema.analysis.audio.MediaCodecPcmStore
import app.semapod.sema.analysis.audio.StoredKnownAudio
import app.semapod.sema.core.pipeline.PipelineRunner
import app.semapod.sema.core.pipeline.PipelineStage
import app.semapod.sema.core.pipeline.PublisherTranscriptSource
import app.semapod.sema.core.pipeline.SourceStage
import app.semapod.sema.core.pipeline.stages.PcmStore
import app.semapod.sema.data.SemaPodDatabase
import app.semapod.sema.data.sem.SemChunkStore
import app.semapod.sema.data.sem.SemStore
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

/** Builds the look-ahead's stage over a [PcmStore] of the cached start (wired with the pipeline's own pieces). */
fun interface AheadStages {
    fun over(pcm: PcmStore): PipelineStage
}

/**
 * S5-27b (ADR-023): while a stream is fetched a window at a time (mobile data, S5-27), the cached start of the file
 * is analysed as it grows, so ads ahead of the listener are known before they play. Each step copies what is new of
 * the start, decodes what is new ([GrowingPcm]) and runs SOURCE and the look-ahead stage ([AheadStages]). Once the
 * file is complete, the full analysis takes over and the look-ahead's files go.
 *
 * Only where the analysis would run anyway ([AutoAnalysisGate]); never for a downloaded episode (the pipeline has
 * the file), nor for one already analysed from a whole copy (S5-71: its ads are that copy's, and [StreamMatcher]
 * moves them into the stream; saving the stream's length here would let them skip at the old times). One episode
 * at a time, one step at a time: the files of the previous episode go when another starts.
 */
@Singleton
class LookAhead @Inject constructor(
    @ApplicationContext context: Context,
    private val streams: StreamCache,
    private val gate: AutoAnalysisGate,
    private val downloads: EpisodeAudioFile,
    private val source: PublisherTranscriptSource,
    private val stages: AheadStages,
    private val db: SemaPodDatabase,
) {
    private val dir = File(context.filesDir, DIRECTORY)
    private val pcm = GrowingPcm(File(dir, "pcm"))
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val analysedBytes = ConcurrentHashMap<Long, Long>()
    private var current: Long? = null
    private var step: Job? = null
    private var stepFor: Long? = null

    /** More of [episodeId]'s start is cached: a step, unless one is running or too little came in. */
    @Synchronized
    fun grew(episodeId: Long) {
        if (step?.isActive == true) return
        stepFor = episodeId
        step = scope.launch {
            try {
                stepOf(episodeId)
            } catch (e: CancellationException) {
                throw e
            } catch (@Suppress("TooGenericExceptionCaught") e: Exception) {
                // A model that isn't there, a cut the decoder can't read: the next step tries again.
                Log.i(TAG, "look-ahead of $episodeId stopped: ${e.javaClass.simpleName}: ${e.message}")
            }
        }
    }

    /** The file is complete (the full analysis takes over) or no longer wanted: its look-ahead files go. */
    suspend fun forget(episodeId: Long) {
        // A step still running would write into the episode's analysis after the full one took over.
        synchronized(this@LookAhead) { step.takeIf { stepFor == episodeId } }?.cancelAndJoin()
        release(episodeId)
    }

    private suspend fun stepOf(episodeId: Long) {
        val total = withContext(Dispatchers.IO) { streams.length(episodeId)?.takeIf { !streams.isComplete(episodeId) } }
        if (total == null || downloads.file(episodeId) != null || !gate.allows(episodeId)) return
        if (db.semDao().artifact(episodeId, StoredKnownAudio.KEY) != null) return // analysed from a whole copy
        switchTo(episodeId)
        analyse(episodeId, total)
    }

    /** Copies what is new of the start; enough of it is decoded and analysed. */
    private suspend fun analyse(episodeId: Long, total: Long) {
        val copy = File(dir, "$episodeId-$total.prefix")
        val bytes = withContext(Dispatchers.IO) {
            dir.mkdirs()
            // Another fill of the stream (another length) is another file: its copy goes.
            dir.listFiles { f -> f.name.startsWith("$episodeId-") && f.name != copy.name }?.forEach { it.delete() }
            streams.appendPrefix(episodeId, copy)
        }
        val before = analysedBytes[episodeId] ?: 0L
        if (bytes - before < MIN_NEW_BYTES && bytes < total) return
        analysedBytes[episodeId] = bytes
        val start = pcm.extend(episodeId, copy, fill = total.toString())
        if (withContext(Dispatchers.IO) { streams.isComplete(episodeId) }) return // the full analysis takes it
        val store = object : PcmStore {
            override val decoderId = MediaCodecPcmStore.DECODER_ID

            override suspend fun fingerprint(episodeId: Long) = "ahead:$total:${start.durationMs}"

            override suspend fun sourceBytes(episodeId: Long) = total

            override suspend fun open(episodeId: Long) = start

            override suspend fun release(episodeId: Long) = Unit
        }
        val run = listOf(SourceStage(source), stages.over(store))
        PipelineRunner(run, SemStore(db.semDao()), SemChunkStore(db.semDao())) { System.currentTimeMillis() }
            .run(episodeId)
        Log.i(TAG, "look-ahead of $episodeId: ${start.durationMs / MS_PER_S} s of $bytes/$total bytes analysed")
    }

    /** One episode's files at a time: starting another lets the last one's go. */
    private suspend fun switchTo(episodeId: Long) {
        val last = current
        current = episodeId
        if (last != null && last != episodeId) release(last)
    }

    private suspend fun release(episodeId: Long): Unit = withContext(Dispatchers.IO) {
        analysedBytes.remove(episodeId)
        pcm.release(episodeId)
        dir.listFiles { f -> f.name.startsWith("$episodeId-") }.orEmpty().forEach { it.delete() }
    }

    private companion object {
        const val TAG = "LookAhead"
        const val DIRECTORY = "analysis-ahead"

        /** About a minute and a half at 128 kbit/s: less isn't worth a step. */
        const val MIN_NEW_BYTES = 1_500_000L
        const val MS_PER_S = 1_000L
    }
}
