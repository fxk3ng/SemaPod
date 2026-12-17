/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.dsp

import androidx.media3.common.util.UnstableApi
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.sin

/** S4-03: the player's sound on a clip: as long as the clip, not late, with the gain of its place in the episode. */
@UnstableApi
class OfflineSoundTest {
    private val fs = 48_000
    private val x = ShortArray(fs * 2) { (4_000 * sin(2 * PI * 440 * (it / 2) / fs)).toInt().toShort() } // 1 s stereo

    private fun run(choice: SoundChoice, startUs: Long): ShortArray {
        val p = OfflineSound(choice, channels = 2, rate = fs, startUs = startUs)
        return x.asList().chunked(fs / 5).flatMap { p.process(it.toShortArray()).asList() }.toShortArray() + p.finish()
    }

    @Test
    fun withoutAnyChangeItIsTheSameSamples() {
        val y = run(SoundChoice(null, evenLoudness = true, duckMusic = false, mode = VoiceProfile.NONE), 0)
        assertEquals(x.size, y.size)
        // 16 bit → float → 16 bit may round by one step.
        assertArrayEquals(x.map { it / 4 }.toIntArray(), y.map { (it + if (it % 4 == -1) 1 else 0) / 4 }.toIntArray())
    }

    @Test
    fun theGainIsTheOneAtItsPlaceInTheEpisode() {
        val gain = GainSchedule(longArrayOf(59_000_000, 60_000_000), floatArrayOf(0f, 6f))
        val choice = SoundChoice(EpisodeSound(gain = gain), evenLoudness = true, duckMusic = false, VoiceProfile.NONE)
        assertTrue(choice.audible)
        assertEquals(7_981.0, run(choice, 100_000_000).max().toDouble(), 20.0)
        assertEquals(4_000.0, run(choice, 10_000_000).max().toDouble(), 2.0)
        assertFalse(choice.copy(evenLoudness = false).audible)
    }
}
