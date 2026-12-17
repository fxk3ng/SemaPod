/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.analysis.audio

import android.media.MediaCodec
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.RandomAccessFile
import kotlin.math.roundToLong

/** A source-time range one decoder covers: [fromUs] is where it seeks, [untilUs] where it stops reading. */
internal data class Segment(val fromUs: Long, val untilUs: Long)

/**
 * Where a long file is cut for [ParallelDecode]: boundaries every [lengthUs]. Segment k > 0 starts [LEAD_US] before
 * its boundary, so the output stored before the boundary can be found in it; segment k − 1 reads [TAIL_US] past the
 * boundary, so the splice point (up to 31 s before its end, [Resume.plan]) lies inside both.
 */
internal class Segments(private val lengthUs: Long = LENGTH_US) {
    /** Segments over [durationUs]; the last one reads to [endUs] (the end of the file by default). */
    fun plan(durationUs: Long, endUs: Long = Long.MAX_VALUE): List<Segment> {
        val span = minOf(durationUs, endUs)
        if (span < 2 * lengthUs) return listOf(Segment(0, endUs))
        val n = (span / lengthUs).toInt() // the last segment takes the remainder
        return (0 until n).map { k ->
            Segment(
                fromUs = if (k == 0) 0 else boundaryUs(k) - LEAD_US,
                untilUs = if (k == n - 1) endUs else boundaryUs(k + 1) + TAIL_US,
            )
        }
    }

    fun boundaryUs(k: Int) = k * lengthUs

    companion object {
        const val LENGTH_US = 600_000_000L // 10 min
        const val LEAD_US = 35_000_000L
        const val TAIL_US = 1_000_000L
    }
}

/**
 * Decodes a long file with [PARALLEL] platform decoders at once (2026-12-07 bench on the Pixel 10 Pro, a 128 kbit/s
 * MP3: one decoder 13–19× real time, four 95–120×; one decoder waits on the codec process for every 26 ms frame,
 * so the cores never clock up). Each segment goes to its own file and is joined by [SegmentJoin]. A finished
 * segment survives a stop (a `.done` file with the stamp and its first presentation time); an unfinished one is
 * decoded again.
 */
internal class ParallelDecode(
    private val dir: File,
    private val source: File,
    private val target: File,
    private val stamp: String,
    private val segments: Segments,
    private val plan: List<Segment>,
    private val onProgress: (Float) -> Unit,
) {
    private val progress = FloatArray(plan.size)
    private val join = SegmentJoin(dir, target, segments, plan)

    suspend fun run(): Long {
        // A sequential part from before isn't resumable from here.
        File(dir, target.name + ".part").delete()
        File(dir, target.name + ".part.meta").delete()
        val firstPts = coroutineScope {
            plan.indices.map { k ->
                async(Dispatchers.IO) { DECODERS.withPermit { done(k) ?: retrying { decode(k) } } }
            }.awaitAll()
        }
        val count = join.join(firstPts)
        plan.indices.forEach { doneFile(it).delete() }
        return count
    }

    /**
     * Android takes decoders back when others need them, or runs out of them (S5-58: three episodes at once on the
     * emulator). Moments later there are some again.
     */
    private suspend fun retrying(decode: suspend () -> Long): Long {
        repeat(RETRIES) {
            try {
                return decode()
            } catch (e: MediaCodec.CodecException) {
                Log.w(TAG, "a decoder of ${source.name} failed, trying again: ${e.diagnosticInfo}")
                delay(RETRY_AFTER_MS)
            }
        }
        return decode()
    }

    private fun doneFile(k: Int) = File(dir, "${join.seg(k).name}$DONE")

    /** The first presentation time of a segment finished by an earlier run with the same stamp, else null. */
    private fun done(k: Int): Long? {
        val f = doneFile(k)
        if (!f.isFile || !join.seg(k).isFile) return null
        val text = f.readText()
        return text.removePrefix("$stamp|").takeIf { it != text }?.toLongOrNull()
    }

    private suspend fun decode(k: Int): Long {
        doneFile(k).delete()
        val s = plan[k]
        val decoder = PlatformDecoder(source, resume = null, onProgress = { report(k, it) }, s.fromUs, s.untilUs)
        BufferedOutputStream(FileOutputStream(join.seg(k)), OUT_BUFFER).use { decoder.decodeTo(it) }
        report(k, 1f)
        doneFile(k).writeText("$stamp|${decoder.firstPtsUs}")
        return decoder.firstPtsUs
    }

    @Synchronized
    private fun report(k: Int, f: Float) {
        progress[k] = f
        onProgress(progress.average().toFloat())
    }

    companion object {
        /** Four decoders: 95× real time; eight and sixteen add little (108×, 111×). */
        const val PARALLEL = 4

        /** For all episodes together: several downloads can finish, and be analysed, at the same time. */
        private val DECODERS = Semaphore(PARALLEL)
        private const val RETRIES = 2
        private const val RETRY_AFTER_MS = 2_000L
        private const val TAG = "ParallelDecode"
        const val SEG = ".seg"
        const val DONE = ".done"
        private const val OUT_BUFFER = 256 * 1024
    }
}

/**
 * Joins decoded segments (16-bit PCM files `<target>.seg<k>`) into [target]. Segment k continues the output where
 * its own audio matches the output's last loud second ([Resume.plan], [SpliceAligner]); with nothing loud enough
 * to align on, or no match, at the boundary by its first presentation time.
 */
internal class SegmentJoin(
    private val dir: File,
    private val target: File,
    private val segments: Segments,
    private val plan: List<Segment>,
) {
    fun seg(k: Int) = File(dir, "${target.name}${ParallelDecode.SEG}$k")

    /** Joins; [firstPts] are the segments' first presentation times (−1: unknown). Returns the samples. */
    fun join(firstPts: List<Long>): Long {
        val part = File(dir, target.name + JOINING)
        if (!seg(0).renameTo(part)) throw IOException("rename failed")
        var stored = part.length() / BYTES
        for (k in 1 until plan.size) {
            val next = seg(k)
            val samples = next.length() / BYTES
            val (at, from) = splice(part, stored, k, next, samples, firstPts[k])
            RandomAccessFile(part, "rw").use { it.setLength(at * BYTES) }
            append(part, next, from)
            stored = at + (samples - from)
        }
        if (!part.renameTo(target)) throw IOException("rename failed")
        return stored
    }

    /** (where the output is cut, where in segment [k] it continues), both in samples. */
    private fun splice(
        part: File,
        stored: Long,
        k: Int,
        next: File,
        samples: Long,
        firstPtsUs: Long,
    ): Pair<Long, Long> {
        // Where segment k's first sample lies in source time: its first output's timestamp, else where it seeked.
        val startUs = if (firstPtsUs >= 0) firstPtsUs else plan[k].fromUs
        val resume = Resume.plan(part, stored)
        if (resume != null) {
            val expected = resume.atSample - Resume.REF - startUs.toSamples()
            for (slack in SLACKS) {
                val from = (expected - slack).coerceIn(0, samples)
                val until = (expected + Resume.REF + slack).coerceIn(from, samples)
                val probe = FilePcmSource(next, samples).readSamples(from, until)
                SpliceAligner.find(resume.reference, probe)?.let { at ->
                    return resume.atSample to from + at + Resume.REF
                }
            }
        }
        val cut = minOf(stored, segments.boundaryUs(k).toSamples())
        Log.w(TAG, "segment $k of ${target.name} placed by its timestamp at ${cut / RATE} s")
        return cut to (cut - startUs.toSamples()).coerceIn(0, samples)
    }

    private fun append(part: File, next: File, fromSample: Long) {
        FileInputStream(next).use { input ->
            input.channel.position(fromSample * BYTES)
            FileOutputStream(part, true).use { out -> input.copyTo(out, OUT_BUFFER) }
        }
        next.delete()
    }

    private fun Long.toSamples() = (this * RATE / US_PER_S.toDouble()).roundToLong()

    private companion object {
        const val JOINING = ".joining"
        const val TAG = "PcmStore"
        const val BYTES = 2L
        const val RATE = MediaCodecPcmStore.SAMPLE_RATE.toLong()
        const val US_PER_S = 1_000_000L
        const val OUT_BUFFER = 256 * 1024

        /** Probe half-widths around the expected position: a seek is usually off by a frame, rarely by seconds. */
        val SLACKS = listOf(3L * RATE, 15L * RATE)
    }
}
