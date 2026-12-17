/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.ui.player

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.semapod.analysis.SpeakerSettings
import app.semapod.player.playback.PlaybackSettings
import app.semapod.sema.core.loudness.EpisodeLoudness
import app.semapod.sema.core.publisher.SpeakerLabel
import app.semapod.sema.data.SemaPodDatabase
import app.semapod.sema.data.playback.SpeakerSoundEntity
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import javax.inject.Inject

/** S3-07: the speakers of an episode with their sound; what the listener sets is kept per voice of the podcast. */
@HiltViewModel
class VoicesViewModel @Inject constructor(
    private val db: SemaPodDatabase,
    private val settings: PlaybackSettings,
    private val speakers: SpeakerSettings,
) : ViewModel() {
    /** Whether analyses tell voices apart (opt-in, S3-03a); without it the sheet has no speakers to show. */
    val recognising: StateFlow<Boolean> = speakers.enabled

    fun setRecognising(on: Boolean) = speakers.set(on)

    fun lanes(episodeId: Long): Flow<List<VoiceLane>> = flow {
        val podcastId = db.episodeDao().get(episodeId)?.podcastId ?: return@flow
        val key = VoiceLanes.Key(podcastId, episodeId)
        emitAll(
            combine(
                db.semDao().observeArtifact(episodeId, EpisodeLoudness.ARTIFACT_KEY).distinctUntilChanged()
                    .map { it?.let(EpisodeLoudness::decode) },
                db.semDao().observeSpeakers(episodeId).map { rows ->
                    rows.associate {
                        it.speakerId to
                            SpeakerLabel.shown(it.speakerId, it.label)
                    }
                },
                db.speakerSoundDao().observeForEpisode(episodeId),
                settings.preferences.map { it.evenLoudness }.distinctUntilChanged(),
            ) { loudness, names, sounds, even ->
                loudness?.let { VoiceLanes.of(key, it, names, sounds, even) }.orEmpty()
            },
        )
    }.flowOn(Dispatchers.Default)

    fun save(sound: SpeakerSoundEntity) {
        viewModelScope.launch {
            if (VoiceLanes.isNeutral(sound)) {
                db.speakerSoundDao().delete(sound.podcastId, sound.voice)
            } else {
                db.speakerSoundDao().save(sound)
            }
        }
    }
}
