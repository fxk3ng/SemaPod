/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.data.library

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.semapod.sema.data.SemaPodDatabase
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class NewEpisodeDaoTest {
    private val db = Room.inMemoryDatabaseBuilder(
        ApplicationProvider.getApplicationContext(),
        SemaPodDatabase::class.java,
    )
        .allowMainThreadQueries()
        .build()
    private val dao = db.newEpisodeDao()

    @After
    fun close() = db.close()

    private fun episode(stableId: String) = EpisodeEntity(
        podcastId = 0, stableId = stableId, guid = stableId, title = stableId, summary = null, contentHtml = null,
        link = null, pubDateMs = null, enclosureUrl = "https://cdn.example.org/$stableId.mp3",
        enclosureType = "audio/mpeg", enclosureBytes = null, durationS = 100, season = null, episodeNumber = null,
        episodeType = null, explicit = null, imageUrl = null, chaptersUrl = null, chaptersType = null, firstSeenMs = 0,
    )

    private suspend fun add(podcastId: Long, nowMs: Long, vararg ids: String) =
        db.episodeDao().sync(podcastId, ids.map { IncomingEpisode(episode(it), emptyList()) }, nowMs)

    @Test
    fun newEpisodesOfPodcastsWithTheBellInTheWindow() = runTest {
        assertNull(dao.latestFirstSeen())
        val a = db.podcastDao().insert(PodcastEntity(feedUrl = "https://a.example/f", title = "A", subscribedAtMs = 1))
        val b = db.podcastDao().insert(PodcastEntity(feedUrl = "https://b.example/f", title = "B", subscribedAtMs = 1))
        assertEquals(false, dao.observeNotifyNew(a).first())
        dao.setNotifyNew(a, true)
        assertEquals(true, dao.observeNotifyNew(a).first())
        add(a, 100, "a1")
        add(b, 200, "b1")
        add(a, 300, "a1", "a2")
        add(a, 400, "a1", "a2", "a3")
        assertEquals(400L, dao.latestFirstSeen())
        // (100, 300]: a2 only; b1 has no bell, a1 is at the bound, a3 is past it.
        assertEquals(listOf("a2" to "A"), dao.since(100, 300, 10).map { it.title to it.podcastTitle })
        assertEquals(listOf("a3", "a2"), dao.since(100, 400, 10).map { it.title })
        assertEquals(listOf("a3"), dao.since(100, 400, 1).map { it.title })
    }
}
