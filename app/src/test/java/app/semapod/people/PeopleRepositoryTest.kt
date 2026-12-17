/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.people

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.semapod.di.SpeakerWiring
import app.semapod.player.discovery.HttpResponse
import app.semapod.player.discovery.Wikimedia
import app.semapod.sema.core.people.CastReader
import app.semapod.sema.core.people.CastStage
import app.semapod.sema.core.people.EpisodeCast
import app.semapod.sema.core.people.FeedPerson
import app.semapod.sema.core.people.PeopleJson
import app.semapod.sema.core.pipeline.StageId
import app.semapod.sema.data.SemaPodDatabase
import app.semapod.sema.data.library.EpisodeEntity
import app.semapod.sema.data.library.IncomingEpisode
import app.semapod.sema.data.library.PodcastEntity
import app.semapod.sema.data.people.EpisodePersonEntity.Status
import app.semapod.sema.data.people.PeopleDao
import app.semapod.sema.data.sem.SemArtifactEntity
import app.semapod.sema.data.sem.SemStageEntity
import app.semapod.ui.people.personView
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.IOException

/** S5-53: hosts, guests and their wiki facts stay once found, whatever the network or a later analysis does. */
@RunWith(AndroidJUnit4::class)
@Config(application = android.app.Application::class, sdk = [35])
class PeopleRepositoryTest {
    private val db =
        Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), SemaPodDatabase::class.java)
            .allowMainThreadQueries().build()
    private val dao = db.peopleDao()
    private var now = START
    private var network = Network.UP
    private val requests = mutableListOf<String>()

    private enum class Network { UP, OFFLINE, API_ERROR, NO_ARTICLES }

    private val wiki = Wikimedia({ url, _ ->
        requests += url
        when {
            network == Network.OFFLINE -> throw IOException("offline")
            network == Network.API_ERROR -> HttpResponse(200, """{"error":{"code":"maxlag"}}""")
            "list=search" in url && "Ida%20Lund" in url -> HttpResponse(200, search("Q1"))
            "list=search" in url && "Tom%20Reed" in url -> HttpResponse(200, search("Q2"))
            "list=search" in url && "Delta" in url && "haswbstatement" !in url -> HttpResponse(200, search("Q3"))
            "list=search" in url -> HttpResponse(200, """{"query":{"search":[]}}""")
            "wbgetentities" in url -> HttpResponse(200, ENTITIES)
            network == Network.NO_ARTICLES -> HttpResponse(503, "")
            else -> HttpResponse(200, """{"type":"standard","title":"x","extract":"Lead of ${url.lead()}."}""")
        }
    }, "ua")

    private val repository =
        PeopleRepository(db, wiki, CastReader(null, SpeakerWiring.castSource(db)), { now }, { "en" })

    @After
    fun close() = db.close()

    private suspend fun show(vararg episodes: Pair<String, String>): List<Long> {
        val id = db.podcastDao().insert(
            PodcastEntity(feedUrl = "https://e.org/f", title = "River Hour", author = "Ida Lund", subscribedAtMs = 1),
        )
        db.episodeDao().sync(id, episodes.mapIndexed { i, (title, notes) -> incoming(id, i, title, notes) }, 1)
        val ids = db.episodeDao().forPodcast(id).associate { it.stableId to it.id }
        return episodes.indices.map { ids.getValue("e$it") }
    }

    private fun incoming(podcastId: Long, i: Int, title: String, notes: String) = IncomingEpisode(
        EpisodeEntity(
            podcastId = podcastId, stableId = "e$i", guid = null, title = title,
            summary = "A river biologist and journalist", contentHtml = notes, link = null, pubDateMs = 1_000L - i,
            enclosureUrl = null, enclosureType = null, enclosureBytes = null, durationS = null, season = null,
            episodeNumber = null, episodeType = null, explicit = null, imageUrl = null, chaptersUrl = null,
            chaptersType = null, firstSeenMs = 1,
        ),
        emptyList(),
    )

    private suspend fun people(episodeId: Long) = dao.observe(episodeId).first().mapNotNull(::personView)

    private suspend fun guest(episodeId: Long) = people(episodeId).single { !it.host }

    @Test
    fun showsEverybodyAtOnceAndFillsInTheRestLater() = runTest {
        val (id) = show(GUEST)
        network = Network.OFFLINE
        repository.resolve(id)
        assertEquals(listOf("Ida Lund" to true, "Tom Reed" to false), people(id).map { it.name to it.host })
        network = Network.UP
        repository.resolve(id)
        assertEquals("Q2", guest(id).qid)
        assertEquals("Lead of Tom_Reed.", guest(id).extract)
    }

    @Test
    fun aMatchAndItsArticleOutliveAYearOfFailures() = runTest {
        val (id) = show(GUEST)
        repository.resolve(id)
        for (trouble in listOf(Network.OFFLINE, Network.API_ERROR, Network.NO_ARTICLES)) {
            network = trouble
            now += 2 * PeopleDao.FRESH_MS
            repository.resolve(id)
            assertEquals("$trouble", "Q2", guest(id).qid)
            assertEquals("$trouble", "Lead of Tom_Reed.", guest(id).extract)
        }
    }

    @Test
    fun troubleAtWikidataIsNotNobodyOfThatName() = runTest {
        val (id) = show(GUEST)
        network = Network.API_ERROR
        repository.resolve(id)
        assertEquals(setOf(Status.FAILED.name), dao.people(id).map { it.status }.toSet())
        network = Network.UP
        repository.resolve(id)
        assertEquals("Q2", guest(id).qid)
    }

    @Test
    fun anArticleThatDidNotComeIsAskedForAgainSoon() = runTest {
        val (id) = show(GUEST)
        network = Network.NO_ARTICLES
        repository.resolve(id)
        assertNull(guest(id).extract)
        network = Network.UP
        now += 2 * HOUR
        repository.resolve(id)
        assertEquals("Lead of Tom_Reed.", guest(id).extract)
    }

    /** S5-58: the matches come before any article, and a match's item isn't fetched twice. */
    @Test
    fun everybodyIsMatchedBeforeAnythingElseIsFetched() = runTest {
        val (id) = show(GUEST)
        repository.resolve(id)
        assertEquals(listOf("search", "entities", "search", "entities", "summary", "summary"), requests.map(::kind))
    }

    @Test
    fun whatAPageLeftOpenIsFinishedAfterTheNextPages() = runTest {
        val (first, second) = show("High water" to "Zu Gast ist Tom Reed.", "Low water" to "Zu Gast ist Eva Fink.")
        network = Network.OFFLINE
        repository.resolve(first)
        assertEquals(setOf(Status.FAILED.name), dao.people(first).map { it.status }.toSet())
        network = Network.UP
        repository.lookUp(second).join()
        assertEquals("Q2", guest(first).qid)
        assertEquals(emptyList<Long>(), dao.unfinished(10))
    }

    private fun kind(url: String) = when {
        "list=search" in url -> "search"
        "wbgetentities" in url -> "entities"
        else -> "summary"
    }

    @Test
    fun theShowsOtherEpisodesNeedNoLookup() = runTest {
        val (first, second) = show(GUEST, "Low water" to "Zu Gast ist Tom Reed.")
        repository.resolve(first)
        network = Network.OFFLINE
        repository.resolve(second)
        assertEquals(listOf("Q1", "Q2"), people(second).map { it.qid })
    }

    /** Before the analysis the guest was a loose name Wikidata doesn't know; the analysis confirms them. */
    @Test
    fun whomTheAnalysisConfirmsIsShownWithoutWikidata() = runTest {
        val (id) = show("Nils Quist: Low water" to "About rivers.")
        repository.resolve(id)
        assertEquals(listOf("Ida Lund"), people(id).map { it.name })
        analysed(id, EpisodeCast(listOf("Ida Lund"), listOf("Nils Quist")), CastStage.VERSION)
        repository.resolve(id)
        assertEquals("Nils Quist", guest(id).name)
    }

    /** An analysis from before S5-53 that dropped the guest is read again with today's rules. */
    @Test
    fun anOlderAnalysisGainsFromBetterRules() = runTest {
        val titles = listOf("Tom Reed", "Eva Fink", "Ben Adler", "Mara Voss", "Noah Kern", "Lea Holm", "Jan Pohl")
        val (id) = show(*titles.map { "$it: About water" to "About rivers." }.toTypedArray())
        analysed(id, EpisodeCast(listOf("Ida Lund"), emptyList()), CastStage.VERSION - 1)
        repository.resolve(id)
        assertEquals("Q2", guest(id).qid)
    }

    /** S5-74: the feed lists an organisation as host; Wikidata knows it, but not as a human. */
    @Test
    fun anOrganisationTheFeedListsIsFoundToo() = runTest {
        val podcast = db.podcastDao().insert(
            PodcastEntity(
                feedUrl = "https://e.org/g",
                title = "Delta Talk",
                subscribedAtMs = 1,
                personsJson = PeopleJson.encodePersons(listOf(FeedPerson("Delta Water Trust", "host"))),
            ),
        )
        db.episodeDao().sync(podcast, listOf(incoming(podcast, 0, "Silt", "About sediment.")), 1)
        val id = db.episodeDao().forPodcast(podcast).single().id
        repository.resolve(id)
        val host = people(id).single()
        assertEquals("Q3" to "Lead of Delta_Water_Trust.", host.qid to host.extract)
    }

    /** A name only the notes give is a person or nobody: it is never looked for among organisations. */
    @Test
    fun aNameFromTheNotesIsLookedForAmongHumansOnly() = runTest {
        val (id) = show("Low water" to "Zu Gast ist Nils Quist.")
        repository.resolve(id)
        assertTrue(requests.none { "list=search" in it && "haswbstatement" !in it })
    }

    private suspend fun analysed(id: Long, cast: EpisodeCast, version: Int) = db.semDao().saveArtifact(
        SemArtifactEntity(id, EpisodeCast.KEY, cast.encode()),
        SemStageEntity(id, StageId.CAST.key, "rules", version, "h", now),
    )

    private companion object {
        const val START = 1_900_000_000_000L
        const val HOUR = 3_600_000L
        val GUEST = "High water" to "Zu Gast ist Tom Reed."

        fun search(qid: String) = """{"query":{"search":[{"ns":0,"title":"$qid"}]}}"""

        fun String.lead() = substringAfter("/summary/").substringBefore("?")

        val ENTITIES = """{"entities":{${
            listOf(
                Triple("Q1", "Ida Lund", "river biologist"),
                Triple("Q2", "Tom Reed", "river biologist"),
                Triple("Q3", "Delta Water Trust", "nonprofit organisation for river deltas"),
            ).joinToString(",") { (id, name, description) ->
                """"$id":{"id":"$id","labels":{"en":{"value":"$name"}},"aliases":{},
                "descriptions":{"en":{"value":"$description"}},"sitelinks":{"enwiki":{"title":"$name"}}}"""
            }
        }}}"""
    }
}
