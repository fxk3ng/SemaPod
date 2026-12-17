/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.ui.library

import app.semapod.sema.data.library.PodcastWithCount
import org.junit.Assert.assertEquals
import org.junit.Test

class LibrarySortTest {
    private fun p(id: Long, title: String?, newest: Long?) =
        PodcastWithCount(id, "https://e.org/$id", title, null, null, null, null, false, 0, newest)

    private val shows = listOf(p(1, "beta", 100), p(2, "Alpha", 300), p(3, null, null), p(4, "Gamma", 300))

    @Test
    fun newestEpisodeFirstTiesByNameUndatedLast() {
        assertEquals(listOf(2L, 4L, 1L, 3L), shows.sortedFor(LibrarySort.NEWEST_EPISODE).map { it.id })
    }

    @Test
    fun nameIgnoresCaseAndFallsBackToTheFeedUrl() {
        assertEquals(listOf(2L, 1L, 4L, 3L), shows.sortedFor(LibrarySort.NAME).map { it.id })
    }
}
