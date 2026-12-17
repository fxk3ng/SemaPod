/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.core.publisher

import app.semapod.ai.api.Word
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlin.math.roundToLong

/**
 * Publisher transcripts (`podcast:transcript`): WebVTT, SRT, Podcasting 2.0 JSON and HTML, into timed segments
 * and a [Word] list (PLAN S1-07). Pick by MIME type, else sniff the content.
 */
object Transcripts {
    enum class Format { VTT, SRT, JSON, HTML }

    /** Preference when a feed offers several: word-timed JSON first, then cue formats, HTML last. */
    val PREFERENCE = listOf(Format.JSON, Format.VTT, Format.SRT, Format.HTML)

    fun formatOf(mimeType: String?, url: String? = null): Format? {
        val t = mimeType?.lowercase()?.substringBefore(';')?.trim()
        val ext = url?.substringBefore('?')?.substringAfterLast('.', "")?.lowercase()
        return when {
            t == "text/vtt" || ext == "vtt" -> Format.VTT
            t == "application/x-subrip" || t == "application/srt" || t == "text/srt" || ext == "srt" -> Format.SRT
            t == "application/json" || ext == "json" -> Format.JSON
            t == "text/html" || ext == "html" || ext == "htm" -> Format.HTML
            else -> null
        }
    }

    fun sniff(text: String): Format? {
        val head = text.trimStart(BOM, ' ', '\n', '\r', '\t')
        return when {
            head.startsWith("WEBVTT") -> Format.VTT
            head.startsWith("{") || head.startsWith("[") -> Format.JSON
            head.startsWith("<") -> Format.HTML
            SRT_TIMING.containsMatchIn(head.take(SNIFF_CHARS)) -> Format.SRT
            else -> null
        }
    }

    fun parse(text: String, mimeType: String? = null, url: String? = null): PublisherTranscript {
        val format =
            sniff(text) ?: formatOf(mimeType, url) ?: throw PublisherFormatException("unknown transcript format")
        return when (format) {
            Format.VTT -> cues(Vtt.parse(text))
            Format.SRT -> cues(Srt.parse(text))
            Format.JSON -> JsonTranscript.parse(text)
            Format.HTML -> cues(HtmlTranscript.parse(text))
        }
    }

    /**
     * Cue formats: words spread over each cue unless the cue carried its own word times. Speaker labels written
     * into the text move to the speaker ([SpeakerLabel]); a karaoke cue's own word times are kept as they are.
     */
    private fun cues(raw: List<Pair<TranscriptSegment, List<Word>?>>): PublisherTranscript {
        // Cues in time order (S5-03): files stitched from parts can list them out of order, and the source stage
        // walks segments and words side by side. Stable: equal starts keep the file's order.
        val parsed = raw.map { (seg, w) -> SpeakerLabel.split(seg) to w }.sortedBy { it.first.startMs }
        val segments = parsed.map { it.first }
        val exact = parsed.isNotEmpty() && parsed.all { it.second != null }
        val words = parsed.flatMap { (seg, w) -> w ?: WordSpread.spread(seg) }
        return PublisherTranscript(segments, words, if (exact) WordTiming.EXACT else WordTiming.INTERPOLATED)
    }

    /**
     * `[hh:]mm:ss[.,]fff` → ms. Minutes past 59 without an hours field (`75:30.000`) are read too, as some
     * generators write them; a seconds field past 59, or minutes past 59 after hours, is no timestamp.
     */
    internal fun timestamp(s: String): Long? {
        val m = TIMESTAMP.matchEntire(s.trim())?.takeIf { inRange(it.destructured) } ?: return null
        val (h, min, sec, frac) = m.destructured
        val fracMs = frac.padEnd(3, '0').take(3).toLongOrNull() ?: 0L
        return ((h.ifEmpty { "0" }.toLong() * MIN_PER_H + min.toLong()) * S_PER_MIN + sec.toLong()) * MS_PER_S + fracMs
    }

    private fun inRange(d: MatchResult.Destructured): Boolean {
        val (h, min, sec) = d
        return sec.toLong() < S_PER_MIN && (h.isEmpty() || min.toLong() < MIN_PER_H)
    }

    /** U+FEFF byte-order mark, as left at the start of files decoded without stripping it. */
    internal val BOM = Char(BOM_CODE)
    private const val BOM_CODE = 0xFEFF

    private val TIMESTAMP = Regex("""(?:(\d+):(?=\d{1,2}:))?(\d{1,3}):(\d{2})(?:[.,](\d{1,9}))?""")
    internal val SRT_TIMING = Regex("""\d{1,2}:\d{2}:\d{2}[,.]\d{1,3}\s*-->""")
    private const val SNIFF_CHARS = 400
    private const val MIN_PER_H = 60L
    private const val S_PER_MIN = 60L
    private const val MS_PER_S = 1000L
}

/** WebVTT: cues with optional ids/settings, `<v Speaker>` voices, karaoke `<00:01.500>` word times. */
internal object Vtt {
    fun parse(text: String): List<Pair<TranscriptSegment, List<Word>?>> {
        var lastSpeaker: String? = null
        return blocks(text).mapNotNull { block ->
            val cue = cue(block) ?: return@mapNotNull null // header, NOTE, STYLE, REGION, broken timing
            val voice = VOICE.find(cue.raw)?.groupValues?.get(1)?.trim()?.ifEmpty { null }
            // A cue without a <v> tag continues the previous speaker (generators tag only speaker changes).
            val speaker = voice ?: lastSpeaker.takeIf { "<v" !in cue.raw }
            lastSpeaker = speaker
            val plain = stripTags(cue.raw)
            if (plain.isEmpty()) null else TranscriptSegment(cue.startMs, cue.endMs, plain, speaker) to karaoke(cue)
        }
    }

    /** A timed block of VTT or SRT: the lines after the `-->` line, joined. */
    class Cue(val startMs: Long, val endMs: Long, val raw: String)

    fun blocks(text: String): List<String> =
        text.replace("\r\n", "\n").replace('\r', '\n').trimStart(Transcripts.BOM).split(Regex("\n{2,}"))

    fun cue(block: String): Cue? {
        val lines = block.lines().filter { it.isNotBlank() }
        val timing = lines.indexOfFirst { "-->" in it }
        val parts = lines.getOrNull(timing)?.split("-->", limit = 2)
        val start = parts?.let { Transcripts.timestamp(it[0]) }
        val end = parts?.let { Transcripts.timestamp(it[1].trim().substringBefore(' ')) }
        return if (start == null || end == null || end < start) {
            null
        } else {
            Cue(start, end, lines.drop(timing + 1).joinToString(" "))
        }
    }

    /** Inline timestamps give each following word its start; null if the cue has none. */
    private fun karaoke(cue: Cue): List<Word>? {
        val (raw, start, end) = Triple(cue.raw, cue.startMs, cue.endMs)
        if (!INLINE_TIME.containsMatchIn(raw)) return null
        val pieces = mutableListOf<Pair<Long, String>>()
        var t = start
        var last = 0
        for (m in INLINE_TIME.findAll(raw)) {
            pieces += t to raw.substring(last, m.range.first)
            t = Transcripts.timestamp(m.groupValues[1]) ?: t
            last = m.range.last + 1
        }
        pieces += t to raw.substring(last)
        val timed = pieces.flatMap { (ts, chunk) ->
            stripTags(chunk).split(' ').filter { it.isNotBlank() }.map {
                ts to
                    it
            }
        }
        return timed.mapIndexed { i, (ts, w) ->
            val next = timed.getOrNull(i + 1)?.first ?: end
            Word(w, ts.coerceIn(start, end), next.coerceIn(ts.coerceIn(start, end), end), conf = 1f)
        }
    }

    internal fun stripTags(s: String): String =
        HtmlTranscript.unescape(s.replace(Regex("<[^>]*>"), "")).replace(Regex("\\s+"), " ").trim()

    private val VOICE = Regex("""<v(?:\.[^ >]*)?\s+([^>]*)>""")
    private val INLINE_TIME = Regex("""<((?:\d+:)?\d{1,2}:\d{2}\.\d{3})>""")
}

/** SubRip: numbered blocks, `hh:mm:ss,mmm --> hh:mm:ss,mmm`, text lines (basic tags stripped). */
internal object Srt {
    fun parse(text: String): List<Pair<TranscriptSegment, List<Word>?>> = Vtt.blocks(text).mapNotNull { block ->
        val cue = Vtt.cue(block) ?: return@mapNotNull null
        val body = Vtt.stripTags(cue.raw)
        if (body.isEmpty()) null else TranscriptSegment(cue.startMs, cue.endMs, body) to null
    }
}

/**
 * Podcasting 2.0 JSON transcript: `{"version", "segments": [{speaker?, startTime, endTime, body}]}`. Generators
 * emit either one segment per word (exact word times) or per phrase; both are handled.
 */
internal object JsonTranscript {
    private val json = Json { isLenient = true }

    fun parse(text: String): PublisherTranscript {
        val root = try {
            json.parseToJsonElement(text)
        } catch (e: IllegalArgumentException) {
            throw PublisherFormatException("transcript JSON: ${e.message}", e)
        }
        val array = (root as? JsonObject)?.get("segments") as? JsonArray ?: root as? JsonArray
            ?: throw PublisherFormatException("transcript JSON: no \"segments\"")
        val raw = array.mapNotNull { e ->
            val o = e as? JsonObject ?: return@mapNotNull null
            val start = o.seconds("startTime") ?: return@mapNotNull null
            val end = o.seconds("endTime") ?: start
            val body = (o["body"] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
            if (body.isEmpty()) return@mapNotNull null
            TranscriptSegment(start, maxOf(start, end), body, (o["speaker"] as? JsonPrimitive)?.contentOrNull?.trim())
        }.sortedBy { it.startMs }
        val wordLevel = raw.isNotEmpty() && raw.count { ' ' !in it.text } >= raw.size * WORD_LEVEL_SHARE
        return if (wordLevel) {
            val words = raw.map { Word(it.text, it.startMs, it.endMs, conf = 1f) }
            PublisherTranscript(mergeBySpeaker(raw), words, WordTiming.EXACT)
        } else {
            PublisherTranscript(raw, raw.flatMap { WordSpread.spread(it) }, WordTiming.INTERPOLATED)
        }
    }

    /** One-word segments → readable segments: merge consecutive words of a speaker, split on long pauses. */
    private fun mergeBySpeaker(words: List<TranscriptSegment>): List<TranscriptSegment> {
        val out = mutableListOf<TranscriptSegment>()
        for (w in words) {
            val last = out.lastOrNull()
            out += if (last != null && last.continuedBy(w)) {
                out.removeAt(out.lastIndex)
                last.copy(endMs = maxOf(last.endMs, w.endMs), text = last.text + " " + w.text)
            } else {
                w
            }
        }
        return out
    }

    private fun TranscriptSegment.continuedBy(w: TranscriptSegment): Boolean =
        speaker == w.speaker && w.startMs - endMs < PAUSE_SPLIT_MS && text.length < MAX_SEGMENT_CHARS

    private fun JsonObject.seconds(key: String): Long? {
        val p = this[key] as? JsonPrimitive ?: return null
        val s = p.doubleOrNull ?: p.contentOrNull?.let { Transcripts.timestamp(it)?.let { ms -> ms / MS_PER_S } }
        return s?.takeIf { it.isFinite() && it >= 0 }?.let { (it * MS_PER_S).roundToLong() }
    }

    private const val WORD_LEVEL_SHARE = 0.8
    private const val PAUSE_SPLIT_MS = 1_500L
    private const val MAX_SEGMENT_CHARS = 400
    private const val MS_PER_S = 1000.0
}

/**
 * Podcasting 2.0 HTML transcript: repeated `<cite>Speaker:</cite> <time>0:00</time> <p>text</p>`. Only starts
 * are given; a segment ends where the next begins (the last one gets a nominal duration).
 */
internal object HtmlTranscript {
    fun parse(text: String): List<Pair<TranscriptSegment, List<Word>?>> {
        val starts = mutableListOf<Triple<Long, String?, String>>()
        var speaker: String? = null
        var time: Long? = null
        for (m in TOKEN.findAll(text)) {
            val tag = m.groupValues[1].lowercase()
            val inner = Vtt.stripTags(m.groupValues[2])
            when (tag) {
                "cite" -> speaker = inner.removeSuffix(":").trim().ifEmpty { null }

                "time" -> time = Transcripts.timestamp(inner)

                "p" -> time?.let { t ->
                    if (inner.isNotEmpty()) starts += Triple(t, speaker, inner)
                    time = null
                }
            }
        }
        return starts.mapIndexed { i, (start, who, body) ->
            val end = starts.getOrNull(i + 1)?.first?.takeIf { it >= start } ?: (start + LAST_SEGMENT_MS)
            TranscriptSegment(start, end, body, who) to null
        }
    }

    fun unescape(s: String): String = s.replace("&nbsp;", " ").replace("&lt;", "<").replace("&gt;", ">")
        .replace("&quot;", "\"").replace("&#39;", "'").replace("&apos;", "'").replace("&amp;", "&")

    private val TOKEN =
        Regex("""<(cite|time|p)\b[^>]*>(.*?)</\1\s*>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
    private const val LAST_SEGMENT_MS = 5_000L
}

/** Spreads a segment's span over its words by character count (+1 per word for the gap). */
internal object WordSpread {
    fun spread(seg: TranscriptSegment): List<Word> {
        val tokens = seg.text.split(' ').filter { it.isNotBlank() }
        if (tokens.isEmpty()) return emptyList()
        val weights = tokens.map { it.length + 1 }
        val total = weights.sum().toDouble()
        val span = (seg.endMs - seg.startMs).toDouble()
        var acc = 0
        return tokens.mapIndexed { i, t ->
            val s = seg.startMs + (span * acc / total).roundToLong()
            acc += weights[i]
            val e = seg.startMs + (span * acc / total).roundToLong()
            Word(t, s, maxOf(s, e), conf = 1f)
        }
    }
}
