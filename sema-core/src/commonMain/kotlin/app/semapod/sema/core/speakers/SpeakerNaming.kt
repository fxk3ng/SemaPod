/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.core.speakers

import app.semapod.ai.api.LanguageTag
import app.semapod.sema.core.people.EpisodeCast
import app.semapod.sema.core.people.PersonNames
import app.semapod.sema.core.people.PersonRole
import app.semapod.sema.core.sem.SemSpeaker
import app.semapod.sema.core.sem.Utterance
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.floatOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** Who a diarized speaker is, why ([source]: "publisher", "introduction", "voice", "addressed", "opening"…). */
data class SpeakerName(val name: String, val role: PersonRole?, val source: String, val score: Float) {
    /** Sure enough to teach the show's [VoiceBook] this voice. */
    val sure: Boolean get() = score >= SpeakerNaming.SURE

    /** The listener said so (S3-03d). */
    val byListener: Boolean get() = source == SpeakerNaming.LISTENER
}

/** What [SpeakerNaming] reads of one episode. [publisher] are labels from the publisher's transcript. */
class NamingInput(
    val speakers: List<SemSpeaker>,
    val utterances: List<Utterance>,
    val cast: EpisodeCast,
    val voices: Map<String, FloatArray> = emptyMap(),
    val book: VoiceBook = VoiceBook(),
    val show: String? = null,
    val publisher: Map<String, String> = emptyMap(),
    /** The listener's names ([SpeakerChoices.resolve]); null leaves that speaker unnamed. */
    val chosen: Map<String, String?> = emptyMap(),
    /** What the episode is spoken in: how people introduce themselves there (S5-47). */
    val language: LanguageTag? = null,
)

/**
 * S3-03c (ADR-024 §6): names the episode's speakers from evidence, each piece a weighted vote for a speaker being a
 * person:
 * - the publisher's transcript labels the speaker (1.0);
 * - the speaker introduces themself: "ich bin …", "mein Name ist …", "I'm …"; "hier ist …", "this is …" only at
 *   the start of what they say (0.9);
 * - the show's voice book knows the voice: cosine ≥ [VOICE_MIN] and ahead of the next person by [VOICE_MARGIN]
 *   (0.5 at the threshold, 1.0 from [VOICE_SURE]);
 * - the others address them: a name at the end of the turn before theirs, or at the start of the turn after (0.2
 *   each, up to 0.6); saying a name twice outside an introduction counts against being that person;
 * - the opening: who welcomes the listeners in the first minutes is a host (0.5 with one host in the cast, 0.25 each
 *   with several) and no guest; if they also name the only guest and there are two main speakers, the other one is
 *   that guest (0.6, S5-59: a show of two hosts of whom one asks the questions).
 *
 * Then one name per speaker and one speaker per name, highest score first, from [MIN_SCORE]; a name two speakers
 * score nearly the same for ([TIE]) stays unassigned. A speaker under [MIN_TALK_MS] gets no name but the publisher's.
 * Last, when exactly one main speaker and one person of the cast are left and the cast has as many people as the
 * episode has main speakers, they belong together. No evidence, no name: a wrong name is worse than "Speaker 2".
 */
object SpeakerNaming {
    const val SURE = 0.85f
    const val MIN_SCORE = 0.5f
    const val VOICE_MIN = 0.6f
    const val VOICE_SURE = 0.85f
    const val VOICE_MARGIN = 0.08f
    const val TIE = 0.15f
    const val MIN_TALK_MS = 8_000L
    const val MIN_VOICE_MS = 20_000L

    /** Only what the listener chose. One person may be two speakers here: the diarizer split their voice. */
    fun chosen(input: NamingInput): Map<String, SpeakerName> = input.chosen.entries
        .filter { (id, _) -> input.speakers.any { it.id == id } }
        .mapNotNull { (id, name) -> name?.let { id to SpeakerName(it, input.cast.roleOf(it), LISTENER, 1f) } }.toMap()

    fun name(input: NamingInput): Map<String, SpeakerName> {
        val names = input.cast.hosts + input.cast.guests + input.book.people.map { it.name }
        val spotter = NameSpotter(names, input.show)
        val votes = Votes(spotter.display)
        input.publisher.forEach { (id, label) -> votes.add(id, label, "publisher", 1f) }
        val talking = input.speakers.filter { it.talkTimeMs >= MIN_TALK_MS }.map { it.id }.toSet()
        NamingEvidence(input, spotter, votes, talking).collect()
        val named = assign(votes, input)
        return named.mapValues { (_, n) -> n.copy(role = input.cast.roleOf(n.name)) }
    }

    private fun assign(votes: Votes, input: NamingInput): Map<String, SpeakerName> {
        val out = LinkedHashMap(chosen(input))
        val taken = out.values.map { PersonNames.key(it.name) }.toMutableSet()
        val blocked = mutableSetOf<String>()
        val totals = votes.totals().filter { it.speaker !in input.chosen }
        for (v in totals.filter { it.score >= MIN_SCORE }) {
            if (v.speaker in out || v.key in taken || v.key in blocked) continue
            val rival = totals.any {
                it.key == v.key && it.speaker != v.speaker && it.speaker !in out && it.score >= v.score - TIE
            }
            if (rival && v.source != "publisher") {
                blocked += v.key
            } else {
                out[v.speaker] = SpeakerName(votes.display(v.key), null, v.source, v.score)
                taken += v.key
            }
        }
        rest(input, out, taken)
        return out
    }

    /** One main speaker and one person of the cast left, and the cast is as large as the main speakers: a pair. */
    private fun rest(input: NamingInput, out: MutableMap<String, SpeakerName>, taken: Set<String>) {
        val unnamable = input.chosen.filterValues { it == null }.keys
        val main = main(input.speakers) - unnamable
        val cast = (input.cast.hosts + input.cast.guests).distinctBy(PersonNames::key)
        val left = cast.filter { PersonNames.key(it) !in taken }
        val unnamed = main.filter { it !in out }
        if (cast.size == main.size && left.size == 1 && unnamed.size == 1) {
            out[unnamed.single()] = SpeakerName(left.single(), null, "the one left", REST)
        }
    }

    /** Who speaks for a tenth of the episode or more. */
    internal fun main(speakers: List<SemSpeaker>): List<String> {
        val total = speakers.sumOf { it.talkTimeMs }.coerceAtLeast(1)
        return speakers.filter { it.talkTimeMs * MAIN_SHARE >= total && it.talkTimeMs >= MIN_TALK_MS }.map { it.id }
    }

    private const val MAIN_SHARE = 10
    private const val REST = 0.55f

    /** The `names` artifact: speaker id → name, role, source, score. */
    fun encode(names: Map<String, SpeakerName>): String = JsonObject(
        names.mapValues { (_, n) ->
            JsonObject(
                listOfNotNull(
                    "name" to JsonPrimitive(n.name),
                    n.role?.let { "role" to JsonPrimitive(it.name) },
                    "source" to JsonPrimitive(n.source),
                    "score" to JsonPrimitive(n.score),
                ).toMap(),
            )
        },
    ).toString()

    fun decode(text: String?): Map<String, SpeakerName> = text?.let {
        runCatching {
            Json.parseToJsonElement(it).jsonObject.mapValues { (_, v) ->
                val o = v.jsonObject
                SpeakerName(
                    o.getValue("name").jsonPrimitive.content,
                    o["role"]?.jsonPrimitive?.content?.let { r -> PersonRole.entries.firstOrNull { e -> e.name == r } },
                    o["source"]?.jsonPrimitive?.content.orEmpty(),
                    o["score"]?.jsonPrimitive?.floatOrNull ?: 0f,
                )
            }
        }.getOrNull()
    }.orEmpty()

    const val KEY = "names"
    const val LISTENER = "listener"
}

/** Votes per speaker and person key, with the source of the strongest. */
internal class Votes(private val names: Map<String, String>) {
    private val display = names.toMutableMap()
    private val votes = LinkedHashMap<Pair<String, String>, MutableList<Pair<String, Float>>>()

    data class Total(val speaker: String, val key: String, val score: Float, val source: String)

    fun add(speaker: String, name: String, source: String, weight: Float) {
        val key = PersonNames.key(name)
        display.putIfAbsent(key, name)
        votes.getOrPut(speaker to key) { mutableListOf() } += source to weight
    }

    fun display(key: String) = display[key] ?: key

    /** Per pair: the sum per source capped as the source allows, then over sources, capped at 1; best first. */
    fun totals(): List<Total> = votes.map { (pair, list) ->
        val bySource = list.groupBy({
            it.first
        }, { it.second }).mapValues { (s, w) -> w.sum().coerceIn(-AGAINST_CAP, cap(s)) }
        val best = bySource.maxBy { it.value }.key
        val sources = bySource.filterValues { it > 0f }.keys.sortedByDescending { bySource.getValue(it) }
        Total(
            pair.first,
            pair.second,
            bySource.values.sum().coerceIn(-1f, 1f),
            sources.joinToString("+").ifEmpty {
                best
            },
        )
    }.sortedByDescending { it.score }

    private fun cap(source: String) = if (source == "addressed") ADDRESSED_CAP else 1f

    private companion object {
        const val ADDRESSED_CAP = 0.6f
        const val AGAINST_CAP = 0.6f
    }
}
