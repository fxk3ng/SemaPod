/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.core.llm

import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ChunkerTest {
    private val count: suspend (String) -> Int = { (it.length + 3) / 4 }
    private val chunker = Chunker(count)
    private val units = (0 until 50).map { TextUnit(it, "utterance number $it with some words in it") } // ≈ 11 tokens

    @Test
    fun chunksStayWithinBudgetAndCoverEveryUnitOnceInOrder() = runTest {
        val chunks = chunker.pack(units, budget = 60)
        assertTrue(chunks.all { it.tokens <= 60 && count(it.text) == it.tokens })
        assertEquals(units, chunks.flatMap { it.units })
        // Greedy: no chunk could have taken the next unit as well.
        chunks.zipWithNext().forEach { (a, b) -> assertTrue(count(a.text + "\n" + b.units.first().text) > 60) }
    }

    @Test
    fun overlapRepeatsTheTailAndAlwaysAdvances() = runTest {
        val chunks = chunker.pack(units, budget = 60, overlapUnits = 2)
        chunks.zipWithNext().forEach { (a, b) ->
            assertEquals(a.units.takeLast(2).first().id, b.firstId)
            assertTrue(b.lastId > a.lastId)
        }
        assertEquals(49, chunks.last().lastId)
        // Overlap as large as a chunk must not loop forever.
        assertTrue(
            chunker.pack(units, budget = 30, overlapUnits = 10).zipWithNext().all { (a, b) ->
                b.firstId >
                    a.firstId
            },
        )
    }

    @Test
    fun aUnitLongerThanTheBudgetIsSplitAtWords() = runTest {
        val long = TextUnit(7, (1..400).joinToString(" ") { "word$it" })
        val chunks = chunker.pack(listOf(TextUnit(6, "before"), long, TextUnit(8, "after")), budget = 100)
        assertTrue(chunks.all { it.tokens <= 100 })
        val words = chunks.flatMap { c -> c.units.filter { it.id == 7 }.flatMap { it.text.split(' ') } }
        assertEquals(long.text.split(' '), words)
        assertEquals(listOf(6, 8), listOf(chunks.first().firstId, chunks.last().lastId))
    }
}
