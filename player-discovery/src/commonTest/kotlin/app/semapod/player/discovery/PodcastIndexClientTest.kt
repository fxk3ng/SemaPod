/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.player.discovery

import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PodcastIndexClientTest {
    /** Invented credentials; never real ones in tests. */
    private val creds = PodcastIndexCredentials("FAKEKEY0000", "fake-secret-not-real")
    private val requests = mutableListOf<Pair<String, Map<String, String>>>()

    private fun client(status: Int = 200, body: String) = PodcastIndex.create(
        creds,
        { url, headers ->
            requests += url to headers
            HttpResponse(status, body)
        },
        userAgent = "SemaPod/test",
        nowEpochS = { 1_764_661_234 },
    )!!

    @Test
    fun noOrIncompleteCredentialsMeansNoClient() {
        val t = HttpTransport { _, _ -> error("must not be called") }
        assertNull(PodcastIndex.create(null, t, "ua"))
        assertNull(PodcastIndex.create(PodcastIndexCredentials("", ""), t, "ua"))
        assertNull(PodcastIndex.create(PodcastIndexCredentials("key", " "), t, "ua"))
    }

    @Test
    fun credentialsNeverAppearInToString() {
        val s = PodcastIndexCredentials("FAKEKEY0000", "fake-secret-not-real").toString()
        assertFalse("FAKEKEY0000" in s || "fake-secret" in s, s)
    }

    @Test
    fun requestsAreSignedPerTheApiSpec() = runTest {
        client(body = """{"status":"true","feeds":[],"count":0}""").search("x")
        val headers = requests.single().second
        assertEquals("FAKEKEY0000", headers["X-Auth-Key"])
        assertEquals("1764661234", headers["X-Auth-Date"])
        assertEquals("SemaPod/test", headers["User-Agent"])
        // sha1("FAKEKEY0000" + "fake-secret-not-real" + "1764661234"), computed with Python hashlib.
        assertEquals("8787d10e2b64bfe1138997479f09da44eae90788", headers["Authorization"])
        assertFalse(headers.values.any { "fake-secret" in it }, "secret must not be sent in clear")
    }

    @Test
    fun queryValuesArePercentEncoded() = runTest {
        client(body = """{"status":"true","feeds":[]}""").search("Café & Bär/ok?=+~", max = 5000)
        // Expected encoding from Python urllib.parse.quote(safe="-_.~"); max is clamped to 1000.
        assertEquals(
            "https://api.podcastindex.org/api/1.0/search/byterm?q=Caf%C3%A9%20%26%20B%C3%A4r%2Fok%3F%3D%2B~&max=1000",
            requests.single().first,
        )
    }

    @Test
    fun trendingOmitsUnsetParameters() = runTest {
        val c = client(body = """{"status":"true","feeds":[]}""")
        c.trending(max = 10)
        c.trending(max = 10, language = "de,en", categories = listOf("News", "104"), sinceEpochS = 1_700_000_000)
        assertEquals("https://api.podcastindex.org/api/1.0/podcasts/trending?max=10", requests[0].first)
        assertEquals(
            PodcastIndexClient.BASE_URL + "podcasts/trending?max=10&lang=de%2Cen&cat=News%2C104&since=1700000000",
            requests[1].first,
        )
    }

    @Test
    fun searchResultsMapLooseFields() = runTest {
        val podcasts = client(body = SEARCH_RESPONSE).search("ridge")
        assertEquals(2, podcasts.size) // the entry without any feed URL is dropped
        val p = podcasts[0]
        assertEquals(920_666, p.id)
        assertEquals("917393e3-1b1e-5cef-ace4-edaa54e1f810", p.podcastGuid)
        assertEquals("https://feeds.example.org/ridge.xml", p.feedUrl)
        assertEquals("https://example.org/art.jpg", p.artworkUrl) // artwork preferred over image
        assertEquals(false, p.explicit)
        assertEquals(listOf("Sports", "Wilderness"), p.categories)
        assertEquals(1_764_600_000, p.lastUpdateEpochS) // newestItemPublishTime preferred
        val q = podcasts[1]
        assertEquals("https://old.example.org/feed", q.feedUrl) // falls back to originalUrl
        assertEquals("https://old.example.org/feed", q.title) // no title: show the URL
        assertEquals(true, q.explicit) // explicit as 1
        assertEquals("Owner Name", q.author)
        assertTrue(q.categories.isEmpty()) // categories: null
    }

    @Test
    fun episodesByPerson() = runTest {
        val eps = client(body = BYPERSON_RESPONSE).episodesByPerson("Anna Example")
        assertEquals(1, eps.size) // the untitled item is dropped
        val e = eps.single()
        assertEquals("Ep. 12: Crossing the Col", e.title)
        assertEquals("https://example.org/feed-art.jpg", e.imageUrl) // empty image → feedImage
        assertEquals(3723L, e.durationS)
        assertEquals(920_666L, e.feedId)
        assertTrue(requests.single().first.contains("search/byperson?q=Anna%20Example"))
    }

    @Test
    fun podcastByGuidHandlesNotFoundAsEmptyArray() = runTest {
        assertNull(
            client(
                body = """{"status":"true","query":{"guid":"x"},"feed":[],"description":"No feeds match"}""",
            ).podcastByGuid("x"),
        )
        val found = client(
            body = """{"status":"true","feed":{"id":7,"title":"T","url":"https://e.org/f"}}""",
        ).podcastByGuid("g")
        assertNotNull(found)
        assertEquals("https://e.org/f", found.feedUrl)
    }

    @Test
    fun errorsAreTyped() = runTest {
        suspend fun kind(status: Int, body: String) =
            assertFailsWith<PodcastIndexException> { client(status, body).search("x") }.kind
        assertEquals(PodcastIndexException.Kind.AUTH, kind(401, "Authorization header doesn't match"))
        assertEquals(PodcastIndexException.Kind.RATE_LIMITED, kind(429, ""))
        assertEquals(PodcastIndexException.Kind.HTTP, kind(503, "<html>"))
        assertEquals(PodcastIndexException.Kind.PARSE, kind(200, "<html>not json</html>"))
        assertEquals(PodcastIndexException.Kind.PARSE, kind(200, "[1,2]"))
        assertEquals(PodcastIndexException.Kind.API, kind(200, """{"status":"false","description":"bad term"}"""))
        assertEquals(PodcastIndexException.Kind.API, kind(200, """{"status":false}"""))

        val failing = PodcastIndex.create(creds, { _, _ -> throw IllegalStateException("DNS") }, "ua")!!
        assertEquals(
            PodcastIndexException.Kind.NETWORK,
            assertFailsWith<PodcastIndexException> {
                failing.search("x")
            }.kind,
        )
    }

    private companion object {
        /** Shape per the API docs; values invented. */
        const val SEARCH_RESPONSE = """{
          "status": "true",
          "feeds": [
            {"id": 920666, "podcastGuid": "917393e3-1b1e-5cef-ace4-edaa54e1f810", "title": "Ridge Talk",
             "url": "https://feeds.example.org/ridge.xml", "originalUrl": "https://old.example.org/ridge",
             "link": "https://example.org", "description": "Above the treeline", "author": "Anna Example",
             "ownerName": "Ridge Media", "image": "https://example.org/img.jpg", "artwork": "https://example.org/art.jpg",
             "lastUpdateTime": 1764500000, "newestItemPublishTime": 1764600000, "language": "en", "explicit": false,
             "episodeCount": 12, "categories": {"77": "Sports", "81": "Wilderness"}, "medium": "podcast",
             "someNewField": {"nested": true}},
            {"id": 2, "title": "", "url": "", "originalUrl": "https://old.example.org/feed", "author": "",
             "ownerName": "Owner Name", "explicit": 1, "categories": null},
            {"id": 3, "title": "No URL at all"}
          ],
          "count": 3, "query": "ridge", "description": "Found matching feeds"
        }"""

        const val BYPERSON_RESPONSE = """{
          "status": "true",
          "items": [
            {"id": 16795088, "title": "Ep. 12: Crossing the Col", "guid": "ridge-012", "datePublished": 1764657000,
             "enclosureUrl": "https://cdn.example.org/012.mp3", "enclosureType": "audio/mpeg", "duration": 3723,
             "explicit": 0, "image": "", "feedImage": "https://example.org/feed-art.jpg", "feedId": 920666,
             "feedTitle": "Ridge Talk", "feedUrl": "https://feeds.example.org/ridge.xml"},
            {"id": 5, "title": "  "}
          ],
          "count": 2
        }"""
    }
}
