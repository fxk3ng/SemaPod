/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.feature.clips

import android.content.Context
import android.util.Log
import androidx.core.net.toUri
import app.semapod.feature.clips.audio.ByteSource
import app.semapod.feature.clips.audio.ClipStretch
import app.semapod.feature.clips.audio.EdgeFades
import app.semapod.feature.clips.audio.Id3
import app.semapod.feature.clips.audio.Mp3Cutter
import app.semapod.feature.clips.audio.OpusWriter
import app.semapod.feature.clips.audio.Pcm
import app.semapod.feature.clips.audio.PcmBatch
import app.semapod.feature.clips.audio.PcmDecoder
import app.semapod.feature.clips.audio.Resampler
import app.semapod.feature.clips.audio.WavWriter
import app.semapod.feature.clips.video.AudiogramScene
import app.semapod.feature.clips.video.AudiogramWriter
import app.semapod.sema.mp3.LameEncoder
import app.semapod.sema.mp3.Mp3FileWriter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.trySendBlocking
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.net.URI

/**
 * Makes the clip file (S5-14), on the phone, into the app's cache (`cache/clips`, shared through a FileProvider).
 * Clips older than a day are deleted on the next export; nothing else keeps them.
 */
class ClipExporter(private val context: Context) {
    /** What a clip says about itself, in its tags. */
    data class Meta(val title: String, val artist: String?, val album: String?, val comment: String, val url: String?)

    val directory: File get() = File(context.cacheDir, DIR)

    suspend fun export(
        localUri: String,
        cut: ClipCut,
        format: ClipFormat,
        name: String,
        meta: Meta,
        /** What a [ClipFormat.VIDEO] shows. */
        scene: AudiogramScene? = null,
        onProgress: (Float) -> Unit = {},
    ): File = withContext(Dispatchers.IO) {
        require(format != ClipFormat.TEXT) { "text is shared as text" }
        require(format != ClipFormat.VIDEO || scene != null) { "a video needs a scene" }
        val dir = directory.apply { mkdirs() }
        dir.listFiles()?.filter { System.currentTimeMillis() - it.lastModified() > MAX_AGE_MS }?.forEach { it.delete() }
        val out = File(dir, name)
        val started = System.nanoTime()
        try {
            when (format) {
                // S5-21: an MP3 episode cut as it is keeps its frames; anything else is encoded with LAME.
                ClipFormat.MP3 -> if (!cut.untouched || !copyMp3(localUri, cut.kept.single(), meta, out)) {
                    reencode(localUri, cut, format, meta, out, scene, onProgress)
                }

                ClipFormat.WAV, ClipFormat.OPUS, ClipFormat.VIDEO ->
                    reencode(localUri, cut, format, meta, out, scene, onProgress)

                ClipFormat.TEXT -> Unit
            }
        } catch (e: IOException) {
            out.delete()
            throw e
        } catch (e: IllegalStateException) {
            // MediaCodec reports most of its failures this way.
            out.delete()
            throw IOException("couldn't make the clip: ${e.message}", e)
        }
        onProgress(1f)
        Log.i(TAG, "${format.name} of ${cut.lengthMs} ms made in ${(System.nanoTime() - started) / NS_PER_MS} ms")
        out
    }

    /** Whether [localUri] can be cut as MP3 (frames copied): only an MP3 file can. */
    suspend fun canCopyMp3(localUri: String): Boolean = withContext(Dispatchers.IO) {
        runCatching {
            FileSource(file(localUri)).use { Mp3Cutter.plan(it, ClipRange(0, 1)) != null }
        }.getOrDefault(false)
    }

    /** Copies the MP3 frames of [range]; false when the episode isn't MP3. */
    private fun copyMp3(localUri: String, range: ClipRange, meta: Meta, out: File): Boolean =
        FileSource(file(localUri)).use { src ->
            val plan = Mp3Cutter.plan(src, range) ?: return@use false
            out.outputStream().buffered().use { Mp3Cutter.write(src, plan, id3(meta), it) }
            true
        }

    private fun id3(meta: Meta) = Id3.v23(meta.title, meta.artist, meta.album, meta.comment, meta.url)

    /**
     * Decodes the stretches to keep and writes them again, joined, with the cut's sound and fades.
     * Decoded PCM goes on in pieces of [BATCH_MS] (S5-14a): one codec round trip per MP3 frame made Opus several
     * times slower than its stages. Decoding runs on its own thread, so decoder and encoder work at the same time.
     */
    private suspend fun reencode(
        localUri: String,
        cut: ClipCut,
        format: ClipFormat,
        meta: Meta,
        out: File,
        scene: AudiogramScene?,
        onProgress: (Float) -> Unit,
    ) = coroutineScope {
        val pieces = Channel<Piece>(PIECES_AHEAD)
        launch(Dispatchers.IO) {
            PcmDecoder(context, localUri.toUri()).use { dec ->
                val batch = PcmBatch((dec.sampleRate * dec.channels * BATCH_MS / MS_PER_S).toInt()) {
                    pieces.trySendBlocking(Piece(it, dec.sampleRate, dec.channels)).getOrThrow()
                }
                val kept = cut.kept
                kept.forEachIndexed { i, piece ->
                    var stretch: ClipStretch? = null
                    dec.read(piece.startMs * US_PER_MS, piece.endMs * US_PER_MS) { pcm, n ->
                        // The decoder knows its rate for certain with the first samples.
                        val s = stretch ?: ClipStretch(
                            piece,
                            dec.sampleRate,
                            dec.channels,
                            cut.sound,
                            joinsBefore = i > 0,
                            joinsAfter = i < kept.lastIndex,
                        ).also { stretch = it }
                        batch.add(s.process(pcm, n))
                    }
                    stretch?.let { batch.add(it.finish()) }
                }
                batch.flush()
            }
            pieces.close()
        }
        var sink: Sink? = null
        try {
            var done = 0L
            for (p in pieces) {
                val s = sink ?: open(format, out, p, cut, meta, scene).also { sink = it }
                s.write(p.pcm)
                done += p.pcm.size / p.channels
                onProgress(done.toFloat() / frames(cut, p.rate) * s.share)
            }
            val s = sink ?: throw IOException("nothing decoded")
            s.finish {
                ensureActive()
                onProgress(s.share + it * (1 - s.share))
            }
        } finally {
            sink?.close()
        }
    }

    /** Decoded PCM with its rate and channels (both known only once the decoder has said). */
    private class Piece(val pcm: ShortArray, val rate: Int, val channels: Int)

    private fun open(format: ClipFormat, out: File, p: Piece, cut: ClipCut, meta: Meta, scene: AudiogramScene?): Sink {
        val fades = cut.fades
        return when (format) {
            ClipFormat.WAV -> WavSink(out, p.rate, p.channels, frames(cut, p.rate), meta, fades)
            ClipFormat.MP3 -> Mp3Sink(out, p.rate, p.channels, frames(cut, p.rate), id3(meta), fades)
            ClipFormat.VIDEO -> VideoSink(out, p.rate, p.channels, frames(cut, p.rate), fades, scene!!)
            else -> OpusSink(out, p.rate, p.channels, frames(cut, OpusWriter.RATE), fades)
        }
    }

    /** Where decoded PCM pieces go. */
    private interface Sink : AutoCloseable {
        fun write(pcm: ShortArray)

        /** How much of the work is done when everything was written; the rest is [finish]'s. */
        val share: Float get() = 1f

        /** Writes what is held back; [close] follows. */
        fun finish(onProgress: (Float) -> Unit) = Unit
    }

    private class WavSink(out: File, rate: Int, channels: Int, frames: Long, meta: Meta, fades: ClipFades) : Sink {
        private val info = mapOf(
            "INAM" to meta.title,
            "IART" to meta.artist.orEmpty(),
            "IPRD" to meta.album.orEmpty(),
            "ICMT" to meta.comment,
        )
        private val writer = WavWriter(out, rate, channels, info)
        private val edges = EdgeFades(rate, channels, frames, fades.inMs, fades.outMs)

        override fun write(pcm: ShortArray) {
            val x = Pcm.toFloat(pcm)
            edges.apply(x)
            writer.write(Pcm.toShort(x))
        }

        override fun close() = writer.close()
    }

    private class OpusSink(out: File, rate: Int, private val channels: Int, frames: Long, fades: ClipFades) :
        Sink {
        private val writer = OpusWriter(out, channels)
        private val resampler = Resampler(rate, OpusWriter.RATE, writer.channels)
        private val edges = EdgeFades(OpusWriter.RATE, writer.channels, frames, fades.inMs, fades.outMs)

        override fun write(pcm: ShortArray) =
            put(resampler.process(downmix(Pcm.toFloat(pcm), channels, writer.channels)))

        override fun finish(onProgress: (Float) -> Unit) = put(resampler.flush())

        private fun put(y: FloatArray) {
            edges.apply(y)
            writer.write(Pcm.toShort(y))
        }

        override fun close() = writer.close()
    }

    /** S5-21: LAME at the episode's rate, mono or (down to) stereo, at [Mp3Clips.bps]. */
    private class Mp3Sink(
        out: File,
        rate: Int,
        private val channels: Int,
        frames: Long,
        id3: ByteArray,
        fades: ClipFades,
    ) : Sink {
        private val to = channels.coerceAtMost(2)
        private val writer =
            Mp3FileWriter(out, id3, LameEncoder(rate, to, (Mp3Clips.bps(to) / BPS_PER_KBPS).toInt()))
        private val edges = EdgeFades(rate, to, frames, fades.inMs, fades.outMs)
        private var finished = false

        override fun write(pcm: ShortArray) {
            val x = downmix(Pcm.toFloat(pcm), channels, to)
            edges.apply(x)
            writer.write(Pcm.toShort(x))
        }

        override fun finish(onProgress: (Float) -> Unit) {
            finished = true
            writer.close(abandon = false)
        }

        override fun close() = writer.close(abandon = !finished)
    }

    /** S4-04: an audiogram; its pictures are made once all the sound is there. */
    private class VideoSink(
        out: File,
        rate: Int,
        private val channels: Int,
        frames: Long,
        fades: ClipFades,
        scene: AudiogramScene,
    ) : Sink {
        private val to = channels.coerceAtMost(2)
        private val writer = AudiogramWriter(out, rate, to, frames, scene)
        private val edges = EdgeFades(rate, to, frames, fades.inMs, fades.outMs)
        override val share = DECODE_SHARE

        override fun write(pcm: ShortArray) {
            val x = downmix(Pcm.toFloat(pcm), channels, to)
            edges.apply(x)
            writer.write(Pcm.toShort(x))
        }

        override fun finish(onProgress: (Float) -> Unit) = writer.render(onProgress)

        override fun close() = writer.close()
    }

    private fun frames(cut: ClipCut, rate: Int) = cut.lengthMs * rate / MS_PER_S

    private fun file(localUri: String) = File(URI(localUri))

    /** A file read by position, for the MP3 cutter. */
    private class FileSource(file: File) :
        ByteSource,
        AutoCloseable {
        private val raf = RandomAccessFile(file, "r")
        override val size: Long = raf.length()

        override fun read(position: Long, into: ByteArray, offset: Int, length: Int): Int {
            raf.seek(position)
            return raf.read(into, offset, length)
        }

        override fun close() = raf.close()
    }

    companion object {
        const val DIR = "clips"
        private const val MAX_AGE_MS = 24 * 60 * 60 * 1_000L
        private const val US_PER_MS = 1_000L
        private const val MS_PER_S = 1_000L
        private const val BATCH_MS = 500L
        private const val TAG = "Clips"
        private const val NS_PER_MS = 1_000_000L
        private const val PIECES_AHEAD = 4

        /** Decoding is quick beside drawing and encoding a video. */
        private const val DECODE_SHARE = 0.1f
        private const val BPS_PER_KBPS = 1_000L

        /** [channels] interleaved down to [to] channels: the mean, so a centred voice keeps its level. */
        private fun downmix(x: FloatArray, channels: Int, to: Int): FloatArray {
            if (channels == to) return x
            val frames = x.size / channels
            return FloatArray(frames * to) { i ->
                val f = i / to
                var s = 0f
                for (c in 0 until channels) s += x[f * channels + c]
                s / channels
            }
        }
    }
}
