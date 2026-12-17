/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.core.people

import app.semapod.ai.api.LanguageTag
import app.semapod.ai.api.NoProviderException
import app.semapod.sema.core.llm.LlmOutputException
import app.semapod.sema.core.llm.LlmRunner
import app.semapod.sema.core.pipeline.Hashing
import app.semapod.sema.core.pipeline.LlmPause
import app.semapod.sema.core.prompts.Prompts
import app.semapod.sema.core.sem.SemWord
import app.semapod.sema.core.text.TextLanguage
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * Who hosts an episode and who is a guest in it (S3-03b). Some shows rotate their hosts, sometimes two at once, and
 * list all of them at show level. Reads the title, the show notes and the feed only, not the transcript: one short
 * question to the on-device model, whose answer [CastEvidence] checks against the text. The model proposes; the
 * evidence decides, so a person the episode is about never becomes its guest. Without a model, [CastEvidence] alone.
 *
 * The episode page reads it too, for episodes without an analysis or with an older one (S5-53), so both say the same.
 */
class CastReader(
    private val llm: LlmRunner?,
    private val source: CastSource,
    /** Whether anything reads the cast (people, speaker naming); if not, the rules answer and the model rests. */
    private val ask: suspend () -> Boolean = { true },
) {
    /** What the answer depends on, for the stage's input hash. */
    suspend fun inputs(episodeId: Long): String {
        val feed = source.info(episodeId)?.let {
            Hashing.fnv1a64Hex(
                listOf(it.show, it.title, it.notes, it.author, it.episodePersons, it.podcastPersons).toString(),
            )
        }
        return "feed=$feed;llm=${llm != null && ask()};" + Prompts.versionKey(PROMPT_ID)
    }

    /**
     * Who the opening of [words] says presents the episode ([SpokenOpening]), spelled as the feed or the show's recent
     * casts have them: a spelling that changes there reads the cast again.
     */
    suspend fun spoken(episodeId: Long, words: List<SemWord>): List<String> {
        val info = source.info(episodeId)
        val heard = SpokenOpening.hosts(words, info?.show)
        if (info == null || heard.isEmpty()) return heard
        val m = CastMaterial(info, source.recent(info.podcastId, episodeId, RECENT))
        val published = m.listedHosts + m.listedGuests + m.candidates.map { it.name }
        return heard.map { SpokenOpening.spelled(it, published, m.recentHosts) }
    }

    /** [model] false: the rules alone, without waiting for a model; [spoken]: the opening's presenters. */
    suspend fun read(
        episodeId: Long,
        model: Boolean = true,
        spoken: List<String> = emptyList(),
        onModel: (String) -> Unit = {},
    ): EpisodeCast {
        val info = source.info(episodeId) ?: return EpisodeCast.NOBODY
        val material = CastMaterial(
            info,
            source.recent(info.podcastId, episodeId, RECENT),
            source.titles(info.podcastId, episodeId, TITLES),
            spoken,
        )
        return CastEvidence.decide(material, if (model) asked(info, material, onModel) else null)
    }

    /** Everyone the title, the notes and the feed may mean, with the feed's pictures and links. */
    suspend fun candidates(episodeId: Long): List<PersonCandidate> = source.info(episodeId)?.let {
        PeopleCandidates.of(it.title, it.notes, it.episodePersons, it.podcastPersons, it.author)
    }.orEmpty()

    /** The model's reading of the title and notes, names checked; null without a model or a usable answer. */
    @Suppress("SwallowedException") // no usable answer → the evidence alone
    private suspend fun asked(info: EpisodeInfo, m: CastMaterial, onModel: (String) -> Unit): CastAnswer? {
        if (llm == null || m.text.isBlank() || !ask()) return null
        val listed = (m.listedHosts.map { "$it (host)" } + m.listedGuests.map { "$it (guest)" }).joinToString("\n")
        val prompt = Prompts.get(PROMPT_ID, null).render(
            mapOf(
                "show" to info.show.orEmpty(),
                "author" to info.author.orEmpty(),
                "title" to info.title.orEmpty(),
                "notes" to m.notes.take(MAX_NOTES),
                "listed" to listed.ifEmpty { "(none)" },
                "recent" to m.regulars.joinToString(", ").ifEmpty { "(none)" },
            ),
        )
        val known = m.listedHosts + m.listedGuests + m.regulars + m.candidates.map { it.name }
        return try {
            llm.json(PROMPT_ID, prompt, SCHEMA, language(m), MAX_OUTPUT, onModel) { checked(it, known, m.text) }
        } catch (e: NoProviderException) {
            LlmPause.ifForNow(e) // the model is busy or the app in the background: ask again later (S2-14)
            null
        } catch (e: LlmOutputException) {
            null
        }
    }

    /** Names that are neither given nor in the title or notes are dropped (made up by the model). */
    private fun checked(answer: JsonElement, known: List<String>, text: String): CastAnswer {
        val o = answer.jsonObject
        fun names(k: String) = o[k]?.jsonArray.orEmpty()
            .mapNotNull { CastEvidence.resolve(it.jsonPrimitive.content, known, text) }
            .distinctBy(PersonNames::key).take(MAX_NAMES)
        return CastAnswer(names("hosts"), names("guests"), names("mentioned"))
    }

    /** The notes' language, for the router's choice of model; English when they don't tell. */
    private fun language(m: CastMaterial) = TextLanguage.of(m.text) ?: LanguageTag.of("en")

    companion object {
        const val PROMPT_ID = "episode-cast"
        const val RECENT = 10
        private const val TITLES = 30
        private const val MAX_NOTES = 2_500
        private const val MAX_NAMES = 8
        private const val MAX_OUTPUT = 200
        private const val SCHEMA = """{"type":"object","required":["hosts","guests","mentioned"],"properties":{
            "hosts":{"type":"array","items":{"type":"string"}},"guests":{"type":"array","items":{"type":"string"}},
            "mentioned":{"type":"array","items":{"type":"string"}}}}"""
    }
}
