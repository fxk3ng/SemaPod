/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.data.people

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.semapod.sema.data.SemaPodDatabase
import app.semapod.sema.data.library.EpisodeEntity
import app.semapod.sema.data.library.IncomingEpisode
import app.semapod.sema.data.library.PodcastEntity
import app.semapod.sema.data.people.EpisodePersonEntity.Status
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** S4-07: where else someone appears, by their Wikidata id or, without one, by name. */
@RunWith(RobolectricTestRunner::class)
class PeopleDaoTest {
    private val db = Room.inMemoryDatabaseBuilder(
        ApplicationProvider.getApplicationContext(),
        SemaPodDatabase::class.java,
    )
        .allowMainThreadQueries()
        .build()
    private val dao = db.peopleDao()

    @After
    fun close() = db.close()

    private fun episode(id: String, at: Long) = EpisodeEntity(
        podcastId = 0, stableId = id, guid = id, title = id, summary = null, contentHtml = null, link = null,
        pubDateMs = at, enclosureUrl = null, enclosureType = null, enclosureBytes = null, durationS = null,
        season = null, episodeNumber = null, episodeType = null, explicit = null, imageUrl = null, chaptersUrl = null,
        chaptersType = null, firstSeenMs = 0,
    )

    private suspend fun person(episodeId: Long, nameKey: String, qid: String?, status: Status) = dao.upsert(
        EpisodePersonEntity(episodeId, nameKey, nameKey, "GUEST", "NOTES", null, null, qid, status.name, null, 0),
    )

    @Test
    fun appearancesFollowTheIdAndElseTheName() = runTest {
        val p = db.podcastDao().insert(PodcastEntity(feedUrl = "https://a.example/f", title = "A", subscribedAtMs = 1))
        val all = listOf("here", "sameId", "sameName", "namesake", "other")
        db.episodeDao().sync(p, all.mapIndexed { i, id -> IncomingEpisode(episode(id, 9L - i), emptyList()) }, 1)
        val id = db.episodeDao().forPodcast(p).associate { it.stableId to it.id }
        person(id.getValue("here"), "anna berg", "Q1", Status.ACCEPTED)
        person(id.getValue("sameId"), "a. berg", "Q1", Status.CHOSEN)
        person(id.getValue("sameName"), "anna berg", null, Status.NOT_FOUND)
        person(id.getValue("namesake"), "anna berg", "Q2", Status.CHOSEN)
        person(id.getValue("other"), "ben krug", null, Status.NOT_FOUND)

        suspend fun found(qid: String?) =
            dao.observeAppearances(qid, "anna berg", id.getValue("here")).first().map { it.title }
        assertEquals(listOf("sameId", "sameName"), found("Q1"))
        assertEquals(listOf("sameName"), found(null))
    }
}
