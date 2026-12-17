/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.ai.android.bundled

import android.content.Context
import android.os.Process
import android.util.Log
import app.semapod.ai.api.AudioRegion
import app.semapod.ai.api.DiarizationOptions
import app.semapod.ai.api.DiarizationResult
import app.semapod.ai.api.Diarizer
import app.semapod.ai.api.LanguageTag
import app.semapod.ai.api.PcmSource
import app.semapod.ai.api.ProviderTier
import app.semapod.ai.api.SpeakerId
import app.semapod.ai.api.SpeakerTurn
import app.semapod.ai.api.Support
import app.semapod.ai.api.TimeRange
import com.k2fsa.sherpa.onnx.FastClusteringConfig
import com.k2fsa.sherpa.onnx.OfflineSpeakerDiarization
import com.k2fsa.sherpa.onnx.OfflineSpeakerDiarizationConfig
import com.k2fsa.sherpa.onnx.OfflineSpeakerSegmentationModelConfig
import com.k2fsa.sherpa.onnx.OfflineSpeakerSegmentationPyannoteModelConfig
import com.k2fsa.sherpa.onnx.SpeakerEmbeddingExtractor
import com.k2fsa.sherpa.onnx.SpeakerEmbeddingExtractorConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * S3-03a (ADR-024): pyannote segmentation-3.0 + 3D-Speaker CAM++ via sherpa-onnx on the CPU, models in the APK's
 * assets, arm64 only. ADR-002 measured RTF ≈ 0.13 and 420–480 MB peak on 10 min of AMI; a whole episode in one
 * array would be 230 MB of samples per hour. So the episode goes in [chunkMs] pieces; each piece's speakers get a
 * voice embedding from their longest turns there ([LocalSpeaker]), and [ChunkLinker] joins them across pieces.
 */
class SherpaDiarizer(private val context: Context, private val chunkMs: Long = CHUNK_MS) : Diarizer {
    override val id = "sherpa-pyannote3+campplus-cpu"
    override val tier = ProviderTier.BUNDLED_CPU

    /**
     * One piece after the other (S5-59): three at once were 12 busy threads on the Pixel's 8 cores. Episodes take
     * turns, so the one just opened doesn't wait for a long one to end.
     */
    private val oneAtATime = Mutex()

    private val loaded: Boolean by lazy {
        runCatching { System.loadLibrary("sherpa-onnx-jni") }
            .onFailure { Log.i(TAG, "no sherpa-onnx on this ABI: ${it.message}") }.isSuccess
    }

    override suspend fun supports(lang: LanguageTag?) = if (loaded) Support.FULL else Support.NONE

    override suspend fun diarize(
        audio: PcmSource,
        speech: List<AudioRegion>,
        opts: DiarizationOptions,
    ): DiarizationResult = linked(pieces(audio, speech, opts), opts.expectedSpeakers)

    /** Each piece's speakers with their voices and turns, before they are linked across pieces. */
    suspend fun pieces(
        audio: PcmSource,
        speech: List<AudioRegion>,
        opts: DiarizationOptions = DiarizationOptions(),
    ): Pieces = withContext(Dispatchers.Default) {
        require(audio.sampleRate == RATE) { "diarization needs $RATE Hz, got ${audio.sampleRate}" }
        val models = lazy { yielding { Models(opts) } } // not needed when every piece is kept already
        try {
            val turns = mutableListOf<Pair<Int, SpeakerTurn>>() // local speaker index → turn
            val locals = mutableListOf<LocalSpeaker>()
            val ranges = chunks(audio.durationMs, speech)
            for ((k, range) in ranges.withIndex()) {
                currentCoroutineContext().ensureActive()
                val key = "$id;$THRESHOLD;${opts.stepMs};${range.startMs}-${range.endMs}"
                val piece = opts.pieces.load(key)?.let(DiarizedPiece::decode) ?: run {
                    oneAtATime.withLock {
                        opts.pieces.next(k, ranges.size)
                        val samples = audio.read(range)
                        val ready = models.value
                        yielding { ready.diarize(samples, range.startMs) }
                    }.also { opts.pieces.save(key, it.encode()) }
                }
                piece.speakers.forEach { s ->
                    locals += LocalSpeaker(k, s.label, s.voice, s.speechMs)
                    s.turns.forEach { turns += locals.lastIndex to SpeakerTurn(it, SpeakerId("")) }
                }
            }
            Pieces(locals, turns)
        } finally {
            if (models.isInitialized()) models.value.release()
        }
    }

    /**
     * S5-51: [block] on this thread at low priority, and so are the threads it starts (they inherit it; ONNX Runtime
     * starts its own while the models load). Speech Services recognises at normal priority next to it and skips audio
     * when it doesn't keep up; the diarizer has time (docs/analysis-speed.md).
     */
    private inline fun <T> yielding(block: () -> T): T {
        val before = Process.getThreadPriority(Process.myTid())
        Process.setThreadPriority(YIELDING)
        try {
            return block()
        } finally {
            Process.setThreadPriority(before)
        }
    }

    private inner class Models(opts: DiarizationOptions) {
        private val diarizer = OfflineSpeakerDiarization(context.assets, config(opts))
        private val extractor = SpeakerEmbeddingExtractor(context.assets, embeddingConfig(opts.threads))

        /** The speakers in [samples], which start at [startMs] of the episode. */
        fun diarize(samples: FloatArray, startMs: Long): DiarizedPiece = DiarizedPiece(
            diarizer.process(samples).groupBy { it.speaker }.mapNotNull { (label, own) ->
                val voice = embed(extractor, samples, own.map { it.start to it.end }) ?: return@mapNotNull null
                val speechMs = own.sumOf { ((it.end - it.start) * MS_PER_S).toLong() }
                val turns = own.map {
                    startMs + (it.start * MS_PER_S).toLong() to startMs + (it.end * MS_PER_S).toLong()
                }
                DiarizedPiece.Speaker(
                    label,
                    speechMs,
                    voice,
                    turns.filter { (from, to) -> to > from }.map { (from, to) -> TimeRange(from, to) },
                )
            },
        )

        fun release() {
            extractor.release()
            diarizer.release()
        }
    }

    /** The episode's speakers S1… from the [pieces]' speakers ([ChunkLinker]). */
    fun linked(pieces: Pieces, expected: Int?, tuning: LinkTuning = ChunkLinker.DEFAULT): DiarizationResult {
        val global = ChunkLinker.link(pieces.locals, expected, tuning)
        val ids = global.map { SpeakerId("S${it + 1}") }
        val voices = pieces.locals.indices.groupBy { global[it] }
            .map { (g, members) -> SpeakerId("S${g + 1}") to ChunkLinker.voice(pieces.locals, members) }.toMap()
        return DiarizationResult(
            pieces.turns.map { (local, turn) -> turn.copy(speaker = ids[local]) }.sortedBy { it.range.startMs },
            voices,
        )
    }

    /** [turns] pairs an index into [locals] with one of its turns, at its place in the episode. */
    class Pieces(val locals: List<LocalSpeaker>, val turns: List<Pair<Int, SpeakerTurn>>)

    /**
     * The voice of one chunk's speaker, from their longest turns (each ≥ [MIN_TURN_S], up to [VOICE_S] in all), or
     * null when they spoke too little for the embedding model; their turns then go too, and the words in them take a
     * neighbouring speaker (SpeakerMerge).
     */
    private fun embed(
        extractor: SpeakerEmbeddingExtractor,
        samples: FloatArray,
        spans: List<Pair<Float, Float>>,
    ): FloatArray? {
        val stream = extractor.createStream()
        try {
            var total = 0f
            for ((start, end) in spans.filter { it.second - it.first >= MIN_TURN_S }.sortedByDescending {
                it.second -
                    it.first
            }) {
                if (total >= VOICE_S) break
                val from = (start * RATE).toInt().coerceIn(0, samples.size)
                val to = (end * RATE).toInt().coerceIn(from, samples.size)
                stream.acceptWaveform(samples.copyOfRange(from, to), RATE)
                total += end - start
            }
            stream.inputFinished()
            return if (extractor.isReady(stream)) ChunkLinker.normalised(extractor.compute(stream)) else null
        } finally {
            stream.release()
        }
    }

    /** [ChunkLinker.pieces] of the episode; with speech regions given, only pieces with speech in them. */
    private fun chunks(durationMs: Long, speech: List<AudioRegion>): List<TimeRange> =
        ChunkLinker.pieces(durationMs, chunkMs).map { TimeRange(it.first, it.last) }
            .filter { c -> speech.isEmpty() || speech.any { it.range.overlaps(c) } }

    private fun config(opts: DiarizationOptions) = OfflineSpeakerDiarizationConfig(
        segmentation = OfflineSpeakerSegmentationModelConfig(
            pyannote = OfflineSpeakerSegmentationPyannoteModelConfig(
                model = SEGMENTATION,
                windowShiftRatio = (opts.stepMs / WINDOW_MS).coerceIn(MIN_SHIFT, 1f),
            ),
            numThreads = opts.threads,
        ),
        embedding = embeddingConfig(opts.threads),
        clustering = FastClusteringConfig(numClusters = -1, threshold = THRESHOLD),
        minDurationOn = MIN_ON_S,
        minDurationOff = MIN_OFF_S,
    )

    private fun embeddingConfig(threads: Int) = SpeakerEmbeddingExtractorConfig(model = EMBEDDING, numThreads = threads)

    companion object {
        const val SEGMENTATION = "models/diarization/segmentation.onnx"
        const val EMBEDDING = "models/diarization/embedding.onnx"
        const val CHUNK_MS = 600_000L
        private const val TAG = "SherpaDiarizer"
        private const val RATE = 16_000

        /** The lowest priority Android doesn't confine to the small cores (that starts at background, 10). */
        private const val YIELDING = Process.THREAD_PRIORITY_BACKGROUND - 1
        private const val MS_PER_S = 1_000f

        /** What pyannote's segmentation model hears at once. */
        private const val WINDOW_MS = 10_000f
        private const val MIN_SHIFT = 0.05f

        /**
         * Within a piece: rather too many voices, which [ChunkLinker] joins again. 1.0 (ADR-002, from meeting
         * recordings) took two hosts for one person in 3 of 10 podcasts (S5-59, ADR-024).
         */
        private const val THRESHOLD = 0.5f
        private const val MIN_ON_S = 0.3f
        private const val MIN_OFF_S = 0.5f
        private const val MIN_TURN_S = 0.5f
        private const val VOICE_S = 60f
    }
}
