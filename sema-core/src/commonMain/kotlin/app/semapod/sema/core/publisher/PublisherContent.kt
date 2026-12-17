/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.core.publisher

import app.semapod.ai.api.Word

/** Where a chapter came from. Publisher chapters win on placement over AI ones (PLAN S2-07). */
enum class ChapterSource { PUBLISHER, AI, USER }

/**
 * A chapter in the SEM. [endMs] null = until the next chapter (or the end of the episode).
 * [toc] false marks P2.0 "hidden" chapters that carry artwork/links but aren't listed.
 */
data class Chapter(
    val startMs: Long,
    val endMs: Long?,
    val title: String,
    val source: ChapterSource,
    val summary: String? = null,
    val url: String? = null,
    val imageUrl: String? = null,
    val toc: Boolean = true,
)

/** One timed piece of a publisher transcript: a cue (VTT/SRT), a JSON segment or an HTML paragraph. */
data class TranscriptSegment(val startMs: Long, val endMs: Long, val text: String, val speaker: String? = null)

/**
 * How precise word times are. EXACT: the file gave per-word times (JSON word segments, VTT karaoke tags).
 * INTERPOLATED: spread over the cue by character count, good to roughly a word or two; tap-to-seek precision.
 */
enum class WordTiming { EXACT, INTERPOLATED }

data class PublisherTranscript(val segments: List<TranscriptSegment>, val words: List<Word>, val timing: WordTiming) {
    companion object {
        /** From stored segments only (word times are not persisted): words spread by character count. */
        fun fromSegments(segments: List<TranscriptSegment>): PublisherTranscript =
            PublisherTranscript(segments, segments.flatMap(WordSpread::spread), WordTiming.INTERPOLATED)
    }
}

/** A file we couldn't use; the importer reports it instead of throwing at callers. */
class PublisherFormatException(message: String, cause: Throwable? = null) : Exception(message, cause)

/** Normalises chapter lists from any source: sorted, de-duplicated starts, open ends closed by the next start. */
internal fun List<Chapter>.normalised(): List<Chapter> {
    val sorted = filter { it.startMs >= 0 && it.title.isNotBlank() }
        .sortedBy { it.startMs }
        .distinctBy { it.startMs }
    return sorted.mapIndexed { i, c ->
        val next = sorted.getOrNull(i + 1)?.startMs
        val end = c.endMs?.takeIf { it > c.startMs && (next == null || it <= next) } ?: next
        c.copy(endMs = end, title = c.title.trim())
    }
}
