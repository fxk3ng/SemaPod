/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.data.playback

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.semapod.sema.data.SemaPodDatabase
import app.semapod.sema.data.library.EpisodeEntity
import app.semapod.sema.data.library.IncomingEpisode
import app.semapod.sema.data.library.PodcastEntity
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** S5-16: playlists keep their order, take an episode once, and go without taking episodes along. */
@RunWith(RobolectricTestRunner::class)
class PlaylistDaoTest {
    private val db = Room.inMemoryDatabaseBuilder(
        ApplicationProvider.getApplicationContext(),
        SemaPodDatabase::class.java,
    )
        .allowMainThreadQueries()
        .build()
    private val lists = db.playlistDao()

    @After
    fun close() = db.close()

    private suspend fun episodes(): Map<String, Long> {
        val p = db.podcastDao().insert(PodcastEntity(feedUrl = "https://a.example/f", title = "A", subscribedAtMs = 1))
        val eps = listOf("e1", "e2", "e3").mapIndexed { i, id -> IncomingEpisode(episode(id, i.toLong()), emptyList()) }
        db.episodeDao().sync(p, eps, 1)
        return db.episodeDao().forPodcast(p).associate { it.stableId to it.id }
    }

    private fun episode(stableId: String, pubDateMs: Long) = EpisodeEntity(
        podcastId = 0, stableId = stableId, guid = stableId, title = stableId, summary = null, contentHtml = null,
        link = null, pubDateMs = pubDateMs, enclosureUrl = "https://cdn.example.org/$stableId.mp3",
        enclosureType = "audio/mpeg", enclosureBytes = null, durationS = 100, season = null, episodeNumber = null,
        episodeType = null, explicit = null, imageUrl = null, chaptersUrl = null, chaptersType = null, firstSeenMs = 0,
    )

    @Test
    fun episodesGoInOnceInOrderAndMove() = runTest {
        val e = episodes()
        val run = lists.create("Run", 1)
        listOf("e3", "e1", "e3", "e2").forEach { lists.add(run, e.getValue(it), 2) }
        assertEquals(listOf("e3", "e1", "e2").map(e::getValue), lists.episodeIds(run))
        lists.reorder(run, listOf("e1", "e2", "e3").map(e::getValue))
        assertEquals(
            listOf("e1", "e2", "e3"),
            db.episodeListDao().observePlaylist(run).first().map {
                it.episode.stableId
            },
        )
        lists.remove(run, e.getValue("e2"))
        lists.add(run, e.getValue("e2"), 3)
        assertEquals(listOf("e1", "e3", "e2").map(e::getValue), lists.episodeIds(run))
        val summary = lists.observePlaylists().first().single()
        assertEquals(3, summary.count)
        assertEquals(300L, summary.totalS)
    }

    @Test
    fun deletingAPlaylistKeepsTheEpisodesAndOtherPlaylists() = runTest {
        val e = episodes()
        val a = lists.create("b list", 1)
        val b = lists.create("A list", 1)
        lists.add(a, e.getValue("e1"), 1)
        lists.add(b, e.getValue("e1"), 1)
        assertEquals(setOf(a, b), lists.observeMembership(e.getValue("e1")).first().toSet())
        assertEquals(listOf("A list", "b list"), lists.observePlaylists().first().map { it.name })
        lists.delete(a)
        assertEquals(listOf(b), lists.observeMembership(e.getValue("e1")).first())
        assertEquals(3, db.episodeDao().forPodcast(db.podcastDao().all().single().id).size)
        assertEquals(1, lists.observePlaylists().first().single { it.id == b }.count)
    }
}
