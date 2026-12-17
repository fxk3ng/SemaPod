/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.feature.clips.audio

import app.semapod.feature.clips.ClipRange
import app.semapod.sema.dsp.EpisodeSound
import app.semapod.sema.dsp.GainSchedule
import app.semapod.sema.dsp.SoundChoice
import app.semapod.sema.dsp.VoiceProfile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ClipStretchTest {
    private val rate = 48_000
    private val one = ClipRange(10_000, 11_000)
    private val dc = ShortArray(rate) { 10_000 }

    private fun run(s: ClipStretch) =
        dc.asList().chunked(4_800).flatMap { s.process(it.toShortArray(), it.size).asList() } + s.finish().asList()

    @Test
    fun onlyTheSideOfAJoinFades() {
        val y = run(ClipStretch(one, rate, 1, sound = null, joinsBefore = false, joinsAfter = true))
        assertEquals(rate, y.size)
        assertEquals(10_000, y.first().toInt())
        assertTrue("${y.last()}", y.last() < 10)
        assertEquals(10_000, y[rate - 600].toInt()) // the fade is 10 ms
    }

    @Test
    fun theSoundIsTheOneOfThatPlaceInTheEpisode() {
        val gain = GainSchedule(longArrayOf(10_400_000, 10_500_000), floatArrayOf(0f, -6f))
        val sound = SoundChoice(EpisodeSound(gain = gain), true, false, VoiceProfile.NONE)
        val y = run(ClipStretch(one, rate, 1, sound, joinsBefore = false, joinsAfter = false))
        assertEquals(rate, y.size)
        assertEquals(10_000.0, y[rate / 4].toDouble(), 2.0)
        assertEquals(5_012.0, y[rate * 3 / 4].toDouble(), 5.0)
    }
}
