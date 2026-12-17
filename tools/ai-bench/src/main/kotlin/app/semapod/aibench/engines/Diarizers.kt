/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.aibench.engines

import app.semapod.aibench.audio.PcmAudio
import app.semapod.aibench.data.DiarModels
import app.semapod.aibench.metrics.Turn
import com.k2fsa.sherpa.onnx.FastClusteringConfig
import com.k2fsa.sherpa.onnx.OfflineSpeakerDiarization
import com.k2fsa.sherpa.onnx.OfflineSpeakerDiarizationConfig
import com.k2fsa.sherpa.onnx.OfflineSpeakerSegmentationModelConfig
import com.k2fsa.sherpa.onnx.OfflineSpeakerSegmentationPyannoteModelConfig
import com.k2fsa.sherpa.onnx.SpeakerEmbeddingExtractorConfig

interface BenchDiarizer : AutoCloseable {
    val id: String

    /** [oracleSpeakers] > 0 fixes the cluster count (upper-bound quality); ≤ 0 lets the threshold decide. */
    suspend fun diarize(audio: PcmAudio, oracleSpeakers: Int): List<Turn>

    override fun close() {}
}

/**
 * pyannote segmentation-3.0 + speaker embedding + agglomerative clustering, all via sherpa-onnx on CPU.
 * [threshold] is the cosine-distance cutoff used when the speaker count is unknown: larger → fewer clusters.
 */
class SherpaDiarizer(
    private val models: DiarModels,
    private val threads: Int,
    val threshold: Float = DEFAULT_THRESHOLD,
) : BenchDiarizer {
    override val id = "sherpa-pyannote3+${models.embedding.nameWithoutExtension.take(EMB_NAME_CHARS)}-cpu${threads}t"

    override suspend fun diarize(audio: PcmAudio, oracleSpeakers: Int): List<Turn> {
        listOf(models.segmentation, models.embedding).firstOrNull {
            !it.isFile
        }?.let { throw EngineUnavailable("missing $it") }
        val config = OfflineSpeakerDiarizationConfig(
            segmentation = OfflineSpeakerSegmentationModelConfig(
                pyannote = OfflineSpeakerSegmentationPyannoteModelConfig(model = models.segmentation.path),
                numThreads = threads,
            ),
            embedding = SpeakerEmbeddingExtractorConfig(model = models.embedding.path, numThreads = threads),
            clustering = FastClusteringConfig(numClusters = oracleSpeakers, threshold = threshold),
            minDurationOn = MIN_ON_S,
            minDurationOff = MIN_OFF_S,
        )
        val sd = OfflineSpeakerDiarization(null, config)
        try {
            if (sd.sampleRate() !=
                audio.sampleRate
            ) {
                throw EngineUnavailable("needs ${sd.sampleRate()} Hz, got ${audio.sampleRate}")
            }
            return sd.process(audio.samples).map { Turn(it.start.toDouble(), it.end.toDouble(), "spk${it.speaker}") }
        } finally {
            sd.release()
        }
    }

    companion object {
        /**
         * Tuned on Pixel 10 Pro, 2026-12-05 (ADR-002): sherpa's default of 0.5 over-splits CAM++ embeddings
         * (24–27 clusters for 4 speakers). 1.0 matched the oracle-N DER on both AMI meetings; 1.1 already merges
         * speakers on ES2004a. Re-tune on real podcast audio in S2.
         */
        const val DEFAULT_THRESHOLD = 1.0f
        private const val MIN_ON_S = 0.3f
        private const val MIN_OFF_S = 0.5f
        private const val EMB_NAME_CHARS = 32
    }
}

/** Deterministic fake: reference turns delayed by 100 ms with renamed labels → small, known DER. */
class FakeDiarizer(private val reference: List<Turn>) : BenchDiarizer {
    override val id = "fake-diarizer"

    override suspend fun diarize(audio: PcmAudio, oracleSpeakers: Int): List<Turn> {
        val names = reference.map { it.speaker }.distinct().withIndex().associate { it.value to "spk${it.index}" }
        return reference.map { Turn(it.startS + SHIFT_S, it.endS + SHIFT_S, names.getValue(it.speaker)) }
    }

    private companion object {
        const val SHIFT_S = 0.1
    }
}
