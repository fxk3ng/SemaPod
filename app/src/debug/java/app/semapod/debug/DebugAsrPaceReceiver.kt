/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.debug

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import android.util.Log
import app.semapod.ai.android.os.MlKitSpeechAsr
import app.semapod.ai.api.AsrOptions
import app.semapod.ai.api.LanguageTag
import app.semapod.ai.api.PcmSource
import app.semapod.ai.api.TimeRange
import app.semapod.sema.core.pipeline.stages.PcmStore
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.io.File
import javax.inject.Inject

/**
 * Debug builds only: how fast can ML Kit speech be fed without losing accuracy? Transcribes one slice of an
 * episode once per pace and writes the words to `files/pace/`, for WER on the host (ADR-002 left "find the
 * ceiling" open). Also times the decode when the episode's PCM isn't there yet.
 * `adb shell am broadcast -n app.semapod/.debug.DebugAsrPaceReceiver --el episode 917 --el from 300000
 *   --el to 900000 --es speeds 4,8,16 --es lang de`
 * Runs in the app process without holding the broadcast; the process stays up while the app or a job runs.
 */
@AndroidEntryPoint
class DebugAsrPaceReceiver : BroadcastReceiver() {
    @Inject lateinit var pcm: PcmStore

    override fun onReceive(context: Context, intent: Intent) {
        val id = intent.getLongExtra("episode", -1)
        if (id < 0) return
        val from = intent.getLongExtra("from", 0)
        val to = intent.getLongExtra("to", Long.MAX_VALUE)
        val speeds = intent.getStringExtra("speeds").orEmpty().split(',').mapNotNull { it.trim().toIntOrNull() }
        val lang = intent.getStringExtra("lang")?.let(LanguageTag::of)
        val app = context.applicationContext
        scope.launch {
            val t0 = SystemClock.elapsedRealtime()
            val source = pcm.open(id)
            Log.i(
                TAG,
                "pace $id: PCM ready in ${SystemClock.elapsedRealtime() - t0} ms (${source.durationMs} ms audio)",
            )
            val slice = object : PcmSource {
                override val sampleRate = source.sampleRate
                override val durationMs = minOf(to, source.durationMs)

                override suspend fun read(range: TimeRange) = source.read(range)
            }
            val dir = File(app.filesDir, "pace").apply { mkdirs() }
            for (speed in speeds) {
                val start = SystemClock.elapsedRealtime()
                val words = runCatching {
                    MlKitSpeechAsr(app, speed).transcribe(slice, AsrOptions(lang, resumeFromMs = from))
                        .let { flow -> buildList { flow.collect { addAll(it.words) } } }
                }
                val wall = SystemClock.elapsedRealtime() - start
                val out = File(dir, "$id-$from-$to-${speed}x.txt")
                out.writeText(
                    "wall_ms=$wall error=${words.exceptionOrNull()?.message}\n" +
                        words.getOrNull().orEmpty().joinToString("\n") { "${it.startMs}\t${it.text}" },
                )
                Log.i(TAG, "pace $id ${speed}x: ${words.getOrNull()?.size} words in $wall ms → ${out.name}")
            }
        }
    }

    private companion object {
        const val TAG = "SemaPodDebug"
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    }
}
