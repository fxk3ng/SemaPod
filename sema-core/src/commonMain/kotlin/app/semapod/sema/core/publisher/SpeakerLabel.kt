/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.core.publisher

import app.semapod.sema.core.text.Lexicons

/**
 * Speaker labels written into the cue text ("Speaker 0: Und die …", as Podigee's VTT does) instead of a `<v>` tag.
 * Only generic numbered labels count: "Today: rye bread" is text, not a speaker.
 */
object SpeakerLabel {
    private val GENERIC = "(?:Speaker|SPEAKER|Sprecher|Sprecherin|Spk|Person|" +
        Lexicons.anyOf { it.people.speaker }.filter { it.isNotEmpty() }.joinToString("|") + """)[ _-]?\d{1,3}"""
    private val LABEL = Regex("""^($GENERIC)\s*(?::\s+|：\s*)(.+)$""")
    private val NUMBERED = Regex("^$GENERIC$")

    /** Whether [speaker] only counts voices ("Speaker 0"): nobody's name (S5-59). */
    fun isNumbered(speaker: String) = NUMBERED.matches(speaker.trim())

    /**
     * The name to show for [speakerId] with its stored [label]: the label, or the publisher's own ("pub:Anna"); null
     * for a numbered one (S5-60: "Speaker 0" from an older analysis is still stored) and the analysis' "S2". A
     * publisher's slug shows as a name ("anna-berg" → "Anna Berg", S5-73) until the analysis names the speaker.
     */
    fun shown(speakerId: String, label: String?): String? = (
        label?.takeUnless(::isNumbered)
            ?: speakerId.takeIf { it.startsWith(PUBLISHER) }?.removePrefix(PUBLISHER)?.takeUnless(::isNumbered)
        )?.let { SpeakerSlug.name(it) }

    /** "pub:Speaker 1" → 1: the number a publisher's transcript gave a voice. */
    fun number(speakerId: String): Int? = speakerId.takeIf { it.startsWith(PUBLISHER) }?.removePrefix(PUBLISHER)
        ?.takeIf(::isNumbered)?.trim()?.takeLastWhile(Char::isDigit)?.toIntOrNull()

    private const val PUBLISHER = "pub:"

    /** The segment with a leading label moved into [TranscriptSegment.speaker] (an existing speaker wins). */
    fun split(segment: TranscriptSegment): TranscriptSegment {
        val m = LABEL.find(segment.text) ?: return segment
        return segment.copy(text = m.groupValues[2], speaker = segment.speaker ?: m.groupValues[1])
    }

    /** Text without a leading label, and the label (null if none). */
    fun split(text: String, speaker: String?): Pair<String, String?> =
        split(TranscriptSegment(0, 0, text, speaker)).let { it.text to it.speaker }
}
