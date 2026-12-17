/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.data.sem

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.semapod.sema.core.sem.AdType
import app.semapod.sema.data.SemaPodDatabase
import app.semapod.sema.data.download.DownloadEntity
import app.semapod.sema.data.download.DownloadState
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

@RunWith(RobolectricTestRunner::class)
class AnalysisOverviewDaoTest {
    private val db = Room.inMemoryDatabaseBuilder(
        ApplicationProvider.getApplicationContext(),
        SemaPodDatabase::class.java,
    )
        .allowMainThreadQueries()
        .build()

    @After
    fun close() = db.close()

    private fun episode(stableId: String) = EpisodeEntity(
        podcastId = 0, stableId = stableId, guid = stableId, title = stableId, summary = null, contentHtml = null,
        link = null, pubDateMs = null, enclosureUrl = "https://cdn.example.org/$stableId.mp3",
        enclosureType = "audio/mpeg", enclosureBytes = null, durationS = 100, season = null, episodeNumber = null,
        episodeType = null, explicit = null, imageUrl = null, chaptersUrl = null, chaptersType = null, firstSeenMs = 0,
    )

    private fun stage(episodeId: Long, stage: String, modelId: String, atMs: Long) =
        SemStageEntity(episodeId, stage, modelId, stageVersion = 1, inputHash = "h", completedAtMs = atMs)

    private fun ad(episodeId: Long, startMs: Long, type: AdType) =
        SemAdEntity(episodeId, startMs, startMs + 1_000, type, sponsor = null, confidence = 0.9f, signals = "test")

    @Test
    fun downloadedOrAnalysedEpisodesWithStagesAndAdCounts() = runTest {
        val p = db.podcastDao().insert(
            PodcastEntity(
                feedUrl = "https://a.example/f",
                title = "A",
                imageUrl = "https://a.example/a.jpg",
                subscribedAtMs = 1,
            ),
        )
        db.episodeDao().sync(
            p,
            listOf("analysed", "downloaded", "neither").map {
                IncomingEpisode(episode(it), emptyList())
            },
            1,
        )
        val ids = db.episodeDao().forPodcast(p).associate { it.stableId to it.id }
        val analysed = ids.getValue("analysed")
        val downloaded = ids.getValue("downloaded")
        db.downloadDao().save(
            DownloadEntity(downloaded, DownloadState.DONE, auto = false, requestedMs = 1, completedMs = 2),
        )
        val sem = db.semDao()
        sem.saveStage(stage(analysed, "source", "publisher:coarse", 10))
        sem.replaceSynced(
            analysed,
            emptyList(),
            listOf(ad(analysed, 0, AdType.DAI), ad(analysed, 5_000, AdType.DAI)),
            SemArtifactEntity(analysed, "k", "{}"),
            stage(analysed, "sync", "mlkit-speech-basic", 20),
        )
        sem.replaceAds(analysed, listOf(ad(analysed, 9_000, AdType.HOST_READ)), stage(analysed, "ads", "cues:BUSY", 30))

        val rows = db.analysisOverviewDao().observe().first()

        assertEquals(listOf("analysed", "downloaded"), rows.map { it.title })
        val a = rows[0]
        assertEquals(
            mapOf("source" to "publisher:coarse", "sync" to "mlkit-speech-basic", "ads" to "cues:BUSY"),
            a.stageModels,
        )
        assertEquals(30L, a.lastAnalysedMs)
        assertEquals(2, a.insertedAds)
        assertEquals(1, a.adReads)
        assertEquals(false, a.downloaded)
        assertEquals("https://a.example/a.jpg", a.imageUrl)
        assertEquals(true, rows[1].downloaded)
        assertEquals(null, rows[1].stages)
    }

    @Test
    fun analysedEpisodesCountTheirStagesAdsAndChaptersAndListNewestFirst() = runTest {
        val p = db.podcastDao().insert(PodcastEntity(feedUrl = "https://b.example/f", title = "B", subscribedAtMs = 1))
        db.episodeDao().sync(p, listOf("old", "new", "never").map { IncomingEpisode(episode(it), emptyList()) }, 1)
        val ids = db.episodeDao().forPodcast(p).associate { it.stableId to it.id }
        val sem = db.semDao()
        sem.saveStage(stage(ids.getValue("old"), "source", "publisher:coarse", 10))
        sem.saveStage(stage(ids.getValue("new"), "source", "publisher:coarse", 40))
        sem.replaceAds(
            ids.getValue("new"),
            listOf(ad(ids.getValue("new"), 0, AdType.HOST_READ), ad(ids.getValue("new"), 9_000, AdType.HOST_READ)),
            stage(ids.getValue("new"), "ads", "gemini-nano-mlkit", 50),
        )

        val analysed = db.analysisOverviewDao().observeAnalysed().first().associateBy { it.episodeId }

        assertEquals(setOf(ids.getValue("old"), ids.getValue("new")), analysed.keys)
        val new = analysed.getValue(ids.getValue("new"))
        assertEquals(AnalysedEpisode(ids.getValue("new"), stages = 2, lastMs = 50, ads = 2, chapters = 0), new)
        assertEquals(1, analysed.getValue(ids.getValue("old")).stages)
        val list = db.episodeListDao().observeAnalysed(limit = 10).first()
        assertEquals(listOf("new", "old"), list.map { it.episode.stableId })
    }

    @Test
    fun episodesWithoutRecognizerAreFoundOnce() = runTest {
        // S5-62: analysed before the microphone was allowed: recognition and sync still to do.
        val p = db.podcastDao().insert(PodcastEntity(feedUrl = "https://a.example/f", title = "A", subscribedAtMs = 1))
        db.episodeDao().sync(p, listOf("waiting", "done").map { IncomingEpisode(episode(it), emptyList()) }, 1)
        val ids = db.episodeDao().forPodcast(p).associate { it.stableId to it.id }
        val waiting = ids.getValue("waiting")
        val done = ids.getValue("done")
        val sem = db.semDao()
        sem.saveStage(stage(waiting, "asr", "skip:no recognizer", 10))
        sem.saveStage(stage(waiting, "sync", "skip:no recognizer", 10))
        sem.saveStage(stage(done, "asr", "mlkit-speech-basic", 10))
        sem.saveStage(stage(done, "sync", "skip:no publisher transcript", 10))
        assertEquals(listOf(waiting), db.analysisOverviewDao().withoutRecognizer())
    }
}
