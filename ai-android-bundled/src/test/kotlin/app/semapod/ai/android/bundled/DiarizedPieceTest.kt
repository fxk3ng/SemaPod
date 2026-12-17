/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.ai.android.bundled

import app.semapod.ai.api.TimeRange
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** S5-42: a kept piece is exactly what the diarizer found, so a resumed run gives the same speakers. */
class DiarizedPieceTest {
    private val turns = listOf(TimeRange(600_000, 601_234), TimeRange(700_000, 712_345))
    private val piece = DiarizedPiece(
        listOf(
            DiarizedPiece.Speaker(0, 13_579, FloatArray(4) { it / 7f }, turns),
            DiarizedPiece.Speaker(2, 0, FloatArray(4) { -1f }, emptyList()),
        ),
    )

    @Test
    fun aPieceComesBackExactly() {
        val back = checkNotNull(DiarizedPiece.decode(piece.encode()))
        assertEquals(listOf(0, 2), back.speakers.map { it.label })
        assertEquals(listOf(13_579L, 0L), back.speakers.map { it.speechMs })
        assertArrayEquals(piece.speakers[0].voice, back.speakers[0].voice, 0f)
        assertEquals(turns, back.speakers[0].turns)
    }

    @Test
    fun aCutPieceIsNoPiece() = assertNull(DiarizedPiece.decode(piece.encode().copyOf(20)))
}
