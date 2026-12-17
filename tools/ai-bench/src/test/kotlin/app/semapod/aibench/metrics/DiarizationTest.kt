/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.aibench.metrics

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class DiarizationTest {
    private val ref = listOf(Turn(0.0, 10.0, "A"), Turn(10.0, 20.0, "B"))

    @Test
    fun perfectHypothesisWithDifferentLabelsIsZero() {
        val hyp = listOf(Turn(0.0, 10.0, "spk1"), Turn(10.0, 20.0, "spk0"))
        assertEquals(0.0, DerResult.compute(ref, hyp, collarS = 0.0).der, 1e-9)
    }

    @Test
    fun missFalseAlarmAndConfusionWithoutCollar() {
        // Hyp: X on 0–8 (A correct 8 s, miss 2 s), Y on 12–25 (B correct 8 s, miss 2 s, FA 5 s).
        val hyp = listOf(Turn(0.0, 8.0, "X"), Turn(12.0, 25.0, "Y"))
        val r = DerResult.compute(ref, hyp, collarS = 0.0)
        assertEquals(4.0, r.missS, 1e-6)
        assertEquals(5.0, r.falseAlarmS, 1e-6)
        assertEquals(0.0, r.confusionS, 1e-6)
        assertEquals(20.0, r.scoredS, 1e-6)
        assertEquals(0.45, r.der, 1e-6)
    }

    @Test
    fun singleClusterForTwoSpeakersIsHalfConfusion() {
        val hyp = listOf(Turn(0.0, 20.0, "X"))
        val r = DerResult.compute(ref, hyp, collarS = 0.0)
        assertEquals(10.0, r.confusionS, 1e-6)
        assertEquals(0.5, r.der, 1e-6)
    }

    @Test
    fun overlappedReferenceCountsBothSpeakers() {
        // A 0–10, B 5–15 → 20 s scored. Hyp only has one speaker on 0–15 → 5 s of overlap missed.
        val r = DerResult.compute(
            listOf(Turn(0.0, 10.0, "A"), Turn(5.0, 15.0, "B")),
            listOf(Turn(0.0, 15.0, "X")),
            collarS = 0.0,
        )
        assertEquals(20.0, r.scoredS, 1e-6)
        assertEquals(5.0, r.missS, 1e-6)
        // X maps to A (10 s overlap) → B's 5 s alone (10–15) is confusion.
        assertEquals(5.0, r.confusionS, 1e-6)
    }

    @Test
    fun collarRemovesBoundaryErrors() {
        // Hyp boundary 0.2 s late; with a 0.25 s collar this costs nothing.
        val hyp = listOf(Turn(0.0, 10.2, "X"), Turn(10.2, 20.0, "Y"))
        assertEquals(0.0, DerResult.compute(ref, hyp, collarS = 0.25).der, 1e-9)
    }

    @Test
    fun rttmParsesAndCrops() {
        val text = "SPEAKER f 1 0.37 1.39 <NA> <NA> MEO015 <NA> <NA>\n" +
            "SPEAKER f 1 10.99 3.54 <NA> <NA> FEE013 <NA> <NA>\n"
        val turns = Rttm.crop(Rttm.parse(text), 12.0)
        assertEquals(2, turns.size)
        assertEquals(1.76, turns[0].endS, 1e-9)
        assertEquals(12.0, turns[1].endS, 1e-9)
    }

    @Test
    fun hungarianFindsUniqueMinimumOnRectangularMatrix() {
        // 2 rows × 3 cols, no ties.
        val cost = arrayOf(doubleArrayOf(4.0, 1.0, 3.5), doubleArrayOf(2.0, 0.5, 5.0))
        // (0,1)+(1,0)=3.0  (0,2)+(1,1)=4.0  (0,0)+(1,1)=4.5  (0,2)+(1,0)=5.5  (0,0)+(1,2)=9  (0,1)+(1,2)=6
        assertArrayEquals(intArrayOf(1, 0), Hungarian.solve(cost))
    }

    @Test
    fun hungarianHandlesMoreRowsThanColumns() {
        // 3 ref speakers, 1 hyp cluster: only the cheapest row gets the column.
        val a = Hungarian.solve(arrayOf(doubleArrayOf(5.0), doubleArrayOf(1.0), doubleArrayOf(3.0)))
        assertArrayEquals(intArrayOf(-1, 0, -1), a)
    }
}
