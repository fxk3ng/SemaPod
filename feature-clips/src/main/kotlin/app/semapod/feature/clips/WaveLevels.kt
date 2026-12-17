/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.feature.clips

import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.Closeable
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.log10
import kotlin.math.roundToLong

/** Decoded PCM by time, as [audio.PcmDecoder] gives it; a seam for tests. */
interface PcmReader : Closeable {
    val sampleRate: Int
    val channels: Int

    /** Interleaved 16-bit PCM of [fromUs] until [untilUs], in pieces: samples and how many are valid. */
    suspend fun read(fromUs: Long, untilUs: Long, sink: (ShortArray, Int) -> Unit)
}

/**
 * The episode's loudness for the editor's waveform (S5-14b), decoded only where it is looked at and kept while the
 * editor is open, so changing the view or moving an edge decodes only what is new.
 *
 * - Windows up to [FULL_MS]: mean square per [BLOCK_MS] block, decoded in [CHUNK_MS] chunks by [workers] decoders
 *   at once. Android's MP3 decoder is bound by its round trips to the codec process, not by the CPU, so parallel
 *   decoders scale (S2-04k: 4 decoders ≈ 6× one).
 * - Longer windows (a whole chapter): one [PROBE_MS] probe per slice, on a fixed time grid so that a window moved
 *   a little reuses its probes.
 *
 * [version] goes up as data arrives; bars drawn from [bars] fill in as the decoders go.
 */
class WaveLevels(private val open: () -> PcmReader, private val workers: Int = WORKERS) {
    private val chunks = ConcurrentHashMap<Long, FloatArray>()
    private val done = ConcurrentHashMap.newKeySet<Long>()
    private val probes = ConcurrentHashMap<Long, Float>()
    private val changes = MutableStateFlow(0)
    private val facts = MutableStateFlow<Pair<Int, Int>?>(null)

    val version: StateFlow<Int> = changes.asStateFlow()

    /** The file's sample rate and channels, once a decoder has said. */
    val format: StateFlow<Pair<Int, Int>?> = facts.asStateFlow()

    /** Decodes what [window] still needs for [slices] bars. Cancelling keeps what is finished. */
    suspend fun load(window: ClipRange, slices: Int) {
        if (window.lengthMs <= 0 || slices <= 0) return
        if (window.lengthMs <= FULL_MS) loadChunks(window) else loadProbes(window, slices)
    }

    /**
     * Levels per slice of [window] in dB full scale (RMS), NaN where nothing is decoded yet. A slice gets the mean
     * of its blocks' mean squares, or the probe nearest its middle.
     */
    fun bars(window: ClipRange, slices: Int): FloatArray {
        val out = FloatArray(slices) { Float.NaN }
        if (window.lengthMs <= 0) return out
        val slice = window.lengthMs.toDouble() / slices
        if (window.lengthMs <= FULL_MS) {
            for (s in 0 until slices) {
                val from = window.startMs + (s * slice).toLong()
                val until = window.startMs + ((s + 1) * slice).toLong()
                out[s] = db(blockMean(from, maxOf(until, from + BLOCK_MS)))
            }
        } else {
            val grid = grid(slice)
            for (s in 0 until slices) {
                val mid = window.startMs + ((s + 0.5) * slice).toLong()
                out[s] = probes[(mid.toDouble() / grid).roundToLong() * grid]?.let(::db) ?: Float.NaN
            }
        }
        return out
    }

    private fun blockMean(fromMs: Long, untilMs: Long): Float {
        var sum = 0.0
        var n = 0
        var b = fromMs / BLOCK_MS
        while (b * BLOCK_MS < untilMs) {
            val chunk = chunks[b / BLOCKS]
            val v = chunk?.get((b % BLOCKS).toInt()) ?: Float.NaN
            if (!v.isNaN()) {
                sum += v
                n++
            }
            b++
        }
        return if (n == 0) Float.NaN else (sum / n).toFloat()
    }

    private suspend fun loadChunks(window: ClipRange) {
        val wanted = (window.startMs / CHUNK_MS..(window.endMs - 1) / CHUNK_MS).filter { it !in done }
        runQueue(wanted) { reader, chunk -> decodeChunk(reader, chunk) }
    }

    private suspend fun loadProbes(window: ClipRange, slices: Int) {
        val slice = window.lengthMs.toDouble() / slices
        val grid = grid(slice)
        val wanted = (0 until slices).map { s ->
            ((window.startMs + (s + 0.5) * slice) / grid).roundToLong() * grid
        }.distinct().filter { !probes.containsKey(it) }
        // Interleaved over the workers, so the whole window fills at once and each decoder still reads forwards.
        runQueue(wanted) { reader, at -> probe(reader, at) }
    }

    /** [items] in order through [workers] decoders, each opened once. */
    private suspend fun runQueue(items: List<Long>, work: suspend (PcmReader, Long) -> Unit) {
        if (items.isEmpty()) return
        val queue = Channel<Long>(Channel.UNLIMITED)
        items.forEach { queue.trySend(it) }
        queue.close()
        coroutineScope {
            repeat(minOf(workers, items.size)) {
                launch {
                    open().use { reader ->
                        for (item in queue) work(reader, item)
                    }
                }
            }
        }
    }

    private suspend fun decodeChunk(reader: PcmReader, chunk: Long) {
        val blocks = chunks.getOrPut(chunk) { FloatArray(BLOCKS) { Float.NaN } }
        val startMs = chunk * CHUNK_MS
        val acc = BlockAccumulator(blocks)
        reader.read(startMs * US_PER_MS, (startMs + CHUNK_MS) * US_PER_MS) { pcm, n ->
            facts.value = facts.value ?: (reader.sampleRate to reader.channels)
            acc.add(pcm, n, reader.sampleRate, reader.channels)
            changes.update { it + 1 }
        }
        acc.finish()
        done += chunk
        changes.update { it + 1 }
    }

    private suspend fun probe(reader: PcmReader, atMs: Long) {
        var sum = 0.0
        var n = 0L
        val from = (atMs - PROBE_MS / 2).coerceAtLeast(0)
        reader.read(from * US_PER_MS, (from + PROBE_MS) * US_PER_MS) { pcm, k ->
            facts.value = facts.value ?: (reader.sampleRate to reader.channels)
            for (i in 0 until k) {
                val v = pcm[i] / FULL
                sum += v * v
            }
            n += k
        }
        probes[atMs] = if (n == 0L) 0f else (sum / n).toFloat()
        changes.update { it + 1 }
    }

    /** Mean square per block, filled as PCM arrives; the block being filled is written when it is complete. */
    private class BlockAccumulator(private val blocks: FloatArray) {
        private var frame = 0L
        private var block = 0
        private var sum = 0.0
        private var count = 0L

        fun add(pcm: ShortArray, n: Int, rate: Int, channels: Int) {
            val perBlock = rate * BLOCK_MS / MS_PER_S
            var i = 0
            while (i + channels <= n) {
                var s = 0.0
                for (c in 0 until channels) {
                    val v = pcm[i + c] / FULL
                    s += v * v
                }
                sum += s / channels
                count++
                i += channels
                frame++
                if (frame % perBlock == 0L) next()
            }
        }

        fun finish() {
            if (count > 0) next()
        }

        private fun next() {
            if (block < blocks.size) blocks[block] = (sum / count).toFloat()
            block++
            sum = 0.0
            count = 0
        }
    }

    companion object {
        const val BLOCK_MS = 10L
        const val CHUNK_MS = 5_000L
        const val FULL_MS = 150_000L
        const val PROBE_MS = 160L
        const val WORKERS = 4
        private const val BLOCKS = (CHUNK_MS / BLOCK_MS).toInt()
        private const val US_PER_MS = 1_000L
        private const val MS_PER_S = 1_000L
        private const val FULL = 32_768f
        private const val SILENCE_DB = -120f
        private const val DB_PER_DECADE = 10f

        /** The probe grid for slices of [sliceMs]: the power of two in ms at or below it. */
        fun grid(sliceMs: Double): Long = java.lang.Long.highestOneBit(maxOf(1L, sliceMs.toLong()))

        /** A mean square in dB full scale; NaN stays NaN. */
        fun db(meanSquare: Float): Float = when {
            meanSquare.isNaN() -> Float.NaN
            meanSquare <= 0f -> SILENCE_DB
            else -> maxOf(SILENCE_DB, DB_PER_DECADE * log10(meanSquare))
        }
    }
}
