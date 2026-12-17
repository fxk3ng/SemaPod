/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.core.pipeline.stages

import app.semapod.ai.api.SpeakerId
import app.semapod.ai.api.SpeakerTurn
import app.semapod.ai.api.TimeRange
import app.semapod.sema.core.sem.SemWord
import app.semapod.sema.core.sem.Vector
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class SpeakerMergeTest {
    private fun turn(s: Long, e: Long, who: String) = SpeakerTurn(TimeRange(s, e), SpeakerId(who))

    private fun word(s: Long, e: Long = s + 300, text: String = "w$s", pub: String? = null) =
        SemWord(text, s, e, 0.9f, speakerId = pub?.let { "pub:$it" }, sourceSpeaker = pub)

    @Test
    fun eachWordTakesTheTurnItOverlapsMost() {
        val turns = listOf(turn(0, 1_000, "A"), turn(1_000, 2_000, "B"))
        val words = SpeakerMerge.assign(listOf(word(100), word(800, 1_300), word(900, 1_050), word(1_500)), turns)
        // 800–1300: 200 ms in A, 300 ms in B → B. 900–1050: 100 in A, 50 in B → A.
        assertEquals(listOf("A", "B", "A", "B"), words.map { it.speakerId })
    }

    @Test
    fun overlappingSpeechKeepsThePreviousSpeakerOnTies() {
        // B talks over A from 1.0 to 2.0 s; a word fully inside the overlap ties 100 % / 100 %.
        val turns = listOf(turn(0, 2_000, "A"), turn(1_000, 3_000, "B"))
        val aFirst = SpeakerMerge.assign(listOf(word(200), word(1_200), word(2_500)), turns)
        assertEquals(listOf("A", "A", "B"), aFirst.map { it.speakerId })
        // Order of turns does not matter: the tie still resolves to whoever spoke last.
        val bFirst = SpeakerMerge.assign(listOf(word(200), word(1_200), word(2_500)), turns.reversed())
        assertEquals(listOf("A", "A", "B"), bFirst.map { it.speakerId })
        // A word straddling into the overlap goes to the turn covering more of it.
        val straddle = SpeakerMerge.assign(listOf(word(2_500), word(1_900, 2_300)), turns)
        assertEquals(listOf("B", "B"), straddle.map { it.speakerId })
    }

    @Test
    fun wordsOutsideAllTurnsTakeTheNearestWithinASecondElseThePrevious() {
        val turns = listOf(turn(0, 1_000, "A"), turn(5_000, 6_000, "B"))
        val words = SpeakerMerge.assign(listOf(word(1_200), word(3_000), word(4_500), word(6_400)), turns)
        // 1.2 s: 200 ms after A. 3.0 s: 2 s from both → previous (A). 4.5 s: 200 ms before B. 6.4 s: after B.
        assertEquals(listOf("A", "A", "B", "B"), words.map { it.speakerId })
        assertEquals(
            listOf(SpeakerMerge.UNKNOWN),
            SpeakerMerge.assign(listOf(word(9_000)), listOf(turn(0, 100, "A"))).map {
                it.speakerId
            },
        )
    }

    @Test
    fun withoutDiarizationPublisherLabelsStay() {
        val words = SpeakerMerge.assign(listOf(word(0, pub = "Anna"), word(500)), emptyList())
        assertEquals(listOf("pub:Anna", SpeakerMerge.UNKNOWN), words.map { it.speakerId })
    }

    @Test
    fun utterancesSplitAtSpeakerChangesLongPausesAndThirtySeconds() {
        val words = listOf(
            word(0).copy(speakerId = "A"),
            word(400).copy(speakerId = "A"),
            word(800).copy(speakerId = "B"),
            word(3_000).copy(speakerId = "B"), // 1.9 s pause
        ) + (0 until 70).map { word(10_000L + it * 500).copy(speakerId = "B") } // 35 s monologue
        val u = SpeakerMerge.utterances(words)
        assertEquals(listOf("A", "B", "B", "B", "B"), u.map { it.speakerId })
        assertEquals(listOf(0 to 1, 2 to 2, 3 to 3), u.take(3).map { it.firstWord to it.lastWord })
        assertEquals("w0 w400", u[0].text)
        assertEquals(10_000L, u[3].startMs)
        assertEquals(true, u.all { it.endMs - it.startMs <= SpeakerMerge.MAX_UTTERANCE_MS })
        assertEquals(words.lastIndex, u.last().lastWord)
        assertEquals(words.size, u.sumOf { it.lastWord - it.firstWord + 1 })
    }

    @Test
    fun speakersGetTalkTimeAsTheUnionOfTurnsEmbeddingsAndPublisherNames() {
        val turns = listOf(turn(0, 4_000, "A"), turn(3_000, 6_000, "A"), turn(5_000, 8_000, "B"))
        val emb = Vector.of(floatArrayOf(1f, 0f))
        val words = SpeakerMerge.assign(
            (0 until 8).map {
                word(it * 500L, pub = "Anna")
            } + (0 until 4).map { word(6_000L + it * 500, pub = "Ben") },
            turns,
        )
        val speakers = SpeakerMerge.speakers(
            words,
            Diarization(turns, mapOf("A" to emb)),
            SpeakerMerge.utterances(words),
        )
        val a = speakers.single { it.id == "A" }
        val b = speakers.single { it.id == "B" }
        assertEquals(6_000L, a.talkTimeMs) // 0–4 ∪ 3–6
        assertEquals(3_000L, b.talkTimeMs) // overlap 5–6 counts for both
        assertEquals(emb, a.embedding)
        assertEquals("Anna", a.label)
        assertNull(b.label) // only 4 named words: below LABEL_MIN_WORDS
    }

    @Test
    fun mixedPublisherNamesBelowTheShareGiveNoLabel() {
        val turns = listOf(turn(0, 10_000, "A"))
        val words = SpeakerMerge.assign(
            (0 until 5).map {
                word(it * 500L, pub = "Anna")
            } + (0 until 5).map { word(3_000L + it * 500, pub = "Ben") },
            turns,
        )
        assertNull(
            SpeakerMerge.speakers(words, Diarization(turns, emptyMap()), SpeakerMerge.utterances(words)).single().label,
        )
    }

    /** S5-59: a publisher's transcript that only numbers the voices named the host "Speaker 0". */
    @Test
    fun aNumberedVoiceIsNobodysName() {
        val numbered = (0 until 9).map { word(it * 500L, pub = "Speaker 0") }
        val words = SpeakerMerge.assign(numbered, listOf(turn(0, 9_000, "A")))
        assertNull(SpeakerMerge.label("A", words))
        assertNull(SpeakerMerge.label("pub:Sprecher 2", words))
        assertEquals("Anna", SpeakerMerge.label("pub:Anna", words))
    }

    @Test
    fun unionCountsOverlapOnce() {
        assertEquals(0L, SpeakerMerge.unionMs(emptyList()))
        assertEquals(
            7_000L,
            SpeakerMerge.unionMs(
                listOf(TimeRange(5_000, 6_000), TimeRange(0, 2_000), TimeRange(1_000, 3_000), TimeRange(6_000, 9_000)),
            ),
        )
    }

    @Test
    fun diarizationArtifactRoundTrips() {
        val d =
            Diarization(
                listOf(turn(0, 1_000, "A"), turn(500, 2_000, "B")),
                mapOf("A" to Vector.of(floatArrayOf(0.6f, 0.8f))),
            )
        val back = Diarization.decode(d.encode())
        assertEquals(d.turns, back.turns)
        assertEquals(d.embeddings.keys, back.embeddings.keys)
        assertEquals(true, (d.embeddings.getValue("A") cosine back.embeddings.getValue("A")) > 0.9999f)
        assertEquals(Diarization(emptyList(), emptyMap()), Diarization.decode(null))
    }
}
