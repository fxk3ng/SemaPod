/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.core.pipeline.stages

import app.semapod.ai.api.DiarizationResult
import app.semapod.ai.api.SpeakerId
import app.semapod.ai.api.SpeakerTurn
import app.semapod.ai.api.TimeRange
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame

class PassingVoicesTest {
    private fun turn(fromS: Int, toS: Int, who: String) =
        SpeakerTurn(TimeRange(fromS * 1_000L, toS * 1_000L), SpeakerId(who))

    private fun result(vararg turns: SpeakerTurn) =
        DiarizationResult(turns.toList(), turns.map { it.speaker }.distinct().associateWith { floatArrayOf(1f) })

    @Test
    fun aQuoteOfAFewSecondsIsNobodyInParticularAndLeavesNoGap() {
        val r = PassingVoices.removed(
            result(turn(0, 100, "S1"), turn(100, 106, "S2"), turn(106, 500, "S3"), turn(500, 505, "S2")),
        )
        assertEquals(listOf("S1", "?", "S2", "?"), r.turns.map { it.speaker.value })
        assertEquals(setOf("S1", "S2"), r.embeddings.keys.map { it.value }.toSet())
    }

    @Test
    fun theTenthSpeakerComesAfterTheNinth() {
        val turns = (1..11).map { turn(it * 100, it * 100 + if (it == 2) 5 else 90, "S$it") }
        val r = PassingVoices.removed(result(*turns.toTypedArray()))
        assertEquals(listOf("S1", "?") + (2..10).map { "S$it" }, r.turns.map { it.speaker.value })
    }

    @Test
    fun inAShortRecordingAFewSecondsCount() {
        val short = result(turn(0, 40, "S1"), turn(40, 50, "S2"))
        assertSame(short, PassingVoices.removed(short))
    }

    @Test
    fun severalShortTurnsOfOnePersonAddUp() {
        val r = result(turn(0, 900, "S1"), turn(900, 910, "S2"), turn(950, 960, "S2"))
        assertSame(r, PassingVoices.removed(r))
    }
}
