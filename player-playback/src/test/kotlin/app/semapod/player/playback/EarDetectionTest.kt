/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.player.playback

import app.semapod.player.playback.EarDetectionPolicy.Action
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PodsFrameTest {
    /** Proximity pairing as Android hands it over (after the company id): AirPods Pro 2, both pods in. */
    private fun bytes(status: Int, type: Int = 0x07, model: Int = 0x1420, color: Int = 0x00) = byteArrayOf(
        type.toByte(), 0x19, 0x01, (model shr 8).toByte(), model.toByte(), status.toByte(),
        0x88.toByte(), 0x8F.toByte(), 0x11, color.toByte(), 0x00, 0x12, 0x34,
    )

    @Test
    fun readsModelStatusAndPodsInTheEar() {
        val both = PodsFrame.parse(bytes(0x2B))
        assertEquals(PodsFrame(model = 0x1420, status = 0x2B, color = 0), both)
        assertEquals(2, both?.inEar)
        assertEquals(1, PodsFrame.parse(bytes(0x23))?.inEar) // one pod out
        assertEquals(1, PodsFrame.parse(bytes(0x09))?.inEar) // the other pod sending: its bit is 0x08
        assertEquals(0, PodsFrame.parse(bytes(0x21))?.inEar)
    }

    @Test
    fun ignoresOtherAppleFramesAndShortData() {
        assertNull(PodsFrame.parse(bytes(0x2B, type = 0x10))) // "nearby info" from an iPhone
        assertNull(PodsFrame.parse(byteArrayOf(0x07, 0x19, 0x01)))
        assertNull(PodsFrame.parse(null))
    }
}

class EarDetectionPolicyTest {
    private val pods = PodsFrame(model = 0x1420, status = 0, color = 0)
    private fun inEar(n: Int, frame: PodsFrame = pods) = frame.copy(status = listOf(0x00, 0x02, 0x0A)[n])

    @Test
    fun onePodOutPausesAndBackResumes() {
        val p = EarDetectionPolicy()
        assertEquals(Action.NONE, p.frame(inEar(2), rssi = -50, playing = true, nowMs = 0))
        assertEquals(Action.PAUSE, p.frame(inEar(1), rssi = -50, playing = true, nowMs = 1_000))
        assertTrue(p.waiting)
        assertEquals(Action.NONE, p.frame(inEar(1), rssi = -50, playing = false, nowMs = 2_000))
        assertEquals(Action.RESUME, p.frame(inEar(2), rssi = -50, playing = false, nowMs = 5_000))
        assertFalse(p.waiting)
    }

    @Test
    fun bothOutOnlyPauses() {
        val p = EarDetectionPolicy()
        p.frame(inEar(2), rssi = -50, playing = true, nowMs = 0)
        assertEquals(Action.PAUSE, p.frame(inEar(0), rssi = -50, playing = true, nowMs = 1_000))
        assertFalse(p.waiting)
        assertEquals(Action.NONE, p.frame(inEar(2), rssi = -50, playing = false, nowMs = 3_000))
    }

    @Test
    fun aPodBackTooLateOrAfterTheListenerActedDoesNotResume() {
        val late = EarDetectionPolicy(resumeWithinMs = 10_000)
        late.frame(inEar(2), rssi = -50, playing = true, nowMs = 0)
        late.frame(inEar(1), rssi = -50, playing = true, nowMs = 1_000)
        assertEquals(Action.NONE, late.frame(inEar(2), rssi = -50, playing = false, nowMs = 20_000))

        val manual = EarDetectionPolicy()
        manual.frame(inEar(2), rssi = -50, playing = true, nowMs = 0)
        manual.frame(inEar(1), rssi = -50, playing = true, nowMs = 1_000)
        manual.listenerActed()
        assertEquals(Action.NONE, manual.frame(inEar(2), rssi = -50, playing = false, nowMs = 2_000))
    }

    @Test
    fun otherPeoplesPodsDoNotCount() {
        val p = EarDetectionPolicy()
        p.frame(inEar(2), rssi = -50, playing = true, nowMs = 0)
        // Same model across the room: too weak.
        assertEquals(Action.NONE, p.frame(inEar(1), rssi = -85, playing = true, nowMs = 500))
        // Close by, but another model or colour.
        assertEquals(Action.NONE, p.frame(inEar(1, pods.copy(model = 0x0E20)), rssi = -45, playing = true, nowMs = 600))
        assertEquals(Action.NONE, p.frame(inEar(1, pods.copy(color = 0x0B)), rssi = -45, playing = true, nowMs = 700))
        assertEquals(Action.PAUSE, p.frame(inEar(1), rssi = -55, playing = true, nowMs = 800))
    }

    @Test
    fun pausedByTheListenerNothingHappens() {
        val p = EarDetectionPolicy()
        p.frame(inEar(2), rssi = -50, playing = true, nowMs = 0)
        assertEquals(Action.NONE, p.frame(inEar(1), rssi = -50, playing = false, nowMs = 1_000))
        assertEquals(Action.NONE, p.frame(inEar(2), rssi = -50, playing = false, nowMs = 2_000))
    }
}
