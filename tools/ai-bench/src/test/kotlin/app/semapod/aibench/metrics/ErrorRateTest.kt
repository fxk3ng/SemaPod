/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.aibench.metrics

import org.junit.Assert.assertEquals
import org.junit.Test

class ErrorRateTest {
    @Test
    fun identicalAfterNormalizationIsZero() {
        val r = ErrorRate.compute("Hello, World!", "hello world", "en")
        assertEquals(0, r.errors)
        assertEquals(2, r.referenceTokens)
    }

    @Test
    fun countsSubstitutionDeletionInsertion() {
        // ref: the cat sat on the mat (6)   hyp: the bat sat the mat today
        // the=the, cat→bat (S), sat=sat, on (D), the=the, mat=mat, today (I)
        val r = ErrorRate.compute("the cat sat on the mat", "the bat sat the mat today", "en")
        assertEquals(1, r.substitutions)
        assertEquals(1, r.deletions)
        assertEquals(1, r.insertions)
        assertEquals(6, r.referenceTokens)
        assertEquals(0.5, r.rate, 1e-9)
    }

    @Test
    fun emptyHypothesisIsAllDeletions() {
        val r = ErrorRate.compute("eins zwei drei", "", "de")
        assertEquals(3, r.deletions)
        assertEquals(1.0, r.rate, 1e-9)
    }

    @Test
    fun japaneseUsesCharacterErrorRate() {
        // NFKC folds full-width "ＡＩ" to "ai"; punctuation dropped; one substituted character.
        val r = ErrorRate.compute("今日はＡＩの話です。", "今日はaiの話でず", "ja")
        assertEquals(ErrorRate.Unit.CHAR, r.unit)
        assertEquals(9, r.referenceTokens)
        assertEquals(1, r.substitutions)
        assertEquals(0, r.deletions + r.insertions)
    }
}
