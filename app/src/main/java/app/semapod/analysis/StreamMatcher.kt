/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.analysis

import android.content.Context
import android.util.Log
import app.semapod.player.playback.StreamCache
import app.semapod.sema.analysis.audio.GrowingPcm
import app.semapod.sema.core.ads.EpisodePrint
import app.semapod.sema.core.ads.GrowingPrints
import app.semapod.sema.core.ads.StreamMap
import app.semapod.sema.core.ads.StreamMatch
import app.semapod.sema.core.pipeline.stages.AnalysedAudio
import app.semapod.sema.data.SemaPodDatabase
import app.semapod.sema.data.sem.SemArtifactEntity
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

/**
 * S5-71 (ADR-034): a stream of an episode that was analysed from another copy (a download since deleted, an
 * earlier fetch) is matched to that copy by sound as it is cached ([StreamMatch]), so the analysis's ads skip in it
 * and its own inserted ads skip too ([app.semapod.ads.AdRules]). Each step copies what is new of the cached start,
 * decodes what is new ([GrowingPcm]), adds its landmarks ([GrowingPrints]) and stores the map
 * ([StreamMatch.MAP_KEY]); once the whole file is matched, the decode goes.
 *
 * Only for episodes with the analysed copy's print (analysed since S5-71) and only when the stream's length differs
 * from that copy's. One episode at a time, one step at a time; the files of the previous episode go when another
 * starts. Nothing leaves the device.
 */
@Singleton
class StreamMatcher @Inject constructor(
    @ApplicationContext context: Context,
    private val streams: StreamCache,
    private val db: SemaPodDatabase,
) {
    private val dir = File(context.filesDir, DIRECTORY)
    private val pcmDir = File(dir, "pcm")
    private val pcm = GrowingPcm(pcmDir)
    private val asked = Channel<Long>(Channel.CONFLATED)

    /** The episode being matched; only the worker touches it. */
    private var current: Current? = null

    private class Current(val episodeId: Long, val total: Long) {
        val prints = GrowingPrints()
        var bytes = 0L
    }

    init {
        CoroutineScope(SupervisorJob() + Dispatchers.Default).launch {
            for (id in asked) {
                try {
                    step(id)
                } catch (e: CancellationException) {
                    throw e
                } catch (@Suppress("TooGenericExceptionCaught") e: Exception) {
                    // A cut the decoder can't read, a cache that let part of the file go: the next step tries again.
                    Log.i(TAG, "stream match of $id stopped: ${e.javaClass.simpleName}: ${e.message}")
                }
            }
        }
    }

    /** More of [episodeId]'s stream is cached, or all of it. */
    fun cached(episodeId: Long) {
        asked.trySend(episodeId)
    }

    private suspend fun step(episodeId: Long) {
        val (print, total) = wanted(episodeId) ?: return
        val at = current?.takeIf { it.episodeId == episodeId && it.total == total } ?: switchTo(episodeId, total)
        val copy = File(dir, "$episodeId-$total.prefix")
        val bytes = withContext(Dispatchers.IO) { streams.appendPrefix(episodeId, copy) }
        val whole = bytes == total
        if (!whole && bytes - at.bytes < MIN_NEW_BYTES) return
        at.bytes = bytes
        val audio = pcm.extend(episodeId, copy, fill = total.toString())
        val prints = at.prints.extend(audio)
        val map = StreamMatch.align(print, prints, audio.durationMs, total, whole)
        db.semDao().saveChoice(SemArtifactEntity(episodeId, StreamMatch.MAP_KEY, map.encode()))
        val inserted = map.gaps.count { StreamMatch.inserted(it, emptyList()) != null }
        Log.i(
            TAG,
            "stream match of $episodeId: ${audio.durationMs / MS_PER_S} s of $bytes/$total bytes, " +
                "${map.pieces.size} pieces, $inserted inserted",
        )
        if (whole) release(episodeId)
    }

    /**
     * The analysed copy's print and the stream's length, when the stream is another copy than the analysed one and
     * not yet matched whole.
     */
    private suspend fun wanted(episodeId: Long): Pair<EpisodePrint, Long>? {
        val dao = db.semDao()
        val print = EpisodePrint.decode(dao.artifact(episodeId, StreamMatch.PRINT_KEY))
        val total = withContext(Dispatchers.IO) { streams.length(episodeId) }
        if (print == null || total == null) return null
        val analysed = AnalysedAudio.decode(dao.artifact(episodeId, AnalysedAudio.KEY))
        val stored = StreamMap.decode(dao.artifact(episodeId, StreamMatch.MAP_KEY))
        val done = stored != null && stored.bytes == total && stored.complete
        return (print to total).takeIf { analysed != total && !done }
    }

    /** Matching another episode, or another fill of this one: what the last one left goes, also after a restart. */
    private suspend fun switchTo(episodeId: Long, total: Long): Current = withContext(Dispatchers.IO) {
        current = null
        val keep = "$episodeId-$total.prefix"
        dir.listFiles { f -> f.isFile && f.name != keep }.orEmpty().forEach { it.delete() }
        pcmDir.listFiles { f -> !f.name.startsWith("$episodeId.") }.orEmpty().forEach { it.delete() }
        dir.mkdirs()
        Current(episodeId, total).also { current = it }
    }

    private suspend fun release(episodeId: Long) = withContext(Dispatchers.IO) {
        current = null
        pcm.release(episodeId)
        dir.listFiles { f -> f.name.startsWith("$episodeId-") }.orEmpty().forEach { it.delete() }
    }

    private companion object {
        const val TAG = "StreamMatcher"
        const val DIRECTORY = "stream-match"

        /** About a minute and a half at 128 kbit/s: less isn't worth a step. */
        const val MIN_NEW_BYTES = 1_500_000L
        const val MS_PER_S = 1_000L
    }
}
