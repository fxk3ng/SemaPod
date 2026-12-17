/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.core.speakers

import app.semapod.sema.core.people.EpisodeCast
import app.semapod.sema.core.people.PersonNames
import app.semapod.sema.core.pipeline.SemRepository
import app.semapod.sema.core.pipeline.StageId
import app.semapod.sema.core.pipeline.stages.SpeakerMerge
import app.semapod.sema.core.publisher.SpeakerSlug
import app.semapod.sema.core.sem.SemSpeaker
import app.semapod.sema.core.sem.StageRecord
import app.semapod.sema.core.text.TextLanguage
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** The show an episode belongs to, for its voice book and its title. */
data class ShowRef(val podcastId: Long, val title: String?)

/**
 * Names an episode's speakers and stores the result (S3-03c), for the analysis ([NamesStage]) and for the listener's
 * corrections ([choose], S3-03d). The listener's choices ([SpeakerChoices]) come before all evidence and teach the
 * show's [VoiceBook] like any sure name; naming a voice differently also takes it away from the person it was taken
 * for. One episode at a time, so a correction and a running analysis don't overwrite each other's book.
 */
class SpeakerNamer(
    private val voices: VoiceStore,
    private val library: VoiceLibrary,
    private val showOf: suspend (Long) -> ShowRef?,
    /**
     * Speaker recognition is on. Off, no voice is heard or learned; the speakers a publisher's transcript tells apart
     * are still named from what is said (S5-60), and the listener's names come first.
     */
    private val enabled: suspend () -> Boolean = { true },
) {
    private val mutex = Mutex()

    /** What a naming depends on besides earlier stages; another episode teaching the book changes it. */
    suspend fun inputs(episodeId: Long): String {
        val show = showOf(episodeId)
        val on = enabled() && show != null
        val book = if (on && show != null) library.load(show.podcastId).fingerprint(except = episodeId) else "-"
        // ";words": naming without voices (S5-60); new, so episodes analysed with recognition off are named once.
        return "on=$on;show=${show?.title};book=$book" + if (on) "" else ";words"
    }

    /**
     * Names the episode's speakers; false when there is nothing to do (no show, or recognition off and nobody to tell
     * apart: no speakers from the publisher, nothing chosen).
     */
    suspend fun name(sem: SemRepository, episodeId: Long, record: StageRecord): Boolean = mutex.withLock {
        val choices = SpeakerChoices.decode(sem.artifact(episodeId, SpeakerChoices.KEY))
        val show = showOf(episodeId) ?: return@withLock false
        val speakers = sem.load(episodeId).speakers.filter { it.id != SpeakerMerge.UNKNOWN }
        if (!enabled() && choices.isEmpty() && speakers.isEmpty()) return@withLock false
        apply(sem, episodeId, show, choices, record)
        true
    }

    /**
     * The listener names [speakerId]: [name], or null to leave them unnamed. [save] stores the choices (they are not
     * a stage's output); the names follow at once.
     */
    suspend fun choose(
        sem: SemRepository,
        episodeId: Long,
        speakerId: String,
        name: String?,
        save: suspend (String) -> Unit,
    ) = change(sem, episodeId, save) { old, model -> SpeakerChoices.choose(old, model, speakerId, name) }

    /** Takes the listener's choice for [speakerId] back. */
    suspend fun undo(sem: SemRepository, episodeId: Long, speakerId: String, save: suspend (String) -> Unit) =
        change(sem, episodeId, save) { old, model -> SpeakerChoices.undo(old, model, speakerId) }

    private suspend fun change(
        sem: SemRepository,
        episodeId: Long,
        save: suspend (String) -> Unit,
        edit: (List<SpeakerChoice>, List<app.semapod.sema.core.sem.Utterance>) -> List<SpeakerChoice>,
    ) = mutex.withLock {
        val show = showOf(episodeId) ?: return@withLock
        val old = SpeakerChoices.decode(sem.artifact(episodeId, SpeakerChoices.KEY))
        val choices = edit(old, sem.load(episodeId).utterances)
        save(SpeakerChoices.encode(choices))
        // The stage's own record, so the next run doesn't take this for a change; none yet: it names them again.
        val record = sem.stages(episodeId)[StageId.NAMES.key] ?: StageRecord(StageId.NAMES.key, "user", 0, "user", 0)
        apply(sem, episodeId, show, choices, record)
    }

    private suspend fun apply(
        sem: SemRepository,
        episodeId: Long,
        show: ShowRef,
        choices: List<SpeakerChoice>,
        record: StageRecord,
    ) {
        val on = enabled()
        val model = sem.load(episodeId)
        val speakers = model.speakers.filter { it.id != SpeakerMerge.UNKNOWN }
        val cast = EpisodeCast.decode(sem.artifact(episodeId, EpisodeCast.KEY)) ?: EpisodeCast.NOBODY
        // A publisher's slug ("anna-berg") becomes the cast member it stands for (S5-73).
        val publisher = speakers.mapNotNull { s ->
            SpeakerMerge.label(s.id, model.words)?.let { s.id to SpeakerSlug.name(it, cast.hosts + cast.guests) }
        }.toMap()
        val chosen = SpeakerChoices.resolve(choices, model.utterances)
        val before = SpeakerNaming.decode(sem.artifact(episodeId, SpeakerNaming.KEY))
        val book = if (on) library.load(show.podcastId) else VoiceBook()
        val episodeVoices = if (on) voices.load(episodeId) else emptyMap()
        // What other episodes taught the book, less what the listener just said isn't so: an episode never
        // confirms itself.
        val others = chosen.entries.fold(book.forgetEpisode(episodeId)) { b, (id, name) ->
            val wrong = before[id]?.name?.takeIf { name == null || PersonNames.key(it) != PersonNames.key(name) }
            val voice = episodeVoices[id]
            if (wrong != null && voice != null) b.notTheirs(wrong, voice) else b
        }
        val input = NamingInput(
            speakers,
            model.utterances,
            cast,
            episodeVoices,
            others,
            show.title,
            publisher,
            chosen,
            TextLanguage.ofEpisode(model.words),
        )
        val names = SpeakerNaming.name(input)
        // Labels first under a provisional record: a kill before the artifact makes the runner do both again.
        sem.saveSpeakers(
            episodeId,
            model.speakers.map { s ->
                s.copy(label = names[s.id]?.name ?: publisher[s.id].takeIf { s.id !in chosen })
            },
            record.copy(inputHash = record.inputHash + ";partial"),
        )
        sem.saveArtifact(episodeId, SpeakerNaming.KEY, SpeakerNaming.encode(names), record)
        if (on) {
            val learned = learn(others, episodeId, speakers, names, episodeVoices)
            if (!(learned.isEmpty && book.isEmpty)) library.save(show.podcastId, learned)
        }
    }

    /** Longest talkers last: two voices the listener gave one name leave the better print. */
    private fun learn(
        book: VoiceBook,
        episodeId: Long,
        speakers: List<SemSpeaker>,
        names: Map<String, SpeakerName>,
        voices: Map<String, FloatArray>,
    ): VoiceBook = speakers.sortedBy { it.talkTimeMs }.fold(book) { b, s ->
        val name = names[s.id]?.takeIf { it.sure && (it.byListener || PersonNames.looksLikeName(it.name)) }
        val voice = voices[s.id]
        if (name != null && voice != null && s.talkTimeMs >= MIN_LEARN_MS) b.learn(name.name, episodeId, voice) else b
    }

    companion object {
        const val MIN_LEARN_MS = 30_000L
    }
}
