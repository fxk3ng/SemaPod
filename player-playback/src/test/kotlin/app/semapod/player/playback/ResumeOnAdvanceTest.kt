/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.player.playback

import android.os.Looper
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.Timeline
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
import app.semapod.sema.data.playback.EpisodeStateEntity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

@RunWith(RobolectricTestRunner::class)
class ResumeOnAdvanceTest {
    private val db = Room.inMemoryDatabaseBuilder(
        ApplicationProvider.getApplicationContext(),
        SemaPodDatabase::class.java,
    ).allowMainThreadQueries().build()
    private val dao = db.playbackDao()
    private val main = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var player: ExoPlayer
    private lateinit var ids: List<Long>

    @Before
    fun setUp() = runBlocking {
        val pid = db.podcastDao().insert(
            PodcastEntity(feedUrl = "https://feeds.example.org/r.xml", title = "R", subscribedAtMs = 1),
        )
        db.episodeDao().sync(pid, listOf("a", "b").map { IncomingEpisode(episode(it), emptyList()) }, nowMs = 1)
        ids = db.episodeDao().forPodcast(pid).sortedBy { it.stableId }.map { it.id }
        player = TestExoPlayerBuilder(ApplicationProvider.getApplicationContext())
            .setMediaSourceFactory(FakeMediaSourceFactory())
            .build()
        ResumeOnAdvance(player, dao, main).attach()
        player.setMediaItems(ids.map(::item))
        player.prepare()
    }

    @After
    fun tearDown() {
        player.release()
        main.cancel()
        db.close()
    }

    private fun item(id: Long) =
        MediaItem.Builder().setMediaId(id.toString()).setUri("https://cdn.example.org/$id.mp3").build()

    private fun saved(id: Long, positionMs: Long, completed: Boolean = false) = runBlocking {
        dao.saveState(EpisodeStateEntity(id, positionMs, durationMs = null, completed = completed, lastPlayedMs = 1))
    }

    /** Lets the DB read and the seek it triggers finish (Room completes on its executor, then main resumes). */
    private fun settle() {
        repeat(SETTLE_ROUNDS) {
            Thread.sleep(SETTLE_SLEEP_MS)
            shadowOf(Looper.getMainLooper()).idle()
            TestPlayerRunHelper.advance(player).untilPendingCommandsAreFullyHandled()
        }
    }

    @Test
    fun nextEpisodeResumesWhereItWasLeft() {
        saved(ids[1], 6_000)
        player.seekToNextMediaItem()
        settle()
        assertEquals(ids[1].toString(), player.currentMediaItem?.mediaId)
        assertEquals(6_000 - ProgressPolicy.RESUME_PREROLL_MS, player.currentPosition)
    }

    @Test
    fun playingIntoTheNextEpisodeResumesItToo() {
        saved(ids[1], 7_000)
        player.play()
        TestPlayerRunHelper.advance(
            player,
        ).untilPositionDiscontinuityWithReason(Player.DISCONTINUITY_REASON_AUTO_TRANSITION)
        player.pause()
        settle()
        assertEquals(ids[1].toString(), player.currentMediaItem?.mediaId)
        assertEquals(7_000.0 - ProgressPolicy.RESUME_PREROLL_MS, player.currentPosition.toDouble(), 500.0)
    }

    /** Where ExoPlayer starts an item by itself (the fake media's default position, not 0). */
    private fun defaultStartMs() =
        player.currentTimeline.getWindow(player.currentMediaItemIndex, Timeline.Window()).defaultPositionMs

    @Test
    fun finishedEpisodesStartAtTheirDefault() {
        saved(ids[1], 6_000, completed = true)
        player.seekToNextMediaItem()
        settle()
        assertEquals(defaultStartMs(), player.currentPosition)
    }

    @Test
    fun barelyStartedEpisodesStartAtTheirDefault() {
        saved(ids[1], 2_000) // under ProgressPolicy.MIN_PROGRESS_MS
        player.seekToNextMediaItem()
        settle()
        assertEquals(defaultStartMs(), player.currentPosition)
    }

    private fun episode(stableId: String) = EpisodeEntity(
        podcastId = 0, stableId = stableId, guid = stableId, title = stableId, summary = null, contentHtml = null,
        link = null, pubDateMs = null, enclosureUrl = "https://cdn.example.org/$stableId.mp3",
        enclosureType = "audio/mpeg", enclosureBytes = null, durationS = null, season = null, episodeNumber = null,
        episodeType = null, explicit = null, imageUrl = null, chaptersUrl = null, chaptersType = null, firstSeenMs = 0,
    )

    private companion object {
        const val SETTLE_ROUNDS = 5
        const val SETTLE_SLEEP_MS = 20L
    }
}
