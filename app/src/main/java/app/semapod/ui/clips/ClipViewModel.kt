/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.ui.clips

import androidx.lifecycle.ViewModel
import app.semapod.ads.AdMarksSource
import app.semapod.feature.clips.ClipData
import app.semapod.feature.clips.ClipLine
import app.semapod.feature.clips.ClipRange
import app.semapod.feature.clips.ClipSource
import app.semapod.feature.clips.KeptClip
import app.semapod.player.playback.LocalEpisodeFiles
import app.semapod.player.playback.LoudnessSource
import app.semapod.player.playback.PlaybackSettings
import app.semapod.player.playback.sound
import app.semapod.sema.core.publisher.SpeakerLabel
import app.semapod.sema.data.SemaPodDatabase
import app.semapod.sema.data.sem.SemStore
import app.semapod.sema.dsp.SoundChoice
import app.semapod.ui.transcript.TranscriptViewModel
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import javax.inject.Inject

/**
 * What the clip editor (S5-14) needs of an episode: titles and files, the transcript with speakers' names, word
 * edges and the chapters. The downloaded file shows up as soon as a download started in the editor finishes.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class ClipViewModel @Inject constructor(
    private val db: SemaPodDatabase,
    private val localFiles: LocalEpisodeFiles,
    private val adMarks: AdMarksSource,
    private val loudness: LoudnessSource,
    private val settings: PlaybackSettings,
) : ViewModel() {
    private val store = SemStore(db.semDao())
    private val clips = db.clipDao()

    /** Where the editor opens; null when the episode is gone. A kept clip (S4-05) opens as it was left. */
    suspend fun open(start: ClipStart): OpenClip? {
        val episode = db.episodeDao().get(start.episodeId) ?: return null
        val kept = start.keptId?.let { clips.get(it) }?.kept()
        val range = kept?.range ?: ClipRange(start.startMs, start.endMs)
        val known = start.durationMs ?: clips.episodeDurationMs(start.episodeId) ?: 0
        return OpenClip(
            range = range,
            // A feed's duration can fall short of the file's.
            durationMs = maxOf(known, range.endMs),
            imageUrl = episode.imageUrl ?: db.podcastDao().get(episode.podcastId)?.imageUrl,
            kept = kept,
        )
    }

    /** Keeps [clip], new or changed; its id. */
    suspend fun keep(episodeId: Long, clip: KeptClip): Long {
        val created = clips.get(clip.id)?.createdMs ?: System.currentTimeMillis()
        val id = clips.save(clip.entity(episodeId, created))
        return if (clip.id == 0L) id else clip.id
    }

    fun data(episodeId: Long, durationMs: Long): Flow<ClipData> = combine(
        content(episodeId, durationMs),
        adMarks.observe(episodeId),
        sound(episodeId),
    ) { content, marks, sound ->
        content.copy(ads = marks.filter { it.skip }.map { ClipRange(it.startMs, it.endMs) }, sound = sound)
    }.distinctUntilChanged()

    /** S4-02: the player's sound as it is set now; null when it leaves this episode as it is. */
    private fun sound(episodeId: Long): Flow<SoundChoice?> =
        combine(loudness.observe(episodeId), settings.preferences) { episode, p ->
            p.sound(episode).takeIf { it.audible }
        }

    private fun content(episodeId: Long, durationMs: Long): Flow<ClipData> = combine(
        source(episodeId, durationMs),
        store.observeTranscript(episodeId),
        db.publisherDao().observeSegments(episodeId),
        db.publisherDao().observeChapters(episodeId),
        flow { emit(store.load(episodeId).words) }.onStart { emit(emptyList()) },
    ) { source, sem, segments, chapters, words ->
        val t = TranscriptViewModel.merge(sem, segments, chapters)
        ClipData(
            source = source,
            lines = t.lines.map { ClipLine(it.startMs, it.endMs, it.text, name(it.speakerId, t.speakerLabels)) },
            words = words.map { ClipLine(it.startMs, it.endMs, it.text) },
            chapters = t.chapters,
        )
    }

    private fun source(episodeId: Long, durationMs: Long): Flow<ClipSource?> = flow {
        emit(db.episodeDao().get(episodeId))
    }.flatMapLatest { e ->
        if (e == null) {
            emptyFlow()
        } else {
            val podcast = db.podcastDao().get(e.podcastId)?.title
            db.downloadDao().observeForPodcast(e.podcastId)
                .map { all -> all.firstOrNull { it.episodeId == episodeId }?.state }
                .distinctUntilChanged()
                .map {
                    ClipSource(
                        episodeId = episodeId,
                        title = e.title ?: e.stableId,
                        podcast = podcast,
                        link = e.link,
                        audioUrl = e.enclosureUrl,
                        localUri = localFiles.uriFor(episodeId),
                        durationMs = durationMs,
                        mimeType = e.enclosureType,
                    )
                }
        }
    }

    /** A name the listener gave or the publisher wrote; not the analysis' "S0". */
    private fun name(speakerId: String?, labels: Map<String, String>): String? =
        speakerId?.let { SpeakerLabel.shown(it, labels[it]) }
}
