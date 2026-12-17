/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.data.sem

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.semapod.ai.api.Word
import app.semapod.sema.core.pipeline.StageId
import app.semapod.sema.core.pipeline.stages.WordCodec
import app.semapod.sema.core.publisher.Chapter
import app.semapod.sema.core.publisher.ChapterSource
import app.semapod.sema.core.sem.EpisodeSummary
import app.semapod.sema.core.sem.SemSpeaker
import app.semapod.sema.core.sem.SemWord
import app.semapod.sema.core.sem.StageRecord
import app.semapod.sema.core.sem.Utterance
import app.semapod.sema.data.SemaPodDatabase
import app.semapod.sema.data.library.EpisodeEntity
import app.semapod.sema.data.library.IncomingEpisode
import app.semapod.sema.data.library.PodcastEntity
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * S2-11: what the transcript screen observes while an analysis writes, stage by stage, in the order the runner
 * writes it. Each step waits for the flow to show the new state, so the test also proves the flows are live.
 */
@RunWith(RobolectricTestRunner::class)
class ProgressiveResultsTest {
    private val db = Room.inMemoryDatabaseBuilder(
        ApplicationProvider.getApplicationContext(),
        SemaPodDatabase::class.java,
    )
        .allowMainThreadQueries()
        .build()
    private val store = SemStore(db.semDao())
    private val chunks = SemChunkStore(db.semDao())

    @After
    fun close() = db.close()

    /** S2-12: the player's transcript tab shows from ASR's first window on, and stays once the words are saved. */
    @Test
    fun theOwnTranscriptExistsFromTheFirstAsrWindow() = runTest {
        val ep = episode()
        val has = { db.semDao().observeHasTranscript(ep, StageId.ASR.key) }
        assertEquals(false, has().first())
        chunks.put(ep, StageId.ASR, 0, WordCodec.encode(listOf(w("Welcome", 0))))
        assertEquals(true, has().first())
        store.saveWords(ep, listOf(sw("Welcome", 0)), stage("asr"))
        chunks.clear(ep, StageId.ASR)
        assertEquals(true, has().first())
    }

    @Test
    fun theTranscriptGrowsDuringAsrThenGainsSpeakersChaptersAndSummary() = runTest {
        val ep = episode()
        val seen = mutableListOf<List<String>>()
        backgroundScope.launch { store.observePreliminary(ep).collect { lines -> seen += lines.map { it.text } } }

        // ASR, window by window.
        chunks.put(ep, StageId.ASR, 0, WordCodec.encode(listOf(w("Welcome", 0), w("back", 500))))
        assertEquals(listOf("Welcome back"), store.observePreliminary(ep).first { it.isNotEmpty() }.map { it.text })
        chunks.put(ep, StageId.ASR, 1, WordCodec.encode(listOf(w("Today:", 30_000), w("rye", 30_500))))
        assertEquals(
            listOf("Welcome back", "Today: rye"),
            store.observePreliminary(ep).first {
                it.size == 2
            }.map { it.text },
        )

        // ASR done: words saved, then the runner clears the checkpoints.
        val words =
            listOf(sw("Welcome", 0), sw("back", 500), sw("Today:", 30_000), sw("rye", 30_500), sw("bread", 31_000))
        store.saveWords(ep, words, stage("asr"))
        chunks.clear(ep, StageId.ASR)
        assertEquals(listOf("Welcome back", "Today: rye bread"), store.observePreliminary(ep).first().map { it.text })

        // MERGE: utterances with speakers replace the preliminary lines on screen.
        store.saveMerged(
            ep,
            words.map { it.copy(speakerId = if (it.startMs < 30_000) "S0" else "S1") },
            listOf(
                Utterance("S0", 0, 900, "Welcome back", 0, 1),
                Utterance("S1", 30_000, 31_400, "Today: rye bread", 2, 4),
            ),
            listOf(SemSpeaker("S0", null, "Anna"), SemSpeaker("S1", null)),
            stage("merge"),
        )
        val merged = store.observeTranscript(ep).first { it.utterances.isNotEmpty() }
        assertEquals(listOf("S0", "S1"), merged.utterances.map { it.speakerId })
        assertTrue(merged.chapters.isEmpty() && merged.summary == null)

        // CHAPTERS, then SUMMARIES: each shows as soon as its stage saved, while later stages may still run.
        store.saveChapters(
            ep,
            ChapterSource.AI,
            listOf(Chapter(0, null, "", ChapterSource.AI), Chapter(30_000, null, "", ChapterSource.AI)),
            stage("chapters"),
        )
        assertEquals(2, store.observeTranscript(ep).first { it.chapters.isNotEmpty() }.chapters.size)
        store.saveSummaries(
            ep,
            listOf(Chapter(0, null, "Welcome", ChapterSource.AI), Chapter(30_000, null, "Rye bread", ChapterSource.AI)),
            EpisodeSummary(listOf("Rye is back."), null, emptyList(), "en"),
            stage("summaries"),
        )
        val done = store.observeTranscript(ep).first { it.summary != null }
        assertEquals(listOf("Welcome", "Rye bread"), done.chapters.map { it.title })

        // The preliminary view was never blank once it had shown something.
        assertTrue(seen.dropWhile { it.isEmpty() }.none { it.isEmpty() })
    }

    private fun w(t: String, s: Long) = Word(t, s, s + 400, 0.9f)

    private fun sw(t: String, s: Long) = SemWord(t, s, s + 400, 0.9f)

    private fun stage(name: String) = StageRecord(name, "fake", 1, "h", 1)

    private suspend fun episode(): Long {
        val pid = db.podcastDao().insert(
            PodcastEntity(feedUrl = "https://feeds.example.org/p.xml", title = "P", subscribedAtMs = 1),
        )
        val e = EpisodeEntity(
            podcastId = 0, stableId = "p", guid = "p", title = "p", summary = null, contentHtml = null, link = null,
            pubDateMs = 0, enclosureUrl = "https://cdn.example.org/p.mp3", enclosureType = "audio/mpeg",
            enclosureBytes = null, durationS = null, season = null, episodeNumber = null, episodeType = null,
            explicit = null, imageUrl = null, chaptersUrl = null, chaptersType = null, firstSeenMs = 0,
        )
        db.episodeDao().sync(pid, listOf(IncomingEpisode(e, emptyList())), nowMs = 1)
        return db.episodeDao().forPodcast(pid).single().id
    }
}
