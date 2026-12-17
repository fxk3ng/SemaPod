/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.core.loudness

import app.semapod.ai.api.TimeRange
import app.semapod.sema.core.acoustic.Acoustics
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals

/** S3-06: music alone is found and taken down; words are never ducked. */
class MusicBedsTest {
    /** 500 ms frames: 'm' music, 's' speech, 'b' both, '.' neither. */
    private fun sound(frames: String) = Acoustics(
        hopMs = 500,
        frameMs = 500,
        speech = FloatArray(frames.length) { if (frames[it] in "sb") 0.9f else 0.05f },
        music = FloatArray(frames.length) { if (frames[it] in "mb") 0.9f else 0.05f },
        silences = emptyList(),
    )

    @Test
    fun anIntroIsFoundAndAVoiceOverMusicIsNot() {
        assertEquals(listOf(TimeRange(0, 4_000)), MusicBeds.find(sound("mmmmmmmmbbbbbbbbssss"), emptyList()))
    }

    @Test
    fun shortStingsStayAndShortBreaksAreJoined() {
        assertEquals(emptyList(), MusicBeds.find(sound("ssmmmmss"), emptyList()))
        assertEquals(listOf(TimeRange(0, 5_000)), MusicBeds.find(sound("mmmm..mmmm"), emptyList()))
    }

    @Test
    fun recognisedWordsCutAStretch() {
        val found = MusicBeds.find(sound("m".repeat(20)), listOf(Turn(5_000, 6_000, "A")))
        assertEquals(listOf(TimeRange(0, 4_800), TimeRange(6_200, 10_000)), found)
    }

    @Test
    fun theGainIsBackUpWhenTheMusicEnds() {
        val curve = MusicBeds.curve(listOf(TimeRange(1_000, 5_000)))
        assertContentEquals(longArrayOf(1_000, 1_400, 4_600, 5_000), curve.timesMs)
        assertContentEquals(floatArrayOf(0f, -8f, -8f, 0f), curve.gainsDb)
        assertEquals(0, MusicBeds.curve(emptyList()).timesMs.size)
    }
}
