/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.ui.library

import app.semapod.di.toPlayback
import app.semapod.player.playback.PodcastPlayback
import app.semapod.sema.data.library.PodcastPlaybackRow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PodcastPlaybackInputTest {
    @Test
    fun skipSecondsAreWholeNumbersInRange() {
        assertEquals(0, parseSkipSeconds("0"))
        assertEquals(45, parseSkipSeconds(" 45 "))
        assertEquals(600, parseSkipSeconds("600"))
        assertNull(parseSkipSeconds("601"))
        assertNull(parseSkipSeconds(""))
        assertNull(parseSkipSeconds("-3"))
    }

    @Test
    fun storedSecondsBecomeMillisecondsAndNoRowIsNoSettings() {
        assertEquals(
            PodcastPlayback(speed = 1.3f, skipFirstMs = 30_000, skipLastMs = 5_000),
            PodcastPlaybackRow(speed = 1.3f, skipFirstS = 30, skipLastS = 5).toPlayback(),
        )
        assertEquals(PodcastPlayback(), null.toPlayback())
    }
}
