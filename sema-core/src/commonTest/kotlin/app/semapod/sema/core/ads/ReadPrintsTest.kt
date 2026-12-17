/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.core.ads

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ReadPrintsTest {
    private val read = listOf(
        "This episode is brought to you by Acme, the sock company that keeps your feet warm all winter.",
        "Acme socks are made from merino wool and they never itch, not even after a long day of walking.",
        "Go to acme dot com slash pod and use the code POD for twenty percent off your first order today.",
    )
    private val talk = List(30) { "We talked at length about the election results and topic number $it in the region." }

    private fun lines(texts: List<String>) = texts.mapIndexed { i, t ->
        TranscriptLine(i * 5_000L, i * 5_000L + 4_000, t)
    }

    private val memory = ShowAdMemory(listOfNotNull(ReadPrints.print("Acme", read.joinToString(" "))))

    @Test
    fun aRepeatedReadIsFoundWhereItIsEvenTwice() {
        val episode = talk.take(5) + read + talk.subList(5, 20) + read + talk.subList(20, 30)
        val hits = ReadPrints.find(lines(episode), memory)
        assertEquals(listOf(5 to 7, 23 to 25), hits.map { it.span.first to it.span.last })
        assertTrue(hits.all { it.containment > 0.95f && it.span.sponsor == "Acme" })
    }

    @Test
    fun aLightlyChangedReadStillMatchesOtherTalkDoesNot() {
        val changed = read.map { it.replace("twenty percent", "fifteen percent").replace("today", "this week") }
        val hit = ReadPrints.find(lines(talk.take(5) + changed + talk.take(5)), memory).single()
        assertTrue(hit.containment in ReadPrints.MIN_CONTAINMENT..0.95f, "containment ${hit.containment}")
        assertEquals(emptyList(), ReadPrints.find(lines(talk), memory))
    }

    @Test
    fun shortTextsAreNotRememberedAndPrintsSurviveStorage() {
        assertNull(ReadPrints.print("Acme", "Thanks Acme."))
        val prints = memory.reads + ReadPrint(null, listOf(Long.MIN_VALUE, -1, 0, Long.MAX_VALUE))
        assertEquals(prints, ReadPrints.decode(ReadPrints.encode(prints)))
        assertEquals(emptyList(), ReadPrints.decode("not json"))
    }

    @Test
    fun shortOrGenericSponsorNamesAreNotMatched() {
        val m =
            ShowAdMemory(
                listOf(ReadPrint("AI", emptyList()), ReadPrint(" Acme ", emptyList()), ReadPrint(null, emptyList())),
            )
        assertEquals(setOf("Acme"), m.sponsors)
    }
}
