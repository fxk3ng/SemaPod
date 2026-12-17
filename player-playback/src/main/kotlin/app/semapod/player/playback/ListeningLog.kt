/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.player.playback

import android.os.SystemClock
import androidx.annotation.OptIn
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import app.semapod.sema.core.listening.ListeningMeter
import app.semapod.sema.core.listening.Played
import app.semapod.sema.data.playback.ListeningDao
import app.semapod.sema.data.playback.ListeningEntity
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch

/**
 * Writes down how long the listener listens, when, and what speed, skipped silence and skipped ads save (S4-08).
 * It stays on the device. Measured by the real time between two looks at the player, which the service takes every
 * second while it plays; jumps are never counted as listening. S5-39: only while [enabled] (the Today tab is on).
 * Player-thread confined.
 */
internal class ListeningLog(
    private val player: Player,
    private val dao: ListeningDao,
    ioScope: CoroutineScope,
    private val skipsSilence: () -> Boolean,
    private val enabled: () -> Boolean = { true },
    private val wallClockMs: () -> Long = System::currentTimeMillis,
    private val elapsedMs: () -> Long = SystemClock::elapsedRealtime,
) : Player.Listener {
    private val writes = Channel<suspend () -> Unit>(Channel.UNLIMITED)
    private val meter = ListeningMeter()

    /** When and where the player was last looked at; null while it doesn't play. */
    private var mark: Mark? = null
    private var savedAt = 0L

    private data class Mark(val episodeId: Long, val atMs: Long, val positionMs: Long)

    init {
        ioScope.launch { for (write in writes) write() }
    }

    fun attach() {
        player.addListener(this)
        if (player.isPlaying) mark = markAt(player.currentPosition)
    }

    /** Call about once a second while playing. */
    fun onTick() {
        if (!player.isPlaying) return
        measure(player.currentPosition)
        mark = markAt(player.currentPosition)
        if (elapsedMs() - savedAt >= SAVE_EVERY_MS) save()
    }

    /** [ms] of an ad were jumped over; negative when it is played after all. */
    fun adSkipped(ms: Long) {
        if (enabled()) episode()?.let { meter.adSkipped(it, wallClockMs(), ms) }
    }

    fun saveNow() {
        if (player.isPlaying) onTick()
        save()
    }

    /** Suspends until everything saved so far has reached the DB. */
    suspend fun flush() {
        val done = CompletableDeferred<Unit>()
        writes.send { done.complete(Unit) }
        done.await()
    }

    override fun onIsPlayingChanged(isPlaying: Boolean) {
        if (isPlaying) {
            mark = markAt(player.currentPosition)
        } else {
            measure(player.currentPosition)
            mark = null
            save()
        }
    }

    @OptIn(UnstableApi::class)
    override fun onPositionDiscontinuity(
        oldPosition: Player.PositionInfo,
        newPosition: Player.PositionInfo,
        reason: Int,
    ) {
        // Skipped silence is what the difference between time and position is there to find.
        if (reason == Player.DISCONTINUITY_REASON_SILENCE_SKIP || mark == null) return
        measure(oldPosition.positionMs)
        if (oldPosition.mediaItem?.mediaId != newPosition.mediaItem?.mediaId) save()
        mark = markAt(newPosition.positionMs)
    }

    private fun episode(): Long? = player.currentMediaItem?.mediaId?.toLongOrNull()

    private fun markAt(positionMs: Long): Mark? = episode()?.let { Mark(it, elapsedMs(), positionMs) }

    private fun measure(positionMs: Long) {
        val from = mark?.takeIf { enabled() } ?: return
        val played = Played(
            tookMs = elapsedMs() - from.atMs,
            advancedMs = positionMs - from.positionMs,
            speed = player.playbackParameters.speed,
            skipsSilence = skipsSilence(),
        )
        meter.heard(from.episodeId, wallClockMs(), played)
    }

    private fun save() {
        savedAt = elapsedMs()
        // A tap on play and pause again is not listening.
        val stretch = meter.current?.takeIf { it.heardMs >= MIN_HEARD_MS } ?: return
        writes.trySend { dao.save(ListeningEntity.of(stretch)) }
    }

    private companion object {
        const val SAVE_EVERY_MS = 15_000L
        const val MIN_HEARD_MS = 2_000L
    }
}
