/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.player.download

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.semapod.sema.data.SemaPodDatabase
import app.semapod.sema.data.download.DownloadState
import app.semapod.sema.data.library.EpisodeEntity
import app.semapod.sema.data.library.IncomingEpisode
import app.semapod.sema.data.library.PodcastEntity
import app.semapod.sema.data.sem.SemStageEntity
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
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

/** S5-55: episodes fetched only to be analysed. */
@RunWith(RobolectricTestRunner::class)
class AnalysisDownloadsTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private data class Job(val id: Long, val wifiOnly: Boolean, val whileCharging: Boolean, val again: Boolean)

    private lateinit var db: SemaPodDatabase
    private lateinit var settings: DownloadSettings
    private lateinit var manager: DownloadManager
    private lateinit var downloads: AnalysisDownloads
    private val jobs = mutableListOf<Job>()
    private val cancelled = mutableListOf<Long>()
    private var now = 1_000L
    private var analysesRun = true
    private var podcastId = 0L

    /** Newest first. */
    private lateinit var ids: List<Long>

    private val scheduler = object : DownloadScheduler {
        override fun enqueue(episodeId: Long, wifiOnly: Boolean, whileCharging: Boolean, again: Boolean) {
            jobs += Job(episodeId, wifiOnly, whileCharging, again)
        }

        override fun cancel(episodeId: Long) {
            cancelled += episodeId
        }
    }

    @Before
    fun setUp() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, SemaPodDatabase::class.java).allowMainThreadQueries().build()
        settings = DownloadSettings(context)
        settings.update { DownloadPreferences(keepPerPodcast = 5) }
        val clock = DownloadClock { now }
        manager = DownloadManager(db, settings, scheduler, DownloadDirectory { tmp.root }, clock)
        downloads = AnalysisDownloads(db, settings, scheduler, manager, clock) { analysesRun }
        podcastId = db.podcastDao().insert(
            PodcastEntity(feedUrl = "https://feeds.example.org/r.xml", title = "Ridge Talk", subscribedAtMs = 1),
        )
        db.episodeDao().sync(podcastId, (1..7).map { IncomingEpisode(episode(it), emptyList()) }, nowMs = 1)
        ids = db.episodeDao().forPodcast(podcastId).map { it.id }
    }

    @After
    fun tearDown() = db.close()

    private fun episode(n: Int) = EpisodeEntity(
        podcastId = 0, stableId = "e$n", guid = "e$n", title = "Episode $n", summary = null, contentHtml = null,
        link = null, pubDateMs = n * 1000L, enclosureUrl = "https://cdn.example.org/$n.mp3",
        enclosureType = "audio/mpeg", enclosureBytes = null, durationS = null, season = null, episodeNumber = null,
        episodeType = null, explicit = null, imageUrl = null, chaptersUrl = null, chaptersType = null,
        firstSeenMs = 0,
    )

    private suspend fun arrive(id: Long): File {
        val file = File(tmp.root, "$id.mp3").apply { writeText("audio") }
        val row = db.downloadDao().get(id)!!
        db.downloadDao().save(row.copy(state = DownloadState.DONE, fileName = file.name, completedMs = now))
        return file
    }

    private suspend fun transcribe(id: Long) = db.semDao().saveStage(SemStageEntity(id, "asr", "m", 1, "h", 1))

    @Test
    fun aFewFilesAtATimeOnWifiWhileChargingAndEachGoesOnceHeard() = runBlocking {
        downloads.setEnabled(podcastId, true)
        assertEquals(ids.take(3).map { Job(it, wifiOnly = true, whileCharging = true, again = false) }, jobs)

        jobs.clear()
        val file = arrive(ids[0])
        transcribe(ids[0])
        downloads.heard(ids[0])
        assertFalse(file.exists())
        assertNull(db.downloadDao().get(ids[0])) // can still be downloaded by hand or by rule
        assertEquals(listOf(ids[3]), jobs.map { it.id })

        // Five per podcast and no more, however many are done.
        ids.subList(1, 5).forEach {
            arrive(it)
            transcribe(it)
            downloads.heard(it)
        }
        assertEquals(listOf(ids[3], ids[4]), jobs.map { it.id })
        assertEquals(emptyList<String>(), tmp.root.list()!!.toList())
    }

    @Test
    fun aDownloadTheListenerAskedForStays() = runBlocking {
        downloads.setEnabled(podcastId, true)
        jobs.clear()
        val arrived = arrive(ids[0])
        manager.download(ids[0])
        manager.download(ids[1]) // still waiting for the charger: now it comes at once
        assertEquals(listOf(Job(ids[1], wifiOnly = true, whileCharging = false, again = true)), jobs)
        downloads.heard(ids[0])
        assertTrue(arrived.exists())
        assertEquals(DownloadState.DONE, db.downloadDao().get(ids[0])!!.state)
    }

    @Test
    fun anEpisodeInTheQueueKeepsItsFile() = runBlocking {
        downloads.setEnabled(podcastId, true)
        val file = arrive(ids[0])
        db.playbackDao().replaceQueue(listOf(ids[0]))
        downloads.heard(ids[0])
        assertTrue(file.exists())
        assertFalse(db.downloadDao().get(ids[0])!!.analysisOnly)
    }

    @Test
    fun aFileTheAnalysisCannotReadMakesRoomAndStaysAway() = runBlocking {
        downloads.setEnabled(podcastId, true)
        val file = arrive(ids[0])
        jobs.clear()
        downloads.unusable(ids[0])
        downloads.topUp()
        assertFalse(file.exists())
        assertEquals(listOf(ids[3]), jobs.map { it.id })
    }

    @Test
    fun theListenerSeesNoDownload() = runBlocking {
        downloads.setEnabled(podcastId, true)
        arrive(ids[0])
        val rows = db.episodeListDao().observePodcast(podcastId).first()
        assertTrue(rows.all { it.downloadState == null })
        assertEquals(emptyList<Long>(), db.downloadDao().doneEpisodeIds())
        manager.enforceLimits() // and the storage rules leave the file to the analysis
        assertEquals(DownloadState.DONE, db.downloadDao().get(ids[0])!!.state)
    }

    @Test
    fun switchingOffStopsWhatHasNotArrived() = runBlocking {
        downloads.setEnabled(podcastId, true)
        arrive(ids[0])
        downloads.setEnabled(podcastId, false)
        assertEquals(setOf(ids[1], ids[2]), cancelled.toSet())
        assertEquals(listOf(ids[0]), db.downloadDao().analysisOnly().map { it.episodeId })
    }

    @Test
    fun itExcludesTheAutomaticDownloadAndNeedsTheAnalysis() = runBlocking {
        manager.setAutoDownload(podcastId, true)
        db.autoAnalysisDao().setAutoAnalyse(podcastId, false)
        downloads.setEnabled(podcastId, true)
        var podcast = db.podcastDao().get(podcastId)!!
        assertEquals(listOf(true, true, false), listOf(podcast.analyseOnly, podcast.autoAnalyse, podcast.autoDownload))

        manager.setAutoDownload(podcastId, true)
        podcast = db.podcastDao().get(podcastId)!!
        assertEquals(listOf(false, true, true), listOf(podcast.analyseOnly, podcast.autoAnalyse, podcast.autoDownload))
    }

    @Test
    fun nothingIsFetchedWhileNoAnalysisStartsAndAForgottenFileGoesAfterAWeek() = runBlocking {
        analysesRun = false
        downloads.setEnabled(podcastId, true)
        assertEquals(emptyList<Job>(), jobs)

        analysesRun = true
        downloads.topUp()
        val file = arrive(ids[0])
        jobs.clear()
        now += AnalysisDownloads.WAIT_MS + 1
        downloads.topUp()
        assertFalse(file.exists())
        assertEquals(listOf(ids[3]), jobs.map { it.id }) // the next one, not the same again
    }
}
