/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.player.download

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.work.ListenableWorker
import androidx.work.WorkerFactory
import androidx.work.WorkerParameters
import androidx.work.testing.TestListenableWorkerBuilder
import androidx.work.workDataOf
import app.semapod.sema.data.SemaPodDatabase
import app.semapod.sema.data.download.DownloadState
import app.semapod.sema.data.library.EpisodeEntity
import app.semapod.sema.data.library.IncomingEpisode
import app.semapod.sema.data.library.PodcastEntity
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import kotlin.random.Random

/**
 * PLAN S1-05 "done when": the real [DownloadWorker] on a device or emulator, real HttpURLConnection and file
 * system, against a local HTTP server; including a dropped connection that the retry resumes with a Range request.
 */
@RunWith(AndroidJUnit4::class)
class DownloadWorkerInstrumentedTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val audio = Random(7).nextBytes(AUDIO_BYTES)
    private val server = LocalHttpServer(audio)
    private val db = Room.inMemoryDatabaseBuilder(context, SemaPodDatabase::class.java).build()
    private val dir = File(context.cacheDir, "download-test").apply { deleteRecursively() }
    private val clock = DownloadClock(System::currentTimeMillis)
    private val scheduler = object : DownloadScheduler {
        override fun enqueue(episodeId: Long, wifiOnly: Boolean, whileCharging: Boolean, again: Boolean) = Unit

        override fun cancel(episodeId: Long) = Unit
    }
    private val manager = DownloadManager(db, DownloadSettings(context), scheduler, { dir }, clock)
    private val runner = DownloadRunner(db, EpisodeDownloader("SemaPod-test"), manager, { dir }, clock)
    private var episodeId = 0L

    @Before
    fun setUp() = runBlocking {
        val podcastId = db.podcastDao().insert(
            PodcastEntity(feedUrl = "https://feeds.example.org/device.xml", title = "Device", subscribedAtMs = 1),
        )
        val episode = EpisodeEntity(
            podcastId = 0, stableId = "d1", guid = "d1", title = "d1", summary = null, contentHtml = null, link = null,
            pubDateMs = 1, enclosureUrl = server.url, enclosureType = "audio/mpeg", enclosureBytes = null,
            durationS = null, season = null, episodeNumber = null, episodeType = null, explicit = null,
            imageUrl = null, chaptersUrl = null, chaptersType = null, firstSeenMs = 0,
        )
        db.episodeDao().sync(podcastId, listOf(IncomingEpisode(episode, emptyList())), nowMs = 1)
        episodeId = db.episodeDao().forPodcast(podcastId).single().id
        manager.download(episodeId)
    }

    @After
    fun tearDown() {
        server.close()
        db.close()
        dir.deleteRecursively()
    }

    private fun worker(attempt: Int) = TestListenableWorkerBuilder<DownloadWorker>(context)
        .setInputData(workDataOf(DownloadWorker.KEY_EPISODE_ID to episodeId))
        .setRunAttemptCount(attempt)
        .setWorkerFactory(
            object : WorkerFactory() {
                override fun createWorker(
                    appContext: Context,
                    workerClassName: String,
                    workerParameters: WorkerParameters,
                ): ListenableWorker = DownloadWorker(appContext, workerParameters, runner, db)
            },
        )
        .build()

    @Test
    fun downloadsToDisk() = runBlocking {
        assertEquals(ListenableWorker.Result.success(), worker(0).doWork())
        val row = db.downloadDao().get(episodeId)!!
        assertEquals(DownloadState.DONE, row.state)
        assertArrayEquals(audio, File(dir, row.fileName!!).readBytes())
        assertEquals(File(dir, row.fileName!!).toURI().toString(), manager.localUri(episodeId))
    }

    @Test
    fun droppedConnectionIsRetriedAndResumed() = runBlocking {
        server.dropAfter = AUDIO_BYTES / 3
        assertEquals(ListenableWorker.Result.retry(), worker(0).doWork())
        val partial = db.downloadDao().get(episodeId)!!
        assertEquals(DownloadState.QUEUED, partial.state)
        assertTrue("kept ${partial.bytesDone}", partial.bytesDone in 1..(AUDIO_BYTES / 3).toLong())

        assertEquals(ListenableWorker.Result.success(), worker(1).doWork())
        assertTrue(server.requests.last(), server.requests.last().contains("range=bytes=${partial.bytesDone}-"))
        assertArrayEquals(audio, File(dir, partial.fileName!!).readBytes())
    }

    private companion object {
        const val AUDIO_BYTES = 2_000_000
    }
}
