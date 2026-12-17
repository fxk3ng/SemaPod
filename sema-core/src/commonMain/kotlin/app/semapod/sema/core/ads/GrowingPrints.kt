/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.core.ads

import app.semapod.ai.api.PcmSource
import app.semapod.ai.api.TimeRange

/**
 * S5-71: the thinned landmarks ([StreamMatch.thin]) of audio that grows, as a stream's cached start does: each
 * [extend] computes only what is new. A landmark needs the frames up to [Landmarks.DT_MAX] (and the peak search's
 * neighbourhood) after it, so the last [REDO_MS] of the previous pass are computed again and their landmarks
 * replaced; the new pass starts [LEAD_MS] earlier still, for the neighbourhood before them.
 */
class GrowingPrints {
    private var hashes = IntArray(0)
    private var frames = IntArray(0)

    /** How far the landmarks reach, in ms of the audio. */
    var doneMs = 0L
        private set

    val prints: Prints get() = Prints(hashes, frames)

    suspend fun extend(audio: PcmSource, checkpoint: suspend (Float) -> Unit = {}): Prints {
        if (audio.durationMs <= doneMs) return prints
        val cutMs = grid((doneMs - REDO_MS).coerceAtLeast(0))
        val fromMs = grid((cutMs - LEAD_MS).coerceAtLeast(0))
        val fresh = StreamMatch.thin(Landmarks.of(audio, TimeRange(fromMs, audio.durationMs), checkpoint))
        val offset = (fromMs / Landmarks.HOP_MS).toInt()
        val cut = (cutMs / Landmarks.HOP_MS).toInt()
        val keep = frames.indices.filter { frames[it] < cut }
        val add = (0 until fresh.size).filter { fresh.frames[it] + offset >= cut }
        hashes = IntArray(keep.size) { hashes[keep[it]] } + IntArray(add.size) { fresh.hashes[add[it]] }
        frames = IntArray(keep.size) { frames[keep[it]] } + IntArray(add.size) { fresh.frames[add[it]] + offset }
        doneMs = audio.durationMs
        return prints
    }

    private fun grid(ms: Long) = ms / Landmarks.HOP_MS * Landmarks.HOP_MS

    companion object {
        const val REDO_MS = 5_000L
        const val LEAD_MS = 5_000L
    }
}
