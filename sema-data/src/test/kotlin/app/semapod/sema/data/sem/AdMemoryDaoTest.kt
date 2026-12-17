/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.data.sem

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.semapod.sema.data.SemaPodDatabase
import app.semapod.sema.data.library.EpisodeEntity
import app.semapod.sema.data.library.IncomingEpisode
import app.semapod.sema.data.library.PodcastEntity
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class AdMemoryDaoTest {
    private val db = Room.inMemoryDatabaseBuilder(
        ApplicationProvider.getApplicationContext(),
        SemaPodDatabase::class.java,
    )
        .allowMainThreadQueries()
        .build()

    @After
    fun close() = db.close()

    private fun episode(stableId: String, pubDateMs: Long) = EpisodeEntity(
        podcastId = 0, stableId = stableId, guid = stableId, title = stableId, summary = null, contentHtml = null,
        link = null, pubDateMs = pubDateMs, enclosureUrl = "https://cdn.example.org/$stableId.mp3",
        enclosureType = "audio/mpeg", enclosureBytes = null, durationS = 100, season = null, episodeNumber = null,
        episodeType = null, explicit = null, imageUrl = null, chaptersUrl = null, chaptersType = null, firstSeenMs = 0,
    )

    @Test
    fun otherEpisodesOfTheSameShowNewestFirst() = runTest {
        val ids = mutableMapOf<String, Long>()
        listOf("a" to listOf("a1" to 1L, "a2" to 2L, "a3" to 3L), "b" to listOf("b1" to 4L)).forEach { (show, eps) ->
            val p = db.podcastDao().insert(
                PodcastEntity(feedUrl = "https://$show.example/f", title = show, subscribedAtMs = 1),
            )
            db.episodeDao().sync(p, eps.map { (id, t) -> IncomingEpisode(episode(id, t), emptyList()) }, 1)
            db.episodeDao().forPodcast(p).forEach { ids[it.stableId] = it.id }
        }
        val stage = SemStageEntity(0, "ads", "nano", 2, "h", 1)
        ids.forEach { (name, id) ->
            db.semDao().saveArtifact(SemArtifactEntity(id, KEY, "prints of $name"), stage.copy(episodeId = id))
        }
        db.semDao().saveArtifact(
            SemArtifactEntity(ids.getValue("a1"), "other", "x"),
            stage.copy(episodeId = ids.getValue("a1")),
        )

        assertEquals(listOf("prints of a3", "prints of a1"), db.adMemoryDao().ofShow(ids.getValue("a2"), KEY, 10))
        assertEquals(listOf("prints of a3"), db.adMemoryDao().ofShow(ids.getValue("a2"), KEY, 1))
        assertEquals(emptyList<String>(), db.adMemoryDao().ofShow(ids.getValue("b1"), KEY, 10))
    }

    private companion object {
        const val KEY = "ads:prints"
    }
}
