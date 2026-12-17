/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.speakers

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
import java.nio.ByteBuffer
import javax.crypto.KeyGenerator

/** S3-03a: voices are kept encrypted, read back exactly, and an unreadable file is "no voices". */
@RunWith(RobolectricTestRunner::class)
class EncryptedVoicesTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
    private val voices = mapOf(
        "S1" to FloatArray(192) { it / 192f },
        "S2" to FloatArray(192) { -it / 192f },
        LONG_ID to FloatArray(192) { 1f },
    )

    @Test
    fun voicesComeBackExactlyAndTheFileHoldsNoneInTheClear() = runTest {
        val dir = tmp.newFolder("voices")
        val store = EncryptedVoices(dir) { key }
        store.save(3, voices)

        val back = store.load(3)
        assertEquals(voices.keys, back.keys)
        voices.forEach { (id, v) -> assertArrayEquals(v, back.getValue(id), 0f) }
        val raw = File(dir, "3.voices").readBytes()
        val clear = ByteBuffer.allocate(4 * 4).apply { (1..4).forEach { putFloat(it / 192f) } }.array()
        assertFalse(raw.asList().windowed(clear.size).any { it == clear.asList() })
        assertFalse(String(raw, Charsets.ISO_8859_1).contains(LONG_ID)) // "S1" turns up in random bytes by chance
    }

    @Test
    fun anotherKeyReadsAsNoVoices() = runTest {
        val dir = tmp.newFolder("voices")
        EncryptedVoices(dir) { key }.save(3, voices)
        val other = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        assertTrue(EncryptedVoices(dir) { other }.load(3).isEmpty())
    }

    @Test
    fun forgettingOrSavingNoneLeavesNoFile() = runTest {
        val dir = tmp.newFolder("voices")
        val store = EncryptedVoices(dir) { key }
        store.save(3, voices)
        store.forget(3)
        assertFalse(File(dir, "3.voices").exists())
        store.save(4, voices)
        store.save(4, emptyMap())
        assertFalse(File(dir, "4.voices").exists())
        assertTrue(store.load(4).isEmpty())
    }

    @Test
    fun piecesOfADiarizationAreEncryptedAndGoWithTheirEpisode() = runTest {
        val dir = tmp.newFolder("voices")
        val store = EncryptedVoices(dir) { key }
        val piece = ByteArray(64) { it.toByte() }
        store.savePiece(3, "a", piece)
        store.savePiece(33, "a", piece)
        assertArrayEquals(piece, store.loadPiece(3, "a"))
        assertEquals(null, store.loadPiece(3, "b"))
        assertFalse(File(dir, "3.a.piece").readBytes().asList().windowed(piece.size).any { it == piece.asList() })

        store.forget(3)
        assertEquals(null, store.loadPiece(3, "a"))
        assertArrayEquals(piece, store.loadPiece(33, "a")) // another episode whose number starts the same
        store.forgetPieces(33)
        assertTrue(dir.listFiles().orEmpty().isEmpty())
    }

    private companion object {
        const val LONG_ID = "speaker-with-a-long-id"
    }
}
