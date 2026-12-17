/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.di

import app.semapod.sema.core.acoustic.Acoustics
import app.semapod.sema.core.loudness.EpisodeLoudness
import app.semapod.sema.core.loudness.SpeakerLevel
import app.semapod.sema.core.loudness.Turn
import app.semapod.sema.data.playback.SpeakerSoundEntity
import app.semapod.sema.dsp.VoiceProfile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

/** S3-06: the analysis and the listener's settings become the player's schedules. */
class EpisodeSoundsTest {
    private val loudness = EpisodeLoudness(
        episodeLufs = -20.0,
        speakers = mapOf("S1" to SpeakerLevel(-18.0, 60.0), "S2" to SpeakerLevel(-28.0, 60.0)),
        turns = listOf(Turn(0, 60_000, "S1"), Turn(61_000, 120_000, "S2")),
    )

    /** 130 s in 500 ms frames, music from 122 s on. */
    private val outro = Acoustics(
        hopMs = 500,
        frameMs = 500,
        speech = FloatArray(260) { 0f },
        music = FloatArray(260) { if (it >= 244) 1f else 0f },
        silences = emptyList(),
    )
    private val remote = SpeakerSoundEntity(1, "Dana Probe", trimDb = 2f, highPassHz = 110f, ratio = 3f)

    @Test
    fun aNamedSpeakersSettingHoldsForTheShowAnUnnamedOnesForTheEpisode() {
        val names = mapOf("S1" to null, "S2" to "Dana Probe")
        val sounds = listOf(remote, SpeakerSoundEntity(1, "#7/S1", trimDb = -1f), SpeakerSoundEntity(1, "#8/S1"))
        val p = EpisodeSounds.profiles(7, listOf("S1", "S2"), names, sounds)
        assertEquals(-1.0, p.getValue("S1").trimDb, 0.0)
        assertEquals(2.0, p.getValue("S2").trimDb, 0.0)
        assertEquals(emptyMap<String, VoiceProfile>(), EpisodeSounds.profiles(9, listOf("S1"), names, sounds))
        // A publisher's transcript names its speakers itself.
        assertEquals(setOf("Dana Probe"), EpisodeSounds.profiles(9, listOf("Dana Probe"), emptyMap(), sounds).keys)
    }

    @Test
    fun anAnalysedEpisodeGetsVoicesAndQuieterMusic() {
        val profiles = mapOf("S2" to EpisodeSounds.profile(remote))
        val full = EpisodeSounds.of(loudness, outro, profiles)!!
        assertEquals(VoiceProfile.NONE, full.voices!!.at(30_000_000))
        assertEquals(110.0, full.voices!!.at(90_000_000).highPassHz, 0.0)
        assertEquals(122_000_000, full.music!!.timesUs.first())
    }

    @Test
    fun withoutAnalysisOrSettingsThereIsNothingToDo() {
        assertNull(EpisodeSounds.of(null, outro, emptyMap()))
        val plain = EpisodeSounds.of(loudness, null, emptyMap())!!
        assertNotNull(plain.gain)
        assertNull(plain.voices)
        assertNull(plain.music)
    }
}
