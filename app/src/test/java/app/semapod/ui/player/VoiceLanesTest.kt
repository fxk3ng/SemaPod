/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.ui.player

import app.semapod.sema.core.loudness.EpisodeLoudness
import app.semapod.sema.core.loudness.SpeakerLevel
import app.semapod.sema.core.loudness.Turn
import app.semapod.sema.data.playback.SpeakerSoundEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceLanesTest {
    private val key = VoiceLanes.Key(podcastId = 3, episodeId = 7)
    private val loudness = EpisodeLoudness(
        episodeLufs = -20.0,
        speakers = mapOf(
            "S1" to SpeakerLevel(-18.0, 600.0),
            "S2" to SpeakerLevel(-28.0, 900.0),
            "S3" to SpeakerLevel(-24.0, 5.0),
            "?" to SpeakerLevel(-30.0, 30.0),
        ),
        turns = listOf(
            Turn(0, 100_000, "S1"),
            Turn(101_000, 200_000, "S1"),
            Turn(200_000, 4_000_000, "S2"),
            Turn(3_000_000, 3_005_000, "S3"),
        ),
    )

    private fun lanes(sounds: List<SpeakerSoundEntity> = emptyList(), even: Boolean = true) =
        VoiceLanes.of(key, loudness, mapOf("S1" to "Anna Berg", "S2" to null, "S3" to null), sounds, even)

    @Test
    fun theMostTalkativeComesFirstAndNobodyIsLeftOut() {
        assertEquals(listOf("S2", "S1", "S3"), lanes().map { it.id })
        assertEquals(listOf(null, "Anna Berg", null), lanes().map { it.name })
    }

    @Test
    fun loudnessAfterIsWhatTheGainsMakeOfIt() {
        val by = lanes(listOf(SpeakerSoundEntity(3, "Anna Berg", trimDb = -2f))).associateBy { it.id }
        assertEquals(-16.0, by.getValue("S2").afterLufs, 1e-6)
        assertEquals(-18.0, by.getValue("S1").afterLufs, 1e-6) // brought to −16, then 2 dB down by the listener
        assertEquals(-20.0, by.getValue("S3").afterLufs, 1e-6) // too little speech: the episode's +4 dB
        assertEquals(-28.0, lanes(even = false).first().afterLufs, 1e-6)
    }

    @Test
    fun settingsAreKeptUnderTheNameOrElseForTheEpisode() {
        val by = lanes().associateBy { it.id }
        assertEquals(SpeakerSoundEntity(3, "Anna Berg"), by.getValue("S1").sound)
        assertEquals(SpeakerSoundEntity(3, "#7/S2"), by.getValue("S2").sound)
        // Set before the speaker had a name: it counts, and the next change is kept under the name.
        val early = lanes(listOf(SpeakerSoundEntity(3, "#7/S1", presenceDb = 3f))).first { it.id == "S1" }
        assertEquals(SpeakerSoundEntity(3, "Anna Berg", presenceDb = 3f), early.sound)
    }

    @Test
    fun invisiblePausesAreClosed() {
        assertEquals(listOf(0L..200_000L), lanes().first { it.id == "S1" }.stretches)
    }

    @Test
    fun presetsAndNeutralSettings() {
        val plain = SpeakerSoundEntity(3, "Anna Berg")
        assertTrue(VoiceLanes.isNeutral(plain))
        val remote = VoicePreset.REMOTE_MIC.on(plain.copy(trimDb = 1f))
        assertFalse(VoiceLanes.isNeutral(remote))
        assertEquals(1f, remote.trimDb)
        assertTrue(VoicePreset.REMOTE_MIC.matches(remote))
        assertFalse(VoicePreset.UNCHANGED.matches(remote))
        assertEquals(plain.copy(trimDb = 1f), VoicePreset.UNCHANGED.on(remote))
    }

    @Test
    fun knobsSnapToTheirStepsAndSayOff() {
        assertEquals(2.5f, VoiceKnob.PRESENCE.snap(2.4f))
        assertEquals(6f, VoiceKnob.TRIM.snap(9f))
        assertEquals(null, VoiceKnob.COMPRESSOR.text(1f))
    }
}
