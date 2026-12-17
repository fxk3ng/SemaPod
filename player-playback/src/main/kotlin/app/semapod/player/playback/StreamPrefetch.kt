/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.player.playback

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.cache.CacheWriter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import java.io.IOException

/**
 * Which bytes of a stream to fetch ahead (S5-27, ADR-023). On an unmetered network the whole file, in one go: one
 * fetch is one fill of inserted ads. On mobile data only [WINDOW_MS] ahead of the play head (Felix, 2026-12-11).
 */
object PrefetchPlan {
    const val WINDOW_MS = 10 * 60 * 1_000L

    /** A little before the play head, for the bytes per millisecond being an average over the whole file. */
    const val BEHIND_MS = 30_000L

    /** The byte range to hold, or null for the whole file. Null [length] or [durationMs]: nothing to plan yet. */
    fun range(unmetered: Boolean, positionMs: Long, durationMs: Long?, length: Long?): LongRange? {
        val duration = durationMs?.takeIf { it > 0 }
        if (unmetered || length == null || duration == null) return null
        val perMs = length.toDouble() / duration
        val from = ((positionMs - BEHIND_MS).coerceAtLeast(0) * perMs).toLong().coerceIn(0, length - 1)
        val to = ((positionMs + WINDOW_MS) * perMs).toLong().coerceIn(from, length - 1)
        return from..to
    }
}

/**
 * Fills [cache] ahead of what plays (S5-27): for the current item, when it is a stream and [gate] allows it. When
 * the file is complete, [listeners] hear it (the analysis starts). Runs on the player's thread; fetches on IO.
 */
@OptIn(UnstableApi::class)
internal class StreamPrefetch(
    private val context: Context,
    private val player: Player,
    private val cache: StreamCache,
    private val gate: StreamPrefetchGate,
    private val listeners: Set<StreamCacheListener>,
    private val scope: CoroutineScope,
) : Player.Listener {
    private var job: Job? = null
    private var episodeId: Long? = null

    /** Episodes whose completion was told; once per service. */
    private val told = mutableSetOf<Long>()

    fun attach() {
        player.addListener(this)
        follow(player.currentMediaItem)
    }

    override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) = follow(mediaItem)

    override fun onIsPlayingChanged(isPlaying: Boolean) {
        if (isPlaying && job?.isActive != true) follow(player.currentMediaItem, again = true)
    }

    private fun follow(item: MediaItem?, again: Boolean = false) {
        val id = item?.mediaId?.toLongOrNull()
        val uri = item?.localConfiguration?.uri
        if (id == episodeId && !again) return
        job?.cancel()
        episodeId = id
        if (id == null || uri == null || uri.scheme !in STREAMS) return
        job = scope.launch {
            if (!withContext(Dispatchers.IO) { gate.allows(id) }) return@launch
            run(id, DataSpec.Builder().setUri(uri).setKey(PlayedAudio.keyOf(id)).build())
        }
    }

    private suspend fun run(id: Long, whole: DataSpec) {
        var failures = 0
        while (failures < MAX_FAILURES) {
            if (withContext(Dispatchers.IO) { cache.isComplete(id) }) {
                if (told.add(id)) listeners.forEach { runCatching { it.completed(id) } }
                return
            }
            val range = PrefetchPlan.range(
                unmetered = unmetered(),
                positionMs = player.currentPosition,
                durationMs = player.duration.takeIf { it != C.TIME_UNSET },
                length = withContext(Dispatchers.IO) { cache.length(id) },
            )
            val spec = range?.let { whole.subrange(it.first, it.last - it.first + 1) } ?: whole
            try {
                fetch(spec)
                failures = 0
                if (range != null) listeners.forEach { runCatching { it.grew(id) } } // S5-27b: the look-ahead
            } catch (e: IOException) {
                failures++
                Log.i(TAG, "prefetch of $id stopped (${e.javaClass.simpleName}); retrying later")
            }
            // A whole file fetched is complete at the next check; a window follows the play head.
            if (!withContext(Dispatchers.IO) { cache.isComplete(id) }) delay(STEP_MS)
        }
    }

    /** Fetches what the cache lacks of [spec]; a cancelled coroutine cancels the fetch. */
    private suspend fun fetch(spec: DataSpec) {
        val writer = CacheWriter(cache.cached().createDataSource(), spec, null, null)
        val stop = currentCoroutineContext().job.invokeOnCompletion { writer.cancel() }
        try {
            runInterruptible(Dispatchers.IO) { writer.cache() }
        } catch (e: InterruptedException) {
            throw CancellationException("prefetch cancelled").apply { initCause(e) }
        } finally {
            stop.dispose()
        }
    }

    /** Unknown counts as metered: the window costs less if that's wrong. */
    private fun unmetered(): Boolean {
        val connectivity = context.getSystemService(ConnectivityManager::class.java)
        val caps = connectivity?.getNetworkCapabilities(connectivity.activeNetwork)
        return caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED) == true
    }

    fun release() {
        player.removeListener(this)
        job?.cancel()
    }

    private companion object {
        const val TAG = "StreamPrefetch"
        val STREAMS = setOf("http", "https")
        const val STEP_MS = 30_000L
        const val MAX_FAILURES = 5
    }
}
