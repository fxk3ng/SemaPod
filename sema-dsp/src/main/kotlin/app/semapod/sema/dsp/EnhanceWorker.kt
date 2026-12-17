/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.dsp

import android.os.Process
import app.semapod.ai.api.EnhancerStream
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * The thread behind [SpeechEnhanceProcessor] (S3-06a, ADR-020). The model costs about 37 % of a little core
 * (S3-06s), too much to add to the playback thread (S1-12d), so blocks of interleaved samples are enhanced here
 * and collected by the processor when it is asked for output.
 *
 * - **Alignment.** The stream's first [EnhancerStream.latencyFrames] output frames after an open or reset are
 *   dropped, and [finish] pushes as many zero frames through at the end: output frame k is input frame k, and as
 *   many frames come out as went in.
 * - **Stereo** becomes the enhanced mid signal on every channel (dual mono): the model is mono.
 * - **Back-pressure.** [accepts] is false while [maxPendingFrames] are waiting; the processor then leaves its
 *   input for later, so the player buffers ahead instead of this queue.
 * - **Generations.** [flush] (a seek) drops everything queued before it; the stream is reset on this thread.
 * - **Errors.** A stream that can't open or throws turns this worker into a pass-through (aligned from that block
 *   on; audio inside the model at that moment is lost).
 */
internal class EnhanceWorker(
    private val open: (sampleRate: Int) -> EnhancerStream,
    private val rate: Int,
    private val channels: Int,
    private val maxPendingFrames: Int = rate / PENDING_PER_S,
) {
    private val executor: ExecutorService = Executors.newSingleThreadExecutor { r ->
        Thread({
            runCatching { Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO) }
            r.run()
        }, "sema-enhance").apply { isDaemon = true }
    }
    private val lock = Any()
    private val out = ArrayDeque<FloatArray>()
    private var generation = 0
    private var pending = 0
    private var tailDone = false

    private val model = ModelSide(open, rate, channels) // worker thread only

    fun accepts(): Boolean = synchronized(lock) { pending < maxPendingFrames }

    /** Queues [frames] interleaved frames ([block] is handed over, not copied). */
    fun submit(block: FloatArray, frames: Int) {
        val g = synchronized(lock) {
            pending += frames
            generation
        }
        executor.execute { enhance(g, block, frames) }
    }

    /** End of input: the tail still in the model comes out, then [ended] turns true. */
    fun finish() {
        val g = synchronized(lock) { generation }
        executor.execute { tail(g) }
    }

    /** Forgets queued audio and the model's state (a seek or a new stream). */
    fun flush() {
        val g = synchronized(lock) {
            generation++
            out.clear()
            pending = 0
            tailDone = false
            generation
        }
        executor.execute { if (current(g)) model.reset() }
    }

    /** All enhanced samples ready so far (interleaved), or null. */
    fun poll(): FloatArray? = synchronized(lock) {
        when (out.size) {
            0 -> null

            1 -> out.removeFirst()

            else -> {
                val all = FloatArray(out.sumOf { it.size })
                var at = 0
                while (out.isNotEmpty()) {
                    val b = out.removeFirst()
                    b.copyInto(all, at)
                    at += b.size
                }
                all
            }
        }
    }

    fun ended(): Boolean = synchronized(lock) { tailDone && out.isEmpty() }

    fun close() {
        executor.execute(model::close)
        executor.shutdown()
    }

    private fun current(g: Int) = synchronized(lock) { g == generation }

    private fun enhance(g: Int, block: FloatArray, frames: Int) {
        if (current(g)) deliver(g, model.process(block, frames), frames)
    }

    private fun tail(g: Int) {
        if (current(g)) model.tail()?.let { deliver(g, it, 0) }
        synchronized(lock) { if (g == generation) tailDone = true }
    }

    private fun deliver(g: Int, samples: FloatArray, frames: Int) = synchronized(lock) {
        if (g != generation) return@synchronized
        if (samples.isNotEmpty()) out.addLast(samples)
        pending -= frames
    }

    private companion object {
        /** Up to a quarter second waits for the model. */
        const val PENDING_PER_S = 4
    }
}

/** The stream and what goes in and out of it; used on the worker thread only. */
private class ModelSide(
    private val open: (sampleRate: Int) -> EnhancerStream,
    private val rate: Int,
    private val channels: Int,
) {
    private var stream: EnhancerStream? = null
    private var failed = false
    private var drop = 0
    private var mono = FloatArray(0)
    private var wet = FloatArray(0)

    /** The enhanced block, or the block itself once the model failed. */
    fun process(block: FloatArray, frames: Int): FloatArray =
        ready()?.let { s -> runCatching { wet(s, block, frames) }.onFailure { failed = true }.getOrNull() } ?: block

    /** The frames still inside the model at the end of input, or null when there are none. */
    fun tail(): FloatArray? {
        val s = stream?.takeIf { !failed } ?: return null
        val zeros = FloatArray(s.latencyFrames * channels)
        return runCatching { wet(s, zeros, s.latencyFrames) }.onFailure { failed = true }.getOrNull() ?: zeros
    }

    fun reset() {
        stream?.let {
            runCatching(it::reset).onFailure { failed = true }
            drop = it.latencyFrames
        }
    }

    fun close() {
        stream?.close()
        stream = null
    }

    private fun ready(): EnhancerStream? {
        if (stream == null && !failed) {
            stream = runCatching { open(rate) }.onFailure { failed = true }.getOrNull()
            drop = stream?.latencyFrames ?: 0
        }
        return stream.takeIf { !failed }
    }

    /** The block's mid signal through the model, minus frames still owed to latency, on every channel. */
    private fun wet(s: EnhancerStream, block: FloatArray, frames: Int): FloatArray {
        if (mono.size < frames) {
            mono = FloatArray(frames)
            wet = FloatArray(frames)
        }
        for (f in 0 until frames) {
            var sum = 0f
            for (c in 0 until channels) sum += block[f * channels + c]
            mono[f] = sum / channels
        }
        s.process(mono, wet, frames)
        val skip = minOf(drop, frames)
        drop -= skip
        val keep = frames - skip
        return FloatArray(keep * channels) { wet[skip + it / channels] }
    }
}
