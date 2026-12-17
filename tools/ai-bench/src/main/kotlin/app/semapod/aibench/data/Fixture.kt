/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.aibench.data

import app.semapod.aibench.audio.PcmAudio
import app.semapod.aibench.audio.Wav
import java.io.File
import kotlin.math.PI
import kotlin.math.sin

/**
 * Self-contained synthetic data for the emulator / fake path: no pushes, no models.
 * 20 s of two alternating "speakers" (tones at 180 Hz / 260 Hz with 0.5 s pauses), a reference
 * transcript and a matching RTTM. Real-model engines are not meant to run on it.
 */
object Fixture {
    const val SAMPLE_RATE = 16_000
    const val REFERENCE =
        "welcome to the show today we talk about loudness normalization and why speech level matters " +
            "our guest explains integrated loudness gating and true peak limits for podcasts"

    fun create(dir: File, llmCasesJson: String): BenchData {
        dir.mkdirs()
        val turns = (0 until TURNS).map { i -> i * TURN_S to (i * TURN_S + TURN_S - PAUSE_S) }
        val x = FloatArray((TURNS * TURN_S * SAMPLE_RATE).toInt())
        turns.forEachIndexed { i, (a, b) ->
            val f = if (i % 2 == 0) TONE_A_HZ else TONE_B_HZ
            for (n in (a * SAMPLE_RATE).toInt() until (b * SAMPLE_RATE).toInt()) {
                x[n] =
                    (AMPLITUDE * sin(2 * PI * f * n / SAMPLE_RATE)).toFloat()
            }
        }
        val wav = File(dir, "fixture.wav").apply { writeBytes(Wav.write(PcmAudio(x, SAMPLE_RATE))) }
        val ref = File(dir, "fixture.txt").apply { writeText(REFERENCE) }
        val rttm = File(dir, "fixture.rttm").apply {
            writeText(
                turns.mapIndexed { i, (a, b) ->
                    "SPEAKER fixture 1 %.2f %.2f <NA> <NA> %s <NA> <NA>".format(
                        java.util.Locale.ROOT,
                        a,
                        b - a,
                        if (i % 2 == 0) "host" else "guest",
                    )
                }.joinToString("\n"),
            )
        }
        return BenchData(
            root = dir,
            asrClips = listOf(AsrClip("fixture-en", "en", wav, ref)),
            diarClips = listOf(DiarClip("fixture-2spk", wav, rttm, TURNS * TURN_S)),
            whisperModels = emptyList(),
            diarModels = null,
            llmModels = emptyList(),
            llmCases =
            BenchData.parseLlmCases(llmCasesJson).filter { it.lang == "en" } +
                BenchData.chapterCasesFrom(listOf(AsrClip("fixture-en", "en", wav, ref))),
        )
    }

    private const val TURNS = 8
    private const val TURN_S = 2.5
    private const val PAUSE_S = 0.5
    private const val TONE_A_HZ = 180.0
    private const val TONE_B_HZ = 260.0
    private const val AMPLITUDE = 0.3
}
