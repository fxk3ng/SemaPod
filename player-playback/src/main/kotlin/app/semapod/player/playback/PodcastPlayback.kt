/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.player.playback

import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/** A podcast's own playback settings (S5-08): [speed] null = the speed set for everything else. */
data class PodcastPlayback(val speed: Float? = null, val skipFirstMs: Long = 0, val skipLastMs: Long = 0)

/** Where [PodcastPlaybackRules] reads and keeps the settings of an episode's podcast. */
interface PodcastPlaybackSource {
    fun observe(episodeId: Long): Flow<PodcastPlayback>

    /** The listener changed the speed while an episode of a show with its own speed played. */
    suspend fun saveSpeed(episodeId: Long, speed: Float)
}

/**
 * Applies the current episode's podcast settings (S5-08):
 * - **Speed:** the show's own speed while its episodes play, the global one otherwise. A speed change by the listener
 *   goes to the show when it has its own speed ([listenerChangedSpeed]); otherwise the caller keeps it globally.
 * - **Skip first:** an episode starting from its beginning starts after the intro instead.
 * - **Skip last:** playback crossing into the outro jumps to the end, so the episode counts as played and the queue
 *   goes on, as if it had played out. A seek into the outro doesn't trigger it.
 */
class PodcastPlaybackRules(
    private val player: Player,
    private val source: PodcastPlaybackSource,
    private val globalSpeed: () -> Float,
    /** Runs on the player's thread (the service's main scope). */
    private val scope: CoroutineScope,
) : Player.Listener {
    private val currentId = MutableStateFlow<String?>(null)
    private var settings: Pair<String, PodcastPlayback>? = null
    private var ourSpeed: Float? = null
    private var introChecked = false
    private var lastPositionMs = 0L
    private var ticker: Job? = null

    @OptIn(ExperimentalCoroutinesApi::class)
    fun attach() {
        player.addListener(this)
        currentId.value = player.currentMediaItem?.mediaId
        scope.launch {
            currentId.flatMapLatest { id ->
                id?.toLongOrNull()?.let { episode -> source.observe(episode).map { id to it } } ?: flowOf(null)
            }.collect {
                settings = it
                applySpeed()
                skipIntro()
            }
        }
    }

    /**
     * The player's speed changed. True when that's handled here (our own change, or saved to the show); false
     * when the caller should keep it as the global speed.
     */
    fun listenerChangedSpeed(speed: Float): Boolean {
        if (ourSpeed == speed) {
            ourSpeed = null
            return true
        }
        val id = player.currentMediaItem?.mediaId
        val episode = id?.toLongOrNull()
        val own = current()?.takeIf { it.speed != null }
        if (id != null && episode != null && own != null) {
            settings = id to own.copy(speed = speed)
            scope.launch { source.saveSpeed(episode, speed) }
        }
        return episode != null && own != null
    }

    override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
        introChecked = false
        lastPositionMs = player.currentPosition
        currentId.value = mediaItem?.mediaId
        applySpeed()
    }

    override fun onPlaybackStateChanged(playbackState: Int) {
        if (playbackState == Player.STATE_READY) skipIntro()
    }

    override fun onIsPlayingChanged(isPlaying: Boolean) {
        ticker?.cancel()
        ticker = if (isPlaying) {
            scope.launch {
                while (isActive) {
                    skipOutro()
                    delay(TICK_MS)
                }
            }
        } else {
            null
        }
    }

    override fun onPositionDiscontinuity(
        oldPosition: Player.PositionInfo,
        newPosition: Player.PositionInfo,
        reason: Int,
    ) {
        lastPositionMs = newPosition.positionMs
    }

    /** The settings of the item playing now; null while they're still loading after a transition. */
    private fun current(): PodcastPlayback? = settings?.takeIf { it.first == player.currentMediaItem?.mediaId }?.second

    private fun applySpeed() {
        val s = current() ?: return
        val target = s.speed ?: globalSpeed()
        if (player.playbackParameters.speed != target) {
            ourSpeed = target
            player.playbackParameters = player.playbackParameters.withSpeed(target)
        }
    }

    private fun skipIntro() {
        val skip = current()?.skipFirstMs ?: return
        if (introChecked || player.playbackState != Player.STATE_READY) return
        introChecked = true
        val position = player.currentPosition
        val fromStart = position < START_WINDOW_MS && position < skip
        if (skip > 0 && fromStart && skip < player.duration.orMax()) {
            player.seekTo(skip)
        }
    }

    private fun skipOutro() {
        val position = player.currentPosition
        val previous = lastPositionMs
        lastPositionMs = position
        val skip = current()?.skipLastMs ?: return
        val duration = player.duration
        if (skip <= 0 || duration == C.TIME_UNSET || skip >= duration) return
        val boundary = duration - skip
        if (previous < boundary && position >= boundary) player.seekTo(duration)
    }

    private fun Long.orMax() = if (this == C.TIME_UNSET) Long.MAX_VALUE else this

    companion object {
        /** An episode "starts from its beginning" when it starts within this. */
        const val START_WINDOW_MS = 3_000L
        const val TICK_MS = 250L
    }
}
