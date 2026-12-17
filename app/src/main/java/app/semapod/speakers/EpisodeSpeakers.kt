/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.speakers

import app.semapod.feature.transcript.NameSource
import app.semapod.feature.transcript.SpeakerEdit
import app.semapod.feature.transcript.SpeakerTag
import app.semapod.feature.transcript.TranscriptLine
import app.semapod.feature.transcript.TranscriptSpeakers
import app.semapod.sema.core.people.EpisodeCast
import app.semapod.sema.core.people.PersonNames
import app.semapod.sema.core.sem.Utterance
import app.semapod.sema.core.speakers.SpeakerChoice
import app.semapod.sema.core.speakers.SpeakerChoices
import app.semapod.sema.core.speakers.SpeakerName
import app.semapod.sema.core.speakers.SpeakerNamer
import app.semapod.sema.core.speakers.SpeakerNaming
import app.semapod.sema.core.speakers.VoiceLibrary
import app.semapod.sema.data.SemaPodDatabase
import app.semapod.sema.data.sem.SemStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flow
import javax.inject.Inject

/** S3-03d: an episode's named speakers for the transcript, and the listener's corrections. */
class EpisodeSpeakers @Inject constructor(
    private val db: SemaPodDatabase,
    private val library: VoiceLibrary,
    private val namer: SpeakerNamer,
) {
    private val store = SemStore(db.semDao())

    /** What names the episode's speakers; turned into [TranscriptSpeakers] with the transcript's lines. */
    fun observe(episodeId: Long): Flow<(List<TranscriptLine>) -> TranscriptSpeakers> = combine(
        store.observeArtifact(episodeId, SpeakerNaming.KEY),
        store.observeArtifact(episodeId, SpeakerChoices.KEY),
        store.observeArtifact(episodeId, EpisodeCast.KEY),
        flow { emit(known(episodeId)) },
    ) { names, choices, cast, known ->
        val people = EpisodeCast.decode(cast)?.let { it.hosts + it.guests }.orEmpty() + known
        val named = SpeakerNaming.decode(names)
        val chosen = SpeakerChoices.decode(choices)
        return@combine { lines -> speakers(named, chosen, people, lines) }
    }

    suspend fun edit(episodeId: Long, speakerId: String, edit: SpeakerEdit) {
        val save: suspend (String) -> Unit = { store.saveChoice(episodeId, SpeakerChoices.KEY, it) }
        when (edit) {
            is SpeakerEdit.Name -> namer.choose(store, episodeId, speakerId, edit.name, save)
            SpeakerEdit.Unnamed -> namer.choose(store, episodeId, speakerId, null, save)
            SpeakerEdit.Undo -> namer.undo(store, episodeId, speakerId, save)
        }
    }

    private suspend fun known(episodeId: Long): List<String> =
        db.episodeDao().get(episodeId)?.let { library.load(it.podcastId).people.map { p -> p.name } }.orEmpty()

    companion object {
        fun speakers(
            names: Map<String, SpeakerName>,
            choices: List<SpeakerChoice>,
            people: List<String>,
            lines: List<TranscriptLine>,
        ) = TranscriptSpeakers(
            tags = names.mapValues { (_, n) -> SpeakerTag(n.name, source(n), n.sure) },
            decided = SpeakerChoices.resolve(
                choices,
                lines.mapNotNull { l -> l.speakerId?.let { Utterance(it, l.startMs, l.endMs, "", 0, 0) } },
            ).keys,
            people = people.distinctBy(PersonNames::key),
        )

        /** The strongest of the evidence ("introduction+opening"). */
        private fun source(n: SpeakerName): NameSource = when (n.source.substringBefore('+')) {
            SpeakerNaming.LISTENER -> NameSource.LISTENER
            "publisher" -> NameSource.PUBLISHER
            "introduction" -> NameSource.INTRODUCTION
            "voice" -> NameSource.VOICE
            else -> NameSource.CONVERSATION
        }
    }
}
