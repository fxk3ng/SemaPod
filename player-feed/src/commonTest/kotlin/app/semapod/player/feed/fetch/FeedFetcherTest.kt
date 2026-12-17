/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.player.feed.fetch

import app.semapod.player.feed.fetch.FetchResult.Failed.Kind
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class FeedFetcherTest {
    private class Call(val url: String, val headers: Map<String, String>)

    /** Serves scripted responses per URL and records every request. */
    private class FakeHttp(private val routes: Map<String, () -> FeedHttpResponse>) : FeedHttp {
        val calls = mutableListOf<Call>()

        override suspend fun get(url: String, headers: Map<String, String>, maxBytes: Int): FeedHttpResponse {
            calls += Call(url, headers)
            return routes[url]?.invoke() ?: FeedHttpResponse(404, emptyMap(), ByteArray(0))
        }
    }

    private fun ok(body: String, vararg headers: Pair<String, String>) = {
        FeedHttpResponse(200, mapOf(*headers), body.encodeToByteArray())
    }

    private fun redirect(status: Int, to: String) = { FeedHttpResponse(status, mapOf("location" to to), ByteArray(0)) }

    private fun fetcher(http: FeedHttp, maxBytes: Int = FeedFetcher.DEFAULT_MAX_BYTES) =
        FeedFetcher(http, "SemaPod/test", maxBytes)

    @Test
    fun firstFetchParsesAndReturnsValidators() = runTest {
        val http = FakeHttp(mapOf(A to ok(FEED, "etag" to "\"v1\"", "last-modified" to LM)))
        val r = assertIs<FetchResult.Updated>(fetcher(http).fetch(A))
        assertEquals("Ridge Talk", r.parsed.feed.title)
        assertEquals(2, r.parsed.feed.episodes.size)
        assertEquals("\"v1\"", r.validators.etag)
        assertEquals(LM, r.validators.lastModified)
        assertNull(r.permanentUrl)
        assertNull(r.movedTo)
        val sent = http.calls.single().headers
        assertEquals("SemaPod/test", sent["User-Agent"])
        assertTrue("If-None-Match" !in sent && "If-Modified-Since" !in sent)
    }

    @Test
    fun theHeadOfALongFeedIsEnoughForItsTitle() = runTest {
        val item = "<item><title>Ep</title><description>${"words ".repeat(50)}</description></item>"
        val feed = "<rss><channel><title>Ridge Talk</title>${item.repeat(1_000)}</channel></rss>"
        var asked = 0
        val http = FeedHttp { _, _, maxBytes ->
            asked = maxBytes
            FeedHttpResponse(200, emptyMap(), feed.encodeToByteArray().copyOf(maxBytes + 1))
        }
        assertEquals("Ridge Talk", fetcher(http).head(A)?.title)
        assertEquals(FeedFetcher.HEAD_BYTES, asked)
        assertNull(fetcher(FakeHttp(emptyMap())).head(A))
    }

    @Test
    fun conditionalHeadersAndNotModified() = runTest {
        val http = FakeHttp(mapOf(A to { FeedHttpResponse(304, mapOf("etag" to "\"v2\""), ByteArray(0)) }))
        val r = fetcher(http).fetch(A, FeedValidators(etag = "\"v1\"", lastModified = LM, bodyHash = "x"))
        val nm = assertIs<FetchResult.NotModified>(r)
        assertEquals("\"v2\"", nm.validators.etag) // refreshed by the 304
        assertEquals(LM, nm.validators.lastModified) // kept
        assertEquals("x", nm.validators.bodyHash)
        assertEquals("\"v1\"", http.calls.single().headers["If-None-Match"])
        assertEquals(LM, http.calls.single().headers["If-Modified-Since"])
    }

    @Test
    fun identicalBodyWithoutValidatorsIsNotModified() = runTest {
        val http = FakeHttp(mapOf(A to ok(FEED)))
        val first = assertIs<FetchResult.Updated>(fetcher(http).fetch(A))
        assertIs<FetchResult.NotModified>(fetcher(http).fetch(A, first.validators))
        val changed = FakeHttp(mapOf(A to ok(FEED.replace("Ridge Talk", "Ridge Talk!"))))
        assertIs<FetchResult.Updated>(fetcher(changed).fetch(A, first.validators))
    }

    @Test
    fun permanentRedirectChainUpdatesTheUrl() = runTest {
        val http = FakeHttp(
            mapOf(
                A to redirect(301, "https://new.example.org/feed"),
                "https://new.example.org/feed" to redirect(308, "/v2/feed.xml"), // relative Location
                "https://new.example.org/v2/feed.xml" to ok(FEED),
            ),
        )
        val r = assertIs<FetchResult.Updated>(fetcher(http).fetch(A))
        assertEquals("https://new.example.org/v2/feed.xml", r.permanentUrl)
        assertEquals(3, http.calls.size)
    }

    @Test
    fun anyTemporaryHopKeepsTheOriginalUrl() = runTest {
        val http = FakeHttp(
            mapOf(
                A to redirect(302, "https://cdn.example.org/feed"),
                "https://cdn.example.org/feed" to redirect(301, "https://cdn2.example.org/feed"),
                "https://cdn2.example.org/feed" to ok(FEED),
            ),
        )
        assertNull(assertIs<FetchResult.Updated>(fetcher(http).fetch(A)).permanentUrl)
    }

    @Test
    fun redirectLoopsStop() = runTest {
        val http = FakeHttp(mapOf(A to redirect(302, B), B to redirect(302, A)))
        val r = assertIs<FetchResult.Failed>(fetcher(http).fetch(A))
        assertEquals(Kind.TOO_MANY_REDIRECTS, r.kind)
        assertEquals(FeedFetcher.MAX_REDIRECTS + 1, http.calls.size)
    }

    @Test
    fun newFeedUrlIsReported() = runTest {
        val moved = FEED.replace("<channel>", "<channel><itunes:new-feed-url>$B</itunes:new-feed-url>")
        assertEquals(B, assertIs<FetchResult.Updated>(fetcher(FakeHttp(mapOf(A to ok(moved)))).fetch(A)).movedTo)
        // pointing at itself (common) is not a move
        val self = FEED.replace("<channel>", "<channel><itunes:new-feed-url>$A</itunes:new-feed-url>")
        assertNull(assertIs<FetchResult.Updated>(fetcher(FakeHttp(mapOf(A to ok(self)))).fetch(A)).movedTo)
    }

    @Test
    fun failuresAreClassified() = runTest {
        suspend fun kind(status: Int): Kind {
            val http = FakeHttp(mapOf(A to { FeedHttpResponse(status, emptyMap(), "x".encodeToByteArray()) }))
            return assertIs<FetchResult.Failed>(fetcher(http).fetch(A)).kind
        }
        assertEquals(Kind.GONE, kind(410))
        assertEquals(Kind.AUTH, kind(401))
        assertEquals(Kind.AUTH, kind(403))
        assertEquals(Kind.CLIENT, kind(404))
        assertEquals(Kind.SERVER, kind(429))
        assertEquals(Kind.SERVER, kind(503))

        val html =
            assertIs<FetchResult.Failed>(fetcher(FakeHttp(mapOf(A to ok("<html><body>Hi</body></html>")))).fetch(A))
        assertEquals(Kind.NOT_A_FEED, html.kind)

        val network = assertIs<FetchResult.Failed>(fetcher(FeedHttp { _, _, _ -> error("timeout") }).fetch(A))
        assertEquals(Kind.NETWORK, network.kind)
        assertTrue(network.transient)

        assertEquals(
            Kind.UNSUPPORTED_URL,
            assertIs<FetchResult.Failed>(fetcher(FakeHttp(emptyMap())).fetch("ftp://x/f")).kind,
        )
        assertEquals(
            Kind.SERVER,
            assertIs<FetchResult.Failed>(
                fetcher(
                    FakeHttp(
                        mapOf(
                            A to {
                                FeedHttpResponse(301, emptyMap(), ByteArray(0))
                            },
                        ),
                    ),
                ).fetch(A),
            ).kind,
        )
    }

    @Test
    fun oversizedBodiesAreRejected() = runTest {
        val r = fetcher(FakeHttp(mapOf(A to ok(FEED))), maxBytes = 100).fetch(A)
        assertEquals(Kind.TOO_LARGE, assertIs<FetchResult.Failed>(r).kind)
    }

    @Test
    fun relativeLocations() {
        val base = "https://h.example.org/a/b/feed.xml?x=1"
        assertEquals("https://o.example.org/f", FeedFetcher.resolve(base, "https://o.example.org/f"))
        assertEquals("https://o.example.org/f", FeedFetcher.resolve(base, "//o.example.org/f"))
        assertEquals("https://h.example.org/root.xml", FeedFetcher.resolve(base, "/root.xml"))
        assertEquals("https://h.example.org/a/b/other.xml", FeedFetcher.resolve(base, "other.xml"))
        assertEquals("https://h.example.org/a/b/feed.xml?y=2", FeedFetcher.resolve(base, "?y=2"))
        assertEquals("https://h.example.org/x", FeedFetcher.resolve("https://h.example.org", "x"))
    }

    @Test
    fun fnvMatchesReferenceVectors() {
        // Published FNV-1a 64 test vectors (Fowler/Noll/Vo reference code).
        assertEquals("cbf29ce484222325", FeedFetcher.fnv1a64(ByteArray(0)))
        assertEquals("af63dc4c8601ec8c", FeedFetcher.fnv1a64("a".encodeToByteArray()))
        assertEquals("85944171f73967e8", FeedFetcher.fnv1a64("foobar".encodeToByteArray()))
    }

    private companion object {
        const val A = "https://feeds.example.org/ridge.xml"
        const val B = "https://moved.example.org/ridge.xml"
        const val LM = "Tue, 02 Dec 2025 06:30:00 GMT"
        const val FEED = """<?xml version="1.0" encoding="UTF-8"?>
<rss version="2.0" xmlns:itunes="http://www.itunes.com/dtds/podcast-1.0.dtd"><channel>
<title>Ridge Talk</title>
<item><title>Ep 2</title><guid>ridge-2</guid><enclosure url="https://cdn.example.org/2.mp3" type="audio/mpeg" length="1"/></item>
<item><title>Ep 1</title><guid>ridge-1</guid><enclosure url="https://cdn.example.org/1.mp3" type="audio/mpeg" length="1"/></item>
</channel></rss>"""
    }
}
