/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.ai.android.bundled.eval

import android.os.SystemClock
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.semapod.ai.android.bundled.LinkTuning
import app.semapod.ai.android.bundled.LocalSpeaker
import app.semapod.ai.android.bundled.SherpaDiarizer
import app.semapod.ai.api.DiarizationResult
import app.semapod.ai.api.PcmSource
import app.semapod.ai.api.SpeakerId
import app.semapod.ai.api.SpeakerTurn
import app.semapod.ai.api.TimeRange
import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * S3-03a (ADR-024): the chunked diarizer on AMI meetings (CC-BY-4.0, Mix-Headset, reference turns), against the
 * same models on the whole file. Not part of the gate: it runs only when the meetings were pushed into the test
 * app's `files/ami` (`<meeting>.wav` + `<meeting>.rttm`, see docs/test-corpus.md), and it only logs.
 */
@RunWith(AndroidJUnit4::class)
class DiarizerEvalTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val dir = File(context.filesDir, "ami")

    /** `-e ways "10 min,whole"`: only these ways (all when not given). */
    private val only = InstrumentationRegistry.getArguments().getString("ways")?.split(',')?.map { it.trim() }

    @Test
    fun chunkedAgainstWholeOnAmi() = runBlocking {
        val meetings = dir.listFiles { f -> f.name.endsWith(".wav") }.orEmpty().sortedBy { it.length() }
        assumeTrue("no meetings in $dir", meetings.isNotEmpty())
        for (wav in meetings) {
            val reference = Rttm.parse(File(dir, wav.nameWithoutExtension + ".rttm").readText())
            val audio = ArrayPcm(wav)
            val minutes = audio.durationMs / 60_000.0
            val ways = buildList {
                add("chunks 10 min" to SherpaDiarizer.CHUNK_MS)
                add("chunks 3 min" to 180_000L)
                if (minutes <= WHOLE_MAX_MIN) add("whole" to Long.MAX_VALUE / 2)
            }.filter { (name, _) -> only == null || only.any { name.contains(it) } }
            if (only == null || only.contains("sweep")) sweep(wav.nameWithoutExtension, reference, audio)
            for ((name, chunkMs) in ways) {
                val start = SystemClock.elapsedRealtime()
                val result = SherpaDiarizer(context, chunkMs = chunkMs).diarize(audio, emptyList())
                val s = (SystemClock.elapsedRealtime() - start) / 1_000.0
                val hyp = result.turns.map { Turn(it.range.startMs / 1e3, it.range.endMs / 1e3, it.speaker.value) }
                val der = DerResult.compute(reference, hyp)
                Log.i(
                    TAG,
                    (
                        "%s %.1f min, %s: DER %.3f (miss %.3f, FA %.3f, conf %.3f), speakers %d/%d, RTF %.3f, " +
                            "peak RSS so far %d MB"
                        ).format(
                        wav.nameWithoutExtension, minutes, name, der.der, der.missS / der.scoredS,
                        der.falseAlarmS / der.scoredS, der.confusionS / der.scoredS, der.hypSpeakers, der.refSpeakers,
                        s / (audio.durationMs / 1e3), peakRssMb(),
                    ),
                )
            }
        }
    }

    /**
     * One pass with the shipped pieces (kept in `<meeting>.pieces`, so a re-run only links), then the cross-piece
     * linking with several [LinkTuning]s: what each piece found and the DER each tuning gives.
     */
    private suspend fun sweep(name: String, reference: List<Turn>, audio: PcmSource) {
        val diarizer = SherpaDiarizer(context)
        val cache = File(dir, "$name.pieces")
        val pieces = if (cache.exists()) {
            read(cache)
        } else {
            diarizer.pieces(audio, emptyList()).also { write(it, cache) }
        }
        val perPiece = pieces.locals.groupBy { it.chunk }.toSortedMap().values
            .joinToString(" | ") { p -> p.joinToString(",") { "${it.speechMs / 1_000}s" } }
        Log.i(TAG, "$name pieces: $perPiece")
        val within = pieces.locals.indices.flatMap { a ->
            (a + 1 until pieces.locals.size).filter { pieces.locals[it].chunk == pieces.locals[a].chunk }
                .map { b -> cos(pieces.locals[a].embedding, pieces.locals[b].embedding) }
        }.sortedDescending()
        Log.i(TAG, "$name within-piece similarities: ${within.joinToString(",") { "%.2f".format(it) }}")
        for (same in listOf(2f, 0.8f, 0.75f, 0.7f)) {
            for (minOwn in listOf(0L, 15_000L)) {
                for (t in listOf(0.5f)) {
                    val tuning = LinkTuning(minSimilarity = t, sameVoice = same, minOwnMs = minOwn)
                    val der = score(reference, diarizer.linked(pieces, null, tuning))
                    Log.i(
                        TAG,
                        "%s same %.1f, own %d s, link %.1f: DER %.3f (conf %.3f), speakers %d/%d".format(
                            name,
                            same,
                            minOwn / 1_000,
                            t,
                            der.der,
                            der.confusionS / der.scoredS,
                            der.hypSpeakers,
                            der.refSpeakers,
                        ),
                    )
                }
            }
        }
    }

    private fun score(reference: List<Turn>, result: DiarizationResult) = DerResult.compute(
        reference,
        result.turns.map { Turn(it.range.startMs / 1e3, it.range.endMs / 1e3, it.speaker.value) },
    )

    private fun cos(a: FloatArray, b: FloatArray) = a.indices.sumOf { (a[it] * b[it]).toDouble() }

    private fun write(p: SherpaDiarizer.Pieces, file: File) = file.printWriter().use { out ->
        p.locals.forEach { out.println("L ${it.chunk} ${it.label} ${it.speechMs} ${it.embedding.joinToString(",")}") }
        p.turns.forEach { (l, t) -> out.println("T $l ${t.range.startMs} ${t.range.endMs}") }
    }

    private fun read(file: File): SherpaDiarizer.Pieces {
        val locals = mutableListOf<LocalSpeaker>()
        val turns = mutableListOf<Pair<Int, SpeakerTurn>>()
        file.forEachLine { line ->
            val f = line.split(' ')
            when (f[0]) {
                "L" ->
                    locals +=
                        LocalSpeaker(
                            f[1].toInt(),
                            f[2].toInt(),
                            f[4].split(',').map {
                                it.toFloat()
                            }.toFloatArray(),
                            f[3].toLong(),
                        )

                "T" -> turns += f[1].toInt() to SpeakerTurn(TimeRange(f[2].toLong(), f[3].toLong()), SpeakerId(""))
            }
        }
        return SherpaDiarizer.Pieces(locals, turns)
    }

    /** The process's peak resident set since it started (`VmHWM`): it only grows, so run the way of interest first. */
    private fun peakRssMb(): Long = File("/proc/self/status").readLines().firstOrNull { it.startsWith("VmHWM:") }
        ?.filter { it.isDigit() }?.toLongOrNull()?.div(1_024) ?: -1

    /** A 16-bit mono WAV, read from the file as asked (a 39-min meeting as one float array is 150 MB). */
    private class ArrayPcm(wav: File) : PcmSource {
        private val file = RandomAccessFile(wav, "r")
        private val data: Long
        private val samples: Long
        override val sampleRate = 16_000
        override val durationMs: Long

        init {
            val head = ByteArray(HEADER_SEARCH).also {
                file.readFully(it, 0, minOf(HEADER_SEARCH.toLong(), file.length()).toInt())
            }
            data = (12 until head.size - 8).first { String(head, it, 4) == "data" } + 8L
            samples = (file.length() - data) / 2
            durationMs = samples * 1_000L / sampleRate
        }

        override suspend fun read(range: TimeRange): FloatArray {
            val from = (range.startMs * sampleRate / 1_000).coerceIn(0, samples)
            val to = (range.endMs * sampleRate / 1_000).coerceIn(from, samples)
            val bytes = ByteArray(((to - from) * 2).toInt())
            synchronized(file) {
                file.seek(data + from * 2)
                file.readFully(bytes)
            }
            val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            return FloatArray(bytes.size / 2) { buf.short / 32_768f }
        }
    }

    private companion object {
        const val TAG = "DiarizerEval"
        const val WHOLE_MAX_MIN = 26.0
        const val HEADER_SEARCH = 4_096
    }
}
