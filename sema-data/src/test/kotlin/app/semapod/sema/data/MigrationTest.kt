/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.data

import androidx.room.Room
import androidx.room.testing.MigrationTestHelper
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import app.semapod.sema.core.sem.FtsQuery
import app.semapod.sema.core.sem.StageRecord
import app.semapod.sema.core.sem.Utterance
import app.semapod.sema.data.playback.EpisodeStateEntity
import app.semapod.sema.data.search.RoomSearchIndex
import app.semapod.sema.data.sem.SemStore
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Every schema version users may have on their phones must migrate without losing their library (ADR-006). */
@RunWith(RobolectricTestRunner::class)
class MigrationTest {
    @get:Rule
    val helper = MigrationTestHelper(InstrumentationRegistry.getInstrumentation(), SemaPodDatabase::class.java)

    @Test
    fun v1ToV2KeepsTheLibraryAndAddsPlaybackTables() = runTest {
        helper.createDatabase(DB, 1).use { db ->
            db.execSQL(
                "INSERT INTO podcast (id, feedUrl, title, subscribedAtMs, consecutiveFailures, gone) " +
                    "VALUES (1, 'https://feeds.example.org/ridge.xml', 'Ridge Talk', 1, 0, 0)",
            )
            db.execSQL(
                "INSERT INTO episode (id, podcastId, stableId, guid, title, firstSeenMs) " +
                    "VALUES (7, 1, 'ridge-7', 'ridge-7', 'Ep 7', 1)",
            )
        }
        helper.runMigrationsAndValidate(DB, 2, true).close()

        val room = Room.databaseBuilder(ApplicationProvider.getApplicationContext(), SemaPodDatabase::class.java, DB)
            .allowMainThreadQueries()
            .build()
        try {
            assertEquals("Ridge Talk", room.podcastDao().get(1)?.title)
            assertEquals("Ep 7", room.episodeDao().forPodcast(1).single().title)
            val state =
                EpisodeStateEntity(
                    episodeId = 7,
                    positionMs = 42_000,
                    durationMs = null,
                    completed = false,
                    lastPlayedMs = 2,
                )
            room.playbackDao().saveState(state)
            assertEquals(state, room.playbackDao().state(7))
            room.playbackDao().replaceQueue(listOf(7))
            assertEquals(listOf(7L), room.playbackDao().queueIds())
        } finally {
            room.close()
        }
    }

    @Test
    fun v2ToV3AddsDownloadsAndKeepsAutoDownloadOff() = runTest {
        helper.createDatabase(DB, 2).use { db ->
            db.execSQL(
                "INSERT INTO podcast (id, feedUrl, title, subscribedAtMs, consecutiveFailures, gone) " +
                    "VALUES (1, 'https://feeds.example.org/ridge.xml', 'Ridge Talk', 1, 0, 0)",
            )
        }
        helper.runMigrationsAndValidate(DB, 3, true).use { db ->
            db.query("SELECT autoDownload FROM podcast WHERE id = 1").use { c ->
                c.moveToFirst()
                assertEquals(0, c.getInt(0))
            }
            db.query("SELECT COUNT(*) FROM download").use { c ->
                c.moveToFirst()
                assertEquals(0, c.getInt(0))
            }
        }
    }

    @Test
    fun v3ToV4AddsEmptyPublisherTables() = runTest {
        helper.createDatabase(DB, 3).use { db ->
            db.execSQL(
                "INSERT INTO podcast (id, feedUrl, title, subscribedAtMs, consecutiveFailures, gone, autoDownload) " +
                    "VALUES (1, 'https://feeds.example.org/ridge.xml', 'Ridge Talk', 1, 0, 0, 1)",
            )
        }
        helper.runMigrationsAndValidate(DB, 4, true).use { db ->
            for (table in listOf("publisher_chapter", "publisher_transcript_segment", "publisher_import")) {
                db.query("SELECT COUNT(*) FROM $table").use { c ->
                    c.moveToFirst()
                    assertEquals(0, c.getInt(0))
                }
            }
            db.query("SELECT autoDownload FROM podcast WHERE id = 1").use { c ->
                c.moveToFirst()
                assertEquals(1, c.getInt(0))
            }
        }
    }

    @Test
    fun v4ToV5AddsInlineChaptersAsNull() = runTest {
        helper.createDatabase(DB, 4).use { db ->
            db.execSQL(
                "INSERT INTO podcast (id, feedUrl, title, subscribedAtMs, consecutiveFailures, gone, autoDownload) " +
                    "VALUES (1, 'https://feeds.example.org/ridge.xml', 'Ridge Talk', 1, 0, 0, 0)",
            )
            db.execSQL(
                "INSERT INTO episode (id, podcastId, stableId, title, firstSeenMs) VALUES (7, 1, 'e1', 'Episode', 1)",
            )
        }
        helper.runMigrationsAndValidate(DB, 5, true).use { db ->
            db.query("SELECT inlineChaptersJson, title FROM episode WHERE id = 7").use { c ->
                c.moveToFirst()
                assertEquals(true, c.isNull(0))
                assertEquals("Episode", c.getString(1))
            }
        }
    }

    @Test
    fun v5ToV6AddsSemTablesWithAWorkingFullTextIndex() = runTest {
        helper.createDatabase(DB, 5).use { db ->
            db.execSQL(
                "INSERT INTO podcast (id, feedUrl, title, subscribedAtMs, consecutiveFailures, gone, autoDownload) " +
                    "VALUES (1, 'https://feeds.example.org/ridge.xml', 'Ridge Talk', 1, 0, 0, 0)",
            )
            db.execSQL(
                "INSERT INTO episode (id, podcastId, stableId, title, firstSeenMs) VALUES (7, 1, 'e1', 'Episode', 1)",
            )
        }
        // Room runs 5 -> 6 itself, as in the app: it validates the result against the v6 schema and creates the FTS
        // sync triggers afterwards (onPostMigrate). MigrationTestHelper.runMigrationsAndValidate would skip the latter.
        val room = Room.databaseBuilder(ApplicationProvider.getApplicationContext(), SemaPodDatabase::class.java, DB)
            .allowMainThreadQueries()
            .build()
        try {
            val store = SemStore(room.semDao())
            store.saveUtterances(
                7,
                listOf(Utterance("S1", 0, 4_000, "Welcome to the café", 0, 3)),
                StageRecord("merge", "m", 1, "h", 1),
            )
            assertEquals(listOf(7L), store.search("cafe").map { it.episodeId })
            assertEquals("Episode", room.episodeDao().get(7)?.title)
        } finally {
            room.close()
        }
    }

    @Test
    fun v11ToV12IndexesThePublisherTranscriptsAlreadyStored() = runTest {
        helper.createDatabase(DB, 11).use { db ->
            db.execSQL(
                "INSERT INTO podcast (id, feedUrl, title, subscribedAtMs, consecutiveFailures, gone, autoDownload) " +
                    "VALUES (1, 'https://feeds.example.org/ridge.xml', 'Ridge Talk', 1, 0, 0, 0)",
            )
            db.execSQL(
                "INSERT INTO episode (id, podcastId, stableId, title, firstSeenMs) VALUES (7, 1, 'e1', 'Episode', 1)",
            )
            db.execSQL(
                "INSERT INTO publisher_transcript_segment (episodeId, idx, startMs, endMs, text, speaker) " +
                    "VALUES (7, 0, 0, 2000, 'Hallo', NULL), (7, 1, 2000, 4000, 'Grüße aus der Bäckerei', 'Anna')",
            )
        }
        helper.runMigrationsAndValidate(DB, 12, true).close()
        val room = Room.databaseBuilder(ApplicationProvider.getApplicationContext(), SemaPodDatabase::class.java, DB)
            .allowMainThreadQueries()
            .build()
        try {
            val hits = RoomSearchIndex(room).lexical(FtsQuery.build("backerei")!!, 10)
            assertEquals(listOf(7L to 2_000L), hits.map { it.episodeId to it.startMs })
        } finally {
            room.close()
        }
    }

    @Test
    fun v12ToV13AddsFavoritesAndKeepsNotificationsOff() = runTest {
        helper.createDatabase(DB, 12).use { db ->
            db.execSQL(
                "INSERT INTO podcast (id, feedUrl, title, subscribedAtMs, consecutiveFailures, gone, autoDownload) " +
                    "VALUES (1, 'https://feeds.example.org/ridge.xml', 'Ridge Talk', 1, 0, 0, 1)",
            )
        }
        helper.runMigrationsAndValidate(DB, 13, true).use { db ->
            db.query("SELECT autoDownload, notifyNew FROM podcast WHERE id = 1").use { c ->
                c.moveToFirst()
                assertEquals(1, c.getInt(0))
                assertEquals(0, c.getInt(1))
            }
            db.query("SELECT COUNT(*) FROM episode_favorite").use { c ->
                c.moveToFirst()
                assertEquals(0, c.getInt(0))
            }
        }
    }

    @Test
    fun v13ToV14KeepsHostReadsSkipped() = runTest {
        helper.createDatabase(DB, 13).use { db ->
            db.execSQL(
                "INSERT INTO podcast (id, feedUrl, title, subscribedAtMs, consecutiveFailures, gone, autoDownload, " +
                    "notifyNew) VALUES (1, 'https://feeds.example.org/ridge.xml', 'Ridge Talk', 1, 0, 0, 0, 1)",
            )
        }
        helper.runMigrationsAndValidate(DB, 14, true).use { db ->
            db.query("SELECT notifyNew, playHostReads FROM podcast WHERE id = 1").use { c ->
                c.moveToFirst()
                assertEquals(1, c.getInt(0))
                assertEquals(0, c.getInt(1))
            }
        }
    }

    @Test
    fun v14ToV15AddsEmptyPeopleTablesAndNoFeedPersons() = runTest {
        helper.createDatabase(DB, 14).use { db ->
            db.execSQL(
                "INSERT INTO podcast (id, feedUrl, title, subscribedAtMs, consecutiveFailures, gone, autoDownload, " +
                    "notifyNew, playHostReads) " +
                    "VALUES (1, 'https://feeds.example.org/ridge.xml', 'Ridge Talk', 1, 0, 0, 0, 0, 0)",
            )
        }
        helper.runMigrationsAndValidate(DB, 15, true).use { db ->
            db.query("SELECT personsJson FROM podcast WHERE id = 1").use { c ->
                c.moveToFirst()
                assertTrue(c.isNull(0))
            }
            db.query("SELECT COUNT(*) FROM episode_person").use { c ->
                c.moveToFirst()
                assertEquals(0, c.getInt(0))
            }
        }
    }

    private companion object {
        const val DB = "migration-test.db"
    }

    @Test
    fun v15ToV16LeavesSpeechAsRecorded() = runTest {
        helper.createDatabase(DB, 15).use { db ->
            db.execSQL(
                "INSERT INTO podcast (id, feedUrl, title, subscribedAtMs, consecutiveFailures, gone, autoDownload, " +
                    "notifyNew, playHostReads) " +
                    "VALUES (1, 'https://feeds.example.org/ridge.xml', 'Ridge Talk', 1, 0, 0, 0, 0, 1)",
            )
        }
        helper.runMigrationsAndValidate(DB, 16, true).use { db ->
            db.query("SELECT playHostReads, enhanceSpeech FROM podcast WHERE id = 1").use { c ->
                c.moveToFirst()
                assertEquals(1, c.getInt(0))
                assertEquals(0, c.getInt(1))
            }
        }
    }

    @Test
    fun v16ToV17AddsCategoriesAndRefetchesEveryFeedOnce() = runTest {
        helper.createDatabase(DB, 16).use { db ->
            db.execSQL(
                "INSERT INTO podcast (id, feedUrl, title, subscribedAtMs, consecutiveFailures, gone, autoDownload, " +
                    "notifyNew, playHostReads, enhanceSpeech, etag, lastModified, bodyHash) " +
                    "VALUES (1, 'https://feeds.example.org/ridge.xml', 'Ridge Talk', 1, 0, 0, 0, 0, 0, 1, " +
                    "'\"abc\"', 'Tue, 08 Dec 2026 10:00:00 GMT', 'h1')",
            )
        }
        helper.runMigrationsAndValidate(DB, 17, true).use { db ->
            db.query(
                "SELECT categories, etag, lastModified, bodyHash, enhanceSpeech FROM podcast WHERE id = 1",
            ).use { c ->
                c.moveToFirst()
                assertTrue(c.isNull(0))
                assertTrue(c.isNull(1))
                assertTrue(c.isNull(2))
                assertTrue(c.isNull(3))
                assertEquals(1, c.getInt(4))
            }
        }
    }

    @Test
    fun v17ToV18AnalysesEveryPodcastAutomaticallyAsBefore() = runTest {
        helper.createDatabase(DB, 17).use { db ->
            db.execSQL(
                "INSERT INTO podcast (id, feedUrl, title, subscribedAtMs, consecutiveFailures, gone, autoDownload, " +
                    "notifyNew, playHostReads, enhanceSpeech) " +
                    "VALUES (1, 'https://feeds.example.org/ridge.xml', 'Ridge Talk', 1, 0, 0, 0, 0, 0, 0)",
            )
        }
        helper.runMigrationsAndValidate(DB, 18, true).use { db ->
            db.query("SELECT autoAnalyse FROM podcast WHERE id = 1").use { c ->
                c.moveToFirst()
                assertEquals(1, c.getInt(0))
            }
        }
    }

    @Test
    fun v18ToV19GivesEveryPodcastTheGlobalSpeedAndNoSkips() = runTest {
        helper.createDatabase(DB, 18).use { db ->
            db.execSQL(
                "INSERT INTO podcast (id, feedUrl, title, subscribedAtMs, consecutiveFailures, gone, autoDownload, " +
                    "notifyNew, playHostReads, enhanceSpeech, autoAnalyse) " +
                    "VALUES (1, 'https://feeds.example.org/ridge.xml', 'Ridge Talk', 1, 0, 0, 0, 0, 0, 0, 1)",
            )
        }
        helper.runMigrationsAndValidate(DB, 19, true).use { db ->
            db.query("SELECT speed, skipFirstS, skipLastS FROM podcast WHERE id = 1").use { c ->
                c.moveToFirst()
                assertTrue(c.isNull(0))
                assertEquals(0, c.getInt(1))
                assertEquals(0, c.getInt(2))
            }
        }
    }

    @Test
    fun v19ToV20AddsEmptyPlaylists() = runTest {
        helper.createDatabase(DB, 19).close()
        helper.runMigrationsAndValidate(DB, 20, true).use { db ->
            db.query("SELECT COUNT(*) FROM playlist").use { c ->
                c.moveToFirst()
                assertEquals(0, c.getInt(0))
            }
            db.query("SELECT COUNT(*) FROM playlist_item").use { c ->
                c.moveToFirst()
                assertEquals(0, c.getInt(0))
            }
        }
    }

    @Test
    fun v20ToV21AddsEmptyPersonCaches() = runTest {
        helper.createDatabase(DB, 20).close()
        helper.runMigrationsAndValidate(DB, 21, true).use { db ->
            listOf("person_profile", "person_podcasts").forEach { table ->
                db.query("SELECT COUNT(*) FROM $table").use { c ->
                    c.moveToFirst()
                    assertEquals(0, c.getInt(0))
                }
            }
        }
    }

    @Test
    fun v21ToV22AddsAnEmptySpeakerSoundTable() = runTest {
        helper.createDatabase(DB, 21).close()
        helper.runMigrationsAndValidate(DB, 22, true).use { db ->
            db.query("SELECT COUNT(*) FROM speaker_sound").use { c ->
                c.moveToFirst()
                assertEquals(0, c.getInt(0))
            }
        }
    }

    @Test
    fun v22ToV23AddsAnEmptyClipTable() = runTest {
        helper.createDatabase(DB, 22).close()
        helper.runMigrationsAndValidate(DB, 23, true).use { db ->
            db.query("SELECT COUNT(*) FROM clip").use { c ->
                c.moveToFirst()
                assertEquals(0, c.getInt(0))
            }
        }
    }

    @Test
    fun v23ToV24AddsAnEmptyListeningLog() = runTest {
        helper.createDatabase(DB, 23).close()
        helper.runMigrationsAndValidate(DB, 24, true).use { db ->
            db.query("SELECT COUNT(*) FROM listening").use { c ->
                c.moveToFirst()
                assertEquals(0, c.getInt(0))
            }
        }
    }

    @Test
    fun v24ToV25DownloadsNothingForTheAnalysisAlone() = runTest {
        helper.createDatabase(DB, 24).use { db ->
            db.execSQL(
                "INSERT INTO podcast (id, feedUrl, title, subscribedAtMs, consecutiveFailures, gone) " +
                    "VALUES (1, 'https://feeds.example.org/ridge.xml', 'Ridge Talk', 1, 0, 0)",
            )
        }
        helper.runMigrationsAndValidate(DB, 25, true).use { db ->
            db.query("SELECT analyseOnly FROM podcast WHERE id = 1").use { c ->
                c.moveToFirst()
                assertEquals(0, c.getInt(0))
            }
        }
    }

    @Test
    fun v25ToV26ReadsEveryFeedAgainForItsSupportLinks() = runTest {
        helper.createDatabase(DB, 25).use { db ->
            db.execSQL(
                "INSERT INTO podcast (id, feedUrl, title, subscribedAtMs, consecutiveFailures, gone, etag, bodyHash) " +
                    "VALUES (1, 'https://feeds.example.org/ridge.xml', 'Ridge Talk', 1, 0, 0, 'v1', 'h')",
            )
        }
        helper.runMigrationsAndValidate(DB, 26, true).use { db ->
            db.query("SELECT supportJson, etag, bodyHash FROM podcast WHERE id = 1").use { c ->
                c.moveToFirst()
                assertTrue((0..2).all(c::isNull))
            }
        }
    }

    @Test
    fun v26ToV27AddsMorePodcasting20Fields() = runTest {
        helper.createDatabase(DB, 26).close()
        helper.runMigrationsAndValidate(DB, 27, true).use { db ->
            db.query("SELECT recommendedJson, license, licenseUrl FROM podcast").use { assertEquals(0, it.count) }
            db.query("SELECT highlightsJson, commentsUrl FROM episode").use { assertEquals(0, it.count) }
        }
    }
}
