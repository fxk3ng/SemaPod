/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.data.playback

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.semapod.sema.core.publisher.ChapterSource
import app.semapod.sema.core.sem.ChunkEmbedding
import app.semapod.sema.core.sem.EmbeddingKind
import app.semapod.sema.core.sem.StageRecord
import app.semapod.sema.core.sem.Vector
import app.semapod.sema.data.SemaPodDatabase
import app.semapod.sema.data.library.EpisodeEntity
import app.semapod.sema.data.library.IncomingEpisode
import app.semapod.sema.data.library.PodcastEntity
import app.semapod.sema.data.sem.SemChapterEntity
import app.semapod.sema.data.sem.SemDao
import app.semapod.sema.data.sem.SemStageEntity
import app.semapod.sema.data.sem.SemStore
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** S4-08: the queries behind the dashboard's cards. */
@RunWith(RobolectricTestRunner::class)
class DashboardDaoTest {
    private val db = Room.inMemoryDatabaseBuilder(
        ApplicationProvider.getApplicationContext(),
        SemaPodDatabase::class.java,
    )
        .allowMainThreadQueries()
        .build()
    private val dao = db.dashboardDao()

    @After
    fun close() = db.close()

    private fun episode(id: String, at: Long) = EpisodeEntity(
        podcastId = 0, stableId = id, guid = id, title = id, summary = null, contentHtml = null, link = null,
        pubDateMs = at, enclosureUrl = null, enclosureType = null, enclosureBytes = null, durationS = 600,
        season = null, episodeNumber = null, episodeType = null, explicit = null, imageUrl = null, chaptersUrl = null,
        chaptersType = null, firstSeenMs = 0,
    )

    @Test
    fun theQueueComesFirstThenWhatWasBegunThenTheNewest() = runTest {
        val p = db.podcastDao().insert(PodcastEntity(feedUrl = "https://a.example/f", title = "A", subscribedAtMs = 1))
        val names = listOf("old", "new", "begun", "done", "plain", "queued")
        db.episodeDao().sync(p, names.mapIndexed { i, id -> IncomingEpisode(episode(id, i + 1L), emptyList()) }, 1)
        val id = db.episodeDao().forPodcast(p).associate { it.stableId to it.id }
        db.semDao().insertChaptersForTest(names.filter { it != "plain" }.map { id.getValue(it) })
        val playback = db.playbackDao()
        playback.saveState(EpisodeStateEntity(id.getValue("begun"), 60_000, 500_000, false, 5))
        playback.saveState(EpisodeStateEntity(id.getValue("done"), 0, 500_000, true, 6))
        playback.replaceQueue(listOf(id.getValue("queued")))

        val rows = dao.observeUnfinished(10).first()
        assertEquals(listOf("queued", "begun", "new", "old"), rows.map { it.title })
        assertEquals(60_000L to 500_000L, rows[1].let { it.positionMs to it.durationMs })
        assertEquals(600_000L, rows[2].durationMs)
    }

    @Test
    fun totalsAreZeroBeforeAnythingIsHeardAndOutliveTheEpisode() = runTest {
        assertEquals(SavedTotals(0, 0, 0, 0), dao.observeTotals().first())
        db.listeningDao().save(ListeningEntity(77, 1, 2, 10, 5, 3, 2))
        db.listeningDao().save(ListeningEntity(77, 1, 3, 20, 6, 3, 2)) // the same stretch, longer by now
        assertEquals(SavedTotals(20, 6, 3, 2), dao.observeTotals().first())
        db.listeningDao().forget()
        assertEquals(0L, dao.observeTotals().first().heardMs)
    }

    @Test
    fun theMapKnowsWhatItIsMadeFrom() = runTest {
        assertNull(dao.embeddingModel())
        val empty = dao.observeMapState().first()
        val p = db.podcastDao().insert(PodcastEntity(feedUrl = "https://a.example/f", title = "A", subscribedAtMs = 1))
        db.episodeDao().sync(
            p,
            listOf("old", "new").mapIndexed { i, id ->
                IncomingEpisode(episode(id, i + 1L), emptyList())
            },
            1,
        )
        val ids = db.episodeDao().forPodcast(p).associate { it.stableId to it.id }
        val store = SemStore(db.semDao())
        ids.values.forEach {
            val one = ChunkEmbedding(EmbeddingKind.CHUNK, 0, 0, 10, Vector.of(floatArrayOf(1f, 0f)))
            store.saveEmbeddings(it, EmbeddingKind.CHUNK, listOf(one), StageRecord("embed", "m1", 1, "h", 1))
        }
        assertEquals("m1", dao.embeddingModel())
        assertEquals(listOf(ids["new"], ids["old"]), dao.mapped("m1", 10))
        assertEquals(emptyList<Long>(), dao.mapped("m2", 10))
        assertNotEquals(empty, dao.observeMapState().first())
    }

    private suspend fun SemDao.insertChaptersForTest(ids: List<Long>) = ids.forEach {
        val rows = listOf(SemChapterEntity(it, ChapterSource.AI, 0, null, "One", null))
        replaceChapters(it, ChapterSource.AI, rows, SemStageEntity(it, "chapters", "fake", 1, "", 1))
    }
}
