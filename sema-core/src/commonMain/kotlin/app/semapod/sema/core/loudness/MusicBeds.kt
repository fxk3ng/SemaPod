/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.core.loudness

import app.semapod.ai.api.TimeRange
import app.semapod.sema.core.acoustic.Acoustics

/**
 * Music without speech (intros, jingles, interludes) taken down while the rest plays on (PLAN S3-06, "music-bed
 * ducking"). Podcasts are mixed down, so music *under* a voice can't be lowered apart from it with a gain; that is
 * what "clean up speech" is for (ADR-020).
 *
 * A stretch counts where the tagger hears music and hardly any speech and no word was recognised. The gain goes
 * down along [RAMP_MS] after the stretch has begun and is back up when it ends, so the next word is at full level.
 */
object MusicBeds {
    const val DUCK_DB = -8f
    const val MIN_MS = 3_000L
    const val RAMP_MS = 400L

    /** Tagger probabilities: music at least, speech below. */
    const val MUSIC = 0.6f
    const val SPEECH = 0.2f

    /** Breaks in the music up to this long (a pause in the tune, one unsure frame) don't end it. */
    const val JOIN_MS = 1_000L

    /** Room around recognised words: the recogniser's word times are that loose. */
    private const val WORD_MARGIN_MS = 200L

    /** Where [acoustics] hears music alone, outside [turns]; stretches of [MIN_MS] at least. */
    fun find(acoustics: Acoustics, turns: List<Turn>): List<TimeRange> {
        val heard = mutableListOf<TimeRange>()
        for (i in 0 until acoustics.size) {
            if (acoustics.music[i] < MUSIC || acoustics.speech[i] >= SPEECH) continue
            val start = maxOf(0, acoustics.centerMs(i) - acoustics.hopMs / 2)
            val last = heard.lastOrNull()
            if (last != null && start - last.endMs <= JOIN_MS) {
                heard[heard.lastIndex] = TimeRange(last.startMs, start + acoustics.hopMs)
            } else {
                heard += TimeRange(start, start + acoustics.hopMs)
            }
        }
        val speech = turns.sortedBy { it.startMs }
        return heard.flatMap { without(it, speech) }.filter { it.endMs - it.startMs >= MIN_MS }
    }

    /** 0 dB, and [DUCK_DB] over each of [beds]; empty without any. */
    fun curve(beds: List<TimeRange>, duckDb: Float = DUCK_DB): GainCurve {
        val times = mutableListOf<Long>()
        val gains = mutableListOf<Float>()
        fun point(t: Long, g: Float) {
            if (times.isNotEmpty() && t <= times.last()) return
            times += t
            gains += g
        }
        beds.forEach {
            point(it.startMs, 0f)
            point(it.startMs + RAMP_MS, duckDb)
            point(it.endMs - RAMP_MS, duckDb)
            point(it.endMs, 0f)
        }
        return GainCurve(times.toLongArray(), gains.toFloatArray())
    }

    private fun without(range: TimeRange, speech: List<Turn>): List<TimeRange> = buildList {
        var from = range.startMs
        for (t in speech) {
            if (t.endMs <= from || t.startMs >= range.endMs) continue
            if (t.startMs - WORD_MARGIN_MS > from) add(TimeRange(from, t.startMs - WORD_MARGIN_MS))
            from = maxOf(from, t.endMs + WORD_MARGIN_MS)
        }
        if (from < range.endMs) add(TimeRange(from, range.endMs))
    }
}
