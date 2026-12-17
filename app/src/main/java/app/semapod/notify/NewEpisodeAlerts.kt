/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.notify

import app.semapod.sema.data.library.NewEpisode
import app.semapod.sema.data.library.NewEpisodeDao

/** Where the last check stopped (ms, an episode's firstSeenMs); null before the first check. */
interface Watermark {
    fun get(): Long?

    fun set(value: Long)
}

/**
 * New-episode alerts (S1-17), run after every feed refresh. An episode counts as new when it was first seen after
 * the watermark, so a podcast's back catalogue (first fetch, or the bell switched on later) never notifies, and the
 * very first check only sets the watermark.
 */
class NewEpisodeAlerts(
    private val dao: NewEpisodeDao,
    private val watermark: Watermark,
    private val post: (List<NewEpisode>) -> Unit,
) {
    suspend fun check() {
        // Read the bound first: an episode added during the check is left for the next one.
        val latest = dao.latestFirstSeen() ?: return
        val since = watermark.get()
        val fresh = if (since == null) emptyList() else dao.since(since, latest, MAX_ALERTS)
        watermark.set(maxOf(since ?: latest, latest))
        if (fresh.isNotEmpty()) post(fresh)
    }

    companion object {
        /** More than this in one refresh is a feed glitch or a long time offline; the summary says how many. */
        const val MAX_ALERTS = 50
    }
}
