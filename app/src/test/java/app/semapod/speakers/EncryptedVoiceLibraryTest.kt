/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.speakers

import app.semapod.sema.core.speakers.VoiceBook
import app.semapod.sema.core.speakers.forgetPerson
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import javax.crypto.KeyGenerator

/** S3-03c: the show's voice book is kept encrypted, read back exactly, and deleting a person wipes their voice. */
@RunWith(RobolectricTestRunner::class)
class EncryptedVoiceLibraryTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
    private val anna = FloatArray(192) { it / 192f }
    private val carl = FloatArray(192) { -it / 192f }

    @Test
    fun theBookComesBackExactlyAndHoldsNoNameInTheClear() = runTest {
        val dir = tmp.newFolder("voicebook")
        val library = EncryptedVoiceLibrary(dir) { key }
        library.save(7, VoiceBook().learn("Anna Berg", 1, anna).learn("Anna Berg", 2, anna).learn("Carl Dorn", 2, carl))

        val back = library.load(7)
        assertEquals(listOf("Anna Berg", "Carl Dorn"), back.people.map { it.name }.sorted())
        val annaBack = back.people.first { it.name == "Anna Berg" }
        assertEquals(listOf(1L, 2L), annaBack.prints.map { it.episodeId })
        assertArrayEquals(anna, annaBack.prints.first().voice, 0f)
        assertEquals(listOf(7L), library.shows())
        assertFalse(String(File(dir, "7.book").readBytes(), Charsets.ISO_8859_1).contains("Anna"))
    }

    @Test
    fun anotherKeyReadsAsAnEmptyBook() = runTest {
        val dir = tmp.newFolder("voicebook")
        EncryptedVoiceLibrary(dir) { key }.save(7, VoiceBook().learn("Anna Berg", 1, anna))
        val other = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        assertTrue(EncryptedVoiceLibrary(dir) { other }.load(7).isEmpty)
    }

    @Test
    fun deletingAPersonAndForgettingEverything() = runTest {
        val dir = tmp.newFolder("voicebook")
        val library = EncryptedVoiceLibrary(dir) { key }
        library.save(7, VoiceBook().learn("Anna Berg", 1, anna).learn("Carl Dorn", 1, carl))
        library.save(8, VoiceBook().learn("Anna Berg", 3, anna))
        library.forgetPerson("Anna Berg")
        assertEquals(listOf("Carl Dorn"), library.load(7).people.map { it.name })
        assertEquals(listOf(7L), library.shows())
        library.clear()
        assertTrue(library.shows().isEmpty())
    }
}
