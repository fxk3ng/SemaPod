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
class LibraryDaoTest {
    private val db = Room.inMemoryDatabaseBuilder(
        ApplicationProvider.getApplicationContext(),
        SemaPodDatabase::class.java,
    )
        .allowMainThreadQueries()
        .build()
    private val podcasts = db.podcastDao()
    private val episodes = db.episodeDao()

    @After
    fun close() = db.close()

    private fun episode(stableId: String, title: String = stableId, pubDateMs: Long? = null) = EpisodeEntity(
        podcastId = 0, stableId = stableId, guid = stableId, title = title, summary = null, contentHtml = null,
        link = null, pubDateMs = pubDateMs, enclosureUrl = "https://cdn.example.org/$stableId.mp3",
        enclosureType = "audio/mpeg", enclosureBytes = null, durationS = null, season = null, episodeNumber = null,
        episodeType = null, explicit = null, imageUrl = null, chaptersUrl = null, chaptersType = null, firstSeenMs = 0,
    )

    private fun incoming(vararg e: EpisodeEntity) = e.map { IncomingEpisode(it, emptyList()) }

    private suspend fun subscribe(url: String = URL) =
        podcasts.insert(PodcastEntity(feedUrl = url, title = "Ridge Talk", subscribedAtMs = 1))

    @Test
    fun feedUrlIsUnique() = runTest {
        val id = subscribe()
        assertEquals(-1L, subscribe())
        assertEquals(id, podcasts.byFeedUrl(URL)?.id)
    }

    @Test
    fun syncInsertsThenUpdatesInPlace() = runTest {
        val pid = subscribe()
        assertEquals(
            SyncCounts(added = 2, updated = 0),
            episodes.sync(pid, incoming(episode("a", pubDateMs = 1), episode("b", pubDateMs = 2)), nowMs = 100),
        )
        val firstIds = episodes.forPodcast(pid).associate { it.stableId to it.id }

        // "a" renamed, "b" dropped from the feed, "c" new
        val counts = episodes.sync(
            pid,
            incoming(episode("a", title = "A (re-edit)", pubDateMs = 1), episode("c", pubDateMs = 3)),
            nowMs = 200,
        )
        assertEquals(SyncCounts(added = 1, updated = 1), counts)
        val rows = episodes.forPodcast(pid).associateBy { it.stableId }
        assertEquals(setOf("a", "b", "c"), rows.keys) // items gone from the feed are kept
        assertEquals(firstIds["a"], rows.getValue("a").id) // same row: downloads / play state survive
        assertEquals("A (re-edit)", rows.getValue("a").title)
        assertEquals(100L, rows.getValue("a").firstSeenMs)
        assertEquals(200L, rows.getValue("c").firstSeenMs)
        assertEquals(listOf("c", "b", "a"), episodes.forPodcast(pid).map { it.stableId }) // newest first
    }

    @Test
    fun duplicateStableIdsInOneFeedDoNotFail() = runTest {
        val pid = subscribe()
        assertEquals(
            1,
            episodes.sync(pid, incoming(episode("x", title = "first"), episode("x", title = "second")), 1).added,
        )
        assertEquals("first", episodes.forPodcast(pid).single().title)
    }

    @Test
    fun transcriptsAreReplacedPerSync() = runTest {
        val pid = subscribe()
        fun t(url: String) =
            EpisodeTranscriptEntity(episodeId = 0, url = url, type = "text/vtt", language = "en", rel = null)
        episodes.sync(
            pid,
            listOf(IncomingEpisode(episode("a"), listOf(t("https://e.org/a.vtt"), t("https://e.org/a.srt")))),
            1,
        )
        val id = episodes.forPodcast(pid).single().id
        assertEquals(2, episodes.transcripts(id).size)
        episodes.sync(pid, listOf(IncomingEpisode(episode("a"), listOf(t("https://e.org/a.json")))), 2)
        assertEquals(listOf("https://e.org/a.json"), episodes.transcripts(id).map { it.url })
    }

    @Test
    fun unsubscribeCascades() = runTest {
        val pid = subscribe()
        episodes.sync(pid, incoming(episode("a"), episode("b")), 1)
        podcasts.delete(pid)
        assertNull(podcasts.get(pid))
        assertEquals(emptyList<EpisodeEntity>(), episodes.forPodcast(pid))
    }

    @Test
    fun subscriptionListCountsEpisodes() = runTest {
        val a = subscribe()
        podcasts.insert(PodcastEntity(feedUrl = "https://b.example.org/feed", title = null, subscribedAtMs = 2))
        episodes.sync(a, incoming(episode("1", pubDateMs = 10), episode("2", pubDateMs = 20)), 1)
        val list = podcasts.observeSubscriptions().first()
        assertEquals(listOf("https://b.example.org/feed", URL), list.map { it.feedUrl }) // untitled sorts by URL
        val ridge = list.single { it.id == a }
        assertEquals(2, ridge.episodeCount)
        assertEquals(20L, ridge.newestEpisodeMs)
    }

    private companion object {
        const val URL = "https://feeds.example.org/ridge.xml"
    }

    @Test
    fun titlesCarryThePodcastAndFallBackToItsArtwork() = runTest {
        val show =
            PodcastEntity(
                feedUrl = "https://e.org/f",
                title = "Show",
                imageUrl = "https://e.org/p.jpg",
                subscribedAtMs = 0,
            )
        val id = podcasts.insert(show)
        episodes.sync(id, incoming(episode("a", pubDateMs = 5), episode("b").copy(imageUrl = "https://e.org/b.jpg")), 1)
        val rows = db.titleDao().observeTitles().first().sortedBy { it.title }
        assertEquals(listOf("a", "b"), rows.map { it.title })
        assertEquals(listOf("Show", "Show"), rows.map { it.podcastTitle })
        assertEquals(listOf("https://e.org/p.jpg", "https://e.org/b.jpg"), rows.map { it.imageUrl })
        assertEquals(5L, rows[0].pubDateMs)
    }
}
