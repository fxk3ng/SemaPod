/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.player.playback

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.log10

class PlaybackPolicyTest {
    @Test
    fun completion() {
        val hour = 3_600_000L
        assertFalse(ProgressPolicy.isComplete(hour - 31_000, hour))
        assertTrue(ProgressPolicy.isComplete(hour - 30_000, hour)) // inside the last 30 s
        assertFalse(ProgressPolicy.isComplete(3 * hour - 60_000, 3 * hour)) // 2 % would be 3.6 min: capped
        assertFalse(ProgressPolicy.isComplete(570_000, 600_000)) // 10 min: tail is 2 % = 12 s, not 30 s
        assertTrue(ProgressPolicy.isComplete(588_000, 600_000))
        assertTrue(ProgressPolicy.isComplete(980, 1_000))
        assertFalse(ProgressPolicy.isComplete(970, 1_000))
        assertFalse(ProgressPolicy.isComplete(500, 1_000_000))
        assertFalse(ProgressPolicy.isComplete(10_000, null)) // unknown duration: never auto-complete
        assertFalse(ProgressPolicy.isComplete(10_000, 0))
    }

    @Test
    fun resume() {
        assertEquals(0L, ProgressPolicy.resumePositionMs(null, completed = false))
        assertEquals(0L, ProgressPolicy.resumePositionMs(600_000, completed = true)) // finished → start over
        assertEquals(0L, ProgressPolicy.resumePositionMs(4_000, completed = false)) // barely started
        assertEquals(597_000L, ProgressPolicy.resumePositionMs(600_000, completed = false)) // 3 s pre-roll
        assertEquals(2_000L, ProgressPolicy.resumePositionMs(5_000, completed = false))
    }

    @Test
    fun fadeIsLinearInDecibels() {
        assertEquals(1f, SleepFade.gain(SleepFade.FADE_MS), 0f)
        assertEquals(1f, SleepFade.gain(60_000), 0f)
        assertEquals(0f, SleepFade.gain(0), 0f)
        fun db(ms: Long) = 20 * log10(SleepFade.gain(ms).toDouble())
        assertEquals(-20.0, db(SleepFade.FADE_MS / 2), 1e-4) // halfway = half the dB range
        assertEquals(-10.0, db(SleepFade.FADE_MS * 3 / 4), 1e-4)
        assertEquals(-39.6, db(SleepFade.FADE_MS / 100), 1e-3)
        // monotonic
        val gains = (0..SleepFade.FADE_MS step 100).map { SleepFade.gain(it) }
        assertTrue(gains.zipWithNext().all { (a, b) -> a <= b })
    }

    @Test
    fun queueOps() {
        assertEquals(listOf(3L, 1L, 2L), QueueOps.playNow(listOf(1, 2, 3), 3))
        assertEquals(listOf(9L, 1L, 2L), QueueOps.playNow(listOf(1, 2), 9))
        assertEquals(listOf(1L, 2L, 3L), QueueOps.enqueue(listOf(1, 2, 3), 2))
        assertEquals(listOf(1L, 2L, 4L), QueueOps.enqueue(listOf(1, 2), 4))
        assertEquals(listOf(1L, 4L, 2L, 3L), QueueOps.playNext(listOf(1, 2, 3, 4), 4))
        assertEquals(listOf(5L), QueueOps.playNext(emptyList(), 5))
    }

    @Test
    fun aPlaylistGoesInFrontOfTheQueueOrAfterIt() {
        // The playing episode (1) and the rest stay queued behind the playlist; nothing twice.
        assertEquals(listOf(7L, 2L, 8L, 1L, 3L), QueueOps.playAll(listOf(1, 2, 3), listOf(7, 2, 8, 7)))
        assertEquals(listOf(1L, 2L, 7L, 8L), QueueOps.enqueueAll(listOf(1, 2), listOf(2, 7, 8, 7)))
        assertEquals(listOf(4L), QueueOps.enqueueAll(emptyList(), listOf(4)))
    }
}
