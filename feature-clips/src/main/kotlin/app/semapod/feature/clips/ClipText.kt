/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.feature.clips

/**
 * What a clip says in words (S5-14): a caption that goes with an audio file, and the whole text share. No labels
 * in any language: the layout speaks for itself, so the text reads the same whatever the phone's language.
 */
object ClipText {
    /** Past this, the transcript is cut: share sheets and messengers choke on very long texts. */
    const val MAX_CHARS = 50_000

    /** "„Chapter" · Episode · Podcast", the time range, the link. Goes with an audio file. */
    fun caption(source: ClipSource, chapterTitle: String?, range: ClipRange): String = listOfNotNull(
        heading(source, chapterTitle),
        times(range),
        link(source, range),
    ).joinToString("\n")

    /** The [caption], then the chapter's summary, then what is said in [range] with the speakers' names. */
    fun full(
        source: ClipSource,
        chapterTitle: String?,
        summary: String?,
        range: ClipRange,
        lines: List<ClipLine>,
    ): String {
        val said = transcript(lines, range)
        return listOfNotNull(
            listOfNotNull(heading(source, chapterTitle), times(range)).joinToString("\n"),
            summary?.trim()?.takeIf { it.isNotEmpty() },
            said.takeIf { it.isNotEmpty() },
            link(source, range),
        ).joinToString("\n\n")
    }

    /** Lines whose middle falls in [range]; the speaker's name where it changes. */
    fun transcript(lines: List<ClipLine>, range: ClipRange): String {
        val out = StringBuilder()
        var last: String? = null
        for (line in lines.filter { (it.startMs + it.endMs) / 2 in range && it.text.isNotBlank() }) {
            val text = line.text.trim()
            val speaker = line.speaker?.takeIf { it != last }
            if (out.isNotEmpty()) out.append(if (speaker != null) "\n\n" else " ")
            if (speaker != null) out.append(speaker).append(": ")
            out.append(text)
            last = line.speaker ?: last
            if (out.length > MAX_CHARS) return out.take(MAX_CHARS).toString().trimEnd() + " …"
        }
        return out.toString()
    }

    private fun heading(source: ClipSource, chapterTitle: String?): String = listOfNotNull(
        chapterTitle?.trim()?.takeIf { it.isNotEmpty() }?.let { "„$it“" },
        source.title,
        source.podcast,
    ).distinct().joinToString(" · ")

    private fun times(range: ClipRange) = "${clock(range.startMs)}–${clock(range.endMs)} (${clock(range.lengthMs)})"

    /**
     * The publisher's page when there is one, else the audio file with a W3C media fragment (#t=start,end) that
     * browsers play just this stretch of.
     */
    fun link(source: ClipSource, range: ClipRange): String? = source.link ?: source.audioUrl?.let {
        "$it#t=${range.startMs / MS_PER_S},${(range.endMs + MS_PER_S - 1) / MS_PER_S}"
    }

    /** "1:02:03" or "2:03". */
    fun clock(ms: Long): String {
        val s = ms / MS_PER_S
        val h = s / S_PER_H
        val m = s % S_PER_H / S_PER_MIN
        val sec = s % S_PER_MIN
        return if (h > 0) "%d:%02d:%02d".format(h, m, sec) else "%d:%02d".format(m, sec)
    }

    /** "12:34.5": the editor's precise times, tenths of a second. */
    fun preciseClock(ms: Long): String = "${clock(ms)}.${ms % MS_PER_S / TENTH}"

    /** A file name from the titles and the start time: "Podcast - Episode - 12m34s.mp3", nothing unsafe in it. */
    fun fileName(source: ClipSource, chapterTitle: String?, range: ClipRange, format: ClipFormat): String {
        val s = range.startMs / MS_PER_S
        val at = if (s >=
            S_PER_H
        ) {
            "${s / S_PER_H}h${s % S_PER_H / S_PER_MIN}m"
        } else {
            "${s / S_PER_MIN}m${s % S_PER_MIN}s"
        }
        val name = listOfNotNull(source.podcast, chapterTitle?.takeIf { it.isNotBlank() } ?: source.title, at)
            .joinToString(" - ")
            .replace(UNSAFE, "_")
            .replace(Regex("\\s+"), " ")
            .trim()
            .take(MAX_NAME)
            .trimEnd('.', ' ')
        return "$name.${format.extension}"
    }

    private val UNSAFE = Regex("""[\\/:*?"<>|\x00-\x1f]""")
    private const val MAX_NAME = 120
    private const val MS_PER_S = 1_000L
    private const val TENTH = 100L
    private const val S_PER_H = 3_600L
    private const val S_PER_MIN = 60L
}
