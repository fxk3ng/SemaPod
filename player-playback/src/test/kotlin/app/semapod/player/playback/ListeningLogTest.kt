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
import app.semapod.sema.core.listening.Stretch
import app.semapod.sema.data.SemaPodDatabase
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** S4-08: what the player did becomes stretches of listening. The clocks are the test's. */
@RunWith(RobolectricTestRunner::class)
class ListeningLogTest {
    private val db = Room.inMemoryDatabaseBuilder(
        ApplicationProvider.getApplicationContext(),
        SemaPodDatabase::class.java,
    ).build()
    private val io = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var clock = START
    private lateinit var player: ExoPlayer
    private lateinit var log: ListeningLog
    private var on = true

    @Before
    fun setUp() {
        player = TestExoPlayerBuilder(ApplicationProvider.getApplicationContext())
            .setMediaSourceFactory(FakeMediaSourceFactory())
            .build()
        log = ListeningLog(player, db.listeningDao(), io, { false }, { on }, { clock }, { clock }).also { it.attach() }
        player.setMediaItems(
            listOf("1", "2").map {
                MediaItem.Builder().setMediaId(it).setUri("https://cdn.example.org/$it.mp3").build()
            },
        )
        player.prepare()
        player.play()
        TestPlayerRunHelper.advance(player).untilState(Player.STATE_READY)
    }

    @After
    fun tearDown() {
        player.release()
        io.cancel()
        db.close()
    }

    private fun after(ms: Long, act: () -> Unit) {
        clock += ms
        act()
        TestPlayerRunHelper.advance(player).untilPendingCommandsAreFullyHandled()
    }

    private fun saved(): List<Stretch> = runBlocking {
        log.flush()
        db.listeningDao().observeSince(0).first().map { it.stretch() }
    }

    @Test
    fun realTimeCountsAndAJumpDoesNot() {
        after(3_000) { log.onTick() }
        after(1_000) { player.seekTo(6_000) }
        after(2_000) { player.pause() }
        assertEquals(listOf(Stretch(1, START, START + 6_000, heardMs = 6_000)), saved())
        after(60_000) { log.onTick() } // paused
        assertEquals(6_000, saved().single().heardMs)
    }

    @Test
    fun nothingIsWrittenDownWhileTheTodayTabIsOff() {
        on = false
        after(5_000) { log.onTick() }
        log.adSkipped(30_000)
        after(5_000) { player.pause() }
        assertEquals(emptyList<Stretch>(), saved())
        // Switched on, it starts from there, not from before.
        on = true
        after(60_000) { player.play() }
        after(4_000) { player.pause() }
        assertEquals(4_000, saved().single().heardMs)
    }

    @Test
    fun theNextEpisodeIsItsOwnStretch() {
        after(4_000) { player.seekToNextMediaItem() }
        after(5_000) { player.pause() }
        assertEquals(listOf(1L to 4_000L, 2L to 5_000L), saved().map { it.episodeId to it.heardMs })
    }

    @Test
    fun skippedAdsAreKeptAndAMomentIsNot() {
        after(1_000) { player.pause() }
        assertEquals(emptyList<Stretch>(), saved())
        after(0) { player.play() }
        log.adSkipped(30_000)
        after(2_000) { player.pause() }
        assertEquals(listOf(30_000L to 3_000L), saved().map { it.adMs to it.heardMs })
    }

    private companion object {
        const val START = 1_000_000L
    }
}
