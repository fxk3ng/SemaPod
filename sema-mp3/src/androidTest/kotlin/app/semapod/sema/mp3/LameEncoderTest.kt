/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.mp3

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import kotlin.math.PI
import kotlin.math.sin

/** S5-21 on the phone: LAME loads, encodes a 1 kHz sine and writes a file whose frames and Info frame parse. */
@RunWith(AndroidJUnit4::class)
class LameEncoderTest {
    @Test
    fun aStereoSineBecomesFramesWithAnInfoFrameFirst() {
        val rate = 48_000
        val seconds = 2
        val file = File(InstrumentationRegistry.getInstrumentation().targetContext.cacheDir, "lame-test.mp3")
        val started = System.nanoTime()
        Mp3FileWriter(file, ByteArray(0), LameEncoder(rate, 2, 128)).use { w ->
            val block = 4_800
            for (b in 0 until rate * seconds / block) {
                w.write(
                    ShortArray(block * 2) { i ->
                        val t = b * block + i / 2
                        (8_000 * sin(2 * PI * 1_000 * t / rate)).toInt().toShort()
                    },
                )
            }
        }
        val ms = (System.nanoTime() - started) / 1_000_000
        val bytes = file.readBytes()
        file.delete()
        // MPEG-1 layer III frame sync, 128 kbit/s at 48 kHz: 384 bytes a frame.
        assertEquals(0xFF, bytes[0].toInt() and 0xFF)
        assertEquals(0xE0, bytes[1].toInt() and 0xE0)
        val tag = String(bytes, 36, 4)
        assertTrue("Info frame first, found '$tag'", tag == "Info" || tag == "Xing")
        assertEquals("LAME", String(bytes, 36 + 120, 4))
        val frames = bytes.size / 384
        assertTrue("about ${rate * seconds / 1152} frames, got $frames", frames in 83..86)
        android.util.Log.i(
            "LameEncoderTest",
            "2 s stereo encoded in $ms ms, ${bytes.size} bytes, ${LameEncoder.version}",
        )
    }
}
