/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.debug

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import app.semapod.analysis.TuningSettings
import app.semapod.player.download.DownloadManager
import app.semapod.sema.analysis.AnalysisMode
import app.semapod.sema.analysis.AnalysisScheduler
import app.semapod.sema.core.tuning.AnalysisTuning
import app.semapod.sema.data.SemaPodDatabase
import app.semapod.sema.data.sem.SemStore
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * Debug builds only: starts an episode's analysis on demand, for device tests from adb:
 * `adb shell am broadcast -n app.semapod/.debug.DebugAnalysisReceiver --el episode <id>`
 * With `--ez download true` it downloads the episode first (analysis follows the finished download).
 * With `--ez fresh true` it forgets the episode's analysis first, and the language model's answers used since
 * `--el since <epoch ms>`, so that the run does all the work again.
 * `--ei level <0..4>` sets the slider between quality and speed (S5-45).
 */
@AndroidEntryPoint
class DebugAnalysisReceiver : BroadcastReceiver() {
    @Inject lateinit var scheduler: AnalysisScheduler

    @Inject lateinit var downloads: DownloadManager

    @Inject lateinit var store: SemStore

    @Inject lateinit var db: SemaPodDatabase

    @Inject lateinit var tuning: TuningSettings

    override fun onReceive(context: Context, intent: Intent) {
        intent.getIntExtra("level", -1).takeIf { it in AnalysisTuning.LEVELS.indices }?.let(tuning::setLevel)
        val id = intent.getLongExtra("episode", -1)
        if (id < 0) return
        when {
            intent.getBooleanExtra("download", false) -> {
                Log.i(TAG, "download requested for episode $id")
                async { downloads.download(id) }
            }

            intent.getBooleanExtra("fresh", false) -> {
                val since = intent.getLongExtra("since", Long.MAX_VALUE)
                async { again(id, since) }
            }

            else -> start(id)
        }
    }

    private suspend fun again(id: Long, since: Long) {
        store.clearAnalysis(id)
        db.openHelper.writableDatabase.execSQL("DELETE FROM llm_cache WHERE lastUsedMs >= ?", arrayOf(since))
        start(id)
    }

    private fun start(id: Long) {
        Log.i(TAG, "analysis requested for episode $id")
        scheduler.enqueue(id, AnalysisMode.ON_DEMAND)
    }

    private fun async(work: suspend () -> Unit) {
        val done = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                work()
            } finally {
                done.finish()
            }
        }
    }

    private companion object {
        const val TAG = "SemaPodDebug"
    }
}
