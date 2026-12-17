/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.ui.library

import app.semapod.sema.data.library.EpisodeEntity
import app.semapod.sema.data.library.EpisodeListRow
import org.junit.Assert.assertEquals
import org.junit.Test

/** S1-26: the Library's "Continue listening" row. */
class ContinueListeningTest {
    private fun row(id: Long, position: Long = 30_000, completed: Boolean = false) = EpisodeListRow(
        episode = EpisodeEntity(
            id = id, podcastId = 1, stableId = "e$id", guid = null, title = "E$id", summary = null,
            contentHtml = null, link = null, pubDateMs = id, enclosureUrl = "https://cdn.example/$id.mp3",
            enclosureType = null, enclosureBytes = null, durationS = 100, season = null, episodeNumber = null,
            episodeType = null, explicit = null, imageUrl = null, chaptersUrl = null, chaptersType = null,
            firstSeenMs = 0,
        ),
        podcastTitle = "P", podcastImageUrl = null, positionMs = position, stateDurationMs = null,
        completed = completed, lastPlayedMs = id, downloadState = null, bytesDone = null, bytesTotal = null,
        favorite = false,
    )

    @Test
    fun keepsTheMostRecentOrderAndLeavesOutThePlayingEpisode() {
        val ids = ContinueListening.pick(listOf(row(9), row(7), row(5)), playing = 7).map { it.episode.id }
        assertEquals(listOf(9L, 5L), ids)
    }

    @Test
    fun onlyStartedUnfinishedEpisodesUpToTheLimit() {
        val rows = listOf(row(9, completed = true), row(8, position = 0)) + (1L..20L).map { row(100 + it) }
        val picked = ContinueListening.pick(rows, playing = null)
        assertEquals(ContinueListening.LIMIT, picked.size)
        assertEquals(101L, picked.first().episode.id)
    }
}
