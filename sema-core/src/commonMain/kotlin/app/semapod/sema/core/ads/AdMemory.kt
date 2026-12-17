/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.core.ads

import app.semapod.sema.core.pipeline.Hashing
import app.semapod.sema.core.search.TitleMatch
import app.semapod.sema.core.sem.AdSegment
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long

/**
 * A host read remembered from an earlier episode of the same show (PLAN S3-01 d): the sponsor and a sketch of its
 * words, the [ReadPrints.SKETCH] smallest hashes of its 3-word shingles (bottom-k MinHash). Reads are re-recorded
 * nearly word for word across episodes, so a sketch finds them again without the language model.
 */
data class ReadPrint(val sponsor: String?, val sketch: List<Long>)

/** What earlier episodes of a show taught ([AdMemory]); [show] is the show's title. */
data class ShowAdMemory(val reads: List<ReadPrint>, val show: String? = null) {
    /**
     * Sponsor names worth matching in text: [ReadPrints.MIN_SPONSOR] letters at least ("X" or "AI" match anything),
     * and not the show itself ([SelfPromo]: "Kettle" in Kettle's own outro is no sponsor).
     */
    val sponsors: Set<String>
        get() = reads.mapNotNull { r -> r.sponsor?.trim()?.takeIf { it.length >= ReadPrints.MIN_SPONSOR } }
            .filterNot { SelfPromo.isShow(it, show) }
            .toSet()

    /** Changes when the memory does, for the stage's input hash. */
    val key: String
        get() = Hashing.fnv1a64Hex(
            "$show|" + reads.joinToString("|") {
                "${it.sponsor}:${it.sketch.firstOrNull()}:${it.sketch.size}"
            },
        )

    companion object {
        val EMPTY = ShowAdMemory(emptyList())
    }
}

/** The app reads it from the ADS artifacts of the show's other episodes. */
fun interface AdMemory {
    suspend fun of(episodeId: Long): ShowAdMemory

    companion object {
        val NONE = AdMemory { ShowAdMemory.EMPTY }
    }
}

/** A remembered read found again: [span] in this episode's lines, [containment] of the sketch matched there. */
data class MemoryHit(val span: LineSpan, val containment: Float)

object ReadPrints {
    const val ARTIFACT_KEY = "ads:prints"
    const val SHINGLE_WORDS = 3
    const val SKETCH = 256

    /** Shorter reads (fewer shingles) aren't distinctive enough to remember. */
    const val MIN_SHINGLES = 15

    /** Share of a sketch that must recur in one place to count as the same read. */
    const val MIN_CONTAINMENT = 0.5f

    /** Matches further apart than this (in lines) are separate places. */
    const val MAX_GAP_LINES = 3
    const val MIN_SPONSOR = 3

    /** The 3-word shingle hashes of [text], folded (case, umlauts) so transcripts of the same read agree. */
    fun shingles(text: String): Set<Long> = TitleMatch.pieces(text).windowed(SHINGLE_WORDS)
        .map { Hashing.fnv1a64(it.joinToString(" ")) }.toSet()

    fun print(sponsor: String?, text: String): ReadPrint? {
        val all = shingles(text)
        if (all.size < MIN_SHINGLES) return null
        return ReadPrint(sponsor, all.sorted().take(SKETCH))
    }

    /**
     * Where [memory]'s reads recur in [lines]. Each shingle is placed at the line of its first word; a read's
     * matches are grouped into places (gaps ≤ [MAX_GAP_LINES]) and a place counts when it holds at least
     * [MIN_CONTAINMENT] of the sketch. The same read twice in an episode (pre-roll and mid-roll) gives two hits.
     */
    fun find(lines: List<TranscriptLine>, memory: ShowAdMemory): List<MemoryHit> {
        if (memory.reads.isEmpty() || lines.isEmpty()) return emptyList()
        val at = HashMap<Long, MutableList<Int>>()
        val words = lines.flatMapIndexed { i, l -> TitleMatch.pieces(l.text).map { it to i } }
        words.windowed(SHINGLE_WORDS).forEach { w ->
            at.getOrPut(Hashing.fnv1a64(w.joinToString(" ") { it.first })) { mutableListOf() } += w.first().second
        }
        return memory.reads.flatMap { read -> places(read, at) }
    }

    private fun places(read: ReadPrint, at: Map<Long, List<Int>>): List<MemoryHit> {
        val matches = read.sketch.flatMap { h -> at[h].orEmpty().map { line -> line to h } }.sortedBy { it.first }
        if (matches.isEmpty()) return emptyList()
        val groups = mutableListOf(mutableListOf(matches.first()))
        matches.drop(1).forEach { m ->
            if (m.first - groups.last().last().first > MAX_GAP_LINES) groups += mutableListOf(m) else groups.last() += m
        }
        return groups.mapNotNull { g ->
            val containment = g.map { it.second }.distinct().size.toFloat() / read.sketch.size
            MemoryHit(LineSpan(g.first().first, g.last().first, read.sponsor), containment)
                .takeIf { containment >= MIN_CONTAINMENT }
        }
    }

    fun encode(prints: List<ReadPrint>): String = buildJsonArray {
        prints.forEach { p ->
            add(
                buildJsonObject {
                    put("sponsor", p.sponsor?.let(::JsonPrimitive) ?: JsonNull)
                    put("sketch", buildJsonArray { p.sketch.forEach { add(JsonPrimitive(it)) } })
                },
            )
        }
    }.toString()

    /** Unreadable payloads (an older format) are no memory rather than a failed analysis. */
    fun decode(payload: String): List<ReadPrint> = runCatching {
        Json.parseToJsonElement(payload).jsonArray.map { e ->
            val o = e.jsonObject
            ReadPrint(
                sponsor = o["sponsor"]?.takeIf { it != JsonNull }?.jsonPrimitive?.contentOrNull,
                sketch = o.getValue("sketch").jsonArray.map { it.jsonPrimitive.long },
            )
        }
    }.getOrDefault(emptyList())
}

/**
 * The show advertising itself (S3-01i): "send us your questions at kettleshow.com", "subscribe to our YouTube
 * channel". Not a paid spot, so it is marked but never skipped, and never remembered as a read or a spot print
 * (a remembered outro came back in every later episode: Kettle 23991's credits, 2026-12-07).
 */
object SelfPromo {
    const val SIGNAL = "self"
    const val CONFIDENCE = 0.6f
    private const val MIN_LETTERS = 3
    private val FILLER = setOf("the", "podcast", "show", "der", "die", "das")

    /**
     * [sponsor]'s words, without filler, are whole words of [show]'s title: "Kettle" for Kettle, "Stand der Dinge"
     * for "Stand der Dinge - der Politik-Podcast". Not the other way round: base44's sponsor "base44.com kettle"
     * names the show only as a promo code.
     */
    fun isShow(sponsor: String?, show: String?): Boolean {
        if (sponsor == null || show == null) return false
        val title = " " + TitleMatch.words(show).joinToString(" ") + " "
        // Merged ads list their sponsors ("Kettle, kettle"): self-promotion only when every one is the show.
        return sponsor.split(',').all { part ->
            // "The Kettle Podcast" is Kettle; a filler inside a name stays ("Stand der Dinge").
            val words = TitleMatch.words(part).dropWhile { it in FILLER }.dropLastWhile { it in FILLER }
            words.sumOf { it.length } >= MIN_LETTERS && title.contains(" " + words.joinToString(" ") + " ")
        }
    }

    /** Ads whose sponsor is the show: at most [CONFIDENCE] and [SIGNAL]. */
    fun mark(ads: List<AdSegment>, show: String?): List<AdSegment> = ads.map { ad ->
        if (!isShow(ad.sponsor, show)) {
            ad
        } else {
            ad.copy(confidence = minOf(ad.confidence, CONFIDENCE), signals = ad.signals + SIGNAL)
        }
    }
}
