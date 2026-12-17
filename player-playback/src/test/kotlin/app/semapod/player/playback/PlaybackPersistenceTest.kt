/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.player.playback

import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.test.utils.FakeMediaSourceFactory
import androidx.media3.test.utils.TestExoPlayerBuilder
import androidx.media3.test.utils.robolectric.TestPlayerRunHelper
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.semapod.sema.data.SemaPodDatabase
import app.semapod.sema.data.library.EpisodeEntity
import app.semapod.sema.data.library.IncomingEpisode
import app.semapod.sema.data.library.PodcastEntity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.math.abs

/** Drives a real ExoPlayer over fake media and checks what lands in the DB (PLAN S1-06 service tests). */
@RunWith(RobolectricTestRunner::class)
class PlaybackPersistenceTest {
    private val db = Room.inMemoryDatabaseBuilder(
        ApplicationProvider.getApplicationContext(),
        SemaPodDatabase::class.java,
    )
        .build()
    private val dao = db.playbackDao()
    private val io = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private lateinit var player: ExoPlayer
    private lateinit var persistence: PlaybackPersistence
    private lateinit var ids: List<Long>

    @Before
    fun setUp() = runBlocking {
        val pid = db.podcastDao().insert(
            PodcastEntity(feedUrl = "https://feeds.example.org/r.xml", title = "R", subscribedAtMs = 1),
        )
        db.episodeDao().sync(pid, listOf("a", "b", "c").map { IncomingEpisode(episode(it), emptyList()) }, nowMs = 1)
        ids = db.episodeDao().forPodcast(pid).sortedBy { it.stableId }.map { it.id }
        player = TestExoPlayerBuilder(ApplicationProvider.getApplicationContext())
            .setMediaSourceFactory(FakeMediaSourceFactory())
            .build()
        persistence = PlaybackPersistence(player, dao, io, wallClockMs = { NOW }).also { it.attach() }
    }

    @After
    fun tearDown() {
        player.release()
        io.cancel()
        db.close()
    }

    private fun item(id: Long) =
        MediaItem.Builder().setMediaId(id.toString()).setUri("https://cdn.example.org/$id.mp3").build()

    private fun settle() {
        TestPlayerRunHelper.advance(player).untilPendingCommandsAreFullyHandled()
        runBlocking { persistence.flush() }
    }

    @Test
    fun pauseSavesThePosition() = runBlocking {
        player.setMediaItems(ids.take(2).map(::item))
        player.prepare()
        player.play()
        TestPlayerRunHelper.playUntilPosition(player, 0, 5_000)
        player.pause()
        settle()

        val state = dao.state(ids[0])!!
        assertTrue("position ${state.positionMs}", abs(state.positionMs - 5_000) < 1_000)
        assertFalse(state.completed)
        assertEquals(NOW, state.lastPlayedMs)
        assertTrue(state.durationMs!! > 5_000) // the real (fake-media) duration, not the feed's
        assertEquals(ids.take(2), dao.queueIds())
    }

    @Test
    fun playingThroughCompletesTheEpisodeAndDequeuesIt() = runBlocking {
        player.setMediaItems(ids.take(2).map(::item))
        player.prepare()
        player.play()
        // Item 0 leaves the queue on the transition, so wait for the transition itself, not for "index 1".
        TestPlayerRunHelper.advance(
            player,
        ).untilPositionDiscontinuityWithReason(Player.DISCONTINUITY_REASON_AUTO_TRANSITION)
        player.pause()
        settle()

        val first = dao.state(ids[0])!!
        assertTrue(first.completed)
        assertEquals(0L, first.positionMs)
        assertEquals(listOf(ids[1]), dao.queueIds())
        assertEquals(ids[1].toString(), player.currentMediaItem?.mediaId)
        assertFalse(dao.state(ids[1])!!.completed)
    }

    @Test
    fun endOfTheLastEpisodeEmptiesTheQueue() = runBlocking {
        player.setMediaItems(listOf(item(ids[2])))
        player.prepare()
        player.play()
        TestPlayerRunHelper.advance(player).untilState(Player.STATE_ENDED)
        settle()

        assertTrue(dao.state(ids[2])!!.completed)
        assertEquals(emptyList<Long>(), dao.queueIds())
        assertEquals(0, player.mediaItemCount)
    }

    @Test
    fun seekingIntoTheTailMarksComplete() = runBlocking {
        player.setMediaItems(listOf(item(ids[0])))
        player.prepare()
        TestPlayerRunHelper.advance(player).untilState(Player.STATE_READY)
        player.seekTo(player.duration - (player.duration * ProgressPolicy.COMPLETE_TAIL_FRACTION / 2).toLong())
        settle()

        assertTrue(dao.state(ids[0])!!.completed)
    }

    @Test
    fun seekingThenSwitchingAwayKeepsThePosition() = runBlocking {
        player.setMediaItems(ids.take(2).map(::item))
        player.prepare()
        TestPlayerRunHelper.advance(player).untilState(Player.STATE_READY)
        player.seekTo(4_000)
        player.seekTo(1, 0) // listener picks the next episode without playing the first
        settle()

        val first = dao.state(ids[0])!!
        assertEquals(4_000L, first.positionMs)
        assertFalse(first.completed)
        assertNull(dao.state(ids[1])) // selected, never played
        assertEquals(ids.take(2), dao.queueIds()) // only play-through dequeues
    }

    @Test
    fun queueEditsAreMirrored() = runBlocking {
        player.setMediaItems(ids.map(::item))
        player.moveMediaItem(2, 0) // c, a, b
        player.removeMediaItem(1) // c, b
        settle()

        assertEquals(listOf(ids[2], ids[1]), dao.queueIds())
        assertNull(dao.state(ids[0])) // never played → no state row
    }

    private fun episode(stableId: String) = EpisodeEntity(
        podcastId = 0, stableId = stableId, guid = stableId, title = stableId, summary = null, contentHtml = null,
        link = null, pubDateMs = null, enclosureUrl = "https://cdn.example.org/$stableId.mp3",
        enclosureType = "audio/mpeg", enclosureBytes = null, durationS = null, season = null, episodeNumber = null,
        episodeType = null, explicit = null, imageUrl = null, chaptersUrl = null, chaptersType = null, firstSeenMs = 0,
    )

    private companion object {
        const val NOW = 1_765_000_000_000L
    }
}
