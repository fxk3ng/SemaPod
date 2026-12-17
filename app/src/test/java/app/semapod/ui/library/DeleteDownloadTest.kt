/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.ui.library

import android.content.Context
import android.os.Looper
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.work.Configuration
import androidx.work.WorkManager
import androidx.work.testing.WorkManagerTestInitHelper
import app.semapod.analysis.AnalysisOnDelete
import app.semapod.analysis.AnalysisOnDeleteSetting
import app.semapod.analysis.EpisodeAnalysis
import app.semapod.player.download.AnalysisDownloads
import app.semapod.player.download.DownloadClock
import app.semapod.player.download.DownloadDirectory
import app.semapod.player.download.DownloadManager
import app.semapod.player.download.DownloadScheduler
import app.semapod.player.download.DownloadSettings
import app.semapod.sema.analysis.AnalysisScheduler
import app.semapod.sema.analysis.audio.MediaCodecPcmStore
import app.semapod.sema.core.speakers.VoiceStore
import app.semapod.sema.data.SemaPodDatabase
import app.semapod.sema.data.download.DownloadEntity
import app.semapod.sema.data.download.DownloadState
import app.semapod.sema.data.library.PodcastEntity
import app.semapod.sema.data.sem.SemArtifactEntity
import app.semapod.sema.data.sem.SemStageEntity
import app.semapod.sema.data.sem.SemStore
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** S5-54: deleting a download asks about its analysis, unless there is none or the listener has answered for good. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = android.app.Application::class, qualifiers = "w411dp-h891dp-xhdpi", sdk = [35])
class DeleteDownloadTest {
    @get:Rule val compose = createComposeRule()

    @get:Rule val tmp = TemporaryFolder()

    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val db = Room.inMemoryDatabaseBuilder(context, SemaPodDatabase::class.java).allowMainThreadQueries().build()
    private val forgotten = mutableListOf<Long>()
    private val voices = object : VoiceStore {
        override suspend fun save(episodeId: Long, voices: Map<String, FloatArray>) = Unit

        override suspend fun load(episodeId: Long) = emptyMap<String, FloatArray>()

        override suspend fun forget(episodeId: Long) {
            forgotten += episodeId
        }
    }
    private val scheduler = object : DownloadScheduler {
        override fun enqueue(episodeId: Long, wifiOnly: Boolean, whileCharging: Boolean, again: Boolean) = Unit

        override fun cancel(episodeId: Long) = Unit
    }
    private val setting = AnalysisOnDeleteSetting(context)
    private lateinit var model: DownloadsViewModel

    @Before
    fun setUp() {
        WorkManagerTestInitHelper.initializeTestWorkManager(context, Configuration.Builder().build())
        val pcm = MediaCodecPcmStore(tmp.newFolder("pcm")) { null }
        val store = SemStore(db.semDao())
        val files = tmp.newFolder("downloads")
        val settings = DownloadSettings(context)
        val manager = DownloadManager(db, settings, scheduler, DownloadDirectory { files }, DownloadClock { 1 })
        model = DownloadsViewModel(
            manager,
            AnalysisDownloads(db, settings, scheduler, manager, { 1 }, { true }),
            EpisodeAnalysis(db, store, voices, pcm, AnalysisScheduler { WorkManager.getInstance(context) }),
            setting,
            db,
        )
        runBlocking {
            val podcast = db.podcastDao().insert(
                PodcastEntity(feedUrl = "https://e.org/f", title = "T", subscribedAtMs = 1),
            )
            listOf(ANALYSED to "Low water", PLAIN to "High water").forEach { (id, title) ->
                db.openHelper.writableDatabase.execSQL(
                    "INSERT INTO episode (id, podcastId, stableId, title, firstSeenMs) VALUES (?, ?, ?, ?, 1)",
                    arrayOf<Any>(id, podcast, "e$id", title),
                )
                File(files, "$id.mp3").writeText("audio")
                db.downloadDao().save(DownloadEntity(id, DownloadState.DONE, false, "$id.mp3", requestedMs = 1))
            }
            db.semDao().saveArtifact(
                SemArtifactEntity(ANALYSED, "cast", "{}"),
                SemStageEntity(ANALYSED, "cast", "m", 1, "h", 1),
            )
        }
    }

    @After
    fun close() = db.close()

    private fun deleted(id: Long) = eventually { db.downloadDao().get(id)?.state == DownloadState.REMOVED }

    private suspend fun analysed(id: Long) = db.semDao().stages(id).isNotEmpty()

    /** The view model works on the main looper, the database on its own threads. */
    private fun eventually(check: suspend () -> Boolean) {
        val deadline = System.currentTimeMillis() + TIMEOUT_MS
        while (!runBlocking { check() }) {
            assertTrue("timed out", System.currentTimeMillis() < deadline)
            Thread.sleep(STEP_MS)
            shadowOf(Looper.getMainLooper()).idle()
        }
        compose.waitForIdle()
    }

    @Test
    fun asksAndKeepsTheAnalysis() {
        compose.setContent { DeleteDownloadDialogHost(model) }
        model.actions.delete(ANALYSED)
        eventually { model.question.value != null }
        assertEquals("Low water", model.question.value?.title)
        runBlocking { assertEquals(DownloadState.DONE, db.downloadDao().get(ANALYSED)?.state) } // not before the answer
        compose.onNodeWithText("Keep analysis").performClick()
        deleted(ANALYSED)
        runBlocking { assertTrue(analysed(ANALYSED)) }
        assertEquals(AnalysisOnDelete.ASK, setting.value.value)
    }

    @Test
    fun removesTheAnalysisAndRemembersTheAnswer() {
        compose.setContent { DeleteDownloadDialogHost(model) }
        model.actions.delete(ANALYSED)
        eventually { model.question.value != null }
        compose.onNodeWithText("Don’t ask again").performClick()
        compose.onNodeWithText("Remove analysis").performClick()
        deleted(ANALYSED)
        eventually { !analysed(ANALYSED) && forgotten == listOf(ANALYSED) }
        assertEquals(AnalysisOnDelete.REMOVE, setting.value.value)
    }

    @Test
    fun doesNotAskWithoutAnAnalysisOrAfterAStandingAnswer() {
        model.actions.delete(PLAIN)
        deleted(PLAIN)
        setting.set(AnalysisOnDelete.KEEP)
        model.actions.delete(ANALYSED)
        deleted(ANALYSED)
        assertNull(model.question.value)
        runBlocking { assertTrue(analysed(ANALYSED)) }
    }

    private companion object {
        const val ANALYSED = 1L
        const val PLAIN = 2L
        const val TIMEOUT_MS = 10_000L
        const val STEP_MS = 20L
    }
}
