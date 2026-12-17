/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.analysis.audio

import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.util.Log
import app.semapod.ai.api.PcmSource
import app.semapod.ai.api.TimeRange
import app.semapod.sema.core.audio.Ditherer
import app.semapod.sema.core.audio.Downmix
import app.semapod.sema.core.audio.Resampler
import app.semapod.sema.core.pipeline.PipelinePaused
import app.semapod.sema.core.pipeline.stages.DecodeStage
import app.semapod.sema.core.pipeline.stages.PcmStore
import app.semapod.sema.core.pipeline.stages.PcmUntil
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.ConcurrentHashMap

/**
 * Decoded analysis audio on disk (PLAN S2-04 stage 1): the downloaded episode decoded by the platform codecs,
 * downmixed to mono, resampled to 16 kHz ([Resampler]: zero group delay, so timestamps match the episode) and
 * stored as dithered 16-bit little-endian PCM, ≈ 115 MB per hour. Files live in app-private storage (not the
 * cache, which the OS may clear mid-analysis) and are deleted by [release] when an analysis completes.
 */
class MediaCodecPcmStore(
    private val dir: File,
    private val known: KnownAudio = KnownAudio.NONE,
    audioFile: suspend (Long) -> File?,
) : PcmStore {
    private val audio = SourceAudio(known, audioFile)
    private val files = PcmFiles(dir)
    override val decoderId = DECODER_ID

    /**
     * One lock per episode: a decode holds its episode's lock for minutes, and another episode's analysis must not
     * wait for it (2026-12-07: a continuation of 23991's ASR waited on 38420's decode).
     */
    private val locks = ConcurrentHashMap<Long, Mutex>()

    private fun lock(episodeId: Long) = locks.computeIfAbsent(episodeId) { Mutex() }

    override suspend fun fingerprint(episodeId: Long): String? = audio.stamp(episodeId, audio.file(episodeId))

    override suspend fun sourceBytes(episodeId: Long): Long? = audio.file(episodeId)?.length()

    override suspend fun hasAudio(episodeId: Long): Boolean =
        audio.file(episodeId) != null || decoded(episodeId, known.get(episodeId)) != null

    /** The samples of the finished decode of the audio [fp], if it is still here. */
    private fun decoded(episodeId: Long, fp: String?): Long? = files.meta(episodeId).takeIf { it.isFile }
        ?.readText()?.split(' ')
        ?.takeIf { it.size == META_FIELDS && it[1] == fp && it[2] == decoderId && files.pcm(episodeId).isFile }
        ?.get(0)?.toLongOrNull()

    override suspend fun open(episodeId: Long): PcmSource = open(episodeId) {}

    override suspend fun open(episodeId: Long, onDecode: (Float) -> Unit): PcmSource = lock(episodeId).withLock {
        val source = audio.file(episodeId)
        val fp = audio.stamp(episodeId, source)
        val pcm = files.pcm(episodeId)
        val count = decoded(episodeId, fp) ?: withContext(Dispatchers.IO) {
            if (source == null || fp == null) throw PipelinePaused(DecodeStage.NO_AUDIO)
            decode(source, pcm, fp, onDecode).also { files.meta(episodeId).writeText("$it $fp $decoderId") }
        }
        if (fp != null && known.get(episodeId) != fp) known.put(episodeId, fp)
        FilePcmSource(pcm, count)
    }

    /**
     * S3-01j: the first [untilMs], decoded on its own when the episode will be decoded in parallel segments: then it
     * is exactly segment 0 ([HEAD_PIECE_US] pieces, four at once, about 6 s for ten minutes) and the full decode
     * picks it up. Otherwise (decoded already, or short) the whole episode, cut. What is returned is a copy (19 MB):
     * the full decode may start, and take segment 0, while the head is still being read (S5-42).
     */
    override suspend fun head(episodeId: Long, untilMs: Long, onDecode: (Float) -> Unit): PcmSource {
        val source = audio.file(episodeId) ?: return PcmUntil(open(episodeId, onDecode), untilMs)
        val stamp = "${audio.stamp(episodeId, source)} $decoderId"
        return headCopy(episodeId, stamp) ?: newHead(episodeId, untilMs, source, stamp, onDecode)
    }

    private suspend fun newHead(
        episodeId: Long,
        untilMs: Long,
        source: File,
        stamp: String,
        onDecode: (Float) -> Unit,
    ): PcmSource {
        val plan = Segments().plan(durationUs(source))
        val first = plan.first()
        if (plan.size == 1 || files.meta(episodeId).isFile || first.untilUs != untilMs * US_PER_MS) {
            return PcmUntil(open(episodeId, onDecode), untilMs)
        }
        return lock(episodeId).withLock {
            val seg = File(dir, files.pcm(episodeId).name + ParallelDecode.SEG + 0)
            val done = File(seg.path + ParallelDecode.DONE)
            if (!(done.isFile && seg.isFile && done.readText().startsWith("$stamp|"))) {
                withContext(Dispatchers.IO) {
                    dir.mkdirs()
                    done.delete()
                    val pieces = Segments(HEAD_PIECE_US)
                    ParallelDecode(dir, source, seg, stamp, pieces, pieces.plan(first.untilUs, first.untilUs), onDecode)
                        .run()
                    done.writeText("$stamp|0")
                }
            }
            withContext(Dispatchers.IO) {
                files.headMeta(episodeId).delete() // a kill while copying must not leave a stamp on half a copy
                seg.copyTo(files.head(episodeId), overwrite = true)
                files.headMeta(episodeId).writeText(stamp)
            }
            checkNotNull(headCopy(episodeId, stamp))
        }
    }

    private suspend fun headCopy(episodeId: Long, stamp: String): FilePcmSource? = withContext(Dispatchers.IO) {
        val copy = files.head(episodeId)
        val meta = files.headMeta(episodeId)
        if (copy.isFile && meta.isFile && meta.readText() == stamp) FilePcmSource(copy, copy.length() / 2) else null
    }

    override suspend fun release(episodeId: Long) {
        lock(episodeId).withLock {
            files.all(episodeId).forEach { it.delete() }
        }
    }

    /**
     * Decodes [source] into [target]; returns samples. The output grows in a `.part` file that survives a stop
     * (the 10-minute job limit stops long decodes, S2-04d): the next run seeks back, finds where its output
     * matches the stored tail ([SpliceAligner]) and appends from there. A part from another file or decoder is
     * discarded; one that can't be aligned (silence at the cut) starts over.
     */
    private suspend fun decode(source: File, target: File, fp: String, onDecode: (Float) -> Unit): Long {
        dir.mkdirs()
        dir.listFiles { f -> f.name.endsWith(".tmp") || f.isStalePart() }?.forEach { it.delete() }
        val segments = Segments()
        val plan = segments.plan(durationUs(source))
        if (plan.size > 1) {
            return ParallelDecode(dir, source, target, "$fp $decoderId", segments, plan, onDecode).run()
        }
        val part = File(dir, target.name + PART)
        val partMeta = File(dir, target.name + PART_META)
        val stamp = "$fp $decoderId"
        val stored = if (partMeta.isFile && partMeta.readText() == stamp && part.isFile) part.length() / 2 else 0L
        val resume = if (stored > 0) Resume.plan(part, stored) else null
        val count = try {
            decodeInto(source, part, partMeta, stamp, resume, onDecode)
        } catch (e: SpliceException) {
            Log.w(TAG, "can't resume the decode of ${source.name}, starting over", e)
            decodeInto(source, part, partMeta, stamp, resume = null, onDecode)
        }
        if (!part.renameTo(target)) throw IOException("rename failed")
        partMeta.delete()
        return count
    }

    private suspend fun decodeInto(
        source: File,
        part: File,
        partMeta: File,
        stamp: String,
        resume: Resume?,
        onDecode: (Float) -> Unit,
    ): Long {
        if (resume == null) {
            part.delete()
            partMeta.writeText(stamp)
        } else {
            RandomAccessFile(part, "rw").use { it.setLength(resume.atSample * 2) }
            Log.i(TAG, "resuming the decode of ${source.name} at ${resume.atSample / SAMPLE_RATE} s")
        }
        return BufferedOutputStream(FileOutputStream(part, true), OUT_BUFFER).use { out ->
            PlatformDecoder(source, resume, onDecode).decodeTo(out)
        }
    }

    private fun File.isStalePart() = (
        name.endsWith(PART) || name.endsWith(PART_META) || name.contains(ParallelDecode.SEG) ||
            name.contains(PcmFiles.HEAD)
        ) &&
        System.currentTimeMillis() - lastModified() > STALE_MS

    private fun durationUs(source: File): Long {
        val extractor = MediaExtractor()
        return try {
            extractor.setDataSource(source.path)
            (0 until extractor.trackCount).map { extractor.getTrackFormat(it) }
                .firstOrNull { it.getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true }
                ?.takeIf { it.containsKey(MediaFormat.KEY_DURATION) }
                ?.getLong(MediaFormat.KEY_DURATION) ?: 0L
        } finally {
            extractor.release()
        }
    }

    companion object {
        const val SAMPLE_RATE = 16_000

        /** Decoder + resampler; v2: polyphase kernel (exact, not interpolated). */
        const val DECODER_ID = "mediacodec+sinc16k/v2"
        private const val OUT_BUFFER = 256 * 1024
        private const val META_FIELDS = 3 // samples, audio fingerprint, decoder id
        private const val TAG = "PcmStore"
        private const val US_PER_MS = 1_000L

        /** Head pieces: ten minutes in four. */
        private const val HEAD_PIECE_US = 150_000_000L
        private const val PART = ".part"
        private const val PART_META = ".part.meta"

        /** A part nobody resumed for a week (episode deleted, never analysed again) is removed. */
        private const val STALE_MS = 7L * 24 * 60 * 60 * 1_000
    }
}

/** Random access to the stored 16 kHz PCM. */
class FilePcmSource(private val file: File, private val samples: Long) : PcmSource {
    override val sampleRate = MediaCodecPcmStore.SAMPLE_RATE
    override val durationMs: Long = samples * MS_PER_S / sampleRate

    override suspend fun read(range: TimeRange): FloatArray = withContext(Dispatchers.IO) {
        readSamples(range.startMs * sampleRate / MS_PER_S, range.endMs * sampleRate / MS_PER_S)
    }

    /** Samples [from, until), blocking. */
    fun readSamples(from: Long, until: Long): FloatArray {
        val first = from.coerceIn(0, samples)
        val last = until.coerceIn(first, samples)
        val bytes = ByteArray(((last - first) * BYTES_PER_SAMPLE).toInt())
        RandomAccessFile(file, "r").use { f ->
            f.seek(first * BYTES_PER_SAMPLE)
            f.readFully(bytes)
        }
        val shorts = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
        return FloatArray(shorts.remaining()) { shorts.get(it) / FULL_SCALE }
    }

    private companion object {
        const val MS_PER_S = 1_000L
        const val BYTES_PER_SAMPLE = 2L
        const val FULL_SCALE = 32_768f
    }
}

/** The resumed output never matched the stored tail: decode from the start instead. */
internal class SpliceException(message: String) : IOException(message)

/**
 * Where a stopped decode continues: [atSample] (16 kHz) is the first sample to write; [reference] the stored
 * second before it, which the resumed output must contain ([SpliceAligner]).
 */
internal class Resume(val atSample: Long, val reference: FloatArray) {
    /** Source time to seek to: [LEAD_S] before the reference, so a seek error either way stays inside the probe. */
    val seekUs: Long get() = maxOf(0L, (atSample - REF) * US_PER_S / MediaCodecPcmStore.SAMPLE_RATE - LEAD_S * US_PER_S)

    companion object {
        const val REF = MediaCodecPcmStore.SAMPLE_RATE // 1 s
        const val LEAD_S = 3L
        const val PROBE = REF + 2 * LEAD_S.toInt() * MediaCodecPcmStore.SAMPLE_RATE
        private const val US_PER_S = 1_000_000L
        private const val MAX_STEPS_BACK = 30
        private const val TAIL_GUARD = 2 * MediaCodecPcmStore.SAMPLE_RATE

        /**
         * The splice point: up to [MAX_STEPS_BACK] seconds before the end of [part] (minus a guard for a tail
         * written while the process died), where the second before it is loud enough to align on.
         */
        fun plan(part: File, stored: Long): Resume? {
            val pcm = FilePcmSource(part, stored)
            val earliest = REF + LEAD_S * MediaCodecPcmStore.SAMPLE_RATE
            return (0 until MAX_STEPS_BACK).asSequence()
                .map { stored - TAIL_GUARD - it * REF.toLong() }
                .takeWhile { it >= earliest }
                .map { at -> Resume(at, pcm.readSamples(at - REF, at)) }
                .firstOrNull { SpliceAligner.rms(it.reference) >= SpliceAligner.MIN_RMS }
        }
    }
}

/**
 * MediaExtractor + MediaCodec decode loop. Handles 16-bit and float decoder output and a format change mid-stream
 * (the resampler is set up from the first real output format).
 */
internal class PlatformDecoder(
    private val source: File,
    private val resume: Resume?,
    private val onProgress: (Float) -> Unit,
    /** Without [resume]: decode from this source time (a parallel segment) until [untilUs]. */
    private val fromUs: Long = 0,
    private val untilUs: Long = Long.MAX_VALUE,
) {
    /** Presentation time of the first decoded output, −1 before it: the fallback placement of a segment. */
    var firstPtsUs = -1L
        private set

    private var durationUs = 0L
    private var reportedAt = 0L

    private val ditherer = Ditherer()
    private var resampler: Resampler? = null
    private var channels = 1
    private var floatPcm = false
    private var written = resume?.atSample ?: 0L

    /** While resuming: the output so far, until it holds [Resume.PROBE] samples to align on. */
    private var probe: FloatArray? = resume?.let { FloatArray(Resume.PROBE) }
    private var probed = 0

    suspend fun decodeTo(out: BufferedOutputStream): Long {
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            extractor.setDataSource(source.path)
            val track = (0 until extractor.trackCount).firstOrNull {
                extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
            } ?: throw IOException("no audio track in ${source.name}")
            extractor.selectTrack(track)
            resume?.let { extractor.seekTo(it.seekUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC) }
            if (resume == null && fromUs > 0) extractor.seekTo(fromUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
            val format = extractor.getTrackFormat(track)
            if (format.containsKey(MediaFormat.KEY_DURATION)) durationUs = format.getLong(MediaFormat.KEY_DURATION)
            val decoder = MediaCodec.createDecoderByType(checkNotNull(format.getString(MediaFormat.KEY_MIME)))
            codec = decoder
            decoder.configure(format, null, null, 0)
            decoder.start()
            adopt(format)
            pump(extractor, decoder, out)
            resampler?.flush()?.let { write(it, out) }
            if (probe != null) splice(out) // the file ended inside the probe
            return written
        } finally {
            runCatching { codec?.stop() }
            codec?.release()
            extractor.release()
        }
    }

    private suspend fun pump(extractor: MediaExtractor, codec: MediaCodec, out: BufferedOutputStream) {
        val info = MediaCodec.BufferInfo()
        var inputDone = false
        while (true) {
            currentCoroutineContext().ensureActive()
            // Fill every free input buffer without waiting, then wait only for output: waiting on a full input
            // queue for each compressed frame capped the decode at ~3× real time on the Pixel 10 Pro.
            while (!inputDone) {
                val free = codec.dequeueInputBuffer(0)
                if (free < 0) break
                inputDone = queue(extractor, codec, free)
            }
            val idx = codec.dequeueOutputBuffer(info, TIMEOUT_US)
            when {
                idx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> adopt(codec.outputFormat)

                idx >= 0 -> {
                    val buf = codec.getOutputBuffer(idx)
                    if (buf != null && info.size > 0) {
                        if (firstPtsUs < 0) firstPtsUs = info.presentationTimeUs
                        buf.position(info.offset).limit(info.offset + info.size)
                        consume(buf.slice().order(ByteOrder.nativeOrder()), out)
                    }
                    codec.releaseOutputBuffer(idx, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return
                }
            }
        }
    }

    /** Queues one compressed sample into input buffer [idx]; true once end of stream is queued. */
    private fun queue(extractor: MediaExtractor, codec: MediaCodec, idx: Int): Boolean {
        val buf = codec.getInputBuffer(idx) ?: return false
        val n = extractor.readSampleData(buf, 0)
        return if (n < 0 || extractor.sampleTime >= untilUs) {
            codec.queueInputBuffer(idx, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
            true
        } else {
            codec.queueInputBuffer(idx, 0, n, extractor.sampleTime, 0)
            report(extractor.sampleTime)
            extractor.advance()
            false
        }
    }

    /** Progress by the compressed stream's position, at most every [REPORT_MS]. */
    private fun report(timeUs: Long) {
        val now = android.os.SystemClock.elapsedRealtime()
        val end = minOf(durationUs, untilUs)
        if (end <= fromUs || now - reportedAt < REPORT_MS) return
        reportedAt = now
        onProgress(((timeUs - fromUs).toFloat() / (end - fromUs)).coerceIn(0f, 1f))
    }

    private fun adopt(format: MediaFormat) {
        if (format.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
            channels =
                format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
        }
        floatPcm = format.containsKey(MediaFormat.KEY_PCM_ENCODING) &&
            format.getInteger(MediaFormat.KEY_PCM_ENCODING) == AudioFormat.ENCODING_PCM_FLOAT
        if (resampler == null && format.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
            resampler = Resampler(format.getInteger(MediaFormat.KEY_SAMPLE_RATE), MediaCodecPcmStore.SAMPLE_RATE)
        }
    }

    private fun consume(buf: ByteBuffer, out: BufferedOutputStream) {
        // Bulk copies: an indexed get on a direct buffer is a JNI call per sample (2026-12-07 profile on the
        // Pixel: ~40 % of the decode thread in JNI trampolines).
        val interleaved = if (floatPcm) {
            val fb = buf.asFloatBuffer()
            FloatArray(fb.remaining()).also { fb.get(it) }
        } else {
            val sb = buf.asShortBuffer()
            val shorts = ShortArray(sb.remaining()).also { sb.get(it) }
            FloatArray(shorts.size) { shorts[it] / FULL_SCALE }
        }
        val whole = interleaved.size - interleaved.size % channels
        val mono = Downmix.toMono(if (whole == interleaved.size) interleaved else interleaved.copyOf(whole), channels)
        write(resampler?.process(mono) ?: return, out)
    }

    private fun write(samples: FloatArray, out: BufferedOutputStream) {
        val buffer = probe
        if (buffer != null) {
            val n = minOf(samples.size, buffer.size - probed)
            samples.copyInto(buffer, probed, 0, n)
            probed += n
            if (probed == buffer.size) splice(out)
            if (n < samples.size) write(samples.copyOfRange(n, samples.size), out)
            return
        }
        store(samples, out)
    }

    /** Aligns the probe on the stored reference and writes what follows the splice point. */
    private fun splice(out: BufferedOutputStream) {
        val r = resume ?: return
        val buffer = probe?.copyOf(probed) ?: return
        probe = null
        val at = SpliceAligner.find(r.reference, buffer)
            ?: throw SpliceException("resumed decode doesn't match the stored audio at ${r.atSample}")
        store(buffer.copyOfRange(at + r.reference.size, buffer.size), out)
    }

    private fun store(samples: FloatArray, out: BufferedOutputStream) {
        val pcm = ditherer.toPcm16(samples)
        val bytes = ByteBuffer.allocate(pcm.size * 2).order(ByteOrder.LITTLE_ENDIAN)
        bytes.asShortBuffer().put(pcm)
        out.write(bytes.array())
        written += pcm.size
    }

    private companion object {
        /** Short: a long wait for output while inputs could be refilled halved the throughput (bench, 2026-12-07). */
        const val TIMEOUT_US = 1_000L
        const val REPORT_MS = 2_000L
        const val FULL_SCALE = 32_768f
    }
}
