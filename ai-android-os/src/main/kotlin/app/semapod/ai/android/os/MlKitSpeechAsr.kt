/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.ai.android.os

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.os.ParcelFileDescriptor
import android.util.Log
import app.semapod.ai.api.AiUnavailableException
import app.semapod.ai.api.AsrEngine
import app.semapod.ai.api.AsrOptions
import app.semapod.ai.api.AsrQuality
import app.semapod.ai.api.AsrSegment
import app.semapod.ai.api.LanguageTag
import app.semapod.ai.api.ModelState
import app.semapod.ai.api.PcmSource
import app.semapod.ai.api.ProviderTier
import app.semapod.ai.api.Support
import app.semapod.ai.api.TimeRange
import app.semapod.ai.api.Word
import com.google.mlkit.genai.common.DownloadStatus
import com.google.mlkit.genai.common.FeatureStatus
import com.google.mlkit.genai.common.GenAiException
import com.google.mlkit.genai.common.audio.AudioSource
import com.google.mlkit.genai.speechrecognition.SpeechRecognition
import com.google.mlkit.genai.speechrecognition.SpeechRecognizer
import com.google.mlkit.genai.speechrecognition.SpeechRecognizerOptions
import com.google.mlkit.genai.speechrecognition.SpeechRecognizerRequest
import com.google.mlkit.genai.speechrecognition.SpeechRecognizerResponse
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.takeWhile
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.FileOutputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale

/**
 * ML Kit GenAI speech recognition, Basic mode: Android's on-device recognizer (ADR-002, ADR-016). Audio never
 * leaves the phone.
 *
 * Decoded PCM goes through a pipe in STREAMING mode at a fixed multiple of real time: the whole file at once
 * overflows the recognizer's buffer. [AsrQuality.BEST] feeds at [BEST_SPEED]×, [AsrQuality.FAST] at [FAST_SPEED]×
 * (S2-04i, 10 min of clean speech on the Pixel 10 Pro: German kept its WER up to 16×, English lost 4 % of its
 * words at 8×, 9 % at 12× and 12–15 % at 16×; 8× runs at 7× real time against 3.3× at 4×). German is fed at
 * twice those rates (S5-13: [GERMAN_BEST_SPEED]×, [GERMAN_FAST_SPEED]×, both below the 16× it held).
 * [AsrQuality.FASTEST] feeds at [FASTEST_SPEED]× and [GERMAN_FASTEST_SPEED]× (S5-45). [speed] overrides all (the
 * debug pace tool). Word timings are start-only; each word ends where the next starts (the last one after
 * [LAST_WORD_MS]).
 *
 * A locale the phone doesn't have yet (e.g. en-US on a German phone, for an English show) counts as supported when
 * ML Kit can download it; the first transcription downloads it (a model download, CLAUDE.md rule 1).
 *
 * Android requires the microphone permission for this API even for file input. SemaPod never records: the app
 * asks for the permission with that explanation, and without it this provider declines.
 */
class MlKitSpeechAsr(private val context: Context, private val speed: Int? = null) : AsrEngine {
    override val id = "mlkit-speech-basic"
    override val tier = ProviderTier.OS

    private val resolved = mutableMapOf<String, Recogniser>()
    private val downloads = Mutex()
    private val lock = Mutex()

    override suspend fun supports(lang: LanguageTag?): Support =
        if (permitted() && recogniser(lang) != null) Support.FULL else Support.NONE

    override fun transcribe(audio: PcmSource, opts: AsrOptions): Flow<AsrSegment> = channelFlow {
        if (!permitted()) throw AiUnavailableException(AiUnavailableException.Reason.NOT_INSTALLED, NO_PERMISSION)
        if (audio.sampleRate != SAMPLE_RATE) {
            throw AiUnavailableException(AiUnavailableException.Reason.NOT_SUPPORTED, "needs $SAMPLE_RATE Hz")
        }
        val found = recogniser(opts.language)
            ?: throw AiUnavailableException(AiUnavailableException.Reason.LANGUAGE_UNSUPPORTED, "${opts.language}")
        ensureInstalled(found)
        val lang = opts.language ?: LanguageTag.of(found.locale.toLanguageTag())
        // One recognition at a time in the whole app: two concurrent sessions share Speech Services and drop
        // words without an error (2026-12-07, Pixel 10 Pro: a 4× session kept 176 of ~1,180 words).
        SESSION.withLock {
            val client = client(found)
            val (read, write) = ParcelFileDescriptor.createPipe()
            val feeder = launch(Dispatchers.IO) {
                feed(
                    audio,
                    opts.resumeFromMs,
                    write,
                    speed ?: if (found.advanced) BEST_SPEED else pace(lang, opts.quality),
                )
            }
            try {
                client.startRecognition(request(read))
                    .takeWhile { it !is SpeechRecognizerResponse.CompletedResponse && !noSpeech(it) }
                    .collect { r ->
                        when (r) {
                            is SpeechRecognizerResponse.FinalTextResponse ->
                                send(segment(r, opts.resumeFromMs, lang))

                            is SpeechRecognizerResponse.ErrorResponse -> throw failure(r.e)

                            else -> Unit
                        }
                    }
            } finally {
                feeder.cancel()
                read.close()
                client.close()
            }
        }
    }

    /** Writes [audio] from [fromMs] as 16-bit PCM in 100 ms chunks at [pace] × real time; EOF ends recognition. */
    private suspend fun feed(audio: PcmSource, fromMs: Long, write: ParcelFileDescriptor, pace: Int) {
        try {
            FileOutputStream(write.fileDescriptor).use { out ->
                var t = fromMs.coerceIn(0, audio.durationMs)
                while (t < audio.durationMs) {
                    val end = minOf(t + CHUNK_MS, audio.durationMs)
                    out.write(pcm16(audio.read(TimeRange(t, end))))
                    t = end
                    delay(CHUNK_MS / pace)
                }
            }
        } catch (_: IOException) {
            // The recognizer closed the pipe (cancelled or failed); its error, if any, arrives as a response.
        } finally {
            write.close()
        }
    }

    private fun segment(r: SpeechRecognizerResponse.FinalTextResponse, offsetMs: Long, lang: LanguageTag): AsrSegment {
        val timed = r.wordTimings.sortedBy { it.timestampMs }
        val words = timed.mapIndexed { i, w ->
            val start = w.timestampMs + offsetMs
            val end = timed.getOrNull(i + 1)?.timestampMs?.plus(offsetMs) ?: (start + LAST_WORD_MS)
            Word(w.text, start, maxOf(end, start + 1), CONFIDENCE)
        }
        return AsrSegment(words, lang, isFinal = true)
    }

    private fun request(pipe: ParcelFileDescriptor) = SpeechRecognizerRequest.Builder().apply {
        audioSource = AudioSource.fromPfd(pipe, AudioSource.Mode.STREAMING, format)
        recognitionOptions { enableWordTiming = true }
    }.build()

    private fun options(wanted: Recogniser) = SpeechRecognizerOptions.Builder().apply {
        locale = wanted.locale
        preferredMode = if (wanted.advanced) {
            SpeechRecognizerOptions.Mode.MODE_ADVANCED
        } else {
            SpeechRecognizerOptions.Mode.MODE_BASIC
        }
    }.build()

    private data class Recogniser(val locale: Locale, val advanced: Boolean)

    /**
     * The first candidate whose recognizer is installed, else the first ML Kit can download. Installed hits are
     * cached; the rest are asked again later. ML Kit's advanced mode (some newer phones) is asked only for a language
     * the basic one doesn't know (S5-46): all measured rates are the basic mode's.
     */
    private suspend fun recogniser(lang: LanguageTag?): Recogniser? = lock.withLock {
        val key = lang?.value ?: ""
        resolved[key]?.let { return@withLock it }
        val locales = SpeechLocales.candidates(lang, Locale.getDefault())
        listOf(false, true).firstNotNullOfOrNull { advanced ->
            val statuses = locales.map { Recogniser(it, advanced) }.associateWith { status(it) }
            statuses.entries.firstOrNull { it.value == FeatureStatus.AVAILABLE }?.key?.also { resolved[key] = it }
                ?: statuses.entries.firstOrNull { it.value in DOWNLOADABLE }?.key
        }
    }

    /** Downloads [wanted] if it isn't installed; one download at a time. */
    private suspend fun ensureInstalled(wanted: Recogniser) = downloads.withLock {
        if (status(wanted) == FeatureStatus.AVAILABLE) return@withLock
        val client = client(wanted)
        try {
            val end = client.download().first {
                it is DownloadStatus.DownloadCompleted ||
                    it is DownloadStatus.DownloadFailed
            }
            if (end is DownloadStatus.DownloadFailed) {
                throw AiUnavailableException(
                    AiUnavailableException.Reason.NOT_INSTALLED,
                    "download ${wanted.locale}: ${end.e.message}",
                    end.e,
                )
            }
        } finally {
            client.close()
        }
    }

    private suspend fun status(wanted: Recogniser): Int {
        val client = try {
            client(wanted)
        } catch (_: AiUnavailableException) {
            return FeatureStatus.UNAVAILABLE
        }
        return try {
            client.checkStatus()
        } finally {
            client.close()
        }
    }

    /**
     * ML Kit can fail to load at all, e.g. without Google's logging backend (2026-12-06: `NoClassDefFoundError`
     * for `CCTDestination`, ADR-016). Then this provider declines instead of failing the analysis.
     */
    private fun client(wanted: Recogniser): SpeechRecognizer = try {
        SpeechRecognition.getClient(options(wanted))
    } catch (e: LinkageError) {
        throw AiUnavailableException(AiUnavailableException.Reason.NOT_SUPPORTED, "ML Kit can't load: ${e.message}", e)
    }

    /** S4-10: the state of the recogniser that [supports] would pick for [lang]. */
    internal suspend fun state(lang: LanguageTag): ModelState =
        recogniser(lang)?.let { modelState(status(it)) } ?: ModelState.UNAVAILABLE

    /** The caller closes it. Null when there is no recogniser for [lang]. */
    internal suspend fun downloadClient(lang: LanguageTag): SpeechRecognizer? = recogniser(lang)?.let(::client)

    internal fun permitted() =
        context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    companion object {
        /** Process-wide: every instance (the pipeline's, debug tools') shares the one recognizer service. */
        private val SESSION = Mutex()
        const val BEST_SPEED = 4
        const val FAST_SPEED = 8
        const val GERMAN_BEST_SPEED = 8
        const val GERMAN_FAST_SPEED = 12
        const val FASTEST_SPEED = 12
        const val GERMAN_FASTEST_SPEED = 16

        /** The feed rate (× real time) for [lang] at [quality]: German tolerates twice the rate (S2-04i, S5-13). */
        fun pace(lang: LanguageTag, quality: AsrQuality): Int {
            val german = lang.language == "de"
            return when (quality) {
                AsrQuality.FASTEST -> if (german) GERMAN_FASTEST_SPEED else FASTEST_SPEED
                AsrQuality.FAST -> if (german) GERMAN_FAST_SPEED else FAST_SPEED
                AsrQuality.BEST -> if (german) GERMAN_BEST_SPEED else BEST_SPEED
            }
        }
        private val DOWNLOADABLE = setOf(FeatureStatus.DOWNLOADABLE, FeatureStatus.DOWNLOADING)
        const val NO_PERMISSION = "microphone permission not granted"
        private const val SAMPLE_RATE = 16_000
        private const val CHUNK_MS = 100L
        private const val LAST_WORD_MS = 350L

        /** ML Kit reports no word confidence. */
        private const val CONFIDENCE = 0.8f
        private const val PCM_MAX = 32_767f

        private val format: AudioFormat by lazy {
            AudioFormat.Builder()
                .setSampleRate(SAMPLE_RATE)
                .setChannelMask(AudioFormat.CHANNEL_IN_MONO)
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .build()
        }

        internal fun pcm16(samples: FloatArray): ByteArray {
            val buf = ByteBuffer.allocate(samples.size * 2).order(ByteOrder.LITTLE_ENDIAN)
            samples.forEach { buf.putShort((it.coerceIn(-1f, 1f) * PCM_MAX).toInt().toShort()) }
            return buf.array()
        }
    }
}

/**
 * S5-60: audio without speech (music, a jingle) ends the session with an error. That is no words, not a busy
 * recognizer: taken for busy, an episode whose sync clip was music waited and tried again for seven hours.
 */
private fun noSpeech(r: SpeechRecognizerResponse): Boolean {
    val e = (r as? SpeechRecognizerResponse.ErrorResponse)?.e ?: return false
    val none = e.message.orEmpty().contains("no_speech", ignoreCase = true) ||
        e.message.orEmpty().contains("no speech", ignoreCase = true)
    Log.i(
        "SpeechAsr",
        "recognizer error ${e.errorCode}/${e.aiCoreErrorCode}: ${e.message}" + if (none) " (no speech)" else "",
    )
    return none
}

/** The OS's battery quota waits long; anything else (busy, in the background) is tried again soon. */
private fun failure(e: GenAiException): AiUnavailableException {
    val quota = e.errorCode == GenAiException.ErrorCode.PER_APP_BATTERY_USE_QUOTA_EXCEEDED
    val reason = if (quota) AiUnavailableException.Reason.QUOTA_EXHAUSTED else AiUnavailableException.Reason.BUSY
    return AiUnavailableException(reason, e.message, e)
}
