/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.player.playback

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.semapod.sema.data.SemaPodDatabase
import app.semapod.sema.data.download.DownloadEntity
import app.semapod.sema.data.download.DownloadState
import app.semapod.sema.data.library.EpisodeEntity
import app.semapod.sema.data.library.IncomingEpisode
import app.semapod.sema.data.library.PodcastEntity
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class BrowseTreeTest {
    private val db = Room.inMemoryDatabaseBuilder(
        ApplicationProvider.getApplicationContext(),
        SemaPodDatabase::class.java,
    )
        .allowMainThreadQueries()
        .build()
    private val local = mutableMapOf<Long, String>()
    private val tree = BrowseTree(
        ApplicationProvider.getApplicationContext(),
        db,
        EpisodeMediaResolver(db, localFiles = { local[it] }),
    )

    @After
    fun close() = db.close()

    private suspend fun seed(): Pair<Long, List<Long>> {
        val pid = db.podcastDao().insert(
            PodcastEntity(feedUrl = "https://feeds.example.org/r.xml", title = "Ridge Talk", subscribedAtMs = 1),
        )
        db.podcastDao().insert(
            PodcastEntity(
                feedUrl = "https://feeds.example.org/gone.xml",
                title = "Gone",
                subscribedAtMs = 1,
                gone = true,
            ),
        )
        db.episodeDao().sync(
            pid,
            listOf("a", "b", "c").mapIndexed { i, s ->
                IncomingEpisode(episode(s, i.toLong()), emptyList())
            },
            nowMs = 1,
        )
        val ids = db.episodeDao().forPodcast(pid).map { it.id } // newest first: c, b, a
        return pid to ids
    }

    @Test
    fun rootHasThreeFoldersAndUnknownIdsAreNull() = runTest {
        val root = tree.children(BrowseTree.ROOT)!!
        assertEquals(listOf(BrowseTree.QUEUE, BrowseTree.DOWNLOADS, BrowseTree.PODCASTS), root.map { it.mediaId })
        assertTrue(root.all { it.mediaMetadata.isBrowsable == true && it.mediaMetadata.isPlayable == false })
        assertNull(tree.children("nope"))
        assertNull(tree.children("${BrowseTree.PODCAST_PREFIX}x"))
    }

    @Test
    fun podcastsListLiveShowsAndTheirEpisodesNewestFirst() = runTest {
        val (pid, ids) = seed()
        val shows = tree.children(BrowseTree.PODCASTS)!!
        assertEquals(listOf("Ridge Talk"), shows.map { it.mediaMetadata.title.toString() })
        val episodes = tree.children(shows.single().mediaId)!!
        assertEquals(ids.map { it.toString() }, episodes.map { it.mediaId })
        assertEquals(listOf("c", "b", "a"), episodes.map { it.mediaMetadata.title.toString() })
        assertTrue(episodes.all { it.mediaMetadata.isPlayable == true })
        assertEquals("${BrowseTree.PODCAST_PREFIX}$pid", shows.single().mediaId)
    }

    @Test
    fun queueDownloadsAndRecent() = runTest {
        val (_, ids) = seed()
        db.playbackDao().replaceQueue(listOf(ids[2], ids[0]))
        db.downloadDao().save(
            DownloadEntity(
                ids[1],
                DownloadState.DONE,
                auto = false,
                fileName = "b.mp3",
                requestedMs = 1,
                completedMs = 5,
            ),
        )
        db.downloadDao().save(DownloadEntity(ids[0], DownloadState.RUNNING, auto = false, requestedMs = 2))
        local[ids[1]] = "file:///data/b.mp3"

        assertEquals(listOf(ids[2], ids[0]).map { it.toString() }, tree.children(BrowseTree.QUEUE)!!.map { it.mediaId })
        assertEquals(listOf(ids[2].toString()), tree.children(BrowseTree.RECENT)!!.map { it.mediaId })
        val downloads = tree.children(BrowseTree.DOWNLOADS)!!
        assertEquals(listOf(ids[1].toString()), downloads.map { it.mediaId })
        assertEquals("file:///data/b.mp3", downloads.single().localConfiguration?.uri.toString())
    }

    @Test
    fun itemFindsEpisodesAndFolders() = runTest {
        val (pid, ids) = seed()
        assertEquals("b", tree.item(ids[1].toString())?.mediaMetadata?.title.toString())
        assertEquals(BrowseTree.DOWNLOADS, tree.item(BrowseTree.DOWNLOADS)?.mediaId)
        assertEquals("Ridge Talk", tree.item("${BrowseTree.PODCAST_PREFIX}$pid")?.mediaMetadata?.title.toString())
        assertNull(tree.item("999999"))
    }

    @Test
    fun paging() {
        val list = (0 until 10).toList()
        assertEquals(listOf(4, 5, 6, 7), list.page(1, 4))
        assertEquals(listOf(8, 9), list.page(2, 4))
        assertEquals(emptyList<Int>(), list.page(3, 4))
        assertEquals(list, list.page(0, Int.MAX_VALUE))
        assertEquals(list, list.page(0, 0))
    }

    private fun episode(stableId: String, pubDate: Long) = EpisodeEntity(
        podcastId = 0, stableId = stableId, guid = stableId, title = stableId, summary = null, contentHtml = null,
        link = null, pubDateMs = pubDate, enclosureUrl = "https://cdn.example.org/$stableId.mp3",
        enclosureType = "audio/mpeg", enclosureBytes = null, durationS = null, season = null, episodeNumber = null,
        episodeType = null, explicit = null, imageUrl = null, chaptersUrl = null, chaptersType = null, firstSeenMs = 0,
    )
}
