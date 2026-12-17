/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.player.discovery

import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class PodcastDirectoryTest {
    private val urls = mutableListOf<String>()

    private fun transport(status: Int = 200, body: String) = HttpTransport { url, _ ->
        urls += url
        HttpResponse(status, body)
    }

    private fun podcast(feed: String, title: String = feed) = IndexPodcast(
        0, null, title, feed, null, null, null, null, null, null, null, emptyList(), null, null, null,
    )

    @Test
    fun fyydResultsBecomePodcastsAndDeadFeedsAreDropped() = runTest {
        val body = """{"status":1,"msg":"ok","data":[
            {"id":1,"title":"Stand der Dinge","xmlURL":"https://feeds.example.org/sdd.xml",
             "htmlURL":"https://example.org","imgURL":"https://example.org/a.jpg","author":"Bremer & Beispiel",
             "language":"de","episode_count":520,"status":200},
            {"id":2,"title":"Gone","xmlURL":"https://gone.example/feed","status":404},
            {"id":3,"title":"No feed"}]}"""
        val found = FyydDirectory(transport(body = body), "SemaPod/test").search("stand der dinge", 5)
        assertEquals(listOf("Stand der Dinge"), found.map { it.title })
        assertEquals("https://feeds.example.org/sdd.xml", found.single().feedUrl)
        assertEquals(520, found.single().episodeCount)
        assertEquals("https://api.fyyd.de/0.2/search/podcast?term=stand%20der%20dinge&count=5", urls.single())
    }

    @Test
    fun fyydErrorStatusFails() = runTest {
        val e = assertFailsWith<PodcastIndexException> {
            FyydDirectory(transport(body = """{"status":0,"msg":"broken"}"""), "ua").search("x", 5)
        }
        assertEquals(PodcastIndexException.Kind.API, e.kind)
    }

    @Test
    fun appleResultsNeedAFeedAndRankInTheGivenStore() = runTest {
        val body = """{"resultCount":2,"results":[
            {"kind":"podcast","collectionId":1000000001,"collectionName":"Stand der Dinge","artistName":"Bremer",
             "feedUrl":"https://feeds.example.org/sdd.xml","artworkUrl600":"https://img.example/600.jpg",
             "collectionExplicitness":"notExplicit","trackCount":508,"genres":["Politics","Podcasts"]},
            {"kind":"podcast","collectionId":7,"collectionName":"Apple only"}]}"""
        val found = AppleDirectory(transport(body = body), "ua", country = "DE").search("stand", 10)
        val found1 = found.single()
        assertEquals("https://img.example/600.jpg", found1.artworkUrl)
        assertEquals(listOf("Politics"), found1.categories)
        assertEquals(false, found1.explicit)
        assertEquals(
            "https://itunes.apple.com/search?media=podcast&entity=podcast&limit=10&country=DE&term=stand",
            urls.single(),
        )
    }

    @Test
    fun appleIgnoresAnOddCountryAndMapsRateLimits() = runTest {
        AppleDirectory(transport(body = """{"results":[]}"""), "ua", country = "../x").search("a b", 3)
        assertTrue("country" !in urls.single())
        val e = assertFailsWith<PodcastIndexException> {
            AppleDirectory(transport(403, "<html>"), "ua", null).search("x", 3)
        }
        assertEquals(PodcastIndexException.Kind.RATE_LIMITED, e.kind)
    }

    @Test
    fun mergedInterleavesRanksAndListsAFeedOnce() = runTest {
        val apple = PodcastDirectory { _, _ ->
            listOf(podcast("https://a.example/1", "A1"), podcast("https://Shared.example/feed/", "S"))
        }
        val fyyd = PodcastDirectory { _, _ ->
            listOf(podcast("http://www.shared.example/feed", "S'"), podcast("https://f.example/2", "F2"))
        }
        val found = MergedDirectory(listOf(apple, fyyd)).search("x", 10)
        // fyyd ranks the shared feed 1st, Apple 2nd: it's listed once, at fyyd's rank.
        assertEquals(listOf("A1", "S'", "F2"), found.map { it.title })
    }

    @Test
    fun oneDirectoryFailingKeepsTheOthersAllFailingThrows() = runTest {
        val down = PodcastDirectory { _, _ -> throw PodcastIndexException(PodcastIndexException.Kind.NETWORK, "x") }
        val up = PodcastDirectory { _, _ -> listOf(podcast("https://a.example/1")) }
        assertEquals(1, MergedDirectory(listOf(down, up)).search("x", 10).size)
        val e = assertFailsWith<PodcastIndexException> { MergedDirectory(listOf(down, down)).search("x", 10) }
        assertEquals(PodcastIndexException.Kind.NETWORK, e.kind)
    }
}
