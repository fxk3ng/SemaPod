/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.player.playback

import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Proxy

/** What "next" from outside the app does: earbuds (double press), the notification, a car, a watch. */
enum class RemoteNext {
    /** Jump ahead by the skip-forward length: in a podcast that is what "next" usually means. */
    SKIP_FORWARD,

    /** The next episode in the queue. */
    NEXT_EPISODE,
    ;

    companion object {
        fun from(stored: String?): RemoteNext = entries.firstOrNull { it.name == stored } ?: SKIP_FORWARD
    }
}

/** What "previous" from outside the app does (earbuds: triple press). */
enum class RemotePrevious {
    SKIP_BACK,

    /** The start of the episode, or the previous one in the queue when already near the start. */
    PREVIOUS_EPISODE,
    ;

    companion object {
        fun from(stored: String?): RemotePrevious = entries.firstOrNull { it.name == stored } ?: SKIP_BACK
    }
}

/**
 * The player the media session sees: "next" and "previous" follow [PlaybackPreferences.remoteNext] and
 * [PlaybackPreferences.remotePrevious], and skip back/forward use the lengths from the settings, read on every
 * press, so a change applies at once. Media3 maps a Bluetooth or notification "skip to next" to [seekToNext] when
 * that command is available, else to [seekToNextMediaItem]; both are covered, and the commands stay available
 * with a single episode queued, so the press reaches us at all. The app's own buttons call the seek methods.
 */
@UnstableApi
internal class RemoteButtonsPlayer(player: Player, private val prefs: () -> PlaybackPreferences) :
    ForwardingPlayer(player) {
    private val wrapped = mutableMapOf<Player.Listener, Player.Listener>()

    override fun seekToNext() = next { super.seekToNext() }

    override fun seekToNextMediaItem() = next { super.seekToNextMediaItem() }

    override fun seekToPrevious() = previous { super.seekToPrevious() }

    override fun seekToPreviousMediaItem() = previous { super.seekToPreviousMediaItem() }

    override fun seekForward() = seekBy(prefs().seekForwardMs)

    override fun seekBack() = seekBy(-prefs().seekBackMs)

    override fun getSeekForwardIncrement(): Long = prefs().seekForwardMs

    override fun getSeekBackIncrement(): Long = prefs().seekBackMs

    override fun isCommandAvailable(command: Int): Boolean =
        (command in EXTRA && super.isCommandAvailable(Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM)) ||
            super.isCommandAvailable(command)

    override fun getAvailableCommands(): Player.Commands = augment(super.getAvailableCommands())

    override fun addListener(listener: Player.Listener) {
        val forwarding = wrapped.getOrPut(listener) { augmentingListener(listener, ::augment) }
        super.addListener(forwarding)
    }

    override fun removeListener(listener: Player.Listener) {
        super.removeListener(wrapped.remove(listener) ?: listener)
    }

    private fun next(episode: () -> Unit) = when (prefs().remoteNext) {
        RemoteNext.SKIP_FORWARD -> seekForward()

        RemoteNext.NEXT_EPISODE -> if (super.isCommandAvailable(
                Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM,
            )
        ) {
            episode()
        } else {
            Unit
        }
    }

    private fun previous(episode: () -> Unit) = when (prefs().remotePrevious) {
        RemotePrevious.SKIP_BACK -> seekBack()
        RemotePrevious.PREVIOUS_EPISODE -> episode()
    }

    private fun seekBy(deltaMs: Long) {
        val duration = duration.takeIf { it > 0 } ?: Long.MAX_VALUE
        seekTo((currentPosition + deltaMs).coerceIn(0, duration))
    }

    private fun augment(commands: Player.Commands): Player.Commands =
        if (!commands.contains(Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM)) {
            commands
        } else {
            commands.buildUpon().addAll(*EXTRA.toIntArray()).build()
        }

    private companion object {
        val EXTRA = listOf(
            Player.COMMAND_SEEK_TO_NEXT,
            Player.COMMAND_SEEK_TO_PREVIOUS,
            Player.COMMAND_SEEK_BACK,
            Player.COMMAND_SEEK_FORWARD,
        )
    }
}

/**
 * [listener] with every call passed on unchanged, except the available commands, which go through [augment].
 * Reflection, because all of [Player.Listener]'s methods are Java default methods, and Kotlin's `by` delegation
 * does not forward those: the S1-12 wrapper passed on only the commands, so the media session never heard of play,
 * pause or position changes, and the app's controller showed a stale state (its pause went out as play).
 */
internal fun augmentingListener(
    listener: Player.Listener,
    augment: (Player.Commands) -> Player.Commands,
): Player.Listener {
    lateinit var self: Player.Listener
    self = Proxy.newProxyInstance(
        Player.Listener::class.java.classLoader,
        arrayOf(Player.Listener::class.java),
    ) { _, method, args ->
        val arguments = args ?: emptyArray()
        when (method.name) {
            "equals" -> self === arguments.firstOrNull()

            "hashCode" -> System.identityHashCode(self)

            "toString" -> "AugmentingListener($listener)"

            else -> {
                if (method.name == "onAvailableCommandsChanged") arguments[0] = augment(arguments[0] as Player.Commands)
                try {
                    method.invoke(listener, *arguments)
                } catch (e: InvocationTargetException) {
                    throw e.targetException
                }
            }
        }
    } as Player.Listener
    return self
}
