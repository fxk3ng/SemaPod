/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.core.speakers

import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class VoiceBookTest {
    private val a = floatArrayOf(1f, 0f, 0f)
    private val b = floatArrayOf(0f, 1f, 0f)

    @Test
    fun anEpisodeTeachesAPersonOnceAndNamesAreMatchedByKey() {
        val book = VoiceBook().learn("Jürgen Müller", 1, a).learn("jurgen  muller", 1, a).learn("Jürgen Müller", 2, a)
        assertEquals(1, book.people.size)
        assertEquals("Jürgen Müller", book.people.single().name)
        assertEquals(listOf(1L, 2L), book.people.single().prints.map { it.episodeId })
    }

    @Test
    fun theLeastTypicalPrintGoesFirst() {
        var book = VoiceBook()
        for (e in 1L..VoiceBook.MAX_PRINTS) book = book.learn("Anna Berg", e, floatArrayOf(1f, e * 0.01f, 0f))
        book = book.learn("Anna Berg", 99, b) // a diarization slip: someone else's voice
        book = book.learn("Anna Berg", 100, floatArrayOf(1f, 0.02f, 0f))
        val kept = book.people.single().prints.map { it.episodeId }
        assertEquals(VoiceBook.MAX_PRINTS, kept.size)
        assertTrue(99L !in kept)
    }

    @Test
    fun theBookKeepsThePeopleHeardLatest() {
        var book = VoiceBook()
        for (p in 0..VoiceBook.MAX_PEOPLE) book = book.learn("Person Nummer$p", p.toLong(), a)
        assertEquals(VoiceBook.MAX_PEOPLE, book.people.size)
        assertTrue(book.people.none { it.name == "Person Nummer0" })
    }

    @Test
    fun matchRanksPeopleByTheirClosestPrint() {
        val book = VoiceBook().learn("Anna Berg", 1, a).learn("Anna Berg", 2, floatArrayOf(0f, 0f, 1f))
            .learn("Carl Dorn", 1, b)
        val ranked = book.match(floatArrayOf(0f, 0f, 2f))
        assertEquals("Anna Berg", ranked.first().first)
        assertEquals(1f, ranked.first().second, 1e-6f)
        assertEquals(0f, VoiceBook.cosine(a, floatArrayOf(0f, 0f, 0f)))
    }

    @Test
    fun forgettingAPersonOrAnEpisode() {
        val book = VoiceBook().learn("Anna Berg", 1, a).learn("Anna Berg", 2, a).learn("Carl Dorn", 2, b)
        assertEquals(listOf("Carl Dorn"), book.forget("anna berg").people.map { it.name })
        val without2 = book.forgetEpisode(2)
        assertEquals(listOf("Anna Berg"), without2.people.map { it.name })
        assertEquals(listOf(1L), without2.people.single().prints.map { it.episodeId })
    }

    @Test
    fun aVoiceThatIsNotTheirsGoesTheOthersStay() {
        val book = VoiceBook().learn("Anna Berg", 1, a).learn("Anna Berg", 2, b).learn("Carl Dorn", 1, b)
        val kept = book.notTheirs("anna berg", floatArrayOf(0.1f, 1f, 0f))
        assertEquals(listOf(1L), kept.people.first { it.name == "Anna Berg" }.prints.map { it.episodeId })
        assertEquals(1, kept.people.first { it.name == "Carl Dorn" }.prints.size)
    }

    @Test
    fun everyoneAcrossTheShowsOnceEach() = runTest {
        val library = InMemoryVoiceLibrary()
        library.save(1, VoiceBook().learn("Carl Dorn", 1, b).learn("Anna Berg", 1, a))
        library.save(2, VoiceBook().learn("Anna Berg", 5, a))
        assertEquals(listOf("Anna Berg" to 2, "Carl Dorn" to 1), library.everyone())
    }

    @Test
    fun theFingerprintIgnoresTheEpisodesOwnPrints() {
        val book = VoiceBook().learn("Anna Berg", 1, a)
        assertEquals(book.fingerprint(except = 2), book.learn("Anna Berg", 2, b).fingerprint(except = 2))
        assertEquals(VoiceBook().fingerprint(except = 1), book.fingerprint(except = 1), "known from here only")
        assertNotEquals(book.fingerprint(except = 3), book.learn("Anna Berg", 2, b).fingerprint(except = 3))
    }

    @Test
    fun deletingAPersonWipesTheirVoiceFromEveryShow() = runTest {
        val library = InMemoryVoiceLibrary()
        library.save(1, VoiceBook().learn("Anna Berg", 1, a).learn("Carl Dorn", 1, b))
        library.save(2, VoiceBook().learn("Anna Berg", 5, a))
        library.forgetPerson("Anna Berg")
        assertEquals(listOf("Carl Dorn"), library.load(1).people.map { it.name })
        assertTrue(library.load(2).isEmpty)
        assertEquals(listOf(1L), library.shows(), "an empty book is deleted")
    }
}
