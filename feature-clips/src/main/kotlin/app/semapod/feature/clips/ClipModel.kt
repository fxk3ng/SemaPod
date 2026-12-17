/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.feature.clips

import app.semapod.sema.core.publisher.Chapter
import app.semapod.sema.dsp.SoundChoice

/** The episode a clip is cut from (S5-14). */
data class ClipSource(
    val episodeId: Long,
    val title: String,
    val podcast: String?,
    /** The publisher's episode page. */
    val link: String?,
    /** The enclosure: preview can stream it; audio clips are cut from [localUri]. */
    val audioUrl: String?,
    /** The downloaded file (a file:// URI), or null while the episode only streams. */
    val localUri: String?,
    val durationMs: Long,
    /** The enclosure's MIME type from the feed, when it gave one; the file itself decides. */
    val mimeType: String? = null,
)

/** A timed piece of transcript: a line (an utterance or a publisher segment) or a single word. */
data class ClipLine(val startMs: Long, val endMs: Long, val text: String, val speaker: String? = null)

/** What the clip editor shows (S5-14): the episode, its transcript and its chapters. */
data class ClipData(
    val source: ClipSource? = null,
    /** Transcript lines, speakers already turned into display names. */
    val lines: List<ClipLine> = emptyList(),
    /** Word edges for snapping (the phone's own transcript). Without them, edges snap to [lines]. */
    val words: List<ClipLine> = emptyList(),
    val chapters: List<Chapter> = emptyList(),
    /** The ads the player skips; a clip can leave them out (S4-03). */
    val ads: List<ClipRange> = emptyList(),
    /** What the player does to this episode's sound; null when it plays as published (S4-02). */
    val sound: SoundChoice? = null,
) {
    /** Where cuts snap to: words when known, else line edges. */
    val edges: List<ClipLine> get() = words.ifEmpty { lines }
}

/** A stretch of the episode, [startMs] inclusive to [endMs] exclusive. */
data class ClipRange(val startMs: Long, val endMs: Long) {
    val lengthMs: Long get() = endMs - startMs

    operator fun contains(ms: Long) = ms in startMs until endMs
}

/** A clip as it is made (S4-03): the stretch, what is left out of it, its fades and its sound. */
data class ClipCut(
    val range: ClipRange,
    val fades: ClipFades = ClipFades(),
    /** Ads to leave out; only those inside [range] matter. */
    val without: List<ClipRange> = emptyList(),
    /** The player's sound, or null for the episode as published. */
    val sound: SoundChoice? = null,
) {
    /** What is heard, in order. */
    val kept: List<ClipRange> get() = without(range, without)
    val lengthMs: Long get() = kept.sumOf { it.lengthMs }

    /** Whether the episode's own MP3 frames can be the clip: one stretch, nothing done to it. */
    val untouched: Boolean get() = !fades.any && sound == null && kept.size == 1

    companion object {
        private const val SCRAP_MS = 300L

        /** [range] without [ads], in order; scraps shorter than [SCRAP_MS] between two ads go too. Never empty. */
        fun without(range: ClipRange, ads: List<ClipRange>): List<ClipRange> {
            val out = mutableListOf<ClipRange>()
            var from = range.startMs
            ads.sortedBy { it.startMs }.forEach { ad ->
                if (ad.endMs <= from || ad.startMs >= range.endMs) return@forEach
                if (ad.startMs - from >= SCRAP_MS) out += ClipRange(from, ad.startMs)
                from = ad.endMs
            }
            if (range.endMs - from >= SCRAP_MS) out += ClipRange(from, range.endMs)
            return out.ifEmpty { listOf(range) }
        }
    }
}

/**
 * Fades the user chose at the clip's start and end (S5-14a), in ms. 0 means none to hear: re-encoded clips still get
 * the 10 ms edge fade against clicks. An MP3 clip with fades is encoded (S5-21), not copied.
 */
data class ClipFades(val inMs: Long = 0, val outMs: Long = 0) {
    val any: Boolean get() = inMs > 0 || outMs > 0

    companion object {
        /** The longest fade offered (S5-14c: any length up to this, to the tenth of a second). */
        const val MAX_MS = 10_000L
    }
}

/** A clip as the clip library keeps it (S4-05): its cut and what the listener wrote about it. [id] 0: not kept yet. */
data class KeptClip(
    val id: Long = 0,
    val range: ClipRange,
    val title: String = "",
    val note: String = "",
    val tags: List<String> = emptyList(),
    val fades: ClipFades = ClipFades(),
    val processed: Boolean = false,
    val withoutAds: Boolean = false,
) {
    companion object {
        /** "#Brot, backen  Hefe" → Brot, backen, Hefe. */
        fun tags(text: String): List<String> =
            text.split(',', ' ', '\n').map { it.trim().trimStart('#') }.filter { it.isNotEmpty() }
                .distinctBy { it.lowercase() }
    }
}

/** Which edge of the clip a drag or a button moves. */
enum class ClipEdge { START, END }

/** The waveform's view: the whole clip, or a close-up of its start or end for fine work. */
enum class ClipView { WHOLE, START, END }

/** What a clip is shared as. */
enum class ClipFormat(val extension: String, val mimeType: String) {
    /** Frames copied from an MP3 episode; from any other episode, or with fades, encoded with LAME (S5-21). */
    MP3("mp3", "audio/mpeg"),

    /** Re-encoded on the phone (Android's Opus encoder), in an Ogg file. */
    OPUS("opus", "audio/ogg"),

    /** 16-bit PCM at the episode's sample rate. */
    WAV("wav", "audio/wav"),

    /** S4-04: an audiogram: waveform, captions and cover, with the sound. */
    VIDEO("mp4", "video/mp4"),

    /** Titles, times, the summary and the transcript of the stretch. */
    TEXT("txt", "text/plain"),
    ;

    /** The format's own name (video and text are translated by the UI). */
    val label: String get() = if (this == OPUS) "Opus" else name
}

/** S5-21: LAME's CBR for encoded MP3 clips: 64 kbit/s mono, 128 kbit/s joint stereo. */
object Mp3Clips {
    const val MONO_BPS = 64_000L
    const val STEREO_BPS = 128_000L

    fun bps(channels: Int): Long = if (channels >= 2) STEREO_BPS else MONO_BPS
}
