/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.data.sem

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.semapod.sema.core.publisher.Chapter
import app.semapod.sema.core.publisher.ChapterSource
import app.semapod.sema.core.sem.AdSegment
import app.semapod.sema.core.sem.AdType
import app.semapod.sema.core.sem.ChapterNote
import app.semapod.sema.core.sem.ChunkEmbedding
import app.semapod.sema.core.sem.EmbeddingKind
import app.semapod.sema.core.sem.EntityType
import app.semapod.sema.core.sem.EpisodeSummary
import app.semapod.sema.core.sem.KeyQuote
import app.semapod.sema.core.sem.LoudnessStats
import app.semapod.sema.core.sem.Mention
import app.semapod.sema.core.sem.SemEntity
import app.semapod.sema.core.sem.SemSpeaker
import app.semapod.sema.core.sem.SemWord
import app.semapod.sema.core.sem.StageRecord
import app.semapod.sema.core.sem.Utterance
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

@RunWith(RobolectricTestRunner::class)
class SemStoreTest {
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
    fun syncReplacesWordsAndOnlyItsOwnAdsInOneGo() = runTest {
        val (ep, _) = episodes()
        val hostRead = AdSegment(300_000, 330_000, AdType.HOST_READ, "Acme", 0.8f, setOf("llm"))
        store.saveAds(
            ep,
            listOf(hostRead, AdSegment(1_000, 20_000, AdType.DAI, null, 0.9f, setOf("sync"))),
            stage("ads"),
        )
        val words = listOf(SemWord("Hallo", 31_000, 31_400, 1f))
        val dai = listOf(AdSegment(1_000, 30_000, AdType.DAI, null, 0.9f, setOf("sync")))

        store.saveSynced(ep, words, dai, "sync", "{}", stage("sync"))

        val sem = store.load(ep)
        assertEquals(words, sem.words)
        assertEquals(dai + hostRead, sem.ads)
        assertEquals("{}", store.artifact(ep, "sync"))
        assertTrue("sync" in sem.stages)
    }

    @Test
    fun everyPartRoundTripsWithItsStageRecord() = runTest {
        val (ep, _) = episodes()
        val words = listOf(SemWord("Hallo", 0, 400, 0.9f, "S1", "de"), SemWord("zusammen", 400, 900, 0.8f, "S1", "de"))
        val utterances = listOf(Utterance("S1", 0, 900, "Hallo zusammen", 0, 1))
        val speakers = listOf(
            SemSpeaker("S1", Vector.of(floatArrayOf(1f, 2f, 2f)), "Anna", null, 900, LoudnessStats(-18.2, 6.5, -1.4)),
            SemSpeaker("S2", null),
        )
        val chapters =
            listOf(
                Chapter(0, 60_000, "Intro", ChapterSource.AI, "Greeting."),
                Chapter(60_000, null, "Main", ChapterSource.AI),
            )
        val ads = listOf(AdSegment(120_000, 150_000, AdType.MIDROLL, "Acme", 0.93f, setOf("position", "llm")))
        val entities =
            listOf(
                SemEntity(
                    EntityType.PERSON,
                    "Ada Lovelace",
                    listOf(Mention(5_000, 6_000), Mention(9_000, 9_500)),
                    "Q7259",
                ),
            )
        val summary =
            EpisodeSummary(listOf("One", "Two", "Three"), "A paragraph.", listOf("history", "computing"), "de")
        val embeddings =
            listOf(ChunkEmbedding(EmbeddingKind.CHUNK, 0, 0, 30_000, Vector.of(floatArrayOf(0.1f, 0.2f, 0.3f))))

        store.saveWords(ep, words, stage("asr"))
        store.saveUtterances(ep, utterances, stage("merge"))
        store.saveSpeakers(ep, speakers, stage("diarize"))
        store.saveChapters(ep, ChapterSource.AI, chapters, stage("chapters"))
        store.saveAds(ep, ads, stage("ads"))
        store.saveEntities(ep, entities, stage("entities"))
        store.saveSummary(ep, summary, stage("summary"))
        store.saveEmbeddings(ep, EmbeddingKind.CHUNK, embeddings, stage("embed"))

        val sem = store.load(ep)
        assertEquals(words, sem.words)
        assertEquals(utterances, sem.utterances)
        assertEquals(speakers, sem.speakers)
        assertEquals(chapters, sem.chapters)
        assertEquals(ads, sem.ads)
        assertEquals(entities, sem.entities)
        assertEquals(summary, sem.summary)
        assertEquals(embeddings, sem.embeddings)
        assertEquals(
            setOf("asr", "merge", "diarize", "chapters", "ads", "entities", "summary", "embed"),
            sem.stages.keys,
        )
        assertEquals("model-asr", sem.stages.getValue("asr").modelId)
    }

    @Test
    fun rerunningAStageReplacesOnlyItsOutputAndKeepsUserChapters() = runTest {
        val (ep, _) = episodes()
        store.saveChapters(ep, ChapterSource.USER, listOf(Chapter(30_000, null, "My bit", ChapterSource.USER)), null)
        store.saveChapters(
            ep,
            ChapterSource.AI,
            listOf(Chapter(0, null, "Old", ChapterSource.AI)),
            stage("chapters", 1),
        )
        store.saveWords(ep, listOf(SemWord("a", 0, 1, 1f)), stage("asr"))

        store.saveChapters(
            ep,
            ChapterSource.AI,
            listOf(Chapter(0, null, "New", ChapterSource.AI)),
            stage("chapters", 2),
        )
        val sem = store.load(ep)
        assertEquals(listOf("New", "My bit"), sem.chapters.map { it.title })
        assertEquals(2, sem.stages.getValue("chapters").stageVersion)
        assertEquals(1, sem.words.size)

        store.clearAnalysis(ep)
        val cleared = store.load(ep)
        assertEquals(listOf("My bit"), cleared.chapters.map { it.title })
        assertTrue(cleared.words.isEmpty() && cleared.stages.isEmpty())
    }

    @Test
    fun fullTextSearchFindsPrefixesAndDiacriticsAndFollowsReplacements() = runTest {
        val (ep1, ep2) = episodes()
        store.saveUtterances(
            ep1,
            listOf(
                Utterance("S1", 0, 5_000, "Welcome back to the café podcast", 0, 5),
                Utterance("S2", 5_000, 9_000, "Today: sourdough and fermentation", 6, 9),
            ),
            stage("merge"),
        )
        store.saveUtterances(
            ep2,
            listOf(Utterance("S1", 1_000, 3_000, "Fermented hot sauce, part two", 0, 4)),
            stage("merge"),
        )

        assertEquals(listOf(ep1), store.search("cafe").map { it.episodeId })
        val ferment = store.search("ferment")
        assertEquals(setOf(ep1 to 5_000L, ep2 to 1_000L), ferment.map { it.episodeId to it.startMs }.toSet())
        assertEquals(listOf(ep2), store.search("ferment", episodeId = ep2).map { it.episodeId })
        assertTrue(store.search("sourdough ferm").single().snippet.contains("[sourdough]"))
        // FTS operators and quotes in user input are just text, not syntax errors.
        assertTrue(store.search("\"OR NEAR -sauce").isEmpty())
        assertTrue(store.search("  ,;  ").isEmpty())

        // Replacing the utterances re-indexes: old text gone, new text found.
        store.saveUtterances(ep1, listOf(Utterance("S1", 0, 2_000, "Completely different words", 0, 2)), stage("merge"))
        assertEquals(listOf(ep2), store.search("ferment").map { it.episodeId })
        assertEquals(listOf(ep1), store.search("different").map { it.episodeId })
    }

    @Test
    fun deletingTheEpisodeDeletesItsSemAndIndexEntries() = runTest {
        val (ep, other) = episodes()
        store.saveUtterances(ep, listOf(Utterance("S1", 0, 1_000, "unique marker words", 0, 2)), stage("merge"))
        store.saveEntities(ep, listOf(SemEntity(EntityType.TOPIC, "x", listOf(Mention(0, 1)))), stage("entities"))
        store.saveUtterances(other, listOf(Utterance("S1", 0, 1_000, "something else", 0, 1)), stage("merge"))
        db.openHelper.writableDatabase.execSQL("DELETE FROM episode WHERE id = $ep")
        assertTrue(store.search("marker").isEmpty())
        assertTrue(store.load(ep).let { it.utterances.isEmpty() && it.entities.isEmpty() && it.stages.isEmpty() })
        assertEquals(1, store.search("something").size)
    }

    @Test
    fun mergeReplacesWordsUtterancesAndSpeakersTogetherAndKeepsPublisherNames() = runTest {
        val (ep, _) = episodes()
        store.saveWords(ep, listOf(SemWord("Hallo", 0, 400, 0.9f, "pub:Anna", "de", "Anna")), stage("align"))
        val words = listOf(SemWord("Hallo", 0, 400, 0.9f, "A", "de", "Anna"), SemWord("Ben", 500, 800, 0.8f, "B", "de"))
        store.saveMerged(
            ep,
            words,
            listOf(Utterance("A", 0, 400, "Hallo", 0, 0), Utterance("B", 500, 800, "Ben", 1, 1)),
            listOf(SemSpeaker("A", null, "Anna", null, 400), SemSpeaker("B", null, null, null, 300)),
            stage("merge"),
        )
        val sem = store.load(ep)
        assertEquals(words, sem.words)
        assertEquals(listOf("A", "B"), sem.utterances.map { it.speakerId })
        assertEquals(listOf("Anna", null), sem.speakers.map { it.label })
        assertEquals(setOf("align", "merge"), sem.stages.keys)
        assertEquals(listOf(ep), store.search("hallo").map { it.episodeId })
    }

    @Test
    fun summariesWriteTitledChaptersQuotesAndPublisherNotesTogether() = runTest {
        val (ep, _) = episodes()
        store.saveChapters(ep, ChapterSource.AI, listOf(Chapter(0, null, "", ChapterSource.AI)), stage("chapters"))
        store.saveChapters(ep, ChapterSource.USER, listOf(Chapter(5_000, null, "Mine", ChapterSource.USER)), null)
        val summary = EpisodeSummary(
            tldr = listOf("One", "Two", "Three"),
            summary = null,
            keyTopics = listOf("Rye"),
            lang = "de",
            quotes = listOf(KeyQuote(1_000, 2_000, "S0", "Ein \"Zitat\", mit Komma")),
            chapterNotes = listOf(ChapterNote(0, "Worum es geht.")),
        )
        store.saveSummaries(
            ep,
            listOf(Chapter(0, null, "Roggen", ChapterSource.AI, summary = "Kurz.")),
            summary,
            stage("summaries"),
        )
        val sem = store.load(ep)
        assertEquals(summary, sem.summary)
        assertEquals(listOf("Roggen" to "Kurz.", "Mine" to null), sem.chapters.map { it.title to it.summary })
        // Null chapters leave the AI chapters alone.
        store.saveSummaries(ep, null, summary.copy(tldr = listOf("X")), stage("summaries"))
        assertEquals(listOf("Roggen", "Mine"), store.load(ep).chapters.map { it.title })
    }

    private fun stage(name: String, version: Int = 1) = StageRecord(name, "model-$name", version, "in-$name", 1_000)

    private suspend fun episodes(): Pair<Long, Long> {
        val pid = db.podcastDao().insert(
            PodcastEntity(feedUrl = "https://feeds.example.org/r.xml", title = "Ridge Talk", subscribedAtMs = 1),
        )
        db.episodeDao().sync(
            pid,
            listOf("a", "b").mapIndexed { i, s ->
                IncomingEpisode(episode(s, i.toLong()), emptyList())
            },
            nowMs = 1,
        )
        val ids = db.episodeDao().forPodcast(pid).map { it.id }.sorted()
        return ids[0] to ids[1]
    }

    private fun episode(stableId: String, pubDate: Long) = EpisodeEntity(
        podcastId = 0, stableId = stableId, guid = stableId, title = stableId, summary = null, contentHtml = null,
        link = null, pubDateMs = pubDate, enclosureUrl = "https://cdn.example.org/$stableId.mp3",
        enclosureType = "audio/mpeg", enclosureBytes = null, durationS = null, season = null, episodeNumber = null,
        episodeType = null, explicit = null, imageUrl = null, chaptersUrl = null, chaptersType = null, firstSeenMs = 0,
    )
}
