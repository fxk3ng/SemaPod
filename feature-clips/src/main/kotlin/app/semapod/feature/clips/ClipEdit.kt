/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.feature.clips

import app.semapod.sema.core.publisher.Chapter
import app.semapod.sema.core.text.Scripts
import kotlin.math.abs

/** How a clip's range is chosen and moved (S5-14). Pure: the editor calls these, tests pin them. */
object ClipEdit {
    /** A clip can't be shorter than this. */
    const val MIN_MS = 1_000L

    /** From the player: the last [DEFAULT_MS] up to where the listener is, the thing they just heard. */
    const val DEFAULT_MS = 30_000L

    /** A cut snaps to a word edge at most this far away; further, it stays where it was put. */
    const val SNAP_MS = 1_500L

    /** Air kept before a word's start and after its end, so the cut doesn't clip the consonant. */
    const val PAD_MS = 120L

    fun around(positionMs: Long, durationMs: Long): ClipRange {
        val end = positionMs.coerceIn(minOf(DEFAULT_MS, durationMs), durationMs)
        return ClipRange((end - DEFAULT_MS).coerceAtLeast(0), end)
    }

    /** Chapter [index] whole: to its end, else to the next chapter, else to the end of the episode. */
    fun ofChapter(chapters: List<Chapter>, index: Int, durationMs: Long): ClipRange {
        val c = chapters[index]
        val end = c.endMs ?: chapters.getOrNull(index + 1)?.startMs ?: durationMs
        return ClipRange(c.startMs.coerceIn(0, durationMs), end.coerceIn(c.startMs, durationMs))
    }

    fun withStart(range: ClipRange, startMs: Long): ClipRange =
        range.copy(startMs = startMs.coerceIn(0, (range.endMs - MIN_MS).coerceAtLeast(0)))

    fun withEnd(range: ClipRange, endMs: Long, durationMs: Long): ClipRange =
        range.copy(endMs = endMs.coerceIn(minOf(range.startMs + MIN_MS, durationMs), durationMs))

    /**
     * A start at [ms] moved to just before the nearest word start within [SNAP_MS]: [PAD_MS] early, or the middle
     * of the pause before it when that is shorter. No word near: unchanged.
     */
    fun snapStart(ms: Long, edges: List<ClipLine>): Long {
        val i = edges.indices.filter { abs(edges[it].startMs - ms) <= SNAP_MS }
            .minByOrNull { abs(edges[it].startMs - ms) } ?: return ms
        val word = edges[i].startMs
        val gapStart = edges.getOrNull(i - 1)?.endMs?.coerceAtMost(word) ?: (word - 2 * PAD_MS)
        return maxOf(word - PAD_MS, (gapStart + word) / 2).coerceAtLeast(0)
    }

    /** An end at [ms] moved to just after the nearest word end within [SNAP_MS]; see [snapStart]. */
    fun snapEnd(ms: Long, edges: List<ClipLine>): Long {
        val i = edges.indices.filter { abs(edges[it].endMs - ms) <= SNAP_MS }
            .minByOrNull { abs(edges[it].endMs - ms) } ?: return ms
        val word = edges[i].endMs
        val gapEnd = edges.getOrNull(i + 1)?.startMs?.coerceAtLeast(word) ?: (word + 2 * PAD_MS)
        return minOf(word + PAD_MS, (word + gapEnd) / 2)
    }

    /** The first and last [count] words heard in [range], so the editor can show where it starts and ends. */
    fun edgeWords(edges: List<ClipLine>, range: ClipRange, count: Int = EDGE_WORDS): Pair<String, String> {
        val words = edges.filter { (it.startMs + it.endMs) / 2 in range }
            .flatMap { line -> line.text.split(' ').filter(String::isNotBlank) }
        return Scripts.join(words.take(count)) to Scripts.join(words.takeLast(count))
    }

    /** What the waveform shows: the whole clip with some air, or a close-up of one edge. */
    fun window(view: ClipView, range: ClipRange, durationMs: Long): ClipRange {
        val (from, to) = when (view) {
            ClipView.WHOLE -> {
                val pad = maxOf(MIN_PAD_MS, range.lengthMs / PAD_PARTS)
                range.startMs - pad to range.endMs + pad
            }

            ClipView.START -> range.startMs - CLOSE_UP_MS to range.startMs + CLOSE_UP_MS

            ClipView.END -> range.endMs - CLOSE_UP_MS to range.endMs + CLOSE_UP_MS
        }
        return ClipRange(from.coerceAtLeast(0), to.coerceAtMost(durationMs))
    }

    /** What a preview plays: the clip, or its first or last [EDGE_PREVIEW_MS]. */
    fun preview(view: ClipView, range: ClipRange): ClipRange = when (view) {
        ClipView.WHOLE -> range
        ClipView.START -> ClipRange(range.startMs, minOf(range.endMs, range.startMs + EDGE_PREVIEW_MS))
        ClipView.END -> ClipRange(maxOf(range.startMs, range.endMs - EDGE_PREVIEW_MS), range.endMs)
    }

    /**
     * The chapter the clip is from (its middle), and whether the clip is that chapter, near enough
     * ([WHOLE_CHAPTER] of it): only then does a text share carry the chapter's summary.
     */
    fun chapterOf(chapters: List<Chapter>, range: ClipRange, durationMs: Long): Pair<Chapter, Boolean>? {
        val mid = (range.startMs + range.endMs) / 2
        val i = chapters.indexOfLast { it.startMs <= mid }.takeIf { it >= 0 } ?: return null
        val c = ofChapter(chapters, i, durationMs)
        val overlap = minOf(c.endMs, range.endMs) - maxOf(c.startMs, range.startMs)
        return chapters[i] to
            (c.lengthMs > 0 && overlap >= c.lengthMs * WHOLE_CHAPTER && range.lengthMs <= c.lengthMs / WHOLE_CHAPTER)
    }

    /**
     * Roughly how big the clip will be: copied MP3 at the episode's average bitrate, encoded MP3 at LAME's bitrate
     * (S5-21), WAV as 16-bit PCM, Opus at its bitrate; null when that isn't known yet (before the file was read) and
     * for video and text.
     */
    fun estimatedBytes(format: ClipFormat, lengthMs: Long, file: FileFacts?, mp3Copied: Boolean = true): Long? =
        file?.let { f ->
            when (format) {
                ClipFormat.MP3 -> if (mp3Copied) {
                    f.bytes.takeIf { f.durationMs > 0 }?.let { it * lengthMs / f.durationMs }
                } else {
                    Mp3Clips.bps(f.channels) / BITS * lengthMs / MS_PER_S
                }

                ClipFormat.WAV -> f.sampleRate.toLong() * f.channels * 2 * lengthMs / MS_PER_S

                ClipFormat.OPUS ->
                    (if (f.channels >= 2) OPUS_STEREO_BPS else OPUS_MONO_BPS) / BITS * lengthMs / MS_PER_S

                // A still picture with a moving waveform: far below the bitrate asked for, and not known before.
                ClipFormat.VIDEO, ClipFormat.TEXT -> null
            }
        }

    /** What the editor knows about the downloaded file once its waveform was read. */
    data class FileFacts(val bytes: Long, val durationMs: Long, val sampleRate: Int, val channels: Int)

    private const val MS_PER_S = 1_000L
    private const val BITS = 8L

    /** Must match OpusWriter's bitrates (kept here so this stays plain Kotlin). */
    const val OPUS_MONO_BPS = 64_000L
    const val OPUS_STEREO_BPS = 96_000L

    /** Close-ups show this much either side of the edge. */
    const val CLOSE_UP_MS = 4_000L
    const val MIN_VIEW_MS = 2_000L
    const val EDGE_PREVIEW_MS = 3_000L
    const val WHOLE_CHAPTER = 0.8
    private const val MIN_PAD_MS = 2_000L
    private const val PAD_PARTS = 10
    private const val EDGE_WORDS = 6
}
