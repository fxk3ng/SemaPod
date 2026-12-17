/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.aibench.engines

import android.media.AudioFormat
import android.os.ParcelFileDescriptor
import app.semapod.aibench.audio.PcmAudio
import app.semapod.aibench.probe.MlKitProbe
import com.google.mlkit.genai.common.FeatureStatus
import com.google.mlkit.genai.common.audio.AudioSource
import com.google.mlkit.genai.speechrecognition.SpeechRecognition
import com.google.mlkit.genai.speechrecognition.SpeechRecognizerOptions
import com.google.mlkit.genai.speechrecognition.SpeechRecognizerRequest
import com.google.mlkit.genai.speechrecognition.SpeechRecognizerResponse
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.takeWhile
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.io.FileOutputStream
import java.util.Locale
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes

/**
 * ML Kit GenAI Speech Recognition from a file. Basic = on-device recognizer, Advanced = Gemini Nano.
 * Word timings are start-only. Never downloads models unless [allowDownload] is set (model downloads are an
 * allowed host, but a bench run should not silently pull hundreds of MB).
 *
 * [input] exists because handing the whole file to a STREAMING source fails with
 * ERROR_TYPE_AUDIO_BUFFER_OVERFLOW (2026-12-05 shootout): the recognizer expects audio at roughly the rate it
 * can consume. The variants tell us which path SemaPod can use for whole episodes.
 */
class MlKitAsr(
    private val mode: Int,
    private val cacheDir: File,
    private val allowDownload: Boolean,
    private val input: Input = Input.OneShot,
) : BenchAsr {
    sealed interface Input {
        val tag: String

        /** The file as a PFD in ONE_SHOT mode. */
        data object OneShot : Input {
            override val tag = "oneshot"
        }

        /** A pipe in STREAMING mode, fed in 100 ms chunks at [speed] × real time. */
        data class Paced(val speed: Int) : Input {
            override val tag = "paced${speed}x"
        }
    }

    override val id =
        (if (mode == SpeechRecognizerOptions.Mode.MODE_ADVANCED) "mlkit-speech-advanced" else "mlkit-speech-basic") +
            "-" + input.tag

    @Suppress("ThrowsCount") // each throw is a distinct "can't run here" reason
    override suspend fun transcribe(audio: PcmAudio, lang: String): AsrOutput {
        if (audio.sampleRate !=
            SAMPLE_RATE
        ) {
            throw EngineUnavailable("needs $SAMPLE_RATE Hz input, got ${audio.sampleRate}")
        }
        val options = SpeechRecognizerOptions.Builder().apply {
            locale = localeFor(lang)
            preferredMode = mode
        }.build()
        val client = SpeechRecognition.getClient(options)
        try {
            var status = client.checkStatus()
            if (status == FeatureStatus.DOWNLOADABLE && allowDownload) {
                withTimeoutOrNull(10.minutes) { client.download().collect { } } // AICore may defer; never stall the run
                status = client.checkStatus()
            }
            if (status != FeatureStatus.AVAILABLE) {
                throw EngineUnavailable("status ${MlKitProbe.featureStatusName(status)} for $lang")
            }

            val pcmBytes = audio.toPcm16Le()
            val format = AudioFormat.Builder()
                .setSampleRate(SAMPLE_RATE)
                .setChannelMask(AudioFormat.CHANNEL_IN_MONO)
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .build()
            val texts = mutableListOf<String>()
            val tokens = mutableListOf<TimedToken>()
            val collect: suspend (Flow<SpeechRecognizerResponse>) -> Unit = { flow ->
                flow.takeWhile { it !is SpeechRecognizerResponse.CompletedResponse }.collect { r ->
                    when (r) {
                        is SpeechRecognizerResponse.FinalTextResponse -> {
                            texts += r.text
                            r.wordTimings.forEach { tokens += TimedToken(it.text, it.timestampMs, null) }
                        }

                        is SpeechRecognizerResponse.ErrorResponse -> throw r.e

                        else -> Unit
                    }
                }
            }
            when (val i = input) {
                Input.OneShot -> oneShot(client, pcmBytes, format, collect)
                is Input.Paced -> paced(client, pcmBytes, format, i.speed, collect)
            }
            return AsrOutput(texts.joinToString(" "), tokens, if (tokens.isEmpty()) Timing.NONE else Timing.START_ONLY)
        } finally {
            client.close()
        }
    }

    private suspend fun oneShot(
        client: com.google.mlkit.genai.speechrecognition.SpeechRecognizer,
        pcm: ByteArray,
        format: AudioFormat,
        collect: suspend (Flow<SpeechRecognizerResponse>) -> Unit,
    ) {
        val file = File(cacheDir, "mlkit-input.pcm").apply { writeBytes(pcm) }
        try {
            ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
                collect(client.startRecognition(request(AudioSource.fromPfd(pfd, AudioSource.Mode.ONE_SHOT, format))))
            }
        } finally {
            file.delete()
        }
    }

    private suspend fun paced(
        client: com.google.mlkit.genai.speechrecognition.SpeechRecognizer,
        pcm: ByteArray,
        format: AudioFormat,
        speed: Int,
        collect: suspend (Flow<SpeechRecognizerResponse>) -> Unit,
    ) = coroutineScope {
        val (read, write) = ParcelFileDescriptor.createPipe()
        launch(Dispatchers.IO) {
            FileOutputStream(write.fileDescriptor).use { out ->
                var off = 0
                while (off < pcm.size) {
                    val n = minOf(CHUNK_BYTES, pcm.size - off)
                    out.write(pcm, off, n)
                    off += n
                    delay((CHUNK_MS / speed).milliseconds)
                }
            }
            write.close() // EOF ends the recognition
        }
        read.use {
            collect(client.startRecognition(request(AudioSource.fromPfd(it, AudioSource.Mode.STREAMING, format))))
        }
    }

    private fun request(source: AudioSource) = SpeechRecognizerRequest.Builder().apply {
        audioSource = source
        recognitionOptions { enableWordTiming = true }
    }.build()

    private companion object {
        const val SAMPLE_RATE = 16_000
        const val CHUNK_MS = 100L
        const val CHUNK_BYTES = SAMPLE_RATE * 2 / 10 // 100 ms of mono PCM16

        fun localeFor(lang: String): Locale =
            MlKitProbe.QA_LOCALES.firstOrNull { it.language == lang } ?: Locale.forLanguageTag(lang)
    }
}
