/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.player.playback

import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import app.semapod.sema.data.playback.EpisodeStateEntity
import app.semapod.sema.data.playback.PlaybackDao
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch

/**
 * Keeps `episode_state` and `queue_item` in step with a [Player] (ADR-007).
 *
 * - The player's playlist is the queue: every playlist change is mirrored to the DB.
 * - Position is saved on pause, seek, item change, and every [SAVE_EVERY_MS] while playing ([onTick]).
 * - An episode that plays through ([Player.MEDIA_ITEM_TRANSITION_REASON_AUTO] or [Player.STATE_ENDED]) is marked
 *   completed and leaves the queue.
 *
 * Player state is read synchronously on the player's thread; DB writes go through one ordered channel on
 * [ioScope], so a slow write can never let an older position overwrite a newer one.
 */
class PlaybackPersistence(
    private val player: Player,
    private val dao: PlaybackDao,
    ioScope: CoroutineScope,
    private val wallClockMs: () -> Long = System::currentTimeMillis,
) : Player.Listener {
    private val writes = Channel<suspend () -> Unit>(Channel.UNLIMITED)

    /** The episode the player is on, and its last known position (the player moves on before listeners run). */
    private var currentEpisodeId: Long? = null
    private var lastPositionMs = 0L
    private var lastDurationMs: Long? = null
    private var sinceSaveMs = 0L

    /** Whether the listener did anything with the current episode; merely queued or selected ones get no row. */
    private var touched = false

    init {
        ioScope.launch { for (write in writes) write() }
    }

    fun attach() {
        player.addListener(this)
        currentEpisodeId = player.currentMediaItem?.mediaId?.toLongOrNull()
    }

    /** Call about once a second from the player thread. */
    fun onTick(elapsedMs: Long) {
        if (!player.isPlaying) return
        capture()
        sinceSaveMs += elapsedMs
        if (sinceSaveMs >= SAVE_EVERY_MS) save()
    }

    /** Saves the current position now (e.g. before the service dies). */
    fun saveNow() {
        capture()
        save()
    }

    /** Suspends until every write queued so far has reached the DB. */
    suspend fun flush() {
        val done = CompletableDeferred<Unit>()
        writes.send { done.complete(Unit) }
        done.await()
    }

    private fun capture() {
        val id = player.currentMediaItem?.mediaId?.toLongOrNull() ?: return
        if (id != currentEpisodeId) return
        lastPositionMs = player.currentPosition
        player.duration.takeIf { it != C.TIME_UNSET && it > 0 }?.let { lastDurationMs = it }
    }

    private fun save(completed: Boolean = false) {
        sinceSaveMs = 0
        val id = currentEpisodeId ?: return
        if (!touched && !completed) return
        val done = completed || ProgressPolicy.isComplete(lastPositionMs, lastDurationMs)
        val state = EpisodeStateEntity(
            episodeId = id,
            positionMs = if (done) 0L else lastPositionMs,
            durationMs = lastDurationMs,
            completed = done,
            lastPlayedMs = wallClockMs(),
        )
        writes.trySend { dao.saveState(state) }
    }

    private fun saveQueue() {
        val ids = (0 until player.mediaItemCount).mapNotNull { player.getMediaItemAt(it).mediaId.toLongOrNull() }
        writes.trySend { dao.replaceQueue(ids) }
    }

    override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
        val playedThrough = reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO
        if (currentEpisodeId != null) save(completed = playedThrough)
        currentEpisodeId = mediaItem?.mediaId?.toLongOrNull()
        touched = false
        lastPositionMs = player.currentPosition
        lastDurationMs = mediaItem?.mediaMetadata?.durationMs
        if (playedThrough && player.currentMediaItemIndex > 0) {
            player.removeMediaItems(0, player.currentMediaItemIndex) // played episodes leave the queue
        }
    }

    override fun onTimelineChanged(timeline: Timeline, reason: Int) {
        if (reason == Player.TIMELINE_CHANGE_REASON_PLAYLIST_CHANGED) saveQueue()
    }

    override fun onIsPlayingChanged(isPlaying: Boolean) {
        if (isPlaying) touched = true
        capture()
        if (!isPlaying) save()
    }

    override fun onPositionDiscontinuity(
        oldPosition: Player.PositionInfo,
        newPosition: Player.PositionInfo,
        reason: Int,
    ) {
        if (reason == Player.DISCONTINUITY_REASON_SEEK) {
            touched = true
            capture()
            save()
        }
    }

    override fun onPlaybackStateChanged(playbackState: Int) {
        if (playbackState == Player.STATE_ENDED) {
            capture()
            save(completed = true)
            currentEpisodeId = null // so the transition caused by clearing doesn't save it again
            player.clearMediaItems()
        }
    }

    companion object {
        const val SAVE_EVERY_MS = 15_000L
    }
}
