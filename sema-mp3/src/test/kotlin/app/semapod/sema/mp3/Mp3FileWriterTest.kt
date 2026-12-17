/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.mp3

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** S5-21: where the tag, the frames and the Info frame land; LAME itself is checked on the phone (DT-059). */
class Mp3FileWriterTest {
    @get:Rule val tmp = TemporaryFolder()

    /** Emits a reserved frame of zeros first, then one byte per sample; the Info frame is all 7s. */
    private class Fake : Mp3Encoder {
        override val channels = 1
        var started = false
        var closed = false

        override fun encode(pcm: ShortArray): ByteArray {
            val first = if (started) ByteArray(0) else ByteArray(INFO)
            started = true
            return first + ByteArray(pcm.size) { pcm[it].toByte() }
        }

        override fun flush() = byteArrayOf(9, 9)

        override fun infoFrame() = ByteArray(INFO) { 7 }

        override fun close() {
            closed = true
        }
    }

    @Test
    fun theInfoFrameReplacesTheReservedFrameAfterTheTag() {
        val f = tmp.newFile("c.mp3")
        val enc = Fake()
        Mp3FileWriter(f, byteArrayOf(0x49, 0x44, 0x33), enc).use { w ->
            w.write(shortArrayOf(1, 2))
            w.write(shortArrayOf(3))
        }
        assertArrayEquals(
            byteArrayOf(0x49, 0x44, 0x33) + ByteArray(INFO) {
                7
            } + byteArrayOf(1, 2, 3, 9, 9),
            f.readBytes(),
        )
        assertTrue(enc.closed)
    }

    @Test
    fun anAbandonedFileIsNotFlushed() {
        val f = tmp.newFile("c.mp3")
        val enc = Fake()
        Mp3FileWriter(f, ByteArray(0), enc).close(abandon = true)
        assertArrayEquals(ByteArray(0), f.readBytes())
        assertTrue(enc.closed)
    }

    private companion object {
        const val INFO = 4
    }
}
