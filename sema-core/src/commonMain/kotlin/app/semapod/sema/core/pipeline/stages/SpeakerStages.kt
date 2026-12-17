/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.core.pipeline.stages

import app.semapod.ai.api.CapabilityRouter
import app.semapod.ai.api.DiarizationOptions
import app.semapod.ai.api.DiarizerPieces
import app.semapod.ai.api.NoProviderException
import app.semapod.ai.api.RegionKind
import app.semapod.ai.api.SpeakerId
import app.semapod.ai.api.SpeakerTurn
import app.semapod.ai.api.TimeRange
import app.semapod.sema.core.pipeline.Hashing
import app.semapod.sema.core.pipeline.PipelinePaused
import app.semapod.sema.core.pipeline.PipelineStage
import app.semapod.sema.core.pipeline.StageContext
import app.semapod.sema.core.pipeline.StageId
import app.semapod.sema.core.publisher.SpeakerLabel
import app.semapod.sema.core.sem.SemSpeaker
import app.semapod.sema.core.sem.SemWord
import app.semapod.sema.core.sem.StageRecord
import app.semapod.sema.core.sem.Utterance
import app.semapod.sema.core.sem.Vector
import app.semapod.sema.core.speakers.VoiceStore
import app.semapod.sema.core.text.Scripts
import app.semapod.sema.core.tuning.AnalysisTuning
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.float
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long

/** Turns + voice embeddings from stage 6, as stored in the `diarize` artifact. */
data class Diarization(val turns: List<SpeakerTurn>, val embeddings: Map<String, Vector>) {
    fun encode(): String = JsonObject(
        mapOf(
            "turns" to JsonArray(
                turns.map {
                    JsonArray(
                        listOf(
                            JsonPrimitive(it.range.startMs),
                            JsonPrimitive(it.range.endMs),
                            JsonPrimitive(it.speaker.value),
                            JsonPrimitive(it.conf),
                        ),
                    )
                },
            ),
            "embeddings" to
                JsonObject(embeddings.mapValues { (_, v) -> JsonArray(v.toFloatArray().map(::JsonPrimitive)) }),
        ),
    ).toString()

    companion object {
        fun decode(text: String?): Diarization {
            if (text == null) return Diarization(emptyList(), emptyMap())
            val o = Json.parseToJsonElement(text).jsonObject
            val turns = o.getValue("turns").jsonArray.map { e ->
                val (s, end, speaker, conf) = e.jsonArray
                SpeakerTurn(
                    TimeRange(s.jsonPrimitive.long, end.jsonPrimitive.long),
                    SpeakerId(speaker.jsonPrimitive.content),
                    conf.jsonPrimitive.float,
                )
            }
            val embeddings = o.getValue("embeddings").jsonObject.mapValues { (_, v) ->
                Vector.of(v.jsonArray.map { it.jsonPrimitive.float }.toFloatArray())
            }
            return Diarization(turns, embeddings)
        }
    }
}

/**
 * Stage 6: who speaks when, and each speaker's voice (S2-05; on the phone since S3-03a, ADR-024). Optional: [enabled]
 * is the listener's "recognise speakers" setting, part of the input, so switching it runs the stage again. Off, or
 * with no diarizer on this phone, it records no turns, and MERGE goes on without speakers. Speech regions come from
 * VAD when it ran; without them the diarizer hears the whole episode. The voices go to [voices] only: never into the
 * SEM, its database or its backups.
 */
class DiarizeStage(
    private val router: CapabilityRouter,
    private val pcm: PcmStore,
    private val voices: VoiceStore = VoiceStore.NONE,
    private val tuning: () -> AnalysisTuning = { AnalysisTuning.BALANCED },
    private val enabled: suspend () -> Boolean = { true },
) : PipelineStage {
    override val id = StageId.DIARIZE
    override val version = 4

    override suspend fun inputHash(ctx: StageContext): String {
        val on = if (enabled()) {
            "on;audio=" + (pcm.fingerprint(ctx.episodeId) ?: throw PipelinePaused(DecodeStage.NO_AUDIO))
        } else {
            "off"
        }
        return ctx.upstreamHash(StageId.DECODE, StageId.VAD, extra = on)
    }

    /** Off, every version records the same nothing (S5-60): a new version doesn't redo what depends on it. */
    override suspend fun keeps(ctx: StageContext, stored: StageRecord): Boolean =
        !enabled() && stored.modelId == OFF && stored.inputHash == inputHash(ctx)

    override suspend fun run(ctx: StageContext, inputHash: String) {
        val set = tuning()
        val why = when {
            !enabled() -> OFF
            set.trustNames && namedByPublisher(ctx.sem.load(ctx.episodeId).words) -> PUBLISHER
            else -> null
        }
        if (why != null) return nothing(ctx, inputHash, why)
        val speech = Regions.decode(ctx.sem.artifact(ctx.episodeId, VadStage.KEY)).filter {
            it.kind == RegionKind.SPEECH
        }
        val audio = pcm.open(ctx.episodeId)
        var providerId = ""
        val heard = try {
            router.withDiarizer { d ->
                providerId = d.id
                d.diarize(
                    audio,
                    speech,
                    DiarizationOptions(
                        stepMs = set.speakerStepMs,
                        threads = set.speakerThreads,
                        pieces = Pieces(ctx, inputHash),
                    ),
                )
            }
        } catch (e: NoProviderException) {
            return nothing(ctx, inputHash, NONE + (e.message?.let { ":$it" } ?: ""))
        }
        val result = PassingVoices.removed(heard)
        voices.save(ctx.episodeId, result.embeddings.mapKeys { it.key.value })
        val turns = Diarization(result.turns.sortedBy { it.range.startMs }, emptyMap())
        ctx.sem.saveArtifact(ctx.episodeId, KEY, turns.encode(), ctx.stageRecord(providerId, version, inputHash))
        voices.forgetPieces(ctx.episodeId)
    }

    /**
     * S5-42: finished pieces stay (encrypted) until the episode is done, so an interrupted run loses one piece at
     * most. A piece can't be interrupted, so none is started that wouldn't end within the run's time.
     */
    private inner class Pieces(private val ctx: StageContext, private val inputHash: String) : DiarizerPieces {
        private var pieceMs = PIECE_MS
        private var startedMs = 0L

        override suspend fun load(key: String) = voices.loadPiece(ctx.episodeId, name(key))

        override suspend fun save(key: String, piece: ByteArray) {
            voices.savePiece(ctx.episodeId, name(key), piece)
            pieceMs = ctx.nowMs() - startedMs
        }

        override suspend fun next(done: Int, count: Int) {
            ctx.checkpoint(pieceMs)
            ctx.progress(done.toFloat() / count)
            startedMs = ctx.nowMs()
        }

        private fun name(key: String) = Hashing.fnv1a64Hex("$inputHash;$key")
    }

    private suspend fun nothing(ctx: StageContext, inputHash: String, why: String) {
        voices.forget(ctx.episodeId)
        val empty = Diarization(emptyList(), emptyMap()).encode()
        ctx.sem.saveArtifact(ctx.episodeId, KEY, empty, ctx.stageRecord(why.take(MAX_WHY), version, inputHash))
    }

    companion object {
        const val KEY = "diarize"

        /** Model ids of a run without turns: the setting is off, no diarizer runs on this phone, or [PUBLISHER]. */
        const val OFF = "off"
        const val NONE = "none"

        /** The publisher's transcript names the speakers, and the setting trusts it (S5-45). */
        const val PUBLISHER = "publisher"

        /** Share of the words that must carry a name. */
        private const val NAMED_SHARE = 0.9

        /** At least two people by name; "Speaker 1" isn't one. */
        internal fun namedByPublisher(words: List<SemWord>): Boolean {
            val names = words.mapNotNull { w -> w.sourceSpeaker?.takeIf { n -> n.none(Char::isDigit) } }
            return names.distinct().size > 1 && names.size >= words.size * NAMED_SHARE
        }
        private const val MAX_WHY = 80

        /** At most this on the Pixel 10 Pro for 10 min of audio (ADR-024); then the last piece's time counts. */
        private const val PIECE_MS = 180_000L
    }
}

/** Stage 7: words × turns → speaker per word, utterances, speakers (one transaction, `saveMerged`). */
class MergeStage : PipelineStage {
    override val id = StageId.MERGE
    override val version = 2

    /** Version 1 differs only in numbered publisher labels, which NAMES and the screens leave out (S5-60). */
    override suspend fun keeps(ctx: StageContext, stored: StageRecord): Boolean =
        stored.stageVersion == 1 && stored.inputHash == inputHash(ctx)

    override suspend fun inputHash(ctx: StageContext) =
        ctx.upstreamHash(StageId.SOURCE, StageId.SYNC, StageId.ASR, StageId.ALIGN, StageId.DIARIZE)

    override suspend fun run(ctx: StageContext, inputHash: String) {
        val diarization = Diarization.decode(ctx.sem.artifact(ctx.episodeId, DiarizeStage.KEY))
        val words = SpeakerMerge.assign(ctx.sem.load(ctx.episodeId).words, diarization.turns)
        val utterances = SpeakerMerge.utterances(words)
        val speakers = SpeakerMerge.speakers(words, diarization, utterances)
        ctx.sem.saveMerged(ctx.episodeId, words, utterances, speakers, ctx.stageRecord("merge", version, inputHash))
    }
}

/**
 * The merge rules (PLAN S2-05), as pure functions.
 *
 * - **Speaker per word:** the turn overlapping the word the most. Overlapping speech gives ties; a tie keeps the
 *   previous word's speaker, because a flip on an ambiguous word is more often wrong than right. Attributing words
 *   *inside* overlapped speech needs word-level voice embeddings (S3-03). A word in no turn takes the nearest turn
 *   within [NEAREST_TURN_MS], else the previous word's speaker. With no diarization at all, words keep what they
 *   have (publisher labels `pub:<name>`) or get [UNKNOWN].
 * - **Utterances:** a new one at each speaker change, after a pause over [MAX_PAUSE_MS], or past [MAX_UTTERANCE_MS],
 *   so snippets, search hits and chapter boundaries stay fine-grained.
 * - **Speakers:** diarized speakers with their embedding and talk time (the union of their turns, so overlap
 *   counts for both); a publisher name becomes the label when ≥ [LABEL_SHARE] of the speaker's words carry it.
 */
object SpeakerMerge {
    const val UNKNOWN = "?"
    const val NEAREST_TURN_MS = 1_000L
    const val MAX_PAUSE_MS = 1_500L
    const val MAX_UTTERANCE_MS = 30_000L
    const val LABEL_SHARE = 0.6
    const val LABEL_MIN_WORDS = 5
    private const val PUBLISHER_PREFIX = "pub:"

    fun assign(words: List<SemWord>, turns: List<SpeakerTurn>): List<SemWord> {
        if (turns.isEmpty()) return words.map { if (it.speakerId == null) it.copy(speakerId = UNKNOWN) else it }
        var previous: String? = null
        return words.map { w ->
            val speaker = bestTurn(w, turns, previous) ?: previous ?: UNKNOWN
            previous = speaker
            w.copy(speakerId = speaker)
        }
    }

    private fun bestTurn(w: SemWord, turns: List<SpeakerTurn>, previous: String?): String? {
        val end = maxOf(w.endMs, w.startMs + 1)
        val overlaps = turns.map { it to (minOf(end, it.range.endMs) - maxOf(w.startMs, it.range.startMs)) }.filter {
            it.second >
                0
        }
        if (overlaps.isNotEmpty()) {
            val best = overlaps.maxOf { it.second }
            val tied = overlaps.filter { it.second == best }.map { it.first.speaker.value }.distinct()
            return if (previous != null && previous in tied) previous else tied.first()
        }
        val nearest = turns.minBy { distance(w, it.range) }
        return nearest.speaker.value.takeIf { distance(w, nearest.range) <= NEAREST_TURN_MS }
    }

    private fun distance(w: SemWord, r: TimeRange): Long = when {
        w.endMs <= r.startMs -> r.startMs - w.endMs
        w.startMs >= r.endMs -> w.startMs - r.endMs
        else -> 0
    }

    fun utterances(words: List<SemWord>): List<Utterance> {
        val out = mutableListOf<Utterance>()
        var first = 0
        for (i in words.indices) {
            val next = words.getOrNull(i + 1)
            val boundary = next == null ||
                next.speakerId != words[first].speakerId ||
                next.startMs - words[i].endMs > MAX_PAUSE_MS ||
                next.endMs - words[first].startMs > MAX_UTTERANCE_MS
            if (boundary) {
                val span = words.subList(first, i + 1)
                out += Utterance(
                    speakerId = span[0].speakerId ?: UNKNOWN,
                    startMs = span[0].startMs,
                    endMs = span.last().endMs,
                    text = Scripts.join(span.map { it.text }),
                    firstWord = first,
                    lastWord = i,
                )
                first = i + 1
            }
        }
        return out
    }

    fun speakers(words: List<SemWord>, diarization: Diarization, utterances: List<Utterance>): List<SemSpeaker> {
        val ids = (diarization.turns.map { it.speaker.value } + utterances.map { it.speakerId }).distinct()
        return ids.map { id ->
            val turnsOf = diarization.turns.filter { it.speaker.value == id }.map { it.range }
            val talk = if (turnsOf.isNotEmpty()) {
                unionMs(turnsOf)
            } else {
                utterances.filter { it.speakerId == id }.sumOf {
                    it.endMs -
                        it.startMs
                }
            }
            SemSpeaker(
                id = id,
                embedding = diarization.embeddings[id],
                label = label(id, words),
                talkTimeMs = talk,
            )
        }
    }

    /** Publisher name for speaker [id]: the [SemWord.sourceSpeaker] most of its words carry. "Speaker 0" is none. */
    fun label(id: String, words: List<SemWord>): String? {
        if (id.startsWith(PUBLISHER_PREFIX)) {
            return id.removePrefix(PUBLISHER_PREFIX).takeUnless(SpeakerLabel::isNumbered)
        }
        val names = words.filter { it.speakerId == id }.mapNotNull { it.sourceSpeaker }
            .filterNot(SpeakerLabel::isNumbered)
        val top = names.groupingBy { it }.eachCount().maxByOrNull { it.value }
        return top?.key?.takeIf { names.size >= LABEL_MIN_WORDS && top.value >= names.size * LABEL_SHARE }
    }

    /** Total time covered by [ranges], overlaps counted once. */
    fun unionMs(ranges: List<TimeRange>): Long {
        var total = 0L
        var curStart = -1L
        var curEnd = -1L
        ranges.sortedBy { it.startMs }.forEach { r ->
            if (r.startMs > curEnd) {
                if (curEnd > curStart) total += curEnd - curStart
                curStart = r.startMs
                curEnd = r.endMs
            } else {
                curEnd = maxOf(curEnd, r.endMs)
            }
        }
        if (curEnd > curStart) total += curEnd - curStart
        return total
    }
}
