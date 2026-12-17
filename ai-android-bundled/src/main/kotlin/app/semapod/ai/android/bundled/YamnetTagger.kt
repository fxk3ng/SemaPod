/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.ai.android.bundled

import android.app.ActivityManager
import android.content.Context
import app.semapod.ai.api.AudioFrame
import app.semapod.ai.api.AudioTagger
import app.semapod.ai.api.LanguageTag
import app.semapod.ai.api.PcmSource
import app.semapod.ai.api.ProviderTier
import app.semapod.ai.api.Support
import app.semapod.ai.api.TimeRange
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.tensorflow.lite.Interpreter
import java.io.FileInputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel
import java.util.concurrent.atomic.AtomicInteger

/**
 * YAMNet (AudioSet's 521 classes; Apache-2.0, the MediaPipe build, bundled in assets) on LiteRT's CPU
 * path (XNNPACK). One frame is [WINDOW] samples at 16 kHz (0.975 s); frames start every [HOP] samples (0.48 s), as
 * in YAMNet's own framing. Speech is class [SPEECH]; music is the largest of [MUSIC] (music, background music,
 * theme music, jingle). S3-01f, ADR-019.
 *
 * [threads]: interpreters to run side by side (one thread each); null = by the process' state (S5-13).
 */
class YamnetTagger(private val context: Context, private val threads: Int? = null) : AudioTagger {
    override val id = "yamnet-cpu"
    override val tier = ProviderTier.BUNDLED_CPU
    override val hopMs = HOP * MS_PER_S / RATE
    override val frameMs = WINDOW * MS_PER_S / RATE

    override suspend fun supports(lang: LanguageTag?) = Support.FULL

    override suspend fun tag(audio: PcmSource, onProgress: (Float) -> Unit): List<AudioFrame> = coroutineScope {
        require(audio.sampleRate == RATE) { "YAMNet needs $RATE Hz, got ${audio.sampleRate}" }
        val samples = audio.durationMs * RATE / MS_PER_S
        val count = if (samples < WINDOW) 0 else ((samples - WINDOW) / HOP + 1).toInt()
        // S5-13: several single-threaded interpreters on separate stretches, not one multi-threaded one. YAMNet is
        // too small for intra-op threads to pay (Mac, LiteRT 2 threads 6.1 ms/frame, 1 thread 5.2 ms); two
        // interpreters side by side made 2.4 ms/frame on the same two cores. Frames are independent: same result.
        val workers = (threads ?: workersNow()).coerceIn(1, maxOf(1, count / PIECE_FRAMES))
        val per = (count + workers - 1) / maxOf(workers, 1)
        val done = AtomicInteger()
        val report = { n: Int -> synchronized(done) { onProgress(done.addAndGet(n).toFloat() / count) } }
        (0 until workers).map { w ->
            async(Dispatchers.Default) { frames(audio, w * per, minOf(count, (w + 1) * per), report) }
        }.awaitAll().flatten()
    }

    /** Frames [from] until [until], with an interpreter of its own on one thread. */
    private suspend fun frames(audio: PcmSource, from: Int, until: Int, report: (Int) -> Unit): List<AudioFrame> {
        val frames = ArrayList<AudioFrame>(maxOf(0, until - from))
        if (from >= until) return frames
        Interpreter(model(), Interpreter.Options().setNumThreads(1)).use { net ->
            val input = FloatArray(WINDOW.toInt())
            val scores = arrayOf(FloatArray(CLASSES))
            var k = from
            while (k < until) {
                currentCoroutineContext().ensureActive()
                val n = minOf(PIECE_FRAMES, until - k)
                val x = audio.read(TimeRange(ms(k * HOP), ms((k + n - 1) * HOP + WINDOW)))
                for (j in 0 until n) {
                    val at = (j * HOP).toInt()
                    input.fill(0f)
                    x.copyInto(input, 0, at, minOf(x.size, at + WINDOW.toInt()).coerceAtLeast(at))
                    net.run(input, scores)
                    val s = scores[0]
                    frames += AudioFrame(ms((k + j) * HOP), s[SPEECH], MUSIC.maxOf { s[it] })
                }
                k += n
                report(n)
            }
        }
        return frames
    }

    /** Memory-mapped when the asset is stored uncompressed, else copied into a direct buffer. */
    private fun model(): ByteBuffer = try {
        context.assets.openFd(ASSET).use { fd ->
            FileInputStream(fd.fileDescriptor).channel.use {
                it.map(FileChannel.MapMode.READ_ONLY, fd.startOffset, fd.declaredLength)
            }
        }
    } catch (
        @Suppress("SwallowedException") e: IOException, // compressed asset: openFd refuses it
    ) {
        val bytes = context.assets.open(ASSET).use { it.readBytes() }
        ByteBuffer.allocateDirect(bytes.size).order(ByteOrder.nativeOrder()).put(bytes).apply { rewind() }
    }

    private fun ms(sample: Long) = sample * MS_PER_S / RATE

    /**
     * S5-13: [FOREGROUND_WORKERS] while the process runs a foreground service or is in front (the analysis'
     * mediaProcessing service: the big cores are ours); [WORKERS] in the background, where Android keeps the
     * process on the little cores and more only compete with the decoder.
     */
    private fun workersNow(): Int {
        val me = ActivityManager.RunningAppProcessInfo().also(ActivityManager::getMyMemoryState)
        val front = me.importance <= ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND_SERVICE
        return workersFor(front, Runtime.getRuntime().availableProcessors())
    }

    companion object {
        const val ASSET = "models/yamnet.tflite"
        const val RATE = 16_000
        const val WINDOW = 15_600L
        const val HOP = 7_680L
        const val CLASSES = 521
        const val SPEECH = 0
        val MUSIC = intArrayOf(132, 262, 263, 264)

        /** Two: analysis runs on the little cores in the background (cpuset 0–2), next to the decoder. */
        const val WORKERS = 2
        const val FOREGROUND_WORKERS = 4

        /** Interpreters (one thread each): more in the foreground, never more than half the cores. */
        fun workersFor(foreground: Boolean, cores: Int): Int =
            (if (foreground) FOREGROUND_WORKERS else WORKERS).coerceAtMost((cores / 2).coerceAtLeast(1))

        /** Frames per read: one minute of audio. */
        const val PIECE_FRAMES = 125
        private const val MS_PER_S = 1_000L
    }
}
