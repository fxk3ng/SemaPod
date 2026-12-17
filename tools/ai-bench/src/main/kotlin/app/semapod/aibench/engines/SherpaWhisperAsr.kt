/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.aibench.engines

import app.semapod.aibench.audio.Chunker
import app.semapod.aibench.audio.PcmAudio
import app.semapod.aibench.data.WhisperModel
import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import com.k2fsa.sherpa.onnx.OfflineWhisperModelConfig

/**
 * Whisper (int8 ONNX) on CPU via sherpa-onnx. Long audio is cut into ≤ 28 s windows at quiet points
 * (Whisper's context is 30 s). Token start times come from sherpa's token timestamps.
 */
class SherpaWhisperAsr(private val model: WhisperModel, private val threads: Int) : BenchAsr {
    override val id = "sherpa-${model.id}-cpu${threads}t"
    private var recognizer: OfflineRecognizer? = null
    private var lang: String? = null

    override suspend fun load() {
        listOf(model.encoder, model.decoder, model.tokens).firstOrNull {
            !it.isFile
        }?.let { throw EngineUnavailable("missing $it") }
    }

    private fun recognizerFor(lang: String): OfflineRecognizer {
        recognizer?.takeIf { this.lang == lang }?.let { return it }
        recognizer?.release()
        val config = OfflineRecognizerConfig(
            featConfig = FeatureConfig(sampleRate = WHISPER_SR, featureDim = WHISPER_MELS),
            modelConfig = OfflineModelConfig(
                whisper = OfflineWhisperModelConfig(
                    encoder = model.encoder.path,
                    decoder = model.decoder.path,
                    language = lang,
                    task = "transcribe",
                    enableTokenTimestamps = true,
                ),
                tokens = model.tokens.path,
                numThreads = threads,
                provider = "cpu",
                modelType = "whisper",
            ),
            decodingMethod = "greedy_search",
        )
        return OfflineRecognizer(null, config).also {
            recognizer = it
            this.lang = lang
        }
    }

    override suspend fun transcribe(audio: PcmAudio, lang: String): AsrOutput {
        val rec = recognizerFor(lang)
        val text = StringBuilder()
        val tokens = mutableListOf<TimedToken>()
        var rawTokens = 0
        var rawTimestamps = 0
        for (span in Chunker.split(audio)) {
            val chunk = audio.samples.copyOfRange(span.startSample, span.endSample)
            val offsetMs = span.startSample * MS / audio.sampleRate
            val stream = rec.createStream()
            try {
                stream.acceptWaveform(chunk, audio.sampleRate)
                rec.decode(stream)
                val r = rec.getResult(stream)
                if (text.isNotEmpty()) text.append(' ')
                text.append(r.text.trim())
                rawTokens += r.tokens.size
                rawTimestamps += r.timestamps.size
                r.tokens.forEachIndexed { i, tok ->
                    val t = r.timestamps.getOrNull(i) ?: return@forEachIndexed
                    tokens += TimedToken(tok, offsetMs + (t * MS).toLong(), null)
                }
            } finally {
                stream.release()
            }
        }
        return AsrOutput(
            text.toString(),
            tokens,
            if (tokens.isEmpty()) Timing.NONE else Timing.START_ONLY,
            "sub-word tokens, start times only; engine returned $rawTokens tokens / $rawTimestamps timestamps",
        )
    }

    override fun close() {
        recognizer?.release()
        recognizer = null
    }

    private companion object {
        const val WHISPER_SR = 16_000
        const val WHISPER_MELS = 80
        const val MS = 1000L
    }
}
