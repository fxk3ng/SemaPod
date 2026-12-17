/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.data.sem

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.semapod.sema.core.sem.ChunkEmbedding
import app.semapod.sema.core.sem.EmbeddingKind
import app.semapod.sema.core.sem.StageRecord
import app.semapod.sema.core.sem.Vector
import app.semapod.sema.data.SemaPodDatabase
import app.semapod.sema.data.library.EpisodeEntity
import app.semapod.sema.data.library.IncomingEpisode
import app.semapod.sema.data.library.PodcastEntity
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.random.Random

@RunWith(RobolectricTestRunner::class)
class SemVectorStoreTest {
    private val db = Room.inMemoryDatabaseBuilder(
        ApplicationProvider.getApplicationContext(),
        SemaPodDatabase::class.java,
    )
        .allowMainThreadQueries()
        .build()
    private val store = SemStore(db.semDao())

    @After
    fun close() = db.close()

    @Test
    fun pagedSearchEqualsExhaustiveRankingAndIsolatesModels() = runTest {
        val rnd = Random(11)
        val episodes = episodes(4)
        val all = mutableListOf<Triple<Long, Int, Vector>>()
        episodes.forEach { ep ->
            val vectors = List(25) { Vector.of(FloatArray(DIM) { rnd.nextFloat() * 2 - 1 }) }
            store.saveEmbeddings(
                ep,
                EmbeddingKind.CHUNK,
                vectors.mapIndexed { i, v ->
                    ChunkEmbedding(EmbeddingKind.CHUNK, i, i * 30_000L, (i + 1) * 30_000L, v)
                },
                StageRecord("embed", MODEL, 1, "h", 1),
            )
            vectors.forEachIndexed { i, v -> all += Triple(ep, i, v) }
        }
        // Another model's vectors (same dims) and a different kind must never show up.
        store.saveEmbeddings(
            episodes[0],
            EmbeddingKind.CHAPTER,
            listOf(ChunkEmbedding(EmbeddingKind.CHAPTER, 0, 0, 1, Vector.of(FloatArray(DIM) { 1f }))),
            StageRecord("embed-chapters", MODEL, 1, "h", 1),
        )
        db.openHelper.writableDatabase.execSQL(
            "UPDATE sem_embedding SET modelId = 'other' WHERE episodeId = ${episodes[3]}",
        )

        val query = Vector.of(FloatArray(DIM) { rnd.nextFloat() * 2 - 1 })
        val vectors = SemVectorStore(db.semDao(), pageSize = 7) // many pages, last one partial
        val hits = vectors.nearest(query, MODEL, EmbeddingKind.CHUNK, k = 5)

        val expected = all.filter { it.first != episodes[3] }.sortedByDescending { query cosine it.third }.take(5)
        assertEquals(expected.map { it.first to it.second }, hits.map { it.episodeId to it.idx })
        assertTrue(hits.zipWithNext().all { (a, b) -> a.score >= b.score })

        val inOne = vectors.nearest(query, MODEL, EmbeddingKind.CHUNK, k = 3, episodeId = episodes[1])
        assertTrue(inOne.all { it.episodeId == episodes[1] } && inOne.size == 3)
        val otherDim = Vector.of(floatArrayOf(1f, 0f))
        assertTrue(vectors.nearest(otherDim, MODEL, EmbeddingKind.CHUNK, k = 3).isEmpty())
    }

    private suspend fun episodes(n: Int): List<Long> {
        val pid = db.podcastDao().insert(
            PodcastEntity(feedUrl = "https://feeds.example.org/v.xml", title = "Vectors", subscribedAtMs = 1),
        )
        db.episodeDao().sync(pid, List(n) { i -> IncomingEpisode(episode("e$i", i.toLong()), emptyList()) }, nowMs = 1)
        return db.episodeDao().forPodcast(pid).map { it.id }.sorted()
    }

    private fun episode(stableId: String, pubDate: Long) = EpisodeEntity(
        podcastId = 0, stableId = stableId, guid = stableId, title = stableId, summary = null, contentHtml = null,
        link = null, pubDateMs = pubDate, enclosureUrl = "https://cdn.example.org/$stableId.mp3",
        enclosureType = "audio/mpeg", enclosureBytes = null, durationS = null, season = null, episodeNumber = null,
        episodeType = null, explicit = null, imageUrl = null, chaptersUrl = null, chaptersType = null, firstSeenMs = 0,
    )

    private companion object {
        const val DIM = 16
        const val MODEL = "embed-test-v1"
    }
}
