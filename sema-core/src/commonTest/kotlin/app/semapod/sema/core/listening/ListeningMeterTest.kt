/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.core.listening

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ListeningMeterTest {
    private val meter = ListeningMeter()

    private fun second(advanced: Long = 1_000, speed: Float = 1f, silence: Boolean = false) =
        Played(1_000, advanced, speed, silence)

    @Test
    fun nothingHeardIsNoStretch() {
        meter.heard(1, 5_000, Played(0, 0, 1f, false))
        assertNull(meter.current)
    }

    @Test
    fun speedAndSilenceAreToldApart() {
        meter.heard(1, 11_000, second(advanced = 1_500, speed = 1.5f, silence = true))
        meter.heard(1, 12_000, second(advanced = 2_300, speed = 1.5f, silence = true))
        assertEquals(Stretch(1, 10_000, 12_000, heardMs = 2_000, speedMs = 1_000, silenceMs = 800), meter.current)
        assertEquals(1_800, meter.current!!.savedMs)
    }

    @Test
    fun anUnsteadyPositionIsNoSilence() {
        listOf(900L, 1_150L, 950L, 1_000L).forEachIndexed { i, advanced ->
            meter.heard(1, 1_000L * (i + 1), second(advanced, silence = true))
        }
        assertEquals(0, meter.current!!.silenceMs)
        // Without silence skipping a position that runs ahead means nothing.
        meter.heard(1, 5_000, second(advanced = 9_000))
        assertEquals(0, meter.current!!.silenceMs)
    }

    @Test
    fun aShortPauseGoesOnAndALongOneBeginsAnew() {
        meter.heard(1, 1_000, second())
        meter.heard(1, 61_000, second())
        assertEquals(Stretch(1, 0, 61_000, heardMs = 2_000), meter.current)
        meter.heard(1, 61_000 + ListeningMeter.GAP_MS + 1_000, second(speed = 2f))
        assertEquals(1_000, meter.current!!.heardMs)
        assertEquals(1_000, meter.current!!.speedMs)
        meter.heard(2, 61_000 + ListeningMeter.GAP_MS + 2_000, second())
        assertEquals(2L to 0L, meter.current!!.let { it.episodeId to it.speedMs })
    }

    @Test
    fun aClockSetBackBeginsAnew() {
        meter.heard(1, 3_600_000, second())
        meter.heard(1, 10_000, second())
        assertEquals(Stretch(1, 9_000, 10_000, heardMs = 1_000), meter.current)
    }

    @Test
    fun skippedAdsCountUntilTheyArePlayedAfterAll() {
        meter.adSkipped(1, 0, 30_000) // before the first second: an ad right at the start
        meter.heard(1, 1_000, second())
        meter.adSkipped(1, 1_000, 60_000)
        assertEquals(90_000, meter.current!!.adMs)
        meter.adSkipped(1, 1_500, -60_000)
        assertEquals(Stretch(1, 0, 1_000, heardMs = 1_000, adMs = 30_000), meter.current)
    }
}
