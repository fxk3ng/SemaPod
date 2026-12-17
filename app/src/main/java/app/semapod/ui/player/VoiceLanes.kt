/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.ui.player

import app.semapod.sema.core.loudness.EpisodeLoudness
import app.semapod.sema.core.loudness.LoudnessPlan
import app.semapod.sema.core.loudness.Turn
import app.semapod.sema.core.pipeline.stages.SpeakerMerge
import app.semapod.sema.data.playback.SpeakerSoundEntity

/** One speaker of the episode in the sound sheet (S3-07): when they talk, how loud they are, how they sound. */
data class VoiceLane(
    val id: String,
    /** Null: nobody has named them ("Speaker 2"). */
    val name: String?,
    val stretches: List<LongRange>,
    /** Measured on the episode's audio (BS.1770-4). */
    val beforeLufs: Double,
    /** Computed: the measured level with the gains that apply. EQ and compressor aren't in it. */
    val afterLufs: Double,
    /** The listener's setting; its [SpeakerSoundEntity.voice] says for whom it is kept. */
    val sound: SpeakerSoundEntity,
)

object VoiceLanes {
    /** Pauses shorter than this share of the episode aren't visible in a lane; the stretches around them are one. */
    private const val INVISIBLE = 400

    /** Most talkative first. [names]: the recognised speakers with their names; a publisher's labels aren't in it. */
    fun of(
        key: Key,
        loudness: EpisodeLoudness,
        names: Map<String, String?>,
        sounds: List<SpeakerSoundEntity>,
        evenLoudness: Boolean,
    ): List<VoiceLane> {
        val byVoice = sounds.associateBy { it.voice }
        val length = loudness.turns.maxOfOrNull { it.endMs } ?: 0
        val turns = loudness.turns.groupBy { it.speaker }
        return loudness.speakers.entries.filter {
            it.key != SpeakerMerge.UNKNOWN
        }.sortedByDescending { it.value.seconds }.map { (id, level) ->
            val name = if (id in names) names[id] else id
            val unnamed = SpeakerSoundEntity.unnamed(key.episodeId, id)
            val sound = name?.let(byVoice::get) ?: byVoice[unnamed]?.copy(voice = name ?: unnamed)
                ?: SpeakerSoundEntity(key.podcastId, name ?: unnamed)
            val gain = loudness.episodeLufs?.takeIf { evenLoudness }?.let { LoudnessPlan.gainDb(level, it) } ?: 0f
            VoiceLane(
                id = id,
                name = name,
                stretches = joined(turns[id].orEmpty(), length / INVISIBLE),
                beforeLufs = level.lufs,
                afterLufs = level.lufs + gain + sound.trimDb,
                sound = sound,
            )
        }
    }

    /** Whose settings are read and written. */
    data class Key(val podcastId: Long, val episodeId: Long)

    /** Whether [s] changes anything; a neutral setting needs no row. */
    fun isNeutral(s: SpeakerSoundEntity) = s.copy(podcastId = 0, voice = "") == SpeakerSoundEntity(0, "")

    private fun joined(turns: List<Turn>, gapMs: Long): List<LongRange> =
        turns.sortedBy { it.startMs }.fold(mutableListOf()) { out, t ->
            val last = out.lastOrNull()
            if (last != null && t.startMs - last.last <= gapMs) {
                out[out.lastIndex] = last.first..maxOf(last.last, t.endMs)
            } else {
                out += t.startMs..t.endMs
            }
            out
        }
}
