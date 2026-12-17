/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.debug

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.util.Log
import app.semapod.sema.analysis.audio.FilePcmSource
import app.semapod.sema.analysis.audio.MediaCodecPcmStore
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer

/**
 * Debug builds only: raw MediaCodec decode throughput of a downloaded episode, by loop style (decode speed
 * investigation, 2026-12-07). Decodes [from, from + seconds) of `files/downloads/<episode>.*` and discards the PCM.
 * `adb shell am broadcast -n app.semapod/.debug.DebugDecodeBenchReceiver --el episode 29347 --el seconds 600
 *  --es modes sync10,sync0,async,par4`; results in logcat (tag SemaPodDebug).
 */
class DebugDecodeBenchReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val id = intent.getLongExtra("episode", -1)
        val seconds = intent.getLongExtra("seconds", DEFAULT_S)
        val modes = intent.getStringExtra("modes").orEmpty().ifEmpty { "sync10,sync0,async,par4" }.split(',')
        val file = File(context.filesDir, "downloads").listFiles()?.firstOrNull { it.name.startsWith("$id.") }
        if (file == null) {
            Log.w(TAG, "bench: no download for $id")
            return
        }
        val pending = goAsync()
        CoroutineScope(SupervisorJob() + Dispatchers.Default).launch {
            try {
                modes.forEach { mode ->
                    val t0 = SystemClock.elapsedRealtime()
                    val frames = when (mode) {
                        "store" -> store(context, id, file)
                        "sync10" -> sync(file, 0, seconds * US, TIMEOUT_US)
                        "sync0" -> sync(file, 0, seconds * US, 0)
                        "async" -> async(file, 0, seconds * US)
                        else -> parallel(file, seconds * US, mode.removePrefix("par").toInt())
                    }
                    val ms = SystemClock.elapsedRealtime() - t0
                    Log.i(TAG, "bench $id $mode: ${seconds}s audio in $ms ms = ${seconds * MS / ms}x ($frames out)")
                }
            } catch (e: IOException) {
                Log.e(TAG, "bench failed", e)
            } catch (e: IllegalStateException) { // MediaCodec.CodecException included
                Log.e(TAG, "bench failed", e)
            } finally {
                pending.finish()
            }
        }
    }

    /**
     * The real store (parallel segments) into a scratch directory, compared with the episode's stored PCM from the
     * sequential decoder: dither differs by an LSB or two; a timing error shows as large differences.
     */
    private suspend fun store(context: Context, id: Long, file: File): Int {
        val scratch = File(context.cacheDir, "bench-pcm").apply { deleteRecursively() }
        val t0 = SystemClock.elapsedRealtime()
        val pcm = MediaCodecPcmStore(scratch) { file }.open(id) as FilePcmSource
        Log.i(TAG, "bench $id store: ${pcm.durationMs / MS} s decoded in ${SystemClock.elapsedRealtime() - t0} ms")
        val ref = File(context.filesDir, "analysis-pcm/$id.pcm16")
        if (ref.isFile) {
            val a = FilePcmSource(ref, ref.length() / 2)
            val n = minOf(ref.length() / 2, File(scratch, "$id.pcm16").length() / 2)
            Log.i(TAG, "bench $id compare: samples ${ref.length() / 2} vs ${File(scratch, "$id.pcm16").length() / 2}")
            var big = 0L
            var maxDiff = 0f
            var at = 0L
            while (at < n) {
                val until = minOf(n, at + CHUNK)
                val x = a.readSamples(at, until)
                val y = pcm.readSamples(at, until)
                for (i in x.indices) {
                    val d = kotlin.math.abs(x[i] - y[i])
                    if (d > maxDiff) maxDiff = d
                    if (d > BIG) big++
                }
                at = until
            }
            Log.i(TAG, "bench $id compare: max diff ${maxDiff * FULL} LSB, $big samples over ${BIG * FULL} LSB")
        }
        scratch.deleteRecursively()
        return 0
    }

    private fun open(file: File, fromUs: Long): Pair<MediaExtractor, MediaCodec> {
        val ex = MediaExtractor().apply { setDataSource(file.path) }
        val track = (0 until ex.trackCount).first {
            ex.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
        }
        ex.selectTrack(track)
        if (fromUs > 0) ex.seekTo(fromUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
        val format = ex.getTrackFormat(track)
        val codec = MediaCodec.createDecoderByType(checkNotNull(format.getString(MediaFormat.KEY_MIME)))
        Log.i(TAG, "bench codec ${codec.name} $format")
        codec.configure(format, null, null, 0)
        return ex to codec
    }

    private fun sink(buf: ByteBuffer, scratch: ByteArray) {
        buf.get(scratch, 0, minOf(scratch.size, buf.remaining()))
    }

    /** The current loop: fill every free input, then wait up to [waitUs] for one output. */
    private fun sync(file: File, fromUs: Long, untilUs: Long, waitUs: Long): Int {
        val (ex, codec) = open(file, fromUs)
        codec.start()
        val info = MediaCodec.BufferInfo()
        val scratch = ByteArray(SCRATCH)
        var inputDone = false
        var outs = 0
        try {
            while (true) {
                while (!inputDone) {
                    val i = codec.dequeueInputBuffer(0)
                    if (i < 0) break
                    val n = ex.readSampleData(checkNotNull(codec.getInputBuffer(i)), 0)
                    if (n < 0 || ex.sampleTime >= untilUs) {
                        codec.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                        inputDone = true
                    } else {
                        codec.queueInputBuffer(i, 0, n, ex.sampleTime, 0)
                        ex.advance()
                    }
                }
                val o = codec.dequeueOutputBuffer(info, waitUs)
                if (o >= 0) {
                    codec.getOutputBuffer(o)?.let { sink(it, scratch) }
                    codec.releaseOutputBuffer(o, false)
                    outs++
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return outs
                }
            }
        } finally {
            codec.stop()
            codec.release()
            ex.release()
        }
    }

    /** Callback mode on its own looper thread. */
    private fun async(file: File, fromUs: Long, untilUs: Long): Int {
        val (ex, codec) = open(file, fromUs)
        val thread = HandlerThread("bench-codec").apply { start() }
        val done = CompletableDeferred<Int>()
        val scratch = ByteArray(SCRATCH)
        var outs = 0
        var inputDone = false
        codec.setCallback(
            object : MediaCodec.Callback() {
                override fun onInputBufferAvailable(c: MediaCodec, i: Int) {
                    if (inputDone) return
                    val n = ex.readSampleData(checkNotNull(c.getInputBuffer(i)), 0)
                    if (n < 0 || ex.sampleTime >= untilUs) {
                        c.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                        inputDone = true
                    } else {
                        c.queueInputBuffer(i, 0, n, ex.sampleTime, 0)
                        ex.advance()
                    }
                }

                override fun onOutputBufferAvailable(c: MediaCodec, i: Int, info: MediaCodec.BufferInfo) {
                    c.getOutputBuffer(i)?.let { sink(it, scratch) }
                    c.releaseOutputBuffer(i, false)
                    outs++
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) done.complete(outs)
                }

                override fun onError(c: MediaCodec, e: MediaCodec.CodecException) {
                    done.completeExceptionally(e)
                }

                override fun onOutputFormatChanged(c: MediaCodec, format: MediaFormat) = Unit
            },
            Handler(thread.looper),
        )
        try {
            codec.start()
            return runBlocking { done.await() }
        } finally {
            codec.stop()
            codec.release()
            ex.release()
            thread.quitSafely()
        }
    }

    /** [n] async decoders, each on 1/n of the range. */
    private suspend fun parallel(file: File, untilUs: Long, n: Int): Int = CoroutineScope(Dispatchers.IO).run {
        val step = untilUs / n
        (0 until n).map { k -> async { async(file, k * step, (k + 1) * step) } }.awaitAll().sum()
    }

    private companion object {
        const val TAG = "SemaPodDebug"
        const val DEFAULT_S = 600L
        const val US = 1_000_000L
        const val MS = 1_000L
        const val TIMEOUT_US = 10_000L
        const val SCRATCH = 64 * 1024
        const val CHUNK = 1_600_000L
        const val BIG = 8f / 32_768f
        const val FULL = 32_768f
    }
}
