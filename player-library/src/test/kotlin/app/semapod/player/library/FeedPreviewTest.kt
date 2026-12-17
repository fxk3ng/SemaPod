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
import app.semapod.sema.data.SemaPodDatabase
import app.semapod.sema.data.library.PodcastEntity
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.IOException

/** S5-52: looking at a podcast stores nothing, and one in the library opens as itself. */
@RunWith(RobolectricTestRunner::class)
class FeedPreviewTest {
    private val db =
        Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), SemaPodDatabase::class.java)
            .allowMainThreadQueries().build()
    private val http = FeedHttp { url, _, _ ->
        when (url) {
            NEW -> FeedHttpResponse(200, emptyMap(), FEED.encodeToByteArray())
            MOVED -> FeedHttpResponse(301, mapOf("location" to OURS), ByteArray(0))
            OURS -> FeedHttpResponse(200, emptyMap(), FEED.encodeToByteArray())
            GONE -> FeedHttpResponse(404, emptyMap(), ByteArray(0))
            else -> throw IOException("offline")
        }
    }
    private val preview = FeedPreview(db, FeedFetcher(http, "SemaPod/test"))

    @After
    fun close() = db.close()

    @Test
    fun showsTheFeedAndStoresNothing() = runTest {
        val found = preview.load(NEW) as PreviewResult.Found
        assertEquals("Ridge Talk", found.feed.title)
        assertEquals(1, found.feed.episodes.size)
        assertTrue(db.podcastDao().all().isEmpty())
    }

    @Test
    fun aPodcastInTheLibraryOpensAsItselfAlsoUnderAnOldAddress() = runTest {
        val id = db.podcastDao().insert(PodcastEntity(feedUrl = OURS, title = "Ridge Talk", subscribedAtMs = 1))
        assertEquals(PreviewResult.Subscribed(id), preview.load(OURS))
        assertEquals(PreviewResult.Subscribed(id), preview.load(MOVED))
    }

    @Test
    fun tellsOfflineFromABrokenFeed() = runTest {
        assertEquals(PreviewResult.Failed(offline = true), preview.load("https://down.example.org/feed"))
        assertEquals(PreviewResult.Failed(offline = false), preview.load(GONE))
        assertEquals(PreviewResult.Failed(offline = false), preview.load("not an address"))
    }

    @Test
    fun headsComeFromTheLibraryOrTheStartOfTheFeed() = runTest {
        db.podcastDao().insert(PodcastEntity(feedUrl = GONE, title = "Kept", author = "Ida", subscribedAtMs = 1))
        assertEquals(PodcastHead(GONE, "Kept", "Ida", null), preview.head(GONE)) // without asking the network
        assertEquals("Ridge Talk", preview.head(NEW)?.title)
        assertEquals(null, preview.head("https://down.example.org/feed"))
    }

    private companion object {
        const val NEW = "https://feeds.example.org/ridge.xml"
        const val OURS = "https://feeds.example.org/ours.xml"
        const val MOVED = "https://feeds.example.org/old.xml"
        const val GONE = "https://feeds.example.org/gone.xml"
        const val FEED = """<rss version="2.0"><channel><title>Ridge Talk</title>
            <item><title>e1</title><guid>e1</guid></item></channel></rss>"""
    }
}
