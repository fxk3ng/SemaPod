/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.player.download

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.semapod.sema.data.SemaPodDatabase
import app.semapod.sema.data.download.DownloadState
import app.semapod.sema.data.library.EpisodeEntity
import app.semapod.sema.data.library.IncomingEpisode
import app.semapod.sema.data.library.PodcastEntity
import app.semapod.sema.data.playback.EpisodeStateEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

/** Manager + runner against a real Room DB, a temp directory and a local HTTP server; WorkManager is faked. */
@RunWith(RobolectricTestRunner::class)
class DownloadManagerTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val server = TestAudioServer()
    private val db = Room.inMemoryDatabaseBuilder(
        ApplicationProvider.getApplicationContext(),
        SemaPodDatabase::class.java,
    )
        .allowMainThreadQueries()
        .build()
    private val scheduled = mutableListOf<Long>()
    private val cancelled = mutableListOf<Long>()
    private val scheduler = object : DownloadScheduler {
        override fun enqueue(episodeId: Long, wifiOnly: Boolean, whileCharging: Boolean, again: Boolean) {
            scheduled += episodeId
        }

        override fun cancel(episodeId: Long) {
            cancelled += episodeId
        }
    }
    private lateinit var dir: File
    private val settings = DownloadSettings(ApplicationProvider.getApplicationContext())
    private lateinit var manager: DownloadManager
    private lateinit var runner: DownloadRunner
    private var podcastId = 0L
    private lateinit var ids: List<Long> // newest first

    @Before
    fun setUp() = runBlocking {
        dir = tmp.newFolder("downloads")
        val directory = DownloadDirectory { dir }
        val clock = DownloadClock { 1_000L }
        manager = DownloadManager(db, settings, scheduler, directory, clock)
        runner = DownloadRunner(db, EpisodeDownloader("SemaPod-test"), manager, directory, clock)
        settings.update { DownloadPreferences() }
        podcastId =
            db.podcastDao().insert(
                PodcastEntity(feedUrl = "https://feeds.example.org/r.xml", title = "R", subscribedAtMs = 1),
            )
        val incoming = (1..5).map { n -> IncomingEpisode(episode("e$n", pubDateMs = n * 1000L), emptyList()) }
        db.episodeDao().sync(podcastId, incoming, nowMs = 1)
        ids = db.episodeDao().forPodcast(podcastId).map { it.id }
    }

    @After
    fun tearDown() {
        server.close()
        db.close()
    }

    private fun episode(stableId: String, pubDateMs: Long) = EpisodeEntity(
        podcastId = 0, stableId = stableId, guid = stableId, title = stableId, summary = null, contentHtml = null,
        link = null, pubDateMs = pubDateMs, enclosureUrl = "${server.base}/ep.mp3", enclosureType = "audio/mpeg",
        enclosureBytes = null, durationS = null, season = null, episodeNumber = null, episodeType = null,
        explicit = null, imageUrl = null, chaptersUrl = null, chaptersType = null, firstSeenMs = 0,
    )

    @Test
    fun manualDownloadEndToEnd() = runBlocking {
        val id = ids[0]
        manager.download(id)
        assertEquals(listOf(id), scheduled)
        assertEquals(RunResult.SUCCESS, runner.run(id, attempt = 1))

        val row = db.downloadDao().get(id)!!
        assertEquals(DownloadState.DONE, row.state)
        assertEquals(TestAudioServer.SIZE.toLong(), row.bytesDone)
        val file = File(dir, row.fileName!!)
        assertArrayEquals(server.audio, file.readBytes())
        assertEquals(file.toURI().toString(), manager.localUri(id))
        assertFalse(File(dir, row.fileName + DownloadManager.PART_SUFFIX).exists())

        manager.delete(id)
        assertEquals(DownloadState.REMOVED, db.downloadDao().get(id)!!.state)
        assertFalse(file.exists())
        assertNull(manager.localUri(id))
    }

    @Test
    fun interruptedAttemptIsRetriedAndResumes() = runBlocking {
        val id = ids[0]
        manager.download(id)
        server.dropAfter = 120_000
        assertEquals(RunResult.RETRY, runner.run(id, attempt = 1))
        val partial = db.downloadDao().get(id)!!
        assertEquals(DownloadState.QUEUED, partial.state)
        assertTrue(partial.bytesDone in 1..120_000)
        assertEquals("\"v1\"", partial.etag)

        assertEquals(RunResult.SUCCESS, runner.run(id, attempt = 2))
        assertTrue(server.requests.last().startsWith("range=bytes=${partial.bytesDone}-"))
        assertArrayEquals(server.audio, File(dir, partial.fileName!!).readBytes())
    }

    @Test
    fun aStoppedWorkerKeepsItsBytesAndResumes() = runBlocking {
        val id = ids[0]
        manager.download(id)
        server.stallAfter = 100_000
        val job = launch(Dispatchers.IO) { runner.run(id, attempt = 1) }
        withTimeout(5_000) {
            while (db.downloadDao().get(id)?.fileName == null ||
                File(dir, db.downloadDao().get(id)!!.fileName + DownloadManager.PART_SUFFIX).length() < 100_000
            ) {
                delay(20)
            }
        }
        job.cancelAndJoin() // WorkManager stopping the worker: Wi-Fi gone
        server.release()
        val stopped = db.downloadDao().get(id)!!
        assertEquals(DownloadState.QUEUED, stopped.state)
        assertEquals(100_000L, stopped.bytesDone)
        assertEquals("\"v1\"", stopped.etag)

        assertEquals(RunResult.SUCCESS, runner.run(id, attempt = 1))
        assertEquals("range=bytes=100000- ifRange=\"v1\"", server.requests.last())
        assertArrayEquals(server.audio, File(dir, stopped.fileName!!).readBytes())
    }

    @Test
    fun aCancelledDownloadStaysRemoved() = runBlocking {
        val id = ids[0]
        manager.download(id)
        db.downloadDao().save(db.downloadDao().get(id)!!.copy(state = DownloadState.REMOVED))
        db.downloadDao().requeue(id, 5, "\"v1\"", null)
        assertEquals(DownloadState.REMOVED, db.downloadDao().get(id)!!.state)
    }

    @Test
    fun lastAttemptFailsForGood() = runBlocking {
        val id = ids[0]
        manager.download(id)
        server.dropAfter = 10
        assertEquals(RunResult.FAIL, runner.run(id, attempt = DownloadRunner.MAX_ATTEMPTS))
        assertEquals(DownloadState.FAILED, db.downloadDao().get(id)!!.state)
    }

    @Test
    fun autoDownloadFetchesNewestUnplayedSlotsOnly() = runBlocking {
        settings.update { it.copy(keepPerPodcast = 2) }
        db.playbackDao().saveState(EpisodeStateEntity(ids[0], 0, null, completed = true, lastPlayedMs = 1))
        manager.setAutoDownload(podcastId, true)
        assertEquals(listOf(ids[1], ids[2]), scheduled) // newest is played → next two

        // deleting one doesn't pull in an older one
        scheduled.clear()
        runner.run(ids[1], 1)
        manager.delete(ids[1])
        manager.applyRules()
        assertEquals(emptyList<Long>(), scheduled)
    }

    @Test
    fun playedDownloadsAreDeletedUnlessQueued() = runBlocking {
        for (id in ids.take(2)) {
            manager.download(id)
            runner.run(id, 1)
        }
        db.playbackDao().replaceQueue(listOf(ids[1]))
        ids.take(2).forEach {
            db.playbackDao().saveState(EpisodeStateEntity(it, 0, null, completed = true, lastPlayedMs = 1))
        }
        manager.enforceLimits()
        assertEquals(DownloadState.REMOVED, db.downloadDao().get(ids[0])!!.state)
        assertEquals(DownloadState.DONE, db.downloadDao().get(ids[1])!!.state) // in the queue → protected
    }

    @Test
    fun cancelForgetsThePartialFile() = runBlocking {
        val id = ids[0]
        manager.download(id)
        server.dropAfter = 50_000
        runner.run(id, 1)
        val name = db.downloadDao().get(id)!!.fileName!!
        assertTrue(File(dir, name + DownloadManager.PART_SUFFIX).exists())
        manager.cancel(id)
        assertEquals(listOf(id), cancelled)
        assertFalse(File(dir, name + DownloadManager.PART_SUFFIX).exists())
        assertEquals(DownloadState.REMOVED, db.downloadDao().get(id)!!.state)
    }

    @Test
    fun orphanSweepKeepsOnlyKnownFiles() = runBlocking {
        manager.download(ids[0])
        runner.run(ids[0], 1)
        val kept = db.downloadDao().get(ids[0])!!.fileName!!
        File(dir, "999.mp3").writeText("left over from an unsubscribed show")
        assertEquals(1, manager.sweepOrphans())
        assertEquals(listOf(kept), dir.list()!!.toList())
    }
}
