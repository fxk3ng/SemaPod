/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.ai.android.bundled

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.cos
import kotlin.math.sin

class ChunkLinkerTest {
    /** A unit vector in the plane of the first two axes, [deg] degrees from the first: cos(Δdeg) between two. */
    private fun voice(deg: Double) = ChunkLinker.normalised(
        FloatArray(DIM) { d ->
            when (d) {
                0 -> cos(Math.toRadians(deg)).toFloat()
                1 -> sin(Math.toRadians(deg)).toFloat()
                else -> 0f
            }
        },
    )

    private fun speaker(chunk: Int, label: Int, deg: Double, ms: Long = 60_000) =
        LocalSpeaker(chunk, label, voice(deg), ms)

    @Test
    fun aHostAndAGuestAreFollowedThroughEveryChunk() {
        // Host near 0°, guest near 90° (cos 0): each chunk's two speakers in either label order.
        val speakers = listOf(
            speaker(0, 0, 0.0),
            speaker(0, 1, 90.0),
            speaker(1, 0, 85.0),
            speaker(1, 1, 5.0),
            speaker(2, 0, 3.0),
            speaker(2, 1, 88.0),
        )
        assertArrayEquals(intArrayOf(0, 1, 1, 0, 0, 1), ChunkLinker.link(speakers))
    }

    @Test
    fun twoSpeakersOfOneChunkStayApartUnlessTheySoundTheSame() {
        // 0° and 50° (cos 0.64, under sameVoice): two people; chunk 1's 10° speaker goes to the closer one.
        val speakers = listOf(speaker(0, 0, 0.0), speaker(0, 1, 50.0), speaker(1, 0, 10.0))
        val linked = ChunkLinker.link(speakers)
        assertEquals(2, linked.toSet().size)
        assertEquals(linked[0], linked[2])
    }

    @Test
    fun oneVoiceTheDiarizerSplitInAChunkIsOneSpeaker() {
        // 0° and 10° in one chunk (cos 0.98): the same voice twice.
        val speakers = listOf(speaker(0, 0, 0.0), speaker(0, 1, 10.0), speaker(0, 2, 90.0), speaker(1, 0, 5.0))
        val linked = ChunkLinker.link(speakers)
        assertEquals(2, linked.toSet().size)
        assertEquals(linked[0], linked[1])
        assertEquals(linked[0], linked[3])
    }

    /** S5-59: 0° and 35° sound alike, 35° and 70° too, but 0° and 70° are two people; one may not lead to the other. */
    @Test
    fun aVoiceBetweenTwoPeopleDoesNotJoinThem() {
        val linked = ChunkLinker.link(listOf(speaker(0, 0, 0.0), speaker(0, 1, 35.0), speaker(0, 2, 70.0)))
        assertEquals(2, linked.toSet().size)
        assertTrue(linked[0] != linked[2])
    }

    @Test
    fun aSpeakerWithLittleSpeechJoinsTheVoiceItSoundsMostLike() {
        // 3 s at 43° (cos 0.73 to 0°, 0.68 to 90°; under sameVoice): too thin to stand alone, though the diarizer
        // heard it next to the 0° speaker.
        val speakers = listOf(speaker(0, 0, 0.0), speaker(0, 1, 90.0), speaker(0, 2, 43.0, ms = 3_000))
        val linked = ChunkLinker.link(speakers)
        assertEquals(2, linked.toSet().size)
        assertEquals(linked[0], linked[2])
        // Far from everyone (cos < FLOOR), it stays a speaker of its own.
        val alone = listOf(speaker(0, 0, 0.0), speaker(0, 1, 30.0 + 180.0, ms = 3_000))
        assertEquals(2, ChunkLinker.link(alone).toSet().size)
    }

    @Test
    fun aKnownSpeakerCountMergesDownToTheFloorButNotBelow() {
        // cos 70° = 0.34: under minSimilarity, over FLOOR. cos 80° = 0.17: under both.
        val near = listOf(speaker(0, 0, 0.0), speaker(1, 0, 70.0))
        assertEquals(2, ChunkLinker.link(near).toSet().size)
        assertEquals(1, ChunkLinker.link(near, expected = 1).toSet().size)
        val far = listOf(speaker(0, 0, 0.0), speaker(1, 0, 80.0))
        assertEquals(2, ChunkLinker.link(far, expected = 1).toSet().size)
    }

    @Test
    fun speakersAreNumberedByFirstAppearance() {
        val speakers = listOf(speaker(1, 0, 0.0), speaker(0, 1, 90.0), speaker(0, 0, 45.0 + 90.0))
        // chunk 0 label 0 (135°) first, then chunk 0 label 1 (90°) joined by nothing; chunk 1 (0°) alone or with 90°.
        val linked = ChunkLinker.link(speakers)
        assertEquals(0, linked[2])
        assertEquals(1, linked[1])
    }

    @Test
    fun theEpisodeVoiceIsTheSpeechWeightedMean() {
        val speakers = listOf(speaker(0, 0, 0.0, ms = 3_000), speaker(1, 0, 90.0, ms = 1_000))
        val v = ChunkLinker.voice(speakers, listOf(0, 1))
        assertEquals(3f / Math.sqrt(10.0).toFloat(), v[0], 1e-5f)
        assertEquals(1f / Math.sqrt(10.0).toFloat(), v[1], 1e-5f)
    }

    private companion object {
        const val DIM = 4
    }

    @Test
    fun anEpisodeGoesInEqualPiecesNoShortTail() {
        assertEquals(
            listOf(0L..420_000L, 420_000L..840_000L, 840_000L..1_260_000L),
            ChunkLinker.pieces(1_260_000, 600_000),
        )
        assertEquals(listOf(0L..600_000L), ChunkLinker.pieces(600_000, 600_000))
        assertEquals(emptyList<LongRange>(), ChunkLinker.pieces(0, 600_000))
    }
}
