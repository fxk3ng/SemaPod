/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.core.ads

import app.semapod.ai.api.CapabilityRouter
import app.semapod.ai.api.LanguageTag
import app.semapod.ai.api.NoProviderException
import app.semapod.ai.api.TimeRange
import app.semapod.sema.core.acoustic.Acoustics
import app.semapod.sema.core.llm.Chunker
import app.semapod.sema.core.llm.LlmOutputException
import app.semapod.sema.core.llm.LlmRunner
import app.semapod.sema.core.llm.TextUnit
import app.semapod.sema.core.pipeline.LlmPause
import app.semapod.sema.core.pipeline.PipelinePaused
import app.semapod.sema.core.pipeline.PipelineStage
import app.semapod.sema.core.pipeline.StageContext
import app.semapod.sema.core.pipeline.StageId
import app.semapod.sema.core.prompts.Prompts
import app.semapod.sema.core.search.TitleMatch
import app.semapod.sema.core.sem.AdSegment
import app.semapod.sema.core.sem.AdType
import app.semapod.sema.core.sem.SemWord
import app.semapod.sema.core.sem.StageRecord
import app.semapod.sema.core.text.Scripts
import app.semapod.sema.core.text.TextLanguage
import app.semapod.sema.core.tuning.AdSearch
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * Stage 11 (PLAN S3-01): host-read ads and sponsor reads, found in the transcript.
 *
 * The transcript becomes numbered lines ([TranscriptLines]); windows of lines that fit the model go to the LLM
 * (Gemini Nano first, via the router), which answers with line ranges, never with times. Windows overlap by
 * [OVERLAP_LINES] so a read on a window edge is seen whole; ranges from neighbouring windows merge. [AdFusion]
 * turns ranges plus cue words and position into ads with a confidence; only confident ones are skipped.
 *
 * - Words: SYNC's (publisher transcript on this file's timeline) or ASR's. Without SYNC, the publisher's words are
 *   on the feed's timeline and the ads found only mark (an inserted ad would shift them).
 * - No LLM on the device: cues alone, low confidence. The input hash names the LLM, so the stage runs again once
 *   one is usable.
 * - The OS model refuses apps in the background (AICore `BACKGROUND_USE_BLOCKED` → BUSY): the stage pauses and
 *   the worker retries later instead of settling for cues.
 * - Inserted (DAI) ads stay SYNC's; a read inside one is dropped.
 * - (b) Sound (S3-01f): blocks with a music bed between splices ([AdAcoustics]) set the edges of the ads they
 *   hold, and become ads of their own when their lines have an ad cue.
 * - (d) Spots: audio heard as a skipped spot in an earlier episode of any show ([SpotPrints], stage SPOTS) is an
 *   ad with exact edges, even before there is a transcript.
 * - (d) Memory: reads that recur from earlier episodes of the show ([AdMemory], [ReadPrints]) and their sponsors
 *   feed [AdFusion]. Confident reads of this episode are stored as prints ([ReadPrints.ARTIFACT_KEY]) for the
 *   next ones.
 */
class AdStage(
    private val llm: LlmRunner,
    private val router: CapabilityRouter,
    private val memory: AdMemory = AdMemory.NONE,
    /** S5-45. Not part of the input hash: found ads stay when the setting changes. */
    private val search: () -> AdSearch = { AdSearch.EVERYWHERE },
) : PipelineStage {
    override val id = StageId.ADS

    /** 2: read prints (S3-01 d); 3: ad breaks, disclaimer cue; 4: acoustic blocks; 5: spots; 6: same-sponsor pieces. */
    override val version = 6

    /**
     * S5-60: the show's ad memory is used, but no longer hashed. It changes with every new episode of the show, and
     * each older one then found its ads, chapters and summaries again with the language model.
     */
    override suspend fun inputHash(ctx: StageContext): String = hash(ctx, memory = null)

    /** A result hashed with the memory as it is now stays. */
    override suspend fun keeps(ctx: StageContext, stored: StageRecord): Boolean =
        stored.stageVersion == version && stored.inputHash == hash(ctx, memory.of(ctx.episodeId).key)

    private suspend fun hash(ctx: StageContext, memory: String?): String {
        val lang = language(ctx.sem.load(ctx.episodeId).words)
        val engine = runCatching { router.llm(lang).id }.getOrNull() ?: "none"
        // A fallback to cues while a model exists (unusable answers) is tried again on the next analysis.
        val previous = ctx.record(id)?.takeIf { engine != "none" && it.modelId.startsWith("cues") }
        val retry = previous?.let { ";retry=${it.completedAtMs}" }.orEmpty()
        return ctx.upstreamHash(
            StageId.SOURCE,
            StageId.SYNC,
            StageId.ASR,
            StageId.ACOUSTIC,
            StageId.SPOTS,
            extra = "llm=$engine;${Prompts.versionKey(PROMPT)}$retry" + memory?.let { ";memory=$it" }.orEmpty(),
        )
    }

    override suspend fun run(ctx: StageContext, inputHash: String) {
        val sem = ctx.sem.load(ctx.episodeId)
        val early = if (ctx.record(id)?.modelId?.startsWith(EARLY) == true) sem.ads else emptyList()
        val found = detect(ctx, sem.words, sem.ads, early = false)
        val ads = if (found.degraded) keepEarly(found.ads, early) else found.ads
        val record = ctx.stageRecord(found.modelId, version, inputHash)
        ctx.sem.saveAds(ctx.episodeId, ads, record)
        if (found.fromWords) {
            val prints = ReadPrints.encode(prints(ads, sem.words))
            ctx.sem.saveArtifact(ctx.episodeId, ReadPrints.ARTIFACT_KEY, prints, record)
        }
    }

    /**
     * Ads from the words recognised so far (S3-01h, ADR-019): ASR calls this once the likely ad regions are
     * transcribed, before the rest of the episode. Stored with an [EARLY] record, which never matches an input hash,
     * so the full stage still runs later and replaces them. Nothing is remembered from an early pass, and an earlier
     * run's full result is kept instead. An on-device
     * model that is busy or refuses the background gives cues instead of a pause: the full pass will ask again.
     */
    suspend fun early(ctx: StageContext, words: List<SemWord>): List<AdSegment> {
        // A full pass from an earlier run stays until the next full pass: early ads would replace it with fewer.
        val previous = ctx.record(StageId.ADS)?.modelId
        val stored = ctx.sem.load(ctx.episodeId).ads
        if (previous != null && listOf(EARLY, "skip", "spots").none { previous.startsWith(it) }) return stored
        val found = detect(ctx, words, stored, early = true)
        // A degraded pass (model busy, e.g. the app went to the background) must not take back what an earlier
        // early pass found: 38004 lost a 0.95 read to 0.6 and two marks when ASR resumed with AICore busy.
        val earlier = if (previous?.startsWith(EARLY) == true) stored else emptyList()
        val ads = if (found.degraded) keepEarly(found.ads, earlier, minConfidence = 0f) else found.ads
        ctx.sem.saveAds(ctx.episodeId, ads, ctx.recordFor(id, "$EARLY:${found.modelId}", version, EARLY))
        return ads
    }

    /** [degraded]: the model failed on some windows or wasn't used, so a missing or weaker ad proves nothing. */
    private class Found(
        val ads: List<AdSegment>,
        val modelId: String,
        val fromWords: Boolean,
        val degraded: Boolean = false,
    )

    /**
     * An early ad of at least [minConfidence] stays when a degraded pass has nothing as strong over at least half
     * of it (2026-12-07, Kettle 23994: Granola 0.9 early, 0.75 after a failed window). It merges with what the
     * degraded pass found there (the stronger one wins) and is marked [KEPT]. The full pass keeps only skippable
     * ones; an early pass keeps every earlier ad.
     */
    private fun keepEarly(
        ads: List<AdSegment>,
        early: List<AdSegment>,
        minConfidence: Float = AdFusion.SKIP,
    ): List<AdSegment> {
        fun overlaps(a: AdSegment, e: AdSegment) =
            minOf(a.endMs, e.endMs) - maxOf(a.startMs, e.startMs) >= (e.endMs - e.startMs) / 2
        val kept = early.filter { e ->
            e.type != AdType.DAI && e.confidence >= minConfidence &&
                ads.none { a -> a.confidence >= maxOf(e.confidence, minConfidence) && overlaps(a, e) }
        }
        if (kept.isEmpty()) return ads
        return AdAcoustics.merge(
            ads + kept.map {
                if (KEPT in
                    it.signals
                ) {
                    it
                } else {
                    it.copy(signals = it.signals + KEPT)
                }
            },
        )
    }

    private suspend fun detect(
        ctx: StageContext,
        words: List<SemWord>,
        stored: List<AdSegment>,
        early: Boolean,
    ): Found {
        val lines = TranscriptLines.of(words)
        val spots = SpotPrints.decodeHits(ctx.sem.artifact(ctx.episodeId, SpotPrints.HITS_KEY))
        if (lines.isEmpty()) {
            // No words (yet): the spots heard before are the ads (ADR-019, ads first).
            return Found(spots.map(SpotHit::toAd), if (spots.isEmpty()) "skip:no transcript" else "spots", false)
        }
        val show = memory.of(ctx.episodeId)
        val remembered = ReadPrints.find(lines, show)
        val blocks = Acoustics.decode(ctx.sem.artifact(ctx.episodeId, Acoustics.ARTIFACT_KEY))
            ?.let(AdAcoustics::blocks).orEmpty()
        val lang = language(words)
        val everywhere = early || search() == AdSearch.EVERYWHERE || !AdCues.knows(lang)
        val likely = if (everywhere) {
            null
        } else {
            val cues = AdFusion.cues(lines, show.sponsors, show.show, lang)
            likelyLines(lines, cues, remembered, blocks + spots.map { TimeRange(it.startMs, it.endMs) })
        }
        val providers = mutableSetOf<String>()
        val result = try {
            classify(ctx, lines, Search(early, likely), lang) { providers += it }
        } catch (e: PipelinePaused) {
            if (!early) throw e
            Classified(null, "busy")
        }
        val dai = stored.filter { it.type == AdType.DAI }
        val ads = AdFusion.fuse(
            lines = lines,
            spans = result.spans,
            synced = early || onFileTimeline(ctx), // early words come from ASR, on this file's timeline
            memory = remembered,
            sponsors = show.sponsors,
            acoustic = blocks,
            spots = spots,
            show = show.show,
            lang = lang,
        ).filter { read -> dai.none { it.startMs <= read.startMs && read.endMs <= it.endMs } }
        // Provenance says how it went: "cues:<why>" without a model, "+N failed" for windows answered unusably.
        val modelId = when {
            result.spans == null -> "cues:${result.failure}"

            else -> providers.sorted().joinToString("+").ifEmpty { "cache" } +
                (if (result.failedWindows > 0) " (${result.failedWindows} failed)" else "")
        }
        return Found(ads, modelId, true, degraded = result.spans == null || result.failedWindows > 0)
    }

    /**
     * Prints of this episode's confident reads, for the show's next episodes. Only skip-confident ones: a
     * remembered false positive would come back in every later episode.
     */
    private fun prints(ads: List<AdSegment>, words: List<SemWord>): List<ReadPrint> = ads
        // A spot inferred between two ads has no words of its own to vouch for it: not remembered.
        .filter { it.type == AdType.HOST_READ && it.confidence >= PRINT_CONFIDENCE && AdFusion.BETWEEN !in it.signals }
        .mapNotNull { ad ->
            val text = words.filter {
                it.startMs >= ad.startMs && it.endMs <= ad.endMs
            }.let { w -> Scripts.join(w.map { it.text }) }
            ReadPrints.print(ad.sponsor, text)
        }

    /** Which windows the model reads: those of an [early] pass, and only the [likely] lines' when given. */
    private class Search(val early: Boolean, val likely: List<Int>?)

    /** Line ranges from the LLM, or why there are none ([Classified.failure]). */
    private class Classified(val spans: List<LineSpan>?, val failure: String? = null, val failedWindows: Int = 0)

    private suspend fun classify(
        ctx: StageContext,
        lines: List<TranscriptLine>,
        search: Search,
        lang: LanguageTag,
        onProvider: (String) -> Unit,
    ): Classified = try {
        val template = Prompts.get(PROMPT, lang)
        val count = llm.tokenCounter(lang)
        val budget = minOf(llm.contentBudget(template, emptyMap(), lang), MAX_WINDOW_TOKENS)
        val all = parts(lines, search.early).flatMap { part ->
            val units = part.mapIndexed { i, l -> TextUnit(i, "[$i] ${lines[l].text}") }
            Chunker(count).pack(units, budget, OVERLAP_LINES).map { part.first to it }
        }
        val windows = search.likely?.let { hints ->
            val asked = likelyWindows(all.map { (offset, w) -> w.firstId + offset..w.lastId + offset }, hints)
            all.filterIndexed { i, _ -> i in asked }
        } ?: all
        var failed = 0
        val spans = windows.flatMapIndexed { w, (offset, window) ->
            ctx.checkpoint()
            val range = window.firstId..window.lastId
            val prompt = template.render(mapOf("transcript" to window.text))
            try {
                llm.json(STAGE, prompt, SCHEMA, lang, MAX_OUTPUT, onProvider) { json ->
                    decode(json, range, lines.drop(offset)).map {
                        it.copy(
                            first = it.first + offset,
                            last =
                            it.last + offset,
                        )
                    }
                }
            } catch (
                // One window the model can't answer usably counts as "no ads there", not as a failed episode.
                @Suppress("SwallowedException") e: LlmOutputException,
            ) {
                failed++
                emptyList()
            }.also { ctx.progress((w + 1f) / windows.size) }
        }
        if (failed == windows.size) Classified(null, "unusable answers") else Classified(spans, failedWindows = failed)
    } catch (e: NoProviderException) {
        LlmPause.ifForNow(e)
        Classified(null, e.attempts.joinToString(",") { it.reason.name.lowercase() }.ifEmpty { "no llm" })
    }

    /**
     * What the windows are packed from: all lines, or in an early pass each recognised stretch on its own, with its
     * own line numbers (S5-44). The next early pass adds stretches; the windows of those it had already stay the same
     * to the letter, so their answers come from the cache.
     */
    private fun parts(lines: List<TranscriptLine>, early: Boolean): List<IntRange> =
        if (early) TranscriptLines.runs(lines) else listOf(lines.indices)

    /** SYNC ran (not skipped), or the words come from ASR: they are on this file's timeline. */
    private fun onFileTimeline(ctx: StageContext): Boolean =
        listOf(StageId.SYNC, StageId.ASR).any { id -> ctx.record(id)?.modelId?.startsWith("skip") == false }

    companion object {
        /** Lines with an ad cue, in a read [remembered] from another episode, or where an ad was [heard]. */
        private fun likelyLines(
            lines: List<TranscriptLine>,
            cues: List<Set<String>>,
            remembered: List<MemoryHit>,
            heard: List<TimeRange>,
        ): List<Int> = lines.indices.filter { i ->
            cues[i].isNotEmpty() || remembered.any { i in it.span.first..it.span.last } ||
                heard.any { it.startMs < lines[i].endMs && lines[i].startMs < it.endMs }
        }

        /**
         * S5-45: the windows (line ranges) worth asking about when only likely places are searched: those with one of
         * the [hints] (lines), the windows next to them (a read may begin before its first cue), the first and the
         * last.
         */
        internal fun likelyWindows(windows: List<IntRange>, hints: List<Int>): Set<Int> {
            val hinted = windows.indices.filter { w -> hints.any { it in windows[w] } }
            return (hinted.flatMap { listOf(it - 1, it, it + 1) } + 0 + windows.lastIndex)
                .filter { it in windows.indices }.toSet()
        }

        const val PROMPT = "ad-detect"

        /** Model-id prefix and input hash of an early pass ([early]). */
        const val EARLY = "early"

        /** Signal of an early ad kept over a degraded full pass ([keepEarly]). */
        const val KEPT = "early"
        const val STAGE = "ads"
        const val OVERLAP_LINES = 6
        const val MAX_OUTPUT = 200

        /**
         * Gemini Nano got one 38-minute window under its full budget and answered with the prompt's example
         * (seen on the Pixel, 2026-12-06): small models lose track in long context, so windows stay short.
         */
        const val MAX_WINDOW_TOKENS = 1_200

        /** Share of the quote's words that must occur in the claimed lines. */
        const val QUOTE_SUPPORT = 0.7

        /** The player's skip threshold (AdRules): what it skips is what is worth remembering. */
        const val PRINT_CONFIDENCE = 0.8f
        const val LLM_BUSY = LlmPause.REASON

        const val SCHEMA = """{"type":"object","required":["ads"],"properties":{"ads":{"type":"array","items":{
            "type":"object","required":["first","last","sponsor","quote"],"properties":{"first":{"type":"integer"},
            "last":{"type":"integer"},"sponsor":{"type":"string"},"quote":{"type":"string"}}}}}}"""

        /**
         * Ranges outside the window or reversed are dropped: a confused answer shouldn't move an ad elsewhere. So
         * is a range whose quote isn't in its lines: the model has to point at words it actually read.
         */
        fun decode(json: JsonElement, window: IntRange, lines: List<TranscriptLine>): List<LineSpan> =
            json.jsonObject.getValue("ads").jsonArray.mapNotNull { e ->
                val o = e.jsonObject
                val first = o["first"]?.jsonPrimitive?.intOrNull ?: -1
                val last = o["last"]?.jsonPrimitive?.intOrNull ?: -1
                val quote = o["quote"]?.takeIf { it != JsonNull }?.jsonPrimitive?.contentOrNull.orEmpty()
                val sponsor = o["sponsor"]?.takeIf { it != JsonNull }?.jsonPrimitive?.contentOrNull?.trim()
                LineSpan(first, last, sponsor).takeIf {
                    first in window && last in first..window.last && named(sponsor) &&
                        quoted(quote, lines.subList(first, last + 1))
                }
            }

        /** An ad has someone who paid for it; "N/A" or "implied advertising" is the model guessing. */
        private fun named(sponsor: String?): Boolean = !sponsor.isNullOrBlank() && !UNNAMED.containsMatchIn(sponsor)

        private val UNNAMED = Regex(
            """^\W*(n/?a|none|null|unknown|unspecified|not (?:specified|mentioned|named|given)|unclear|keine?|""" +
                """unbekannt|-+)\W*$|\b(implied|unspecified|unknown|generic)\b""",
            RegexOption.IGNORE_CASE,
        )

        private fun quoted(quote: String, lines: List<TranscriptLine>): Boolean {
            val words = TitleMatch.pieces(quote).filter { it.length >= MIN_QUOTE_WORD || Scripts.spaceless(it.first()) }
            if (words.size < MIN_QUOTE_WORDS) return false
            val text = TitleMatch.pieces(Scripts.join(lines.map { it.text })).toSet()
            return words.count { it in text } >= words.size * QUOTE_SUPPORT
        }

        private const val MIN_QUOTE_WORD = 3
        private const val MIN_QUOTE_WORDS = 2

        /** The words' most common language; English when unknown (the prompt is English either way). */
        fun language(words: List<SemWord>): LanguageTag = TextLanguage.ofEpisode(words)
    }
}
