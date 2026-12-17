/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.player.library

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.semapod.player.feed.fetch.FeedFetcher
import app.semapod.player.feed.fetch.FeedHttp
import app.semapod.player.feed.fetch.FeedHttpResponse
import app.semapod.player.feed.fetch.FetchResult
import app.semapod.player.feed.opml.OpmlParser
import app.semapod.sema.core.publisher.SupportLinks
import app.semapod.sema.data.SemaPodDatabase
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class LibraryRepositoryTest {
    /** Mutable routes: tests change what a URL serves between refreshes. */
    private val routes = mutableMapOf<String, (Map<String, String>) -> FeedHttpResponse>()
    private val requests = mutableListOf<String>()
    private var now = 1_000L
    private val databases = mutableListOf<SemaPodDatabase>()

    private val http = FeedHttp { url, headers, _ ->
        requests += url
        routes[url]?.invoke(headers) ?: FeedHttpResponse(404, emptyMap(), ByteArray(0))
    }

    private fun newRepository(fetchHttp: FeedHttp = http): LibraryRepository {
        val db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), SemaPodDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        databases += db
        return LibraryRepository(db, FeedFetcher(fetchHttp, "SemaPod/test"), WallClock { now }, setOf(recorder))
    }

    private val hookEvents = mutableListOf<String>()
    private val recorder = object : LibraryHook {
        override suspend fun afterRefresh(summary: RefreshSummary) {
            hookEvents += "refresh:${summary.outcomes.size}"
        }

        override suspend fun afterUnsubscribe(podcastId: Long) {
            hookEvents += "unsubscribe:$podcastId"
        }
    }

    private val repo by lazy { newRepository() }

    @After
    fun close() = databases.forEach { it.close() }

    private fun serve(url: String, body: String, etag: String? = null) {
        routes[url] = { headers ->
            if (etag != null && headers["If-None-Match"] == etag) {
                FeedHttpResponse(304, emptyMap(), ByteArray(0))
            } else {
                FeedHttpResponse(200, listOfNotNull(etag?.let { "etag" to it }).toMap(), body.encodeToByteArray())
            }
        }
    }

    @Test
    fun subscribeFetchesStoresAndDeduplicates() = runTest {
        serve(A, feed("Ridge Talk", "e1", "e2"))
        val r = repo.subscribe("feed://feeds.example.org/ridge.xml") as SubscribeResult.Subscribed // scheme normalised
        assertEquals("Ridge Talk", r.title)
        assertEquals(2, r.episodes)
        assertEquals(2, repo.episodes(r.podcastId).first().size)
        assertEquals(SubscribeResult.AlreadySubscribed(r.podcastId), repo.subscribe(A))
        assertEquals(SubscribeResult.InvalidUrl, repo.subscribe("not a url"))
    }

    /** S5-56 */
    @Test
    fun keepsWhereThePodcastCanBeSupported() = runTest {
        val funding = "<podcast:funding url=\"https://ridge.example.org/support\">Join the club</podcast:funding>" +
            "<description>Or on https://www.patreon.com/ridgetalk</description>"
        val rss = feed("Ridge Talk", "e1")
            .replaceFirst("<rss", "<rss xmlns:podcast=\"https://podcastindex.org/namespace/1.0\"")
            .replaceFirst("<title>", "$funding<title>")
        serve(A, rss)
        val id = (repo.subscribe(A) as SubscribeResult.Subscribed).podcastId
        val stored = databases.last().podcastDao().get(id)?.supportJson
        assertEquals(listOf("ridge.example.org", "Patreon"), SupportLinks.decode(stored).map { it.service })
    }

    @Test
    fun hooksRunAfterRefreshAndUnsubscribe() = runTest {
        serve(A, feed("Ridge Talk", "e1"))
        val id = (repo.subscribe(A) as SubscribeResult.Subscribed).podcastId
        repo.refreshAll()
        repo.unsubscribe(id)
        assertEquals(listOf("refresh:1", "unsubscribe:$id"), hookEvents)
    }

    @Test
    fun failedSubscribeLeavesNothingBehind() = runTest {
        routes[A] = { FeedHttpResponse(200, emptyMap(), "<html><body>Parked domain</body></html>".encodeToByteArray()) }
        val r = repo.subscribe(A) as SubscribeResult.Failed
        assertEquals(FetchResult.Failed.Kind.NOT_A_FEED, r.kind)
        assertTrue(repo.subscriptions().first().isEmpty())
    }

    @Test
    fun refreshUsesValidatorsAndAddsNewEpisodes() = runTest {
        serve(A, feed("Ridge Talk", "e1"), etag = "\"v1\"")
        val id = (repo.subscribe(A) as SubscribeResult.Subscribed).podcastId

        assertEquals(RefreshOutcome.Status.NOT_MODIFIED, repo.refresh(id).status)

        now = 2_000
        serve(A, feed("Ridge Talk", "e1", "e2"), etag = "\"v2\"")
        val updated = repo.refresh(id)
        assertEquals(RefreshOutcome.Status.UPDATED, updated.status)
        assertEquals(1, updated.newEpisodes)
        val e2 = repo.episodes(id).first().single { it.stableId == "e2" }
        assertEquals(2_000L, e2.firstSeenMs)
        assertEquals("\"v2\"", repo.podcast(id)?.etag)
    }

    @Test
    fun permanentRedirectAndNewFeedUrlMoveTheSubscription() = runTest {
        serve(A, feed("Ridge Talk", "e1"))
        val id = (repo.subscribe(A) as SubscribeResult.Subscribed).podcastId

        routes[A] = { FeedHttpResponse(301, mapOf("location" to B), ByteArray(0)) }
        serve(B, feed("Ridge Talk", "e1", newFeedUrl = C))
        repo.refresh(id)
        // 301 → B, and B's itunes:new-feed-url → C wins; validators are dropped for the move
        assertEquals(C, repo.podcast(id)?.feedUrl)
        assertNull(repo.podcast(id)?.bodyHash)

        serve(C, feed("Ridge Talk", "e1", "e3"))
        assertEquals(1, repo.refresh(id).newEpisodes)
    }

    @Test
    fun goneFeedsStopBeingFetched() = runTest {
        serve(A, feed("Ridge Talk", "e1"))
        val id = (repo.subscribe(A) as SubscribeResult.Subscribed).podcastId
        routes[A] = { FeedHttpResponse(410, emptyMap(), ByteArray(0)) }
        assertEquals(RefreshOutcome.Status.GONE, repo.refresh(id).status)
        requests.clear()
        assertTrue(repo.refreshAll().outcomes.isEmpty()) // not even attempted
        assertTrue(requests.isEmpty())
        assertEquals(1, repo.episodes(id).first().size) // episodes stay playable from downloads
    }

    @Test
    fun failuresAreRecordedPerFeed() = runTest {
        serve(A, feed("Ridge Talk", "e1"))
        val id = (repo.subscribe(A) as SubscribeResult.Subscribed).podcastId
        routes[A] = { FeedHttpResponse(503, emptyMap(), ByteArray(0)) }
        repo.refresh(id)
        repo.refresh(id)
        val p = repo.podcast(id)!!
        assertEquals(2, p.consecutiveFailures)
        assertEquals("HTTP 503", p.lastError)
        serve(A, feed("Ridge Talk", "e1"))
        repo.refresh(id)
        assertEquals(0, repo.podcast(id)!!.consecutiveFailures)
    }

    @Test
    fun opmlImportAddsPlaceholdersThenRefreshFillsThem() = runTest {
        serve(A, feed("Ridge Talk", "e1"))
        val existing = (repo.subscribe(A) as SubscribeResult.Subscribed).podcastId
        serve(B, feed("Valley Voices", "v1", "v2"))
        val opml = """<opml version="2.0"><body>
            <outline text="Ridge" xmlUrl="$A"/>
            <outline text="Walks"><outline text="Valley (from OPML)" xmlUrl="$B"/></outline>
            <outline text="Broken" xmlUrl="javascript:alert(1)"/>
            </body></opml>"""
        val summary = repo.importOpml(opml.encodeToByteArray())
        assertEquals(1, summary.addedIds.size)
        assertEquals(1, summary.alreadySubscribed)
        assertEquals(1, summary.warnings.size)
        val valley = summary.addedIds.single()
        assertEquals("Valley (from OPML)", repo.podcast(valley)?.title) // usable before the first fetch
        assertTrue(requests.count { it == B } == 0) // import itself never touches the network

        val refreshed = repo.refresh(summary.addedIds)
        assertEquals(2, refreshed.newEpisodes)
        assertEquals("Valley Voices", repo.podcast(valley)?.title)
        assertEquals("Walks", repo.podcast(valley)?.opmlGroup)
        assertEquals(1, repo.episodes(existing).first().size)
    }

    @Test
    fun opmlRoundTripsBetweenInstalls() = runTest {
        serve(A, feed("Ridge & Co <Talk>", "e1"))
        serve(B, feed("Valley Voices", "v1"))
        repo.subscribe(A)
        repo.importOpml(
            """<opml><body><outline text="Walks"><outline text="Valley" xmlUrl="$B"/></outline></body></opml>"""
                .encodeToByteArray(),
        )

        val exported = repo.exportOpml()
        val doc = OpmlParser.parse(exported)
        assertEquals(setOf(A, B), doc.feeds.map { it.xmlUrl }.toSet())
        assertEquals("Ridge & Co <Talk>", doc.feeds.single { it.xmlUrl == A }.title)
        assertEquals(listOf("Walks"), doc.feeds.single { it.xmlUrl == B }.groups)

        // "new phone": import into an empty library gives the same subscriptions back
        val fresh = newRepository()
        assertEquals(2, fresh.importOpml(exported.encodeToByteArray()).addedIds.size)
        val restored = fresh.subscriptions().first().associate { it.feedUrl to it.title }
        assertEquals(mapOf(A to "Ridge & Co <Talk>", B to "Valley"), restored)
    }

    @Test
    fun refreshAllBoundsParallelRequests() = runTest {
        var inFlight = 0
        var peak = 0
        val slow = FeedHttp { url, _, _ ->
            inFlight++
            peak = maxOf(peak, inFlight)
            delay(100)
            inFlight--
            FeedHttpResponse(200, emptyMap(), feed(url, "x").encodeToByteArray())
        }
        val r = newRepository(slow)
        val ids = r.importOpml(
            (1..10).joinToString("", "<opml><body>", "</body></opml>") {
                """<outline xmlUrl="https://f$it.example.org/feed"/>"""
            }
                .encodeToByteArray(),
        ).addedIds
        assertEquals(10, r.refreshAll().outcomes.count { it.status == RefreshOutcome.Status.UPDATED })
        // Room runs queries on its own threads, so how many requests overlap varies; the bound must hold.
        assertTrue("peak $peak", peak in 1..LibraryRepository.MAX_PARALLEL)
        assertEquals(10, ids.size)
    }

    private companion object {
        const val A = "https://feeds.example.org/ridge.xml"
        const val B = "https://valley.example.org/feed"
        const val C = "https://moved.example.org/ridge.xml"

        fun feed(title: String, vararg guids: String, newFeedUrl: String? = null): String {
            val moved = newFeedUrl?.let { "<itunes:new-feed-url>$it</itunes:new-feed-url>" }.orEmpty()
            val items = guids.joinToString("") {
                """<item><title>$it</title><guid>$it</guid>""" +
                    """<enclosure url="https://cdn.example.org/$it.mp3" type="audio/mpeg"/></item>"""
            }
            val escaped = title.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
            return """<rss version="2.0" xmlns:itunes="http://www.itunes.com/dtds/podcast-1.0.dtd"><channel>
                <title>$escaped</title>$moved$items</channel></rss>"""
        }
    }
}
