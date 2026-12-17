/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.feature.transcript

import app.semapod.sema.core.pipeline.StageId
import app.semapod.sema.core.publisher.Chapter
import app.semapod.sema.core.publisher.ChapterPrecedence
import app.semapod.sema.core.publisher.ChapterSource
import app.semapod.sema.core.publisher.SpeakerLabel
import app.semapod.sema.core.sem.KeyQuote
import app.semapod.sema.core.speakers.SpeakerFocus
import app.semapod.sema.core.speakers.TalkShare
import java.text.Normalizer

/** One line of the transcript: an SEM utterance, or a publisher transcript segment before analysis. */
data class TranscriptLine(val idx: Int, val startMs: Long, val endMs: Long, val speakerId: String?, val text: String)

/** Everything the transcript screen shows. [chapters] are the effective ones (see [ChapterEditor.effective]). */
data class TranscriptData(
    val lines: List<TranscriptLine> = emptyList(),
    val speakerLabels: Map<String, String> = emptyMap(),
    val speakers: TranscriptSpeakers = TranscriptSpeakers(),
    /** How long each speaker talks (S3-04). */
    val talkMs: Map<String, Long> = emptyMap(),
    val chapters: List<Chapter> = emptyList(),
    val tldr: List<String> = emptyList(),
    val quotes: List<KeyQuote> = emptyList(),
    /** Whether lines are SEM utterances (true) or raw publisher segments. */
    val analysed: Boolean = false,
    /** Lines come from a running analysis (speech recognition so far), without speakers yet (S2-11). */
    val preliminary: Boolean = false,
    /** Set while an analysis job exists for the episode. */
    val analysis: AnalysisStatus? = null,
    /** The episode length the feed declares: the publisher's version, without dynamically inserted ads. */
    val feedDurationMs: Long? = null,
) {
    /**
     * Audio the publisher transcript doesn't know about, typically dynamically inserted ads, or null when the
     * timing fits. Only publisher lines can be off: analysed and live lines come from this very audio file.
     */
    fun insertedAudioMs(audioMs: Long?): Long? {
        val end = lines.lastOrNull()?.endMs
        val fromThisAudio = analysed || preliminary
        return if (fromThisAudio || audioMs == null || end == null) {
            null
        } else {
            (audioMs - maxOf(end, feedDurationMs ?: (end + NO_FEED_SLACK_MS))).takeIf { it > INSERTED_THRESHOLD_MS }
        }
    }

    /** A publisher counting its voices from 0 ("Speaker 0"); shown from 1, like the diarizer's (S5-60). */
    private val publisherFromZero: Boolean by lazy { lines.any { l -> l.speakerId?.let(SpeakerLabel::number) == 0 } }

    /** The number a nameless voice is shown with: "S2" → 2, "pub:Speaker 0" → 1. */
    fun speakerNumber(id: String): Int? = app.semapod.feature.transcript.speakerNumber(id)
        ?: SpeakerLabel.number(id)?.let { if (publisherFromZero) it + 1 else it }

    /** Who talks how much, most first, without those who hardly say a word. */
    val talkShares: List<TalkShare> by lazy {
        SpeakerFocus.shares(talkMs, speakerLabels).filter { it.share >= MIN_SHARE }
    }

    /** List items above the first chapter header or line: the TL;DR card and the source hint. */
    val headerItems: Int get() = (if (tldr.isNotEmpty()) 1 else 0) + (if (analysed) 0 else 1)

    /** Index of the line playing at [positionMs]: the last one starting at or before it. */
    fun lineAt(positionMs: Long): Int = indexAt(lines, positionMs) { it.startMs }

    fun chapterAt(positionMs: Long): Int = indexAt(chapters, positionMs) { it.startMs }

    /** The speaker's name; null for one without a name (the diarizer's "S2") and for nobody. */
    fun label(speakerId: String?): String? = speakerId?.let { id ->
        SpeakerLabel.shown(id, speakerLabels[id])
    }
}

/** S3-04: hear only one person; [ids] are the speakers heard now (empty: everybody), [change] null = everybody. */
data class SpeakerFocusControl(val ids: Set<String> = emptySet(), val change: (TalkShare?) -> Unit = {})

/** Binary search for the last element starting at or before [positionMs]; -1 before the first. */
fun <T> indexAt(list: List<T>, positionMs: Long, start: (T) -> Long): Int {
    var lo = 0
    var hi = list.size - 1
    var found = -1
    while (lo <= hi) {
        val mid = (lo + hi) ushr 1
        if (start(list[mid]) <= positionMs) {
            found = mid
            lo = mid + 1
        } else {
            hi = mid - 1
        }
    }
    return found
}

private const val MIN_SHARE = 0.01f

/** Below this, a longer file is encoder padding or outro music, not inserted ads. */
const val INSERTED_THRESHOLD_MS = 10_000L

/** Without a feed duration, untranscribed outro music may legitimately run this long past the last line. */
const val NO_FEED_SLACK_MS = 30_000L

/**
 * The user's chapter edits (PLAN S2-09). Any edit turns the chapters on screen into USER chapters, which then
 * win over publisher and AI chapters for this episode; analysis re-runs never touch them (ADR-011).
 */

object ChapterEditor {
    /** Chapters can't be closer than this; also the distance a split keeps from existing starts. */
    const val MIN_GAP_MS = 5_000L

    fun effective(user: List<Chapter>, publisher: List<Chapter>, ai: List<Chapter>): List<Chapter> =
        ChapterPrecedence.effective(user, publisher, ai)

    fun rename(chapters: List<Chapter>, index: Int, title: String): List<Chapter> =
        user(chapters).mapIndexed { i, c -> if (i == index) c.copy(title = title.trim()) else c }

    /** Moves chapter [index] (not the first: it always starts at 0) to [startMs], kept between its neighbours. */
    fun move(chapters: List<Chapter>, index: Int, startMs: Long): List<Chapter> {
        val sorted = user(chapters)
        val lo = sorted.getOrNull(index - 1)?.startMs?.plus(MIN_GAP_MS)
        val hi = sorted.getOrNull(index + 1)?.startMs?.minus(MIN_GAP_MS) ?: Long.MAX_VALUE
        val movable = index in 1 until sorted.size && lo != null && lo <= hi
        return sorted.mapIndexed { i, c ->
            if (movable &&
                i == index
            ) {
                c.copy(startMs = startMs.coerceIn(lo, hi))
            } else {
                c
            }
        }
    }

    /** Removes the boundary at chapter [index]: its content joins the previous chapter, whose title stays. */
    fun mergeIntoPrevious(chapters: List<Chapter>, index: Int): List<Chapter> =
        user(chapters).filterIndexed { i, _ -> i != index || index == 0 }

    /** A new chapter at [startMs], unless it would sit within [MIN_GAP_MS] of an existing start. */
    fun split(chapters: List<Chapter>, startMs: Long, title: String): List<Chapter> {
        val base = user(chapters).ifEmpty { listOf(Chapter(0, null, "", ChapterSource.USER)) }
        if (base.any { kotlin.math.abs(it.startMs - startMs) < MIN_GAP_MS }) return base
        return (base + Chapter(startMs, null, title.trim(), ChapterSource.USER)).sortedBy { it.startMs }
    }

    private fun user(chapters: List<Chapter>) = chapters.sortedBy { it.startMs }.map {
        it.copy(source = ChapterSource.USER, endMs = null, url = null, imageUrl = null, toc = true)
    }
}

/** Search inside one episode's transcript: case- and accent-insensitive, every occurrence. */
object TranscriptSearch {
    data class Hit(val line: Int, val range: IntRange)

    fun find(lines: List<TranscriptLine>, query: String): List<Hit> {
        val q = fold(query.trim())
        if (q.isEmpty()) return emptyList()
        return lines.flatMapIndexed { i, line ->
            val text = fold(line.text)
            generateSequence(text.indexOf(q)) { from -> text.indexOf(q, from + 1).takeIf { it >= 0 } }
                .takeWhile { it >= 0 }
                .map { Hit(i, it until it + q.length) }
                .toList()
        }
    }

    /**
     * Lowercase without combining marks, keeping the length of the original so match ranges map back onto it.
     * Characters that decompose into more than one base letter (rare: "ß" stays "ß") are left as they are.
     */
    internal fun fold(s: String): String = buildString(s.length) {
        s.forEach { c ->
            val base = Normalizer.normalize(c.toString(), Normalizer.Form.NFD).filter {
                Character.getType(it) !=
                    Character.NON_SPACING_MARK.toInt()
            }
            append(if (base.length == 1) base.lowercase().singleOrNull() ?: c.lowercaseChar() else c.lowercaseChar())
        }
    }
}

/** A running or waiting analysis: [stage] and [progress] (0..1 over all stages) are null while it waits. */
data class AnalysisStatus(val stage: StageId?, val progress: Float?)
