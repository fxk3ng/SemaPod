/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.debug

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import app.semapod.player.playback.PlaybackController
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject

/**
 * Debug builds only: drives the player from adb, to reproduce skipper behaviour without tapping the screen.
 * `adb shell am broadcast -n app.semapod/.debug.DebugPlayerReceiver --el seek 2620000 --es action play`
 * Actions: play (from [seek] when given, in the current episode), pause, toggle; `silence` with `--ez on true|false`
 * sets skip silence. Logs under SemaPodDebug.
 */
@AndroidEntryPoint
class DebugPlayerReceiver : BroadcastReceiver() {
    @Inject lateinit var controller: PlaybackController

    override fun onReceive(context: Context, intent: Intent) {
        controller.connect()
        val seek = intent.getLongExtra("seek", -1)
        if (seek >= 0) controller.seekTo(seek)
        when (intent.getStringExtra("action")) {
            "play", "pause", "toggle" -> controller.togglePlayPause()
            "silence" -> controller.setSkipSilence(intent.getBooleanExtra("on", true))
            else -> Unit
        }
        Log.i(TAG, "player: seek=$seek action=${intent.getStringExtra("action")}")
    }

    private companion object {
        const val TAG = "SemaPodDebug"
    }
}
