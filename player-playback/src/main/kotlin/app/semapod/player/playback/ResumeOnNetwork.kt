/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.player.playback

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.os.Handler
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player

/**
 * When to retry a stream that stopped for lack of network (S5-02): once a network is up, at most [MAX_TRIES]
 * times in a row (a server that times out on a working network must not loop), and only while the listener still
 * wants to play. A stretch of real playback starts the count over.
 */
class NetworkRetryPolicy {
    private var tries = 0

    /** The player stopped with [problem]; true = wait for a network. */
    fun failed(problem: PlaybackProblem, playWhenReady: Boolean): Boolean =
        problem == PlaybackProblem.OFFLINE && playWhenReady && tries < MAX_TRIES

    /** A network is up while the player is still stopped; true = prepare again now. */
    fun networkUp(stillFailed: Boolean, playWhenReady: Boolean): Boolean {
        if (!stillFailed || !playWhenReady || tries >= MAX_TRIES) return false
        tries++
        return true
    }

    fun played() {
        tries = 0
    }

    companion object {
        const val MAX_TRIES = 3
    }
}

/**
 * Applies [NetworkRetryPolicy] to the player: a stream that failed with [PlaybackProblem.OFFLINE] picks up where
 * it stopped once the phone is online again (a tunnel, a lift, a Wi-Fi hand-over), instead of waiting for a tap.
 * The callback is registered only while such a failure stands.
 */
internal class ResumeOnNetwork(context: Context, private val player: Player) : Player.Listener {
    private val connectivity = context.getSystemService(ConnectivityManager::class.java)
    private val handler = Handler(player.applicationLooper)
    private val policy = NetworkRetryPolicy()
    private var callback: ConnectivityManager.NetworkCallback? = null

    fun attach() = player.addListener(this)

    fun detach() {
        unregister()
        player.removeListener(this)
    }

    override fun onPlayerErrorChanged(error: PlaybackException?) {
        if (error != null && policy.failed(PlaybackProblem.of(error.errorCode), player.playWhenReady)) {
            register()
        } else if (error == null) {
            unregister()
        }
    }

    override fun onIsPlayingChanged(isPlaying: Boolean) {
        if (isPlaying) policy.played()
    }

    override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
        if (!playWhenReady) unregister() // the listener paused: nothing to resume
    }

    private fun register() {
        if (callback != null) return
        val cb = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                handler.postDelayed(::retry, SETTLE_MS)
            }
        }
        callback = cb
        runCatching { connectivity.registerDefaultNetworkCallback(cb, handler) }.onFailure { callback = null }
    }

    private fun retry() {
        if (policy.networkUp(player.playerError != null, player.playWhenReady)) {
            unregister()
            player.prepare()
        }
    }

    private fun unregister() {
        val cb = callback ?: return
        callback = null
        handler.removeCallbacksAndMessages(null)
        runCatching { connectivity.unregisterNetworkCallback(cb) }
    }

    private companion object {
        /** A new network often needs a moment before DNS and the first connection work. */
        const val SETTLE_MS = 1_500L
    }
}
