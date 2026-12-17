/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.player.backup

import android.content.Context
import androidx.core.content.edit
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.semapod.sema.data.SemaPodDatabase
import app.semapod.sema.data.download.DownloadEntity
import app.semapod.sema.data.download.DownloadState
import app.semapod.sema.data.library.EpisodeEntity
import app.semapod.sema.data.library.IncomingEpisode
import app.semapod.sema.data.library.PodcastEntity
import app.semapod.sema.data.playback.EpisodeStateEntity
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

@RunWith(RobolectricTestRunner::class)
class BackupRestoreTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val downloads = File(context.filesDir, "downloads").apply { mkdirs() }
    private var db = open()

    private fun open() = Room.databaseBuilder(context, SemaPodDatabase::class.java, DB).allowMainThreadQueries().build()

    private fun manager(database: SemaPodDatabase = db) =
        BackupManager(context, database, "1.0-test", opml = { "<opml version=\"2.0\"/>" }, nowMs = { NOW })

    @After
    fun close() = db.close()

    @Test
    fun roundTripRestoresLibraryHistoryQueueAndSettings() = runTest {
        val episodes = seed()
        db.playbackDao().saveState(
            EpisodeStateEntity(
                episodes[0],
                positionMs = 61_000,
                durationMs = 3_600_000,
                completed = false,
                lastPlayedMs = 5,
            ),
        )
        db.playbackDao().replaceQueue(listOf(episodes[1], episodes[0]))
        prefs("playback").edit(commit = true) {
            putFloat("speed", 1.4f)
            putBoolean("skipSilence", true)
        }
        prefs("downloads").edit(commit = true) { putInt("keep", 7) }
        prefs("now_playing_widget").edit(commit = true) { putString("title", "not backed up") }

        val bytes = ByteArrayOutputStream().also { manager().write(it) }.toByteArray()
        assertEquals(BackupFormat.ENTRIES, entries(bytes))

        // Change everything after the backup; the restore must bring the old state back.
        db.playbackDao().replaceQueue(emptyList())
        prefs("playback").edit(commit = true) { putFloat("speed", 2f) }
        prefs("playback").edit(commit = true) { putString("junk", "x") }

        val staged = manager().stage(ByteArrayInputStream(bytes))
        assertEquals(2, (staged as StageResult.Ready).manifest.episodes)
        db.close()
        assertTrue(StartupRestore.applyIfPending(context, DB, downloads))
        db = open()

        assertEquals(listOf(episodes[1], episodes[0]), db.playbackDao().queueIds())
        assertEquals(61_000L, db.playbackDao().state(episodes[0])?.positionMs)
        assertEquals("Ridge Talk", db.podcastDao().all().single().title)
        assertEquals(1.4f, prefs("playback").getFloat("speed", 0f))
        assertTrue(prefs("playback").getBoolean("skipSilence", false))
        assertFalse(prefs("playback").contains("junk"))
        assertEquals(7, prefs("downloads").getInt("keep", 0))
        assertFalse(StartupRestore.pendingDir(context).exists())
        assertFalse(StartupRestore.applyIfPending(context, DB, downloads)) // nothing pending any more
    }

    @Test
    fun downloadsWithoutTheirFileAreForgotten() = runTest {
        val episodes = seed()
        File(downloads, "kept.mp3").writeText("audio")
        db.downloadDao().save(
            DownloadEntity(episodes[0], DownloadState.DONE, auto = false, fileName = "kept.mp3", requestedMs = 1),
        )
        db.downloadDao().save(
            DownloadEntity(episodes[1], DownloadState.DONE, auto = true, fileName = "gone.mp3", requestedMs = 1),
        )
        val bytes = ByteArrayOutputStream().also { manager().write(it) }.toByteArray()

        manager().stage(ByteArrayInputStream(bytes))
        db.close()
        StartupRestore.applyIfPending(context, DB, downloads)
        db = open()

        assertEquals(DownloadState.DONE, db.downloadDao().get(episodes[0])?.state)
        assertEquals(null, db.downloadDao().get(episodes[1]))
    }

    @Test
    fun rejectsNonBackupsNewerSchemasAndDamage() = runTest {
        val m = manager()
        assertEquals(
            RestoreProblem.NOT_A_BACKUP,
            (m.stage(ByteArrayInputStream("hello".toByteArray())) as StageResult.Rejected).problem,
        )
        assertEquals(RestoreProblem.NOT_A_BACKUP, reject(zip(BackupFormat.OPML to "<opml/>".toByteArray())))

        seed()
        val good = ByteArrayOutputStream().also { m.write(it) }.toByteArray()
        val dbBytes = entry(good, BackupFormat.DATABASE)
        val newer = BackupManifest(BackupFormat.VERSION, schemaVersion = 99, "9.9", NOW, 1, 2).toJson().toByteArray()
        assertEquals(
            RestoreProblem.NEWER_APP,
            reject(
                zip(
                    BackupFormat.MANIFEST to newer,
                    BackupFormat.DATABASE to dbBytes,
                ),
            ),
        )

        val manifest = entry(good, BackupFormat.MANIFEST)
        val corrupt = dbBytes.copyOf().also { it.fill(0x5A, fromIndex = 100, toIndex = minOf(it.size, 8_000)) }
        assertEquals(
            RestoreProblem.DAMAGED,
            reject(
                zip(
                    BackupFormat.MANIFEST to manifest,
                    BackupFormat.DATABASE to corrupt,
                ),
            ),
        )

        // Unknown entries (e.g. "../../evil") are ignored, nothing is left pending after a rejection.
        reject(zip("../../evil" to "x".toByteArray(), BackupFormat.MANIFEST to newer))
        assertFalse(StartupRestore.pendingDir(context).exists())
        assertFalse(File(context.filesDir.parentFile, "evil").exists())
    }

    private suspend fun reject(bytes: ByteArray) =
        (manager().stage(ByteArrayInputStream(bytes)) as StageResult.Rejected).problem

    private suspend fun seed(): List<Long> {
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
        return db.episodeDao().forPodcast(pid).map { it.id }
    }

    private fun prefs(name: String) = context.getSharedPreferences(name, Context.MODE_PRIVATE)

    private fun entries(zip: ByteArray): Set<String> =
        ZipInputStream(ByteArrayInputStream(zip)).use { z -> generateSequence { z.nextEntry }.map { it.name }.toSet() }

    private fun entry(zip: ByteArray, name: String): ByteArray = ZipInputStream(ByteArrayInputStream(zip)).use { z ->
        generateSequence { z.nextEntry }.first { it.name == name }
        z.readBytes()
    }

    private fun zip(vararg files: Pair<String, ByteArray>): ByteArray = ByteArrayOutputStream().also { out ->
        ZipOutputStream(out).use { z ->
            files.forEach { (name, data) ->
                z.putNextEntry(ZipEntry(name))
                z.write(data)
                z.closeEntry()
            }
        }
    }.toByteArray()

    private fun episode(stableId: String, pubDate: Long) = EpisodeEntity(
        podcastId = 0, stableId = stableId, guid = stableId, title = stableId, summary = null, contentHtml = null,
        link = null, pubDateMs = pubDate, enclosureUrl = "https://cdn.example.org/$stableId.mp3",
        enclosureType = "audio/mpeg", enclosureBytes = null, durationS = null, season = null, episodeNumber = null,
        episodeType = null, explicit = null, imageUrl = null, chaptersUrl = null, chaptersType = null, firstSeenMs = 0,
    )

    private companion object {
        const val DB = "backup-test.db"
        const val NOW = 1_765_000_000_000L
    }
}
