/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.data.search

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.semapod.ai.api.AiProviders
import app.semapod.ai.api.DefaultCapabilityRouter
import app.semapod.ai.fake.FakeEmbedder
import app.semapod.sema.core.publisher.Chapter
import app.semapod.sema.core.publisher.ChapterSource
import app.semapod.sema.core.search.LibrarySearch
import app.semapod.sema.core.search.MatchKind
import app.semapod.sema.core.search.Snippet
import app.semapod.sema.core.sem.ChunkEmbedding
import app.semapod.sema.core.sem.EmbeddingKind
import app.semapod.sema.core.sem.FtsQuery
import app.semapod.sema.core.sem.SemSpeaker
import app.semapod.sema.core.sem.StageRecord
import app.semapod.sema.core.sem.Utterance
import app.semapod.sema.core.sem.Vector
import app.semapod.sema.data.SemaPodDatabase
import app.semapod.sema.data.library.EpisodeEntity
import app.semapod.sema.data.library.IncomingEpisode
import app.semapod.sema.data.library.PodcastEntity
import app.semapod.sema.data.publisher.ChapterOrigin
import app.semapod.sema.data.publisher.PublisherChapterEntity
import app.semapod.sema.data.publisher.PublisherImportEntity
import app.semapod.sema.data.publisher.PublisherSegmentEntity
import app.semapod.sema.data.sem.SemStore
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class RoomSearchIndexTest {
    private val db = Room.inMemoryDatabaseBuilder(
        ApplicationProvider.getApplicationContext(),
        SemaPodDatabase::class.java,
    )
        .allowMainThreadQueries()
        .build()
    private val index = RoomSearchIndex(db)
    private val sem = SemStore(db.semDao())

    @After
    fun close() = db.close()

    @Test
    fun publisherTranscriptsAreSearchableUntilTheEpisodeIsAnalysed() = runTest {
        val (old, new) = episodes(2)
        segments(old, "Welcome to the café", "We bake sourdough today")
        segments(new, "More sourdough, now with rye")

        val hits = index.lexical(FtsQuery.build("cafe")!!, 10)
        assertEquals(listOf(old to 0L), hits.map { it.episodeId to it.startMs })
        assertEquals("Welcome to the café" to listOf(15..18), Snippet.parse(hits.single().snippet))
        // Newest episode first; prefix match on the last word.
        assertEquals(listOf(new, old), index.lexical(FtsQuery.build("sourd")!!, 10).map { it.episodeId })

        // Re-import replaces the index rows, it doesn't add to them.
        segments(old, "Only rye here")
        assertEquals(listOf(new, old), index.lexical(FtsQuery.build("rye")!!, 10).map { it.episodeId })
        assertTrue(index.lexical(FtsQuery.build("cafe")!!, 10).isEmpty())

        // Once analysed, the episode is searched by its SEM utterances only.
        sem.saveUtterances(old, listOf(Utterance("A", 5_000, 9_000, "Rye, analysed", 0, 1)), stage("merge"))
        assertEquals(
            listOf(old to 5_000L, new to 0L),
            index.lexical(FtsQuery.build("rye")!!, 10).map {
                it.episodeId to
                    it.startMs
            },
        )
    }

    @Test
    fun meaningHitsCarryTheirTranscriptTextAndChaptersFollowPrecedence() = runTest {
        val (ep) = episodes(1)
        sem.saveUtterances(
            ep,
            listOf(
                Utterance("A", 0, 10_000, "Starter care", 0, 1),
                Utterance("B", 10_000, 20_000, "feed it daily", 2, 3),
            ),
            stage("merge"),
        )
        val v = FakeEmbedder(dim = DIM).embed(listOf("starter care")).single()
        sem.saveEmbeddings(
            ep,
            EmbeddingKind.CHUNK,
            listOf(ChunkEmbedding(EmbeddingKind.CHUNK, 0, 0, 20_000, Vector.of(v))),
            stage(MODEL),
        )
        val hits = index.semantic(v, MODEL, 10, minScore = 0.5f)
        assertEquals("Starter care feed it daily", hits.single().snippet)
        assertTrue(index.semantic(v, "other-model", 10, minScore = 0.5f).isEmpty())

        sem.saveChapters(ep, ChapterSource.AI, listOf(Chapter(0, null, "AI", ChapterSource.AI)), stage("chapters"))
        assertEquals(listOf("AI"), index.chapters(ep).map { it.title })
        db.publisherDao().save(
            importState(ep),
            listOf(PublisherChapterEntity(ep, 0, null, "Pub", null, null, true)),
            null,
        )
        assertEquals(listOf("Pub"), index.chapters(ep).map { it.title })
        sem.saveChapters(ep, ChapterSource.USER, listOf(Chapter(0, null, "Mine", ChapterSource.USER)), null)
        assertEquals(listOf("Mine"), index.chapters(ep).map { it.title })
    }

    @Test
    fun librarySearchEndToEndWithTheFakeEmbedder() = runTest {
        val (ep) = episodes(1)
        sem.saveUtterances(ep, listOf(Utterance("A", 0, 10_000, "sourdough starter care", 0, 2)), stage("merge"))
        val embedder = FakeEmbedder(dim = DIM)
        val v = embedder.embed(listOf("sourdough starter care")).single()
        sem.saveEmbeddings(
            ep,
            EmbeddingKind.CHUNK,
            listOf(ChunkEmbedding(EmbeddingKind.CHUNK, 0, 0, 10_000, Vector.of(v))),
            stage(embedder.id),
        )
        sem.saveChapters(ep, ChapterSource.AI, listOf(Chapter(0, null, "Bread", ChapterSource.AI)), stage("chapters"))

        val results = LibrarySearch(
            RoomSearchIndex(db),
            DefaultCapabilityRouter(AiProviders(embedders = listOf(embedder))),
        )
            .search("sourdough starter")
        assertTrue(results.semanticUsed)
        with(results.cards.single()) {
            assertEquals("Bread", chapterTitle)
            assertEquals(setOf(MatchKind.TEXT, MatchKind.MEANING), matches)
        }
    }

    /** S3-04: "topic X by person A". */
    @Test
    fun aPersonLimitsWordAndMeaningHitsToWhatTheySay() = runTest {
        val (ep, other) = episodes(2)
        val said = listOf(
            Utterance("S1", 0, 5_000, "Is sourdough worth the effort?", 0, 4),
            Utterance(
                "S2",
                5_000,
                30_000,
                "Sourdough needs time, a starter and patience, and it keeps for days",
                5,
                16,
            ),
            Utterance("S1", 30_000, 60_000, "Now for something completely different, the weather and the news", 17, 26),
            Utterance("S2", 60_000, 61_000, "Yes", 27, 27),
        )
        val names = listOf(SemSpeaker("S1", null, "Max Weber", 35_000), SemSpeaker("S2", null, "Anna Berg", 26_000))
        sem.saveMerged(ep, emptyList(), said, names, stage("merge"))
        sem.saveUtterances(other, listOf(Utterance("S1", 0, 5_000, "More sourdough", 0, 1)), stage("merge"))
        val v = floatArrayOf(1f, 0f, 0f, 0f)
        val chunks = listOf(0L to 30_000L, 30_000L to 61_000L).mapIndexed { i, (from, to) ->
            ChunkEmbedding(EmbeddingKind.CHUNK, i, from, to, Vector.of(v))
        }
        sem.saveEmbeddings(ep, EmbeddingKind.CHUNK, chunks, stage(MODEL))

        assertEquals(listOf("Max Weber", "Anna Berg"), index.people.first())
        val words = FtsQuery.build("sourdough")!!
        assertEquals(3, index.lexical(words, 10).size)
        assertEquals(listOf(5_000L), index.lexical(words, 10, "anna berg").map { it.startMs })
        assertTrue(index.lexical(words, 10, "Ida Jung").isEmpty())

        val hit = index.semantic(v, MODEL, 10, 0.5f, "Anna Berg").single() // "Yes" is no part of the second stretch
        assertEquals(5_000L, hit.startMs)
        assertTrue(hit.snippet.startsWith("Sourdough needs time"))
    }

    private suspend fun segments(ep: Long, vararg texts: String) = db.publisherDao().save(
        importState(ep),
        null,
        texts.mapIndexed { i, t -> PublisherSegmentEntity(ep, i, i * 2_000L, i * 2_000L + 2_000, t, null) },
    )

    private fun importState(ep: Long) =
        PublisherImportEntity(ep, ChapterOrigin.NONE, true, true, true, null, null, 1, null)

    private fun stage(model: String) = StageRecord("s", model, 1, "h", 1)

    private suspend fun episodes(n: Int): List<Long> {
        val pid = db.podcastDao().insert(
            PodcastEntity(feedUrl = "https://feeds.example.org/s.xml", title = "S", subscribedAtMs = 1),
        )
        db.episodeDao().sync(pid, List(n) { i -> IncomingEpisode(episode("e$i", i.toLong()), emptyList()) }, nowMs = 1)
        return db.episodeDao().forPodcast(pid).sortedBy { it.pubDateMs }.map { it.id }
    }

    private fun episode(stableId: String, pubDate: Long) = EpisodeEntity(
        podcastId = 0, stableId = stableId, guid = stableId, title = stableId, summary = null, contentHtml = null,
        link = null, pubDateMs = pubDate, enclosureUrl = "https://cdn.example.org/$stableId.mp3",
        enclosureType = "audio/mpeg", enclosureBytes = null, durationS = null, season = null, episodeNumber = null,
        episodeType = null, explicit = null, imageUrl = null, chaptersUrl = null, chaptersType = null, firstSeenMs = 0,
    )

    private companion object {
        const val DIM = 32
        const val MODEL = "embed-test-v1"
    }
}
