/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.analysis.audio

import app.semapod.sema.core.pipeline.PipelinePaused
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** S5-55: what the analysis still knows of its audio when the file is gone. */
class KnownAudioTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val heard = mutableMapOf<Long, String>()
    private val known = object : KnownAudio {
        override suspend fun get(episodeId: Long) = heard[episodeId]

        override suspend fun put(episodeId: Long, fingerprint: String) {
            heard[episodeId] = fingerprint
        }
    }
    private val file by lazy { File(tmp.root, "1.mp3").apply { writeText("twelve bytes") } }
    private val dir by lazy { tmp.newFolder("pcm") }
    private val store by lazy { MediaCodecPcmStore(dir, known) { file } }

    /** As a finished decode leaves it. */
    private fun decoded(fingerprint: String) {
        File(dir, "1.pcm16").writeBytes(ByteArray(64))
        File(dir, "1.meta").writeText("32 $fingerprint ${store.decoderId}")
    }

    @Test
    fun theFingerprintOutlivesTheFile() = runTest {
        val fingerprint = store.fingerprint(1)!!
        decoded(fingerprint)
        store.open(1)
        assertEquals(fingerprint, heard[1])

        file.delete()
        assertEquals(fingerprint, store.fingerprint(1))
        assertTrue(store.hasAudio(1)) // the decoded copy is still there, so the analysis can finish
        assertEquals(2L, store.open(1).durationMs)

        File(dir, "1.pcm16.seg3").writeText("a decode that stopped")
        File(dir, "12.pcm16").writeText("another episode")
        store.release(1)
        assertEquals(listOf("12.pcm16"), dir.list()!!.toList())
        assertFalse(store.hasAudio(1))
        assertEquals(fingerprint, store.fingerprint(1))
        assertNull(store.sourceBytes(1))
    }

    @Test
    fun theSameLengthAgainIsTheSameAudio() = runTest {
        heard[1] = "12:99"
        assertEquals("12:99", store.fingerprint(1))
        file.writeText("another length")
        assertNotEquals("12:99", store.fingerprint(1))
    }

    @Test
    fun openingWhatIsGoneWaits() {
        file.delete()
        assertThrows(PipelinePaused::class.java) { runTest { store.open(1) } }
    }

    @Test
    fun leftOversGoAfterAWeekAllTogether() {
        val now = 10 * LeftoverPcm.MAX_AGE_MS
        fun left(name: String, ageMs: Long) = File(dir, name).apply {
            writeBytes(ByteArray(10))
            setLastModified(now - ageMs)
        }
        left("1.pcm16", LeftoverPcm.MAX_AGE_MS + 5_000)
        left("1.meta", LeftoverPcm.MAX_AGE_MS + 5_000)
        left("2.pcm16.part", LeftoverPcm.MAX_AGE_MS + 5_000) // still growing: its partner is new
        left("2.pcm16.part.meta", 5_000)
        assertEquals(20L, LeftoverPcm.sweep(dir, now))
        assertEquals(setOf("2.pcm16.part", "2.pcm16.part.meta"), dir.list()!!.toSet())
    }
}
