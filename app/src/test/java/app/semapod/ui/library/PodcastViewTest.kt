/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.ui.library

import app.semapod.sema.data.download.DownloadState
import app.semapod.sema.data.library.EpisodeEntity
import app.semapod.sema.data.library.EpisodeListRow
import org.junit.Assert.assertEquals
import org.junit.Test

class PodcastViewTest {
    private fun row(id: Long, position: Long? = null, completed: Boolean? = null, download: DownloadState? = null) =
        EpisodeListRow(
            episode = EpisodeEntity(
                id = id, podcastId = 1, stableId = "e$id", guid = null, title = "E$id", summary = null,
                contentHtml = null, link = null, pubDateMs = id, enclosureUrl = "https://cdn.example/$id.mp3",
                enclosureType = null, enclosureBytes = null, durationS = 100, season = null, episodeNumber = null,
                episodeType = null, explicit = null, imageUrl = null, chaptersUrl = null, chaptersType = null,
                firstSeenMs = 0,
            ),
            podcastTitle = "P", podcastImageUrl = null, positionMs = position, stateDurationMs = null,
            completed = completed, lastPlayedMs = null, downloadState = download, bytesDone = null, bytesTotal = null,
            favorite = false,
        )

    // Newest first, as the DAO delivers them.
    private val rows = listOf(
        row(4),
        row(3, position = 30_000, completed = false),
        row(2, completed = true, download = DownloadState.DONE),
        row(1, download = DownloadState.DONE),
    )

    private fun ids(view: PodcastView) = view.apply(rows).map { it.episode.id }

    @Test
    fun filters() {
        assertEquals(listOf(4L, 3L, 2L, 1L), ids(PodcastView()))
        assertEquals(listOf(4L, 3L, 1L), ids(PodcastView(EpisodeShow.UNPLAYED)))
        assertEquals(listOf(3L), ids(PodcastView(EpisodeShow.IN_PROGRESS)))
        assertEquals(listOf(2L, 1L), ids(PodcastView(EpisodeShow.DOWNLOADED)))
    }

    @Test
    fun oldestFirstReversesTheFilteredList() {
        assertEquals(listOf(1L, 3L, 4L), ids(PodcastView(EpisodeShow.UNPLAYED, oldestFirst = true)))
    }
}
