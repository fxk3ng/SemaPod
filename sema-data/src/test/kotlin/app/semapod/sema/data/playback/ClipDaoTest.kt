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
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** S4-05: kept clips come newest first with their episode's facts, change in place, and links find episodes. */
@RunWith(RobolectricTestRunner::class)
class ClipDaoTest {
    private val db = Room.inMemoryDatabaseBuilder(
        ApplicationProvider.getApplicationContext(),
        SemaPodDatabase::class.java,
    )
        .allowMainThreadQueries()
        .build()
    private val clips = db.clipDao()

    @After
    fun close() = db.close()

    private suspend fun episode(feed: String, guid: String, pubDateMs: Long): Long {
        val p = db.podcastDao().insert(PodcastEntity(feedUrl = feed, title = "Backstube", subscribedAtMs = 1))
        val e = EpisodeEntity(
            podcastId = 0, stableId = guid, guid = guid, title = "Folge 12", summary = null, contentHtml = null,
            link = "https://a.example/12", pubDateMs = pubDateMs, enclosureUrl = "https://cdn.example.org/12.mp3",
            enclosureType = "audio/mpeg", enclosureBytes = null, durationS = 600, season = null, episodeNumber = null,
            episodeType = null, explicit = null, imageUrl = null, chaptersUrl = null, chaptersType = null,
            firstSeenMs = 0,
        )
        db.episodeDao().sync(p, listOf(IncomingEpisode(e, emptyList())), 1)
        return db.episodeDao().forPodcast(p).single().id
    }

    @Test
    fun clipsAreKeptChangedAndForgotten() = runTest {
        val e = episode("https://a.example/f", "g1", 1)
        val old = clips.save(ClipEntity(episodeId = e, startMs = 1_000, endMs = 9_000, title = "Mehl", createdMs = 1))
        clips.save(ClipEntity(episodeId = e, startMs = 2_000, endMs = 5_000, title = "Hefe", createdMs = 2))
        val rows = clips.observeAll().first()
        assertEquals(listOf("Hefe", "Mehl"), rows.map { it.clip.title })
        assertEquals("Folge 12" to "Backstube", rows[0].episodeTitle to rows[0].podcastTitle)
        assertEquals(600_000L, rows[0].durationMs)
        assertEquals(600_000L, clips.episodeDurationMs(e))

        clips.save(clips.get(old)!!.copy(tags = "Brot"))
        assertEquals(listOf("", "Brot"), clips.observeAll().first().map { it.clip.tags })
        clips.delete(old)
        assertEquals(1, clips.observeAll().first().size)
    }

    @Test
    fun aLinkFindsTheEpisodeByItsGuid() = runTest {
        episode("https://a.example/f", "https://a.example/?p=12", 1)
        val newer = episode("https://b.example/f", "https://a.example/?p=12", 2)
        assertEquals(newer, clips.episodeByGuid("https://a.example/?p=12"))
        assertNull(clips.episodeByGuid("other"))
    }
}
