/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.core.llm

import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class MapReduceTest {
    private val count: suspend (String) -> Int = { (it.length + 3) / 4 }
    private val mr = MapReduce(Chunker(count))

    @Test
    fun longInputsReduceAsATreeThatNeverExceedsTheBudget() = runTest {
        val units = (0 until 200).map { TextUnit(it, "sentence $it about sourdough and starters") }
        val chunks = Chunker(count).pack(units, budget = 100)
        // Map: one short "summary" per chunk naming the units it covered.
        val partials = mr.map(chunks) { "s${it.firstId}-${it.lastId}" }
        val calls = mutableListOf<List<String>>()
        val result = mr.reduce(partials, budget = 20) { parts ->
            calls += parts
            assertTrue(count(parts.joinToString("\n")) <= 20 || parts.size == 1)
            parts.first().substringBefore('-') + "-" + parts.last().substringAfter('-')
        }
        assertEquals("s0-199", result)
        assertTrue(calls.size > 2, "expected several levels, got ${calls.size} calls")
    }

    @Test
    fun aSingleCallSufficesWhenEverythingFits() = runTest {
        var calls = 0
        assertEquals(
            "a+b",
            mr.reduce(listOf("a", "b"), budget = 100) {
                calls++
                it.joinToString("+")
            },
        )
        assertEquals(1, calls)
    }

    @Test
    fun aReduceThatDoesNotShrinkIsStopped() = runTest {
        assertFailsWith<IllegalStateException> {
            mr.reduce(List(10) { "part number $it" }, budget = 10) { it.joinToString(" ") + " and more words" }
        }
    }
}
