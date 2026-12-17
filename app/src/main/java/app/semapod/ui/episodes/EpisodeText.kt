/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.ui.episodes

/** Plain-text helpers for episode pages: timestamps in show notes, share text. */
object EpisodeText {
    /** "12:34" or "1:02:03" as a standalone token (not part of a date, version or ratio like 1:2). */
    private val TIMESTAMP = Regex("""(?<![\d:.])(?:(\d{1,2}):)?([0-5]?\d):([0-5]\d)(?![\d:])""")

    /** Timestamps in [text] within [durationMs] (when known): character range → position. */
    fun timestamps(text: String, durationMs: Long?): List<Pair<IntRange, Long>> =
        TIMESTAMP.findAll(text).mapNotNull { m ->
            val (h, mm, ss) = m.destructured
            val ms = ((h.toLongOrNull() ?: 0) * SECONDS_PER_HOUR + mm.toLong() * SECONDS_PER_MINUTE + ss.toLong()) *
                MS_PER_S
            (m.range to ms).takeIf { durationMs == null || ms <= durationMs }
        }.toList()

    /**
     * Text for Android's share sheet. The publisher's episode page when there is one, else the audio file;
     * the audio URL gets a W3C media fragment (#t=seconds), which browsers start playing at.
     */
    fun share(title: String, podcast: String?, link: String?, audioUrl: String?, positionMs: Long): String {
        val at = positionMs.takeIf { it >= MIN_SHARE_POSITION_MS }
        val heading = listOfNotNull(title, podcast).joinToString(" – ")
        val url = when {
            link != null -> link
            audioUrl != null && at != null -> "$audioUrl#t=${at / MS_PER_S}"
            else -> audioUrl
        }
        val time = at?.let { "@ " + clock(it) }
        return listOfNotNull(listOfNotNull(heading, time).joinToString(" "), url).joinToString("\n")
    }

    fun clock(ms: Long): String {
        val s = ms / MS_PER_S
        val h = s / SECONDS_PER_HOUR
        val m = s % SECONDS_PER_HOUR / SECONDS_PER_MINUTE
        val sec = s % SECONDS_PER_MINUTE
        return if (h > 0) "%d:%02d:%02d".format(h, m, sec) else "%d:%02d".format(m, sec)
    }

    private const val SECONDS_PER_HOUR = 3_600L
    private const val SECONDS_PER_MINUTE = 60L
    private const val MS_PER_S = 1_000L
    private const val MIN_SHARE_POSITION_MS = 5_000L
}
