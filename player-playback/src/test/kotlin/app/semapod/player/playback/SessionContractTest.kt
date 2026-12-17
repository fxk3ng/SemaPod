/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.player.playback

import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class SessionContractTest {
    @Test
    fun sleepTimerArgsRoundTrip() {
        val now = 1_000_000L
        assertEquals(SleepTimer.Off, SessionContract.sleepTimerFrom(SessionContract.sleepTimerArgs(null, false), now))
        assertEquals(
            SleepTimer.EndOfEpisode,
            SessionContract.sleepTimerFrom(SessionContract.sleepTimerArgs(null, true), now),
        )
        assertEquals(
            SleepTimer.At(now + 15 * 60_000L, lengthMs = 15 * 60_000L),
            SessionContract.sleepTimerFrom(SessionContract.sleepTimerArgs(15, false), now),
        )
    }
}
