/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.di

import app.semapod.sema.core.acoustic.Acoustics
import app.semapod.sema.core.loudness.EpisodeLoudness
import app.semapod.sema.core.loudness.GainCurve
import app.semapod.sema.core.loudness.LoudnessPlan
import app.semapod.sema.core.loudness.MusicBeds
import app.semapod.sema.core.loudness.VoicePlan
import app.semapod.sema.data.playback.SpeakerSoundEntity
import app.semapod.sema.dsp.Compressor
import app.semapod.sema.dsp.EpisodeSound
import app.semapod.sema.dsp.GainSchedule
import app.semapod.sema.dsp.VoiceProfile
import app.semapod.sema.dsp.VoiceSchedule

/** S3-06: the analysis (sema-core, milliseconds) and the listener's choices as the player's schedules (media µs). */
object EpisodeSounds {
    /** Everything for one episode; null while its loudness isn't measured. */
    fun of(loudness: EpisodeLoudness?, acoustics: Acoustics?, profiles: Map<String, VoiceProfile>): EpisodeSound? {
        if (loudness == null) return null
        val music = acoustics?.let { schedule(MusicBeds.curve(MusicBeds.find(it, loudness.turns))) }
        return EpisodeSound(schedule(loudness.curve()), voices(loudness, profiles), music, plainDb(loudness))
    }

    /** The listener's settings by speaker id: a named speaker's hold for the show, else those of this episode. */
    fun profiles(
        episodeId: Long,
        speakers: Collection<String>,
        names: Map<String, String?>,
        sounds: List<SpeakerSoundEntity>,
    ): Map<String, VoiceProfile> {
        val byVoice = sounds.associateBy { it.voice }
        return speakers.mapNotNull { id ->
            // A publisher's label is a name already; it has no row among the recognised speakers.
            val name = if (id in names) names[id] else id
            val row = name?.let(byVoice::get) ?: byVoice[SpeakerSoundEntity.unnamed(episodeId, id)]
            row?.let { id to profile(it) }
        }.toMap()
    }

    fun profile(row: SpeakerSoundEntity) = VoiceProfile(
        trimDb = row.trimDb.toDouble(),
        highPassHz = row.highPassHz.toDouble(),
        presenceDb = row.presenceDb.toDouble(),
        deEssDb = row.deEssDb.toDouble(),
        compressor = Compressor.gentle(row.ratio.toDouble()),
    )

    private fun plainDb(l: EpisodeLoudness) = l.episodeLufs?.let { LoudnessPlan.gainDb(null, it) } ?: 0f

    private fun voices(loudness: EpisodeLoudness, profiles: Map<String, VoiceProfile>): VoiceSchedule? {
        if (profiles.isEmpty()) return null
        val changes = VoicePlan.changes(loudness.turns)
        return VoiceSchedule(
            LongArray(changes.size) { changes[it].startMs * US_PER_MS },
            changes.map { it.speaker?.let(profiles::get) ?: VoiceProfile.NONE },
        )
    }

    private fun schedule(curve: GainCurve): GainSchedule? = if (curve.timesMs.isEmpty()) {
        null
    } else {
        GainSchedule(LongArray(curve.timesMs.size) { curve.timesMs[it] * US_PER_MS }, curve.gainsDb)
    }

    private const val US_PER_MS = 1_000L
}
