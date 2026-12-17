/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.analysis

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.semapod.sema.data.SemaPodDatabase
import app.semapod.sema.data.library.EpisodeEntity
import app.semapod.sema.data.library.IncomingEpisode
import app.semapod.sema.data.library.PodcastEntity
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** S2-13: an automatic analysis needs Settings' switch and the podcast's own. */
@RunWith(RobolectricTestRunner::class)
class AutoAnalysisSettingsTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val db = Room.inMemoryDatabaseBuilder(context, SemaPodDatabase::class.java).allowMainThreadQueries().build()
    private val settings = AutoAnalysisSettings(context, db)

    @After
    fun close() = db.close()

    @Test
    fun bothSwitchesMustBeOn() = runTest {
        val (podcast, episode) = episode()
        assertTrue(settings.allows(episode)) // on by default, for every podcast

        db.autoAnalysisDao().setAutoAnalyse(podcast, false)
        assertFalse(settings.allows(episode))

        db.autoAnalysisDao().setAutoAnalyse(podcast, true)
        settings.set(false)
        assertFalse(settings.allows(episode))
        assertFalse(AutoAnalysisSettings(context, db).allows(episode)) // kept

        settings.set(true)
        assertTrue(settings.allows(episode))
        assertFalse(settings.allows(episode + 1_000)) // an episode no podcast has any more
    }

    private suspend fun episode(): Pair<Long, Long> {
        val pid = db.podcastDao().insert(
            PodcastEntity(feedUrl = "https://feeds.example.org/a.xml", title = "A", subscribedAtMs = 1),
        )
        val e = EpisodeEntity(
            podcastId = 0, stableId = "a", guid = "a", title = "a", summary = null, contentHtml = null, link = null,
            pubDateMs = 0, enclosureUrl = "https://cdn.example.org/a.mp3", enclosureType = "audio/mpeg",
            enclosureBytes = null, durationS = null, season = null, episodeNumber = null, episodeType = null,
            explicit = null, imageUrl = null, chaptersUrl = null, chaptersType = null, firstSeenMs = 0,
        )
        db.episodeDao().sync(pid, listOf(IncomingEpisode(e, emptyList())), nowMs = 1)
        return pid to db.episodeDao().forPodcast(pid).single().id
    }
}
