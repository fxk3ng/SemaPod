/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.core.ads

import app.semapod.ai.api.TimeRange
import app.semapod.sema.core.pipeline.PipelinePaused
import app.semapod.sema.core.pipeline.PipelineStage
import app.semapod.sema.core.pipeline.StageContext
import app.semapod.sema.core.pipeline.StageId
import app.semapod.sema.core.pipeline.stages.DecodeStage
import app.semapod.sema.core.pipeline.stages.DecodingProgress
import app.semapod.sema.core.pipeline.stages.PcmStore
import app.semapod.sema.core.sem.AdSegment
import app.semapod.sema.core.sem.AdType
import app.semapod.sema.core.sem.StageRecord
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi

/** The landmarks of one skipped spot, [frames] long ([Landmarks.HOP_MS] each). */
class SpotPrint(val sponsor: String?, val frames: Int, val prints: Prints)

/** A remembered spot heard again: [hits] landmarks agreed on one offset. */
data class SpotHit(val startMs: Long, val endMs: Long, val sponsor: String?, val hits: Int) {
    fun toAd() = AdSegment(startMs, endMs, AdType.HOST_READ, sponsor, SpotPrints.CONFIDENCE, setOf(SpotPrints.SIGNAL))
}

/** The prints of the spots skipped in other episodes, of any show; newest first. */
interface SpotLibrary {
    /** Cheap: whether [prints] would return anything, for the stage's input hash. */
    suspend fun hasPrints(episodeId: Long): Boolean

    suspend fun prints(episodeId: Long): List<SpotPrint>

    companion object {
        val NONE = object : SpotLibrary {
            override suspend fun hasPrints(episodeId: Long) = false

            override suspend fun prints(episodeId: Long) = emptyList<SpotPrint>()
        }
    }
}

/**
 * (d) Ad audio fingerprints (S3-01g, ADR-019). Measured on three Kettle episodes (2026-12-07): spots from one
 * episode were found in the two others (Jira, odoo, Quince, Tanium, base44, a network promo), some twice; every
 * other offset collected at most 3 agreeing landmarks, a heard spot 61 to 1015.
 */
@Suppress("TooManyFunctions") // matching plus its storage format, kept together
object SpotPrints {
    const val ARTIFACT_KEY = "ads:spots"
    const val HITS_KEY = "ads:spot_hits"
    const val SIGNAL = "spot"

    /** The audio is the same as a spot this phone skipped before. */
    const val CONFIDENCE = 0.9f

    /** Landmarks agreeing on one offset (± 1 frame); noise reached 3 on Kettle. */
    const val MIN_HITS = 30

    /** A match within this many frames (≈ 1 s) of a print's edge takes the print's edge. */
    const val EDGE_FRAMES = 31

    /** Shortest stretch to remember or to report. */
    const val MIN_MS = 5_000L

    /** Longest spot printed; a longer "ad" is a break or a mistake and printing it would remember show content. */
    const val MAX_MS = 180_000L

    /** Ads worth remembering: skipped ones, found in the episode's own words or sound (not inferred, not a print). */
    fun printable(ad: AdSegment) = ad.confidence >= AdStage.PRINT_CONFIDENCE && ad.type != AdType.DAI &&
        AdFusion.BETWEEN !in ad.signals && SIGNAL !in ad.signals && ad.endMs - ad.startMs in MIN_MS..MAX_MS

    /** Every remembered spot in [episode], with the print's own edges when the match reaches them. */
    fun scan(episode: Prints, library: List<SpotPrint>): List<SpotHit> {
        val table = Table(library)
        // (print, offset) → frames of the print that agreed on it.
        val votes = HashMap<Long, IntList>()
        for (i in 0 until episode.size) {
            table.each(episode.hashes[i]) { p, tp ->
                votes.getOrPut(key(p, episode.frames[i] - tp)) { IntList(VOTES) }.add(tp)
            }
        }
        return votes.keys.groupBy { (it ushr OFFSET_BITS).toInt() }.flatMap { (p, keys) ->
            clusters(keys.map { offsetOf(it) }.toSet(), p, votes).mapNotNull { (offset, tps) ->
                hit(library[p], offset, tps)
            }
        }.sortedBy { it.startMs }
    }

    /**
     * Every landmark of the library as one sorted long, hash · print · frame (22 + 21 + 21 bits): 8 bytes each, so
     * a library of 2.4 million landmarks (≈ 100 episodes' spots) takes 19 MB, against ≈ 150 MB in a hash map.
     */
    private class Table(library: List<SpotPrint>) {
        private val entries: LongArray

        init {
            val all = LongArray(library.sumOf { it.prints.size })
            var n = 0
            library.forEachIndexed { p, print ->
                for (i in 0 until print.prints.size) {
                    all[n++] = (print.prints.hashes[i].toLong() shl HASH_SHIFT) or (p.toLong() shl PRINT_SHIFT) or
                        (print.prints.frames[i].toLong() and FIELD)
                }
            }
            all.sort()
            entries = all
        }

        inline fun each(hash: Int, visit: (print: Int, frame: Int) -> Unit) {
            val lo = hash.toLong() shl HASH_SHIFT
            var i = lowerBound(lo)
            while (i < entries.size && entries[i] ushr HASH_SHIFT == hash.toLong()) {
                visit(((entries[i] ushr PRINT_SHIFT) and FIELD).toInt(), (entries[i] and FIELD).toInt())
                i++
            }
        }

        private fun lowerBound(v: Long): Int {
            var a = 0
            var b = entries.size
            while (a < b) {
                val m = (a + b) ushr 1
                if (entries[m] < v) a = m + 1 else b = m
            }
            return a
        }
    }

    private const val HASH_SHIFT = 42
    private const val PRINT_SHIFT = 21
    private const val FIELD = 0x1F_FFFFL

    /** Offsets one frame apart are one match (a frame of jitter); strongest first, each frame used once. */
    private fun clusters(offsets: Set<Int>, p: Int, votes: Map<Long, IntList>): List<Pair<Int, IntArray>> {
        val count = { o: Int -> votes[key(p, o)]?.size ?: 0 }
        val used = HashSet<Int>()
        return offsets.sortedByDescending(count).mapNotNull { o ->
            if (o in used) return@mapNotNull null
            used += listOf(o - 1, o, o + 1)
            val tps = (o - 1..o + 1).flatMap { u -> votes[key(p, u)]?.toArray()?.toList().orEmpty() }
            (o to tps.toIntArray()).takeIf { tps.size >= MIN_HITS }
        }
    }

    private fun hit(print: SpotPrint, offset: Int, tps: IntArray): SpotHit? {
        tps.sort()
        var lo = tps[tps.size / PERCENTILE]
        var hi = tps[tps.size - 1 - tps.size / PERCENTILE]
        if (lo <= EDGE_FRAMES) lo = 0
        if (hi >= print.frames - EDGE_FRAMES - Landmarks.DT_MAX) hi = print.frames
        val start = maxOf(0L, (offset + lo) * Landmarks.HOP_MS)
        val end = (offset + hi) * Landmarks.HOP_MS
        return SpotHit(start, end, print.sponsor, tps.size).takeIf { end - start >= MIN_MS }
    }

    /** Initial capacity of a vote list: almost every (print, offset) gets one or two chance votes. */
    private const val VOTES = 4

    /** 1st and 99th percentile of the agreeing frames: a stray vote doesn't stretch the match. */
    private const val PERCENTILE = 100
    private const val OFFSET_BITS = 32
    private const val OFFSET_MASK = 0xFFFF_FFFFL

    private fun key(print: Int, offset: Int) = (print.toLong() shl OFFSET_BITS) or (offset.toLong() and OFFSET_MASK)

    private fun offsetOf(key: Long) = (key and OFFSET_MASK).toInt()

    // --- storage: hashes and frames as little-endian bytes in Base64

    @OptIn(ExperimentalEncodingApi::class)
    fun encode(prints: List<SpotPrint>): String = JsonArray(
        prints.map {
            JsonObject(
                mapOf(
                    "sponsor" to (it.sponsor?.let(::JsonPrimitive) ?: JsonNull),
                    "frames" to JsonPrimitive(it.frames),
                    "h" to JsonPrimitive(Base64.encode(bytes(it.prints.hashes))),
                    "t" to JsonPrimitive(Base64.encode(bytes(it.prints.frames))),
                ),
            )
        },
    ).toString()

    /** Unreadable payloads are no prints. */
    @OptIn(ExperimentalEncodingApi::class)
    fun decode(payload: String?): List<SpotPrint> = payload?.let {
        runCatching {
            Json.parseToJsonElement(it).jsonArray.map { e ->
                val o = e.jsonObject
                SpotPrint(
                    o["sponsor"]?.takeIf { s -> s != JsonNull }?.jsonPrimitive?.contentOrNull,
                    o.getValue("frames").jsonPrimitive.int,
                    Prints(
                        ints(Base64.decode(o.getValue("h").jsonPrimitive.content)),
                        ints(Base64.decode(o.getValue("t").jsonPrimitive.content)),
                    ),
                )
            }
        }.getOrNull()
    }.orEmpty()

    fun encodeHits(hits: List<SpotHit>): String = JsonArray(
        hits.map {
            JsonObject(
                mapOf(
                    "s" to JsonPrimitive(it.startMs),
                    "e" to JsonPrimitive(it.endMs),
                    "sponsor" to (it.sponsor?.let(::JsonPrimitive) ?: JsonNull),
                    "hits" to JsonPrimitive(it.hits),
                ),
            )
        },
    ).toString()

    fun decodeHits(payload: String?): List<SpotHit> = payload?.let {
        runCatching {
            Json.parseToJsonElement(it).jsonArray.map { e ->
                val o = e.jsonObject
                SpotHit(
                    o.getValue("s").jsonPrimitive.long,
                    o.getValue("e").jsonPrimitive.long,
                    o["sponsor"]?.takeIf { s -> s != JsonNull }?.jsonPrimitive?.contentOrNull,
                    o.getValue("hits").jsonPrimitive.int,
                )
            }
        }.getOrNull()
    }.orEmpty()

    private const val BYTES = 4
    private const val BYTE_BITS = 8
    private const val BYTE_MASK = 0xFF

    private fun bytes(x: IntArray) = ByteArray(x.size * BYTES) {
        (x[it / BYTES] ushr (it % BYTES * BYTE_BITS)).toByte()
    }

    private fun ints(b: ByteArray) = IntArray(b.size / BYTES) { i ->
        (0 until BYTES).fold(0) { acc, k -> acc or ((b[i * BYTES + k].toInt() and BYTE_MASK) shl (k * BYTE_BITS)) }
    }
}

/**
 * Stage 1c (S3-01g): this episode against the library of remembered spots, right after the acoustic pass, so the
 * ad stage has exact spots before (or without) a transcript. Stores [SpotPrints.HITS_KEY].
 *
 * S5-71 (ADR-034): also the episode's own print ([StreamMatch.PRINT_KEY]), so a stream fetched later, with other
 * inserted ads, can be matched to this copy. Version 1 results stay: their episodes simply have no print.
 *
 * The library grows while episodes are analysed; that doesn't re-run an episode already scanned (2026-12-07:
 * 23994 decoded and scanned all over again because another episode stored its prints during 23994's ASR). Only an
 * episode scanned against an empty library is scanned again once there are prints.
 */
class SpotStage(private val pcm: PcmStore, private val library: SpotLibrary) : PipelineStage {
    override val id = StageId.SPOTS
    override val version = VERSION

    companion object {
        const val VERSION = 2
        private const val WITHOUT_PRINT = 1
    }

    override suspend fun keeps(ctx: StageContext, stored: StageRecord): Boolean =
        stored.stageVersion == WITHOUT_PRINT && stored.inputHash == inputHash(ctx)

    override suspend fun inputHash(ctx: StageContext): String {
        val audio = pcm.fingerprint(ctx.episodeId) ?: throw PipelinePaused(DecodeStage.NO_AUDIO)
        val prints = if (library.hasPrints(ctx.episodeId)) "some" else "none"
        return ctx.upstreamHash(StageId.SOURCE, extra = "audio=$audio;library=$prints")
    }

    override suspend fun run(ctx: StageContext, inputHash: String) {
        val prints = library.prints(ctx.episodeId)
        val bar = DecodingProgress(ctx)
        val audio = bar.open(pcm)
        val episode = Landmarks.of(audio) {
            ctx.checkpoint()
            bar.report(it)
        }
        val hits = if (prints.isEmpty()) emptyList() else SpotPrints.scan(episode, prints)
        val record = ctx.stageRecord("landmarks", version, inputHash)
        ctx.sem.saveArtifact(
            ctx.episodeId,
            StreamMatch.PRINT_KEY,
            EpisodePrint(audio.durationMs, episode).encode(),
            record,
        )
        ctx.sem.saveArtifact(ctx.episodeId, SpotPrints.HITS_KEY, SpotPrints.encodeHits(hits), record)
    }
}

/** Stage 11b (S3-01g): prints of this episode's skipped spots ([SpotPrints.printable]), for the episodes after it. */
class PrintStage(private val pcm: PcmStore) : PipelineStage {
    override val id = StageId.PRINTS
    override val version = 1

    override suspend fun inputHash(ctx: StageContext): String {
        val audio = pcm.fingerprint(ctx.episodeId) ?: throw PipelinePaused(DecodeStage.NO_AUDIO)
        return ctx.upstreamHash(StageId.ADS, extra = "audio=$audio")
    }

    override suspend fun run(ctx: StageContext, inputHash: String) {
        val ads = ctx.sem.load(ctx.episodeId).ads.filter(SpotPrints::printable)
        // S5-55: gone with the download; the episode itself doesn't need its prints.
        val gone = ads.isNotEmpty() && !pcm.hasAudio(ctx.episodeId)
        val prints = if (ads.isEmpty() || gone) {
            emptyList()
        } else {
            val audio = DecodingProgress(ctx).open(pcm)
            ads.mapIndexed { i, ad ->
                ctx.checkpoint()
                val prints = Landmarks.of(audio, TimeRange(ad.startMs, ad.endMs))
                ctx.progress((i + 1f) / ads.size)
                SpotPrint(ad.sponsor, ((ad.endMs - ad.startMs) / Landmarks.HOP_MS).toInt(), prints)
            }
        }
        ctx.sem.saveArtifact(
            ctx.episodeId,
            SpotPrints.ARTIFACT_KEY,
            SpotPrints.encode(prints),
            ctx.stageRecord(if (gone) "skip:no audio" else "landmarks", version, inputHash),
        )
    }
}
