/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.player.playback

/**
 * One "proximity pairing" advertisement from AirPods or Beats (S5-07): Apple manufacturer data (company 0x004C),
 * message type 0x07. Android never learns that a pod left the ear; the pods only tell it in these broadcasts.
 *
 * The layout is undocumented; it is the one the open-source companion apps read:
 * `[0]` type 0x07, `[1]` length, `[2]` prefix, `[3..4]` model, `[5]` status, `[6]` pod batteries,
 * `[7]` charging and case battery, `[8]` lid counter, `[9]` colour, then an encrypted part.
 * In the status byte, 0x02 and 0x08 are "in the ear" for the pod sending and the other one (which is which flips
 * with the sending pod; counting both doesn't care).
 */
data class PodsFrame(val model: Int, val status: Int, val color: Int) {
    /** Pods in an ear: 0, 1 or 2. */
    val inEar: Int get() = Integer.bitCount(status and IN_EAR_BITS)

    companion object {
        const val APPLE_COMPANY_ID = 0x004C
        const val TYPE_PROXIMITY_PAIRING = 0x07
        private const val IN_EAR_BITS = 0x0A
        private const val MIN_SIZE = 10
        private const val MODEL_HI = 3
        private const val MODEL_LO = 4
        private const val STATUS = 5
        private const val COLOR = 9
        private const val BYTE = 0xFF
        private const val BITS_PER_BYTE = 8

        /** [data] as `ScanRecord.getManufacturerSpecificData(0x004C)` gives it: after the company id. */
        fun parse(data: ByteArray?): PodsFrame? {
            if (data == null || data.size < MIN_SIZE || data[0].toInt() != TYPE_PROXIMITY_PAIRING) return null
            fun at(i: Int) = data[i].toInt() and BYTE
            return PodsFrame(
                model = (at(MODEL_HI) shl BITS_PER_BYTE) or at(MODEL_LO),
                status = at(STATUS),
                color = at(COLOR),
            )
        }
    }
}

/**
 * When to pause and resume from the pods' in-ear state, like the AirPods do on an iPhone (S5-07):
 * - playing, and fewer pods are in the ears than in the last frame → pause;
 * - one pod was taken out (the other stayed in) and comes back within [resumeWithinMs] → resume.
 *   Taking both out only pauses.
 *
 * Other people's pods broadcast too. Only frames at least as strong as [minRssi] count, and the first such frame
 * while playing with pods in the ear fixes model and colour; frames from other models or colours are ignored.
 */
class EarDetectionPolicy(private val minRssi: Int = MIN_RSSI, private val resumeWithinMs: Long = RESUME_WITHIN_MS) {
    enum class Action { NONE, PAUSE, RESUME }

    private var identity: Pair<Int, Int>? = null
    private var lastInEar: Int? = null
    private var pausedAtMs: Long? = null
    private var wantInEar = 0

    /** A pause of ours is waiting for the pod to come back: the scan must go on while paused. */
    val waiting: Boolean get() = pausedAtMs != null

    fun frame(frame: PodsFrame, rssi: Int, playing: Boolean, nowMs: Long): Action =
        if (ours(frame, rssi, playing)) decide(frame.inEar, playing, nowMs) else Action.NONE

    /** Strong enough, and the pods fixed by the first strong frame while playing with pods in. */
    private fun ours(frame: PodsFrame, rssi: Int, playing: Boolean): Boolean {
        if (rssi < minRssi) return false
        val id = frame.model to frame.color
        if (identity == null && playing && frame.inEar > 0) identity = id
        return id == identity
    }

    private fun decide(inEar: Int, playing: Boolean, nowMs: Long): Action {
        val before = lastInEar
        lastInEar = inEar
        val paused = pausedAtMs
        return when {
            playing && before != null && inEar < before -> {
                // Only a pod out while one stays in can resume; with both out the listener is done for now.
                pausedAtMs = nowMs.takeIf { inEar > 0 }
                wantInEar = before
                Action.PAUSE
            }

            paused == null || playing -> Action.NONE

            nowMs - paused > resumeWithinMs -> {
                pausedAtMs = null
                Action.NONE
            }

            inEar >= wantInEar -> {
                pausedAtMs = null
                Action.RESUME
            }

            else -> Action.NONE
        }
    }

    /** The listener played or paused by hand: our pause is theirs now, nothing to resume. */
    fun listenerActed() {
        pausedAtMs = null
    }

    /** Playback stopped or the output changed: the next pods may be others. */
    fun reset() {
        identity = null
        lastInEar = null
        pausedAtMs = null
    }

    companion object {
        /** Pods in the ears of whoever holds the phone measure about −40 to −65 dBm; across a room, weaker. */
        const val MIN_RSSI = -70
        const val RESUME_WITHIN_MS = 60_000L
    }
}
