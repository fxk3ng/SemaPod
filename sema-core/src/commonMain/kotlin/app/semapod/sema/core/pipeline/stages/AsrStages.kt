/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.core.pipeline.stages

import app.semapod.ai.api.AiUnavailableException
import app.semapod.ai.api.AsrOptions
import app.semapod.ai.api.AsrQuality
import app.semapod.ai.api.AsrSegment
import app.semapod.ai.api.CapabilityRouter
import app.semapod.ai.api.LanguageTag
import app.semapod.ai.api.NoProviderException
import app.semapod.ai.api.PcmSource
import app.semapod.ai.api.RegionKind
import app.semapod.ai.api.TimeRange
import app.semapod.ai.api.Word
import app.semapod.sema.core.ads.AdRegions
import app.semapod.sema.core.ads.EarlyAds
import app.semapod.sema.core.ads.HeadStage
import app.semapod.sema.core.pipeline.Hashing
import app.semapod.sema.core.pipeline.PART_DECODE
import app.semapod.sema.core.pipeline.PART_LISTEN
import app.semapod.sema.core.pipeline.PipelinePaused
import app.semapod.sema.core.pipeline.PipelineStage
import app.semapod.sema.core.pipeline.PublisherTranscriptSource
import app.semapod.sema.core.pipeline.StageContext
import app.semapod.sema.core.pipeline.StageId
import app.semapod.sema.core.pipeline.TranscriptSource
import app.semapod.sema.core.pipeline.skip
import app.semapod.sema.core.pipeline.timed
import app.semapod.sema.core.pipeline.transcriptSource
import app.semapod.sema.core.sem.AdSegment
import app.semapod.sema.core.sem.SemWord
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.transformWhile
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.float
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlin.math.sqrt

/**
 * ASR windowing (PLAN S2-04: "30 s windows, overlap, de-dup of overlap words").
 *
 * Window k *owns* [k·W, (k+1)·W). The engine is fed from `k·W − O` (so the first owned words have left context)
 * and read until its words pass `(k+1)·W + O` (right context). A word belongs to the window that owns its
 * midpoint, so each instant is transcribed once. Timestamps jitter between passes, so a word near a boundary can
 * land on both sides; [dedupBoundary] removes such a repeat (same normalised text, starts within [JITTER_MS]).
 */
object AsrWindows {
    const val WINDOW_MS = 30_000L
    const val OVERLAP_MS = 2_000L
    const val JITTER_MS = 300L

    data class Window(val idx: Int, val own: TimeRange, val feedFromMs: Long, val readUntilMs: Long) {
        /** All the audio this window's recognition hears. */
        val span get() = TimeRange(feedFromMs, readUntilMs)
    }

    /** Windows over [durationMs]; windows whose owned range (± overlap) has no speech are left out. */
    fun plan(durationMs: Long, speech: List<TimeRange>?, w: Long = WINDOW_MS, o: Long = OVERLAP_MS): List<Window> {
        val count = ((durationMs + w - 1) / w).toInt()
        return (0 until count).map { k ->
            val own = TimeRange(k * w, minOf(durationMs, (k + 1) * w))
            Window(k, own, maxOf(0, own.startMs - o), minOf(durationMs, own.endMs + o))
        }.filter { win ->
            speech == null || speech.any { it.overlaps(TimeRange(win.feedFromMs, win.readUntilMs)) }
        }
    }

    fun owned(words: List<Word>, window: Window): List<Word> = words.filter {
        val mid = (it.startMs + it.endMs) / 2
        mid >= window.own.startMs && mid < window.own.endMs
    }

    /** Runs of consecutive windows (by index), each at most [max] long: one recognizer session each. */
    fun sessions(windows: List<Window>, max: Int): List<List<Window>> =
        windows.fold(mutableListOf<MutableList<Window>>()) { out, w ->
            val run = out.lastOrNull()
            if (run != null && run.size < max && run.last().idx == w.idx - 1) run += w else out += mutableListOf(w)
            out
        }

    /** Concatenates per-window words in time order and drops boundary repeats. */
    fun merge(perWindow: List<List<Word>>): List<Word> {
        val out = mutableListOf<Word>()
        perWindow.forEach { words ->
            words.sortedBy { it.startMs }.forEach { w ->
                if (!dedupBoundary(out.lastOrNull(), w)) out += w
            }
        }
        return out
    }

    /** True when [next] repeats [prev] (same word, near-identical start): keep only the first. */
    fun dedupBoundary(prev: Word?, next: Word): Boolean =
        prev != null && kotlin.math.abs(next.startMs - prev.startMs) <= JITTER_MS && norm(prev.text) == norm(next.text)

    private fun norm(t: String) = t.lowercase().filter { it.isLetterOrDigit() }
}

/**
 * Stage 4: speech recognition through the router (OS model first, then bundled; ADR-004), one checkpointed chunk
 * per window, language from LANGID or else the feed. Skipped when stage 0 chose a publisher transcript, and
 * recorded as a skip while no recognizer serves the language (its id is part of the input, so the stage runs once
 * one does).
 *
 * Consecutive missing windows are recognized in one session of up to [SESSION_WINDOWS]: a recognizer start costs
 * seconds (ML Kit), and inside a session every window has its real left context. A window is checkpointed as soon
 * as the words pass its right overlap, so a stop loses at most the window in progress.
 */
class AsrStage(
    private val router: CapabilityRouter,
    private val pcm: PcmStore,
    private val publisher: PublisherTranscriptSource? = null,
    /** S3-01h: called with the words of the likely ad regions before the rest is recognised. */
    private val early: EarlyAds? = null,
    private val adQuality: suspend () -> AsrQuality = { AsrQuality.FAST },
    /**
     * S2-04i: how the windows outside the ad regions are recognised, asked before each session (the setting, and
     * whether the phone is charging, can change during a run). The ad regions have [adQuality] (S5-45). Not part
     * of the input hash: a changed setting applies to what is still to do, and a finished transcript stays.
     */
    private val quality: suspend () -> AsrQuality = { AsrQuality.BEST },
) : PipelineStage {
    override val id = StageId.ASR
    override val version = 2 // 2: sessions over several windows; feed language; skip without a recognizer

    override suspend fun inputHash(ctx: StageContext): String {
        val lang = language(ctx)
        return ctx.upstreamHash(
            StageId.SOURCE,
            StageId.DECODE,
            StageId.VAD,
            StageId.LANGID,
            extra = "lang=$lang;asr=${engineId(lang)}",
        )
    }

    override suspend fun run(ctx: StageContext, inputHash: String) {
        val publisher = ctx.transcriptSource()?.needsAsr == false
        val episodeLang = language(ctx)
        val engine = if (publisher) null else engineId(episodeLang)
        val key = engine?.let { contentKey(ctx, episodeLang, it) }
        when {
            publisher -> ctx.skip(version, inputHash, "publisher")
            engine == null || key == null -> ctx.skip(version, inputHash, "no recognizer")
            unchanged(ctx, key, engine) -> ctx.sem.saveStage(ctx.episodeId, ctx.stageRecord(engine, version, inputHash))
            else -> recognizeAll(ctx, inputHash, episodeLang, engine, key)
        }
    }

    private suspend fun recognizeAll(
        ctx: StageContext,
        inputHash: String,
        episodeLang: LanguageTag?,
        engine: String,
        key: String,
    ) {
        if (ADS_FIRST.any { !ctx.others.isSettled(it) }) {
            val head = timed(PART_DECODE) { pcm.head(ctx.episodeId, HeadStage.HEAD_MS) {} }
            val windows = AsrWindows.plan(head.durationMs, null).filter { it.readUntilMs < head.durationMs }
            Pass(ctx, head, windows, emptyList(), episodeLang, report = {}).load().untilAdsAreKnown()
        }
        val bar = DecodingProgress(ctx)
        val audio = bar.open(pcm)
        val speech = ctx.sem.artifact(ctx.episodeId, VadStage.KEY)
            ?.let { Regions.decode(it).filter { r -> r.kind == RegionKind.SPEECH }.map { r -> r.range } }
        val langs = LangWindow.decode(ctx.sem.artifact(ctx.episodeId, LangIdStage.KEY))
        val pass = Pass(ctx, audio, AsrWindows.plan(audio.durationMs, speech), langs, episodeLang, bar::report).load()
        if (early != null && pass.open().isNotEmpty()) {
            adsFirst(AdRegions.of(ctx, audio.durationMs), audio.durationMs, pass) { ranges ->
                pass.recognize(pass.open().filter { w -> ranges.any { it.overlaps(w.span) } }, fast = true)
                early.run(ctx, pass.words())
            }
        }
        pass.recognize(pass.open(), fast = false)
        pass.fillHoles()
        val record = ctx.stageRecord(engine, version, inputHash)
        ctx.sem.saveWords(ctx.episodeId, pass.words(), record)
        ctx.sem.saveArtifact(ctx.episodeId, CONTENT_KEY, key, record)
    }

    /**
     * The fast pass over the start of an episode, before the rest is there: [focus] recognised fast, growing while an
     * early ad runs to its edge, each step followed by an early ad pass. The windows are stored as this stage's
     * chunks, so ASR doesn't recognise them again. Only whole windows of the full episode are kept unless [audio] is
     * [whole]: a window cut by the end of [audio] would miss words. False when there is nothing to do (a publisher
     * transcript, no recognizer, no early pass).
     * - S3-01j (HEAD): [audio] is the head, cut; [focus] its first [AdRegions.EDGE_MS].
     * - S5-27b (look-ahead, ADR-023): [audio] is a stream's cached start; [focus] what came in since the last step.
     *   Windows recognised before aren't recognised again; the window the start ends in waits for more of the file.
     */
    suspend fun ahead(ctx: StageContext, audio: PcmSource, focus: TimeRange, whole: Boolean = false): Boolean {
        val lang = language(ctx)
        val pass = early
        if (pass == null || ctx.transcriptSource()?.needsAsr == false || engineId(lang) == null) return false
        val windows = AsrWindows.plan(audio.durationMs, null).filter { whole || it.readUntilMs < audio.durationMs }
        val recognition = Pass(ctx, audio, windows, emptyList(), lang, ctx::progress, of = id).load()
        adsFirst(listOf(focus), audio.durationMs, recognition) { ranges ->
            recognition.recognize(recognition.open().filter { w -> ranges.any { it.overlaps(w.span) } }, fast = true)
            pass.run(ctx, recognition.words())
        }
        return true
    }

    /**
     * The windows of one run: those [ctx] already has as chunks of [of] (ASR's own, also when HEAD runs) are done;
     * [recognize] does others in sessions and stores each as it finishes.
     */
    private inner class Pass(
        private val ctx: StageContext,
        private val audio: PcmSource,
        private val windows: List<AsrWindows.Window>,
        private val langs: List<LangWindow>,
        private val episodeLang: LanguageTag?,
        private val report: (Float) -> Unit,
        private val of: StageId = ctx.stage,
    ) {
        private val silentRuns = SilentRuns(audio)
        private lateinit var suspect: Set<Int>
        val done = mutableMapOf<Int, List<Word>>()

        suspend fun load(): Pass {
            val stored = ctx.doneChunks(of)
            suspect = stored.filterValues { it == SUSPECT }.keys
            val decoded = stored.filterValues { it != SUSPECT }.mapValues { WordCodec.decode(it.value) }
            done += decoded - silentRuns.find(windows, decoded)
            return this
        }

        fun open() = windows.filter { it.idx !in done }

        fun anyOpen(range: TimeRange) = windows.any { it.idx !in done && it.span.overlaps(range) }

        suspend fun recognize(list: List<AsrWindows.Window>, fast: Boolean) =
            AsrWindows.sessions(list, SESSION_WINDOWS).forEach {
                ctx.checkpoint()
                val opts = options(it, if (fast) adQuality() else quality())
                session(ctx, audio, it, opts, silentRuns, suspect) { win, words -> keep(win, words) }
            }

        /**
         * S5-51: the windows with [Holes] in their words once more, in sessions of their own; more words win. The
         * recognizer restarts at least every minute, skips audio while it does, and now and then returns nothing for
         * such a stretch, all without an error.
         */
        suspend fun fillHoles() {
            val again = Holes.windows(windows, done, audio)
            AsrWindows.sessions(again, SESSION_WINDOWS).forEach { session ->
                ctx.checkpoint()
                recognize(audio, session, options(session, quality())) { win, words ->
                    if (words.size > done[win.idx].orEmpty().size) keep(win, words)
                    ctx.checkpoint()
                }
            }
        }

        private fun options(session: List<AsrWindows.Window>, quality: AsrQuality) = AsrOptions(
            language = LangWindow.dominant(langs, session.first().own) ?: episodeLang,
            resumeFromMs = session.first().feedFromMs,
            quality = quality,
        )

        private suspend fun keep(win: AsrWindows.Window, words: List<Word>) {
            ctx.saveChunk(win.idx, WordCodec.encode(words), of)
            done[win.idx] = words
            report(done.size.toFloat() / windows.size)
        }

        /**
         * S5-44: while the sound analysis still looks for likely ads, the recognizer works on what is decoded already
         * (HEAD's ten minutes), in short sessions, so the ads are next as soon as they are known. The windows are the
         * full episode's own, stored as chunks like any other.
         */
        suspend fun untilAdsAreKnown() {
            for (session in open().chunked(SHORT_SESSION)) {
                if (ADS_FIRST.all(ctx.others::isSettled)) return
                recognize(session, fast = false)
            }
            ADS_FIRST.forEach { ctx.others.await(it) }
        }

        fun words() = semWords(windows, done, langs, episodeLang)
    }

    /**
     * S3-01h, ADR-019: the likely ad regions before the rest, each followed by an early ad pass ([listen] recognises
     * the windows of some ranges and returns the ads found so far). Remembered spots go first (they need no words),
     * then the episode's head (pre-rolls play first), then the other regions, then up to [GROW_ROUNDS] rounds of
     * [AdRegions.grow] while early ads reach a region's edge.
     */
    private suspend fun adsFirst(
        regions: List<TimeRange>,
        durationMs: Long,
        pass: Pass,
        listen: suspend (List<TimeRange>) -> List<AdSegment>,
    ) {
        val covered = mutableListOf<TimeRange>()
        suspend fun cover(ranges: List<TimeRange>): List<AdSegment> {
            covered += ranges
            return listen(ranges)
        }
        val head = regions.filter { it.startMs == 0L }
        var ads = listen(emptyList()) // remembered spots
        if (head.isNotEmpty()) ads = cover(head)
        val rest = regions - head.toSet()
        if (rest.isNotEmpty()) ads = cover(rest)
        repeat(GROW_ROUNDS) {
            val grow = AdRegions.grow(ads, covered, durationMs).filter(pass::anyOpen)
            if (grow.isEmpty()) return
            ads = cover(grow)
        }
    }

    /**
     * One recognizer session; [keep] stores a window's words. Windows without words wait until a later one has
     * words: a recognizer that dies quietly returns nothing for the rest of its session, and that must not count as
     * "no speech".
     */
    @Suppress("LongParameterList") // the session's audio, windows and language, and the silence check's state
    private suspend fun session(
        ctx: StageContext,
        audio: PcmSource,
        session: List<AsrWindows.Window>,
        opts: AsrOptions,
        silentRuns: SilentRuns,
        suspect: Set<Int>,
        keep: suspend (AsrWindows.Window, List<Word>) -> Unit,
    ) {
        val empty = mutableListOf<AsrWindows.Window>()
        recognize(audio, session, opts) { win, words ->
            if (words.isEmpty()) {
                empty += win
            } else {
                empty.forEach { keep(it, emptyList()) }
                empty.clear()
                keep(win, words)
            }
            ctx.checkpoint()
        }
        if (silentRuns.failed(empty, suspect)) {
            empty.forEach { ctx.saveChunk(it.idx, SUSPECT) }
            throw PipelinePaused(SILENT)
        }
        empty.forEach { keep(it, emptyList()) }
    }

    /** The windows' words so far, in time order, each with its window's language. */
    private fun semWords(
        windows: List<AsrWindows.Window>,
        done: Map<Int, List<Word>>,
        langs: List<LangWindow>,
        episodeLang: LanguageTag?,
    ): List<SemWord> = AsrWindows.merge(windows.map { done[it.idx].orEmpty() }).map { w ->
        val lang = LangWindow.dominant(langs, TimeRange(w.startMs, maxOf(w.startMs + 1, w.endMs))) ?: episodeLang
        SemWord(w.text, w.startMs, w.endMs, w.conf, lang = lang?.value)
    }

    /**
     * What the words depend on (S2-04j): the audio, the language, the recognizer, this stage's version and the
     * speech regions. The input hash also covers upstream records that don't change the words: SOURCE hashes the
     * episode's duration, which the player corrects on first play (Kettle 23993, 2026-12-07: feed 3463 s, file
     * 3772 s), and that re-ran an hour of finished recognition.
     */
    private suspend fun contentKey(ctx: StageContext, lang: LanguageTag?, engine: String): String {
        val audio = pcm.fingerprint(ctx.episodeId) ?: throw PipelinePaused(DecodeStage.NO_AUDIO)
        val speech = ctx.sem.artifact(ctx.episodeId, VadStage.KEY)?.let(Hashing::fnv1a64Hex) ?: "none"
        return "v$version;audio=$audio;lang=$lang;asr=$engine;speech=$speech"
    }

    /** The words stored by this stage were made from the same content: only the record is renewed. */
    private suspend fun unchanged(ctx: StageContext, key: String, engine: String): Boolean =
        ctx.record(id)?.modelId == engine && ctx.sem.artifact(ctx.episodeId, CONTENT_KEY) == key &&
            ctx.sem.load(ctx.episodeId).words.isNotEmpty()

    /**
     * One recognizer session over [session] (consecutive windows): fed from the first window's left overlap to the
     * last one's right overlap; [onWindow] gets each window's owned words once the words have passed its right
     * overlap (or the session ended).
     */
    private suspend fun recognize(
        audio: PcmSource,
        session: List<AsrWindows.Window>,
        opts: AsrOptions,
        onWindow: suspend (AsrWindows.Window, List<Word>) -> Unit,
    ) {
        val heard = mutableListOf<Word>()
        var next = 0

        /** Hands over the windows the words have passed; false once all are. */
        suspend fun closeBefore(t: Long): Boolean {
            while (next < session.size && session[next].readUntilMs <= t) {
                onWindow(session[next], AsrWindows.owned(heard, session[next]))
                next++
            }
            return next < session.size
        }
        val end = session.last().readUntilMs
        try {
            timed(PART_LISTEN) { transcribe(audio, opts, end, heard) { closeBefore(it) } }
        } catch (e: NoProviderException) {
            // The recognizer failed mid-session (ML Kit reports errors as BUSY): finished windows are saved, the
            // run picks up from the next one later instead of failing the episode.
            if (e.attempts.any { it.reason == AiUnavailableException.Reason.BUSY }) throw PipelinePaused(BUSY)
            throw e
        }
        closeBefore(Long.MAX_VALUE)
    }

    private suspend fun transcribe(
        audio: PcmSource,
        opts: AsrOptions,
        end: Long,
        heard: MutableList<Word>,
        passed: suspend (Long) -> Boolean,
    ) {
        router.transcribe(PcmUntil(audio, end), opts)
            .transformWhile { seg: AsrSegment ->
                emit(Unit)
                if (!seg.isFinal) return@transformWhile true
                heard += seg.words
                seg.words.maxOfOrNull { it.startMs }?.let { passed(it) } ?: true
            }
            .collect()
    }

    private suspend fun engineId(lang: LanguageTag?): String? = try {
        router.asr(lang).id
    } catch (_: NoProviderException) {
        null
    }

    /** LANGID's majority when it ran, else the feed's language. */
    private suspend fun language(ctx: StageContext): LanguageTag? = episodeLanguage(
        LangWindow.decode(ctx.sem.artifact(ctx.episodeId, LangIdStage.KEY)),
        publisher?.load(ctx.episodeId)?.language,
    )

    companion object {
        /** Artifact: [contentKey] of the stored words. */
        const val CONTENT_KEY = "asr:content"

        /** At most this many extensions of the ad regions ([AdRegions.grow]): 5 minutes either way. */
        const val GROW_ROUNDS = 5

        /** Ten minutes of audio per recognizer session. */
        const val SESSION_WINDOWS = 20
        const val BUSY = "recognizer busy"

        /** Windows per session while the likely ads aren't known yet: 2.5 min of audio, about 20 s of work. */
        private const val SHORT_SESSION = 5

        /** The stages that find the likely ad regions. */
        private val ADS_FIRST = listOf(StageId.ACOUSTIC, StageId.SPOTS)
        const val SILENT = "recognizer returned nothing for audible audio"

        /** Chunk payload of a window that came back empty once although audible: recognised again once. */
        internal const val SUSPECT = "suspect"
    }
}

/**
 * Tells a recognizer that died quietly from audio without speech (2026-12-07: two concurrent ML Kit sessions
 * returned no words for 10 minutes each, with no error). A run of [MIN_RUN] or more consecutive windows without
 * words whose audio is above [MIN_RMS] is a failure, unless those windows already came back empty once before
 * (then it is music or noise, and accepted).
 */
internal class SilentRuns(private val audio: PcmSource) {
    /** Windows of [stored] (an earlier run's chunks) that lie in a failed run: recognised again. */
    suspend fun find(windows: List<AsrWindows.Window>, stored: Map<Int, List<Word>>): Set<Int> {
        val runs = mutableListOf<MutableList<AsrWindows.Window>>()
        var last: Int? = null
        windows.filter { stored[it.idx]?.isEmpty() == true }.forEach { w ->
            if (last == w.idx - 1) runs.last() += w else runs += mutableListOf(w)
            last = w.idx
        }
        return runs.filter { failed(it, emptySet()) }.flatten().map { it.idx }.toSet()
    }

    /** True when [empty] (consecutive windows without words) can't be "no speech". */
    suspend fun failed(empty: List<AsrWindows.Window>, suspect: Set<Int>): Boolean =
        empty.size >= MIN_RUN && empty.any { it.idx !in suspect } && empty.count { audible(it) } >= MIN_RUN

    private suspend fun audible(w: AsrWindows.Window) = audio.audible(w.own)

    companion object {
        const val MIN_RUN = 3
    }
}

/** −45 dBFS RMS: quieter than any speech a podcast keeps. */
private const val MIN_RMS = 0.0056

private suspend fun PcmSource.audible(range: TimeRange): Boolean {
    val x = read(range)
    if (x.isEmpty()) return false
    var sum = 0.0
    for (v in x) sum += v.toDouble() * v
    return sqrt(sum / x.size) > MIN_RMS
}

/**
 * Where words may be missing (S5-51): no word for [MIN_MS] or longer although the audio isn't silent. That may as
 * well be music, so the windows there are worth one more look and no more than that.
 */
internal object Holes {
    /** People rarely pause that long; ML Kit's restarts skip 3 to 7 s (Pixel 10 Pro, German, fed at 12 ×). */
    const val MIN_MS = 4_000L

    /** Longer ones are music or a recognizer that died ([SilentRuns]); one lost stretch is a minute at most. */
    const val MAX_MS = 70_000L

    /** Windows recognised again at most, those with the longest holes first: an hour of jingles isn't worth more. */
    const val MAX_WINDOWS = 20

    /** Those of [windows] with a hole in the words [done] has, in time order. */
    suspend fun windows(
        windows: List<AsrWindows.Window>,
        done: Map<Int, List<Word>>,
        audio: PcmSource,
    ): List<AsrWindows.Window> {
        val holes = find(AsrWindows.merge(windows.map { done[it.idx].orEmpty() }), audio.durationMs)
            .filter { audio.audible(it) }
        return holes.sortedByDescending { it.endMs - it.startMs }
            .flatMap { hole -> windows.filter { it.own.overlaps(hole) } }
            .distinct().take(MAX_WINDOWS).sortedBy { it.idx }
    }

    /** The stretches without a word. A word's own end isn't used: ML Kit gives starts, so it lasts to the next one. */
    fun find(words: List<Word>, durationMs: Long): List<TimeRange> {
        val marks = listOf(0L) + words.map { it.startMs + minOf(it.endMs - it.startMs, WORD_MS) }
        val starts = words.map { it.startMs } + durationMs
        return marks.zip(starts).filter { (from, to) ->
            to - from in MIN_MS..MAX_MS
        }.map { TimeRange(it.first, it.second) }
    }

    /** A spoken word is over after this. */
    private const val WORD_MS = 1_000L
}

/** LANGID's majority when it ran, else the feed's declared language (SYNC and ASR agree on it). */
internal fun episodeLanguage(windows: List<LangWindow>, feed: String?): LanguageTag? =
    windows.groupBy { it.lang }.maxByOrNull { it.value.size }?.key
        ?: feed?.let { runCatching { LanguageTag.of(it) }.getOrNull() }

/** [source] up to [endMs], on the same timeline: a recognizer fed from it stops there; also the head (S3-01j). */
class PcmUntil(private val source: PcmSource, endMs: Long) : PcmSource {
    override val sampleRate: Int get() = source.sampleRate
    override val durationMs: Long = minOf(endMs, source.durationMs)

    override suspend fun read(range: TimeRange): FloatArray {
        val start = range.startMs.coerceAtMost(durationMs)
        return source.read(TimeRange(start, range.endMs.coerceIn(start, durationMs)))
    }
}

/**
 * Stage 5: word timestamps. Needed only when the words came with coarse times (publisher cues spread by
 * characters); ASR engines deliver word times per contract (ADR-004), so their output is kept as is.
 */
class AlignStage(private val router: CapabilityRouter, private val pcm: PcmStore) : PipelineStage {
    override val id = StageId.ALIGN
    override val version = 1

    override suspend fun inputHash(ctx: StageContext) =
        ctx.upstreamHash(StageId.SOURCE, StageId.SYNC, StageId.ASR, StageId.LANGID)

    override suspend fun run(ctx: StageContext, inputHash: String) {
        if (ctx.transcriptSource() != TranscriptSource.PUBLISHER_COARSE) {
            ctx.skip(version, inputHash, "timed")
            return
        }
        val words = ctx.sem.load(ctx.episodeId).words
        val langs = LangWindow.decode(ctx.sem.artifact(ctx.episodeId, LangIdStage.KEY))
        val lang = langs.groupBy { it.lang }.maxByOrNull { it.value.size }?.key ?: LanguageTag.of("und")
        val aligner = router.aligner(lang)
        val groups = words.chunked(ALIGN_GROUP_WORDS)
        val aligned = groups.flatMapIndexed { n, group ->
            ctx.checkpoint()
            val result = aligner.align(
                pcm.open(ctx.episodeId),
                listOf(
                    AsrSegment(
                        group.map {
                            it.toWord()
                        },
                        lang,
                        isFinal = true,
                    ),
                ),
            )
            ctx.progress((n + 1f) / groups.size)
            // Aligners must keep the tokens; if one doesn't, keep the coarse times for that group.
            if (result.size ==
                group.size
            ) {
                group.zip(result) { w, a -> w.copy(startMs = a.startMs, endMs = a.endMs) }
            } else {
                group
            }
        }
        ctx.sem.saveWords(ctx.episodeId, aligned, ctx.stageRecord(aligner.id, version, inputHash))
    }

    private fun SemWord.toWord() = Word(text, startMs, endMs, conf)

    companion object {
        /** About a minute of speech per call. */
        const val ALIGN_GROUP_WORDS = 150
    }
}

/** Payload format of the ASR stage's per-window checkpoints (`sem_chunk`); also read by [PreliminaryTranscript]. */
object WordCodec {
    fun encode(words: List<Word>): String = JsonArray(
        words.map {
            JsonArray(
                listOf(
                    JsonPrimitive(it.text),
                    JsonPrimitive(it.startMs),
                    JsonPrimitive(it.endMs),
                    JsonPrimitive(it.conf),
                ),
            )
        },
    ).toString()

    fun decode(text: String): List<Word> = Json.parseToJsonElement(text).jsonArray.map { e ->
        val (t, start, end, conf) = e.jsonArray
        Word(t.jsonPrimitive.content, start.jsonPrimitive.long, end.jsonPrimitive.long, conf.jsonPrimitive.float)
    }
}
