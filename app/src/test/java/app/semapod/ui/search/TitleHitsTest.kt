/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.ui.search

import app.semapod.sema.data.library.EpisodeTitleRow
import app.semapod.sema.data.library.PodcastWithCount
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TitleHitsTest {
    private fun show(id: Long, title: String, author: String? = null) =
        PodcastWithCount(id, "https://e.org/$id", title, author, null, null, null, false, 0, null)

    private fun ep(id: Long, title: String, date: Long) = EpisodeTitleRow(id, 1, title, "NACHTSCHICHT.", date, null)

    private val shows =
        listOf(show(1, "NACHTSCHICHT."), show(2, "Max Feldmann Podcast", "Max Feldmann"), show(3, "Aufgeweckt!"))
    private val episodes = listOf(
        ep(10, "Die geheime Karte zu Roggens Herkunft", 100),
        ep(11, "Roggen und das neue Mehl", 50),
        ep(12, "Roggen und Europa", 200),
        ep(13, "Weizen im Gespräch", 300),
    )

    @Test
    fun podcastsMatchOnTitleOrAuthor() {
        assertEquals(listOf(2L), TitleHits.find("feldmann", shows, episodes).podcasts.map { it.id })
        assertEquals(listOf(1L), TitleHits.find("nacht", shows, episodes).podcasts.map { it.id })
    }

    @Test
    fun episodesRankByMatchThenNewest() {
        // Titles starting with "Roggen" first (newest of them first), then the word inside a title.
        assertEquals(listOf(12L, 11L, 10L), TitleHits.find("roggen", shows, episodes).episodes.map { it.episodeId })
    }

    @Test
    fun blankQueryFindsNothing() {
        assertTrue(TitleHits.find(" ", shows, episodes).isEmpty)
    }

    @Test
    fun episodeHitsAreCapped() {
        val many = (1..100L).map { ep(it, "Folge $it", it) }
        assertEquals(TitleHits.MAX_EPISODES, TitleHits.find("folge", shows, many).episodes.size)
    }
}
