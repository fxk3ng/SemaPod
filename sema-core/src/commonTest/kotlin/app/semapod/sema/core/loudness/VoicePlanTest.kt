/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.core.loudness

import kotlin.test.Test
import kotlin.test.assertEquals

class VoicePlanTest {
    @Test
    fun changesComeJustBeforeTheNextVoice() {
        val turns = listOf(Turn(1_000, 5_000, "A"), Turn(5_500, 9_000, "B"), Turn(9_010, 12_000, "A"))
        assertEquals(
            listOf(
                VoiceChange(960, "A"),
                VoiceChange(5_460, "B"),
                VoiceChange(9_000, "A"), // only 10 ms of pause: not before B has ended
                VoiceChange(12_000, null),
            ),
            VoicePlan.changes(turns),
        )
    }

    @Test
    fun oneSpeakerTalkingOnIsOneStretchAndALongGapIsNobody() {
        val turns = listOf(Turn(0, 5_000, "A"), Turn(7_000, 9_000, "A"), Turn(20_000, 22_000, "A"))
        assertEquals(
            listOf(
                VoiceChange(0, "A"),
                VoiceChange(9_000, null),
                VoiceChange(19_960, "A"),
                VoiceChange(22_000, null),
            ),
            VoicePlan.changes(turns),
        )
    }

    @Test
    fun overlapsChangeInTheirMiddleAndTimesAscend() {
        val turns = listOf(Turn(0, 5_000, "A"), Turn(4_000, 4_500, "B"), Turn(4_600, 8_000, "A"))
        val changes = VoicePlan.changes(turns)
        assertEquals(VoiceChange(4_500, "B"), changes[1])
        assertEquals(changes.sortedBy { it.startMs }, changes)
        assertEquals(changes.size, changes.map { it.startMs }.distinct().size)
        assertEquals(emptyList(), VoicePlan.changes(emptyList()))
    }
}
