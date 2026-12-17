/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.player.playback

import android.os.Looper
import androidx.media3.common.MediaItem
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.test.utils.FakeMediaSourceFactory
import androidx.media3.test.utils.TestExoPlayerBuilder
import androidx.media3.test.utils.robolectric.TestPlayerRunHelper
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

/** [AdSkipper] in the three modes, on a real ExoPlayer with fake media (10 s). */
@RunWith(RobolectricTestRunner::class)
class AdSkipperTest {
    private val main = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val ad = SkipSegment(AD_START_MS, AD_END_MS)
    private var mode = AdSkipMode.AUTO
    private val saved = mutableListOf<Long>()
    private val skips = mutableListOf<SkipSegment>()
    private val offers = mutableListOf<SkipSegment?>()
    private val filter = MutableStateFlow<SpeakerFilter?>(null)
    private lateinit var player: ExoPlayer
    private lateinit var skipper: AdSkipper

    @Before
    fun setUp() {
        player = TestExoPlayerBuilder(ApplicationProvider.getApplicationContext())
            .setMediaSourceFactory(FakeMediaSourceFactory())
            .build()
        skipper = AdSkipper(
            player = player,
            scope = main,
            sources = setOf(SkipSegments { flowOf(listOf(ad)) }),
            mode = { mode },
            onSkip = { skips += it },
            onOffer = { offers += it },
            filter = filter,
            onSaved = { saved += it },
        )
        player.setMediaItem(MediaItem.Builder().setMediaId("1").setUri("https://cdn.example.org/1.mp3").build())
        player.prepare()
        skipper.attach()
    }

    @After
    fun tearDown() {
        player.release()
        main.cancel()
    }

    /**
     * Playing, inside the ad, then [under] decides. Getting there happens in MARK: in AUTO the 100 ms ticker may
     * jump past [INSIDE_MS] first, and the run helper would wait for a position that never comes.
     */
    private fun playInsideTheAd(under: AdSkipMode) {
        mode = AdSkipMode.MARK
        TestPlayerRunHelper.playUntilPosition(player, 0, INSIDE_MS)
        player.play()
        mode = under
        skipper.modeChanged() // checks now instead of waiting for the next tick
    }

    private fun settle() {
        shadowOf(Looper.getMainLooper()).idle()
        TestPlayerRunHelper.advance(player).untilPendingCommandsAreFullyHandled()
        player.pause()
    }

    @Test
    fun autoJumpsToTheEnd() {
        playInsideTheAd(AdSkipMode.AUTO)
        settle()
        assertEquals(listOf(ad), skips)
        assertTrue(player.currentPosition >= AD_END_MS)
    }

    /** S4-08: only the part not heard is time saved, and undoing the skip gives it back. */
    @Test
    fun timeSavedIsToldAndTakenBack() {
        playInsideTheAd(AdSkipMode.AUTO)
        settle()
        assertEquals(1, saved.size)
        // The helper stops a playback step before or after the position asked for.
        assertEquals((AD_END_MS - INSIDE_MS).toDouble(), saved[0].toDouble(), 100.0)
        skipper.undo()
        assertEquals(0L, saved.sum())
    }

    @Test
    fun buttonOffersAndJumpsOnlyWhenAsked() {
        playInsideTheAd(AdSkipMode.BUTTON)
        assertEquals(ad, skipper.offer)
        assertTrue(skips.isEmpty())
        skipper.skipOffered()
        settle()
        assertEquals(listOf(ad), skips)
        assertNull(skipper.offer)
        assertEquals(listOf(ad, null), offers)
        assertTrue(player.currentPosition >= AD_END_MS)
    }

    @Test
    fun markOnlyNeitherJumpsNorOffers() {
        playInsideTheAd(AdSkipMode.MARK)
        settle()
        assertTrue(skips.isEmpty())
        assertNull(skipper.offer)
        assertTrue(player.currentPosition < AD_END_MS)
    }

    @Test
    fun switchingAwayFromButtonWithdrawsTheOffer() {
        playInsideTheAd(AdSkipMode.BUTTON)
        mode = AdSkipMode.MARK
        skipper.modeChanged()
        assertNull(skipper.offer)
    }

    private fun hearOnlyOne(vararg skips: SkipSegment, episode: Long = 1) {
        filter.value = SpeakerFilter(episode, setOf("S1"), "Anna Berg", skips.toList())
    }

    /** S3-04: the filter jumps whatever happens at ads, and isn't reported as a skipped ad. */
    @Test
    fun hearingOnePersonJumpsToTheirNextTurnInEveryMode() {
        playInsideTheAd(AdSkipMode.MARK)
        hearOnlyOne(SkipSegment(3_000, 7_000))
        settle()
        assertTrue(player.currentPosition in 7_000..7_999)
        assertTrue(skips.isEmpty())
        assertNull(skipper.last)
    }

    @Test
    fun aFilterForAnotherEpisodeChangesNothing() {
        playInsideTheAd(AdSkipMode.MARK)
        hearOnlyOne(SkipSegment(3_000, 7_000), episode = 2)
        settle()
        assertTrue(player.currentPosition < 7_000)
    }

    @Test
    fun choosingSomeoneAfterTheirLastTurnDoesNotEndTheEpisode() {
        playInsideTheAd(AdSkipMode.MARK)
        hearOnlyOne(SkipSegment(0, 1_000), SkipSegment(3_000, SkipSegment.TO_END))
        settle()
        assertTrue(player.currentPosition < AD_END_MS)
    }

    @Test
    fun storedModeFallsBackToTheOldSwitch() {
        assertEquals(AdSkipMode.BUTTON, AdSkipMode.from("BUTTON", legacySkipAds = false))
        assertEquals(AdSkipMode.AUTO, AdSkipMode.from(null, legacySkipAds = true))
        assertEquals(AdSkipMode.MARK, AdSkipMode.from(null, legacySkipAds = false))
        assertEquals(AdSkipMode.AUTO, AdSkipMode.from("garbage", legacySkipAds = true))
    }

    private companion object {
        const val AD_START_MS = 4_000L
        const val AD_END_MS = 8_000L
        const val INSIDE_MS = 4_500L
    }
}
