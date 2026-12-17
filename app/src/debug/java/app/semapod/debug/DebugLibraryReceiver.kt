/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.debug

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import app.semapod.player.library.LibraryRepository
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * Debug builds only (and the showcase app, S5-72): subscribes to a feed from adb, as "Add by URL" does:
 * `adb shell am broadcast -n app.semapod.showcase/app.semapod.debug.DebugLibraryReceiver --es subscribe <feed URL>`
 * The result, with the podcast's id, is in logcat (tag SemaPodDebug).
 */
@AndroidEntryPoint
class DebugLibraryReceiver : BroadcastReceiver() {
    @Inject lateinit var library: LibraryRepository

    override fun onReceive(context: Context, intent: Intent) {
        val url = intent.getStringExtra("subscribe") ?: return
        val pending = goAsync()
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                Log.i(TAG, "subscribe $url: ${library.subscribe(url)}")
            } finally {
                pending.finish()
            }
        }
    }

    private companion object {
        const val TAG = "SemaPodDebug"
    }
}
