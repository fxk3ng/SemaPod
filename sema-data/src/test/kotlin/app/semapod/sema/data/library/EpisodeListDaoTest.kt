/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.data.library

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.semapod.sema.data.SemaPodDatabase
import app.semapod.sema.data.download.DownloadEntity
import app.semapod.sema.data.download.DownloadState
import app.semapod.sema.data.playback.EpisodeStateEntity
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class EpisodeListDaoTest {
    private val db = Room.inMemoryDatabaseBuilder(
        ApplicationProvider.getApplicationContext(),
        SemaPodDatabase::class.java,
    )
        .allowMainThreadQueries()
        .build()
    private val lists = db.episodeListDao()
    private val marks = db.episodeMarksDao()

    @After
    fun close() = db.close()

    private fun episode(stableId: String, pubDateMs: Long?) = EpisodeEntity(
        podcastId = 0, stableId = stableId, guid = stableId, title = stableId, summary = null, contentHtml = null,
        link = null, pubDateMs = pubDateMs, enclosureUrl = "https://cdn.example.org/$stableId.mp3",
        enclosureType = "audio/mpeg", enclosureBytes = null, durationS = 100, season = null, episodeNumber = null,
        episodeType = null, explicit = null, imageUrl = null, chaptersUrl = null, chaptersType = null, firstSeenMs = 0,
    )

    /** S5-38 */
    @Test
    fun releasesOfASpanNewestFirstWithoutTheUndated() = runTest {
        library()
        val dao = db.releaseDao()
        assertEquals(ReleaseSpan(1_000, 3_000), dao.observeSpan().first())
        assertEquals(listOf(1_000L, 2_000L), dao.observeTimes(1_000, 3_000).first().sorted())
        assertEquals(listOf("b1", "a1"), dao.observeReleased(1_000, 3_000).first().map { it.episode.stableId })
        assertEquals(emptyList<EpisodeListRow>(), dao.observeReleased(3_001, 9_000).first())
    }

    /** Two podcasts; returns episode ids by stableId. */
    private suspend fun library(): Map<String, Long> {
        val a = db.podcastDao().insert(PodcastEntity(feedUrl = "https://a.example/f", title = "A", subscribedAtMs = 1))
        val b = db.podcastDao().insert(PodcastEntity(feedUrl = "https://b.example/f", title = "B", subscribedAtMs = 1))
        db.episodeDao().sync(
            a,
            listOf(episode("a1", 1_000), episode("a2", 3_000)).map {
                IncomingEpisode(it, emptyList())
            },
            1,
        )
        db.episodeDao().sync(
            b,
            listOf(episode("b1", 2_000), episode("b2", null)).map {
                IncomingEpisode(it, emptyList())
            },
            1,
        )
        return (db.episodeDao().forPodcast(a) + db.episodeDao().forPodcast(b)).associate { it.stableId to it.id }
    }

    @Test
    fun newestRunsAcrossAllPodcastsUndatedLast() = runTest {
        library()
        val rows = lists.observeNewest(10).first()
        assertEquals(listOf("a2", "b1", "a1", "b2"), rows.map { it.episode.stableId })
        assertEquals("A", rows.first().podcastTitle)
        assertEquals(listOf("a2", "b1"), lists.observeNewest(2).first().map { it.episode.stableId })
    }

    @Test
    fun progressDownloadsAndFavoritesShowInTheirLists() = runTest {
        val id = library()
        db.playbackDao().saveState(
            EpisodeStateEntity(id.getValue("a1"), 40_000, 100_000, completed = false, lastPlayedMs = 5),
        )
        db.playbackDao().saveState(
            EpisodeStateEntity(id.getValue("b1"), 0, 100_000, completed = true, lastPlayedMs = 9),
        )
        db.downloadDao().save(
            DownloadEntity(id.getValue("a2"), DownloadState.DONE, auto = false, requestedMs = 1, completedMs = 2),
        )
        marks.setFavorite(id.getValue("b2"), favorite = true, nowMs = 7)

        val progress = lists.observeInProgress().first().single()
        assertEquals("a1", progress.episode.stableId)
        assertEquals(0.4f, progress.progress!!, 0.001f)
        assertEquals(listOf("a2"), lists.observeDownloaded().first().map { it.episode.stableId })
        assertEquals(listOf("b2"), lists.observeFavorites().first().map { it.episode.stableId })
        assertEquals(listOf("b1", "a1"), lists.observeHistory(10).first().map { it.episode.stableId })

        marks.setFavorite(id.getValue("b2"), favorite = false, nowMs = 8)
        assertTrue(lists.observeFavorites().first().isEmpty())
    }

    @Test
    fun markingPlayedKeepsItOutOfTheHistoryAndUnplayedStartsOver() = runTest {
        val id = library()
        db.playbackDao().saveState(
            EpisodeStateEntity(id.getValue("a1"), 40_000, 100_000, completed = false, lastPlayedMs = 5),
        )
        marks.setPlayed(listOf(id.getValue("a1"), id.getValue("a2")), played = true)

        val a2 = lists.observeEpisode(id.getValue("a2")).first()!!
        assertTrue(a2.played)
        assertEquals(listOf("a1"), lists.observeHistory(10).first().map { it.episode.stableId }) // a2 never listened
        assertEquals(0L, lists.observeEpisode(id.getValue("a1")).first()!!.positionMs)

        marks.setPlayed(listOf(id.getValue("a1")), played = false)
        val a1 = lists.observeEpisode(id.getValue("a1")).first()!!
        assertFalse(a1.played)
        assertFalse(a1.inProgress)
    }

    @Test
    fun episodesUpToIncludesTheGivenDateAndUndatedOnes() = runTest {
        val id = library()
        val podcastA = db.episodeDao().get(id.getValue("a1"))!!.podcastId
        assertEquals(setOf(id.getValue("a1")), marks.episodesUpTo(podcastA, 1_000).toSet())
        assertEquals(setOf(id.getValue("a1"), id.getValue("a2")), marks.episodesUpTo(podcastA, 3_000).toSet())
    }
}
