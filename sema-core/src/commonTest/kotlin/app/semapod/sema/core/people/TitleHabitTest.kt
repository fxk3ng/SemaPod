/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.core.people

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class TitleHabitTest {
    private val people = listOf("Ida Lund", "Tom Reed", "Mara Voss", "Noah Kern", "Eva Fink", "Ben Adler")

    @Test
    fun findsThePlaceThatCarriesADifferentNameEachTime() {
        assertEquals(setOf(TitleSlot.LEAD), TitleHabit.slots(people.map { "$it: How rivers think" }))
        assertEquals(setOf(TitleSlot.LEAD), TitleHabit.slots(people.map { "$it über Flüsse und Brücken" }))
        assertEquals(setOf(TitleSlot.LEAD), TitleHabit.slots(people.mapIndexed { i, name -> "#2${i}4 - $name" }))
        assertEquals(setOf(TitleSlot.END), TitleHabit.slots(people.map { "How rivers think – $it" }))
        assertEquals(setOf(TitleSlot.PARENS), TitleHabit.slots(people.map { "How rivers think ($it)" }))
        assertEquals(setOf(TitleSlot.WITH), TitleHabit.slots(people.map { "The River Show meets $it" }))
        assertEquals(setOf(TitleSlot.ADDRESSED), TitleHabit.slots(people.map { "How do rivers think, $it? (12)" }))
    }

    @Test
    fun aNameThatKeepsComingBackAndAHandfulOfTitlesAreNoHabit() {
        assertTrue(TitleHabit.slots(List(10) { "Ida Lund: Letter $it" }).isEmpty())
        assertTrue(TitleHabit.slots(people.take(5).map { "$it: How rivers think" }).isEmpty())
        assertTrue(TitleHabit.slots(List(10) { "Why rivers bend, part $it" }).isEmpty())
        val headlines = listOf("Reed’s River Warning", "RiverX Call It Off", "Ida Lund Returns", "Voss's Bad Week")
        assertTrue(TitleHabit.slots((headlines + headlines).map { "$it, More Rain, and a Dam" }).isEmpty())
    }

    @Test
    fun readsOneOrSeveralNamesPastTheNumber() {
        assertEquals(listOf("Ida Lund"), TitleHabit.names("#12 – Ida Lund: Rivers", setOf(TitleSlot.LEAD)))
        assertEquals(
            listOf("Ida Lund", "Tom Reed"),
            TitleHabit.names("How rivers think | Ida Lund & Tom Reed #44", setOf(TitleSlot.END)),
        )
        assertEquals(
            listOf("Ida Lund", "Tom Reed"),
            TitleHabit.names("#7 - Ida Lund & Tom Reed", setOf(TitleSlot.LEAD)),
        )
        assertEquals(listOf("Ida Lund"), TitleHabit.names("Ida Lund (2026) – Rivers again?", setOf(TitleSlot.LEAD)))
        assertTrue(TitleHabit.names("How rivers think", TitleSlot.entries.toSet()).isEmpty())
    }
}
