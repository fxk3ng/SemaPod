/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.core.speakers

import app.semapod.sema.core.people.EpisodeCast
import app.semapod.sema.core.pipeline.InMemoryChunks
import app.semapod.sema.core.pipeline.InMemorySem
import app.semapod.sema.core.pipeline.PipelineOutcome
import app.semapod.sema.core.pipeline.PipelineRunner
import app.semapod.sema.core.sem.SemSpeaker
import app.semapod.sema.core.sem.StageRecord
import app.semapod.sema.core.sem.Utterance
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class NamesStageTest {
    private val sem = InMemorySem()
    private var merges = 0
    private val voices = InMemoryVoices()
    private val library = InMemoryVoiceLibrary()
    private val gustav = floatArrayOf(1f, 0.1f, 0f)
    private val lea = floatArrayOf(0.1f, 1f, 0f)
    private val cast = EpisodeCast(listOf("Gustav Holm"), listOf("Lea Sommer"))

    private suspend fun episode(ep: Long, vararg t: Pair<String, String>) {
        val turns = t.mapIndexed { i, (s, text) -> Utterance(s, i * TURN_MS, (i + 1) * TURN_MS, text, 0, 0) }
        val speakers = turns.groupBy { it.speakerId }.map { (id, u) ->
            SemSpeaker(
                id,
                null,
                talkTimeMs =
                u.size * TURN_MS,
            )
        }
        sem.saveMerged(ep, emptyList(), turns, speakers, StageRecord("merge", "x", 1, "h${merges++}", 1))
        sem.saveArtifact(ep, EpisodeCast.KEY, cast.encode(), StageRecord("cast", "rules", 2, "c", 1))
    }

    private fun namer(on: Boolean = true) = SpeakerNamer(voices, library, { ShowRef(SHOW, "Holm ruft an") }) { on }

    private suspend fun choose(ep: Long, id: String, name: String?, on: Boolean = true) =
        namer(on).choose(sem, ep, id, name) { saveChoice(ep, it) }

    private suspend fun saveChoice(ep: Long, payload: String) =
        sem.saveArtifact(ep, SpeakerChoices.KEY, payload, StageRecord("choice", "listener", 0, "", 1))

    private suspend fun run(ep: Long, on: Boolean = true) = assertIs<PipelineOutcome.Done>(
        PipelineRunner(
            listOf(NamesStage(namer(on))),
            sem,
            InMemoryChunks(),
        ) { 1L }.run(ep),
    )

    private suspend fun labels(ep: Long) = sem.load(ep).speakers.associate { it.id to it.label }

    @Test
    fun introductionsNameTheSpeakersAndTeachTheBookTheirVoices() = runTest {
        episode(
            1,
            "S0" to "Herzlich willkommen, ich bin Gustav Holm.",
            "S1" to "Hallo, ich bin Lea Sommer.",
            "S0" to "Schön, dass du da bist.",
            "S1" to "Danke für die Einladung.",
        )
        voices.save(1, mapOf("S0" to gustav, "S1" to lea))
        run(1)
        assertEquals(mapOf("S0" to "Gustav Holm", "S1" to "Lea Sommer"), labels(1))
        val names = SpeakerNaming.decode(sem.artifact(1, SpeakerNaming.KEY))
        assertEquals("introduction+role+opening", names.getValue("S0").source) // S5-60: "Danke für die Einladung"
        assertEquals(setOf("Gustav Holm", "Lea Sommer"), library.load(SHOW).people.map { it.name }.toSet())
    }

    @Test
    fun theNextEpisodeKnowsTheVoicesWithoutAnyIntroduction() = runTest {
        introductionsNameTheSpeakersAndTeachTheBookTheirVoices()
        episode(2, "A" to "Weiter geht es mit den Häfen.", "B" to "Und mit den Kränen.", "A" to "Genau.")
        voices.save(2, mapOf("A" to floatArrayOf(0.95f, 0.15f, 0f), "B" to floatArrayOf(0.1f, 0.9f, 0.1f)))
        run(2)
        assertEquals(mapOf("A" to "Gustav Holm", "B" to "Lea Sommer"), labels(2))
        assertTrue(SpeakerNaming.decode(sem.artifact(2, SpeakerNaming.KEY)).getValue("A").source.startsWith("voice"))
    }

    @Test
    fun offItNamesFromTheWordsAndLearnsNoVoice() = runTest {
        // S5-60: the publisher's transcript told two speakers apart ("Speaker 0", "Speaker 1"), recognition is off.
        episode(
            3,
            "pub:Speaker 0" to "Herzlich willkommen, ich bin Gustav Holm.",
            "pub:Speaker 1" to "Hallo, ich bin Lea Sommer.",
            "pub:Speaker 0" to "Schön, dass du da bist.",
            "pub:Speaker 1" to "Danke für die Einladung.",
        )
        voices.save(3, mapOf("pub:Speaker 0" to gustav))
        run(3, on = false)
        assertEquals(mapOf("pub:Speaker 0" to "Gustav Holm", "pub:Speaker 1" to "Lea Sommer"), labels(3))
        assertEquals(NamesStage.MODEL, sem.stages(3).getValue("names").modelId)
        assertTrue(library.shows().isEmpty())
    }

    @Test
    fun aPublishersSlugsBecomeTheCastsNames() = runTest {
        // S5-73: Podlove's JSON transcript names speakers by slug, the cast has the names.
        episode(
            5,
            "pub:gustavholm" to "Weiter geht es mit den Häfen.",
            "pub:lea-sommer" to "Und mit den Kränen.",
            "pub:jonas-roth" to "Und mit den Schiffen.",
        )
        run(5, on = false)
        assertEquals(
            mapOf(
                "pub:gustavholm" to "Gustav Holm",
                "pub:lea-sommer" to "Lea Sommer",
                "pub:jonas-roth" to "Jonas Roth",
            ),
            labels(5),
        )
    }

    @Test
    fun offWithNobodyToTellApartItRecordsNothing() = runTest {
        sem.saveMerged(4, emptyList(), emptyList(), emptyList(), StageRecord("merge", "x", 1, "h", 1))
        run(4, on = false)
        assertEquals(NamesStage.OFF, sem.stages(4).getValue("names").modelId)
        assertTrue(library.shows().isEmpty())
    }

    @Test
    fun reAnalysingAnEpisodeReplacesWhatItTaughtTheBook() = runTest {
        introductionsNameTheSpeakersAndTeachTheBookTheirVoices()
        // corrected transcript: S1 now introduces nobody; the book keeps only what episode 1 still says
        episode(1, "S0" to "Herzlich willkommen, ich bin Gustav Holm.", "S1" to "Hallo.", "S0" to "Gut.", "S1" to "Ja.")
        run(1)
        assertEquals(
            listOf("Gustav Holm"),
            library.load(SHOW).people.filter { p ->
                p.prints.any { it.episodeId == 1L }
            }.map { it.name },
        )
    }

    @Test
    fun theListenersNameWinsTeachesTheBookAndTakesTheVoiceFromTheWrongPerson() = runTest {
        // Episode 1 named S1 "Lea Sommer" and taught the book her voice; in truth that voice is Ida Jung's.
        introductionsNameTheSpeakersAndTeachTheBookTheirVoices()
        episode(2, "A" to "Weiter geht es.", "B" to "Und mit den Kränen.", "A" to "Genau.", "B" to "Ja.")
        voices.save(2, mapOf("A" to gustav, "B" to lea))
        run(2)
        assertEquals("Lea Sommer", labels(2)["B"])

        choose(2, "B", "Ida Jung")
        assertEquals(mapOf("A" to "Gustav Holm", "B" to "Ida Jung"), labels(2))
        val b = SpeakerNaming.decode(sem.artifact(2, SpeakerNaming.KEY)).getValue("B")
        assertTrue(b.byListener && b.sure)
        assertEquals(setOf("Gustav Holm", "Ida Jung"), library.load(SHOW).people.map { it.name }.toSet())

        episode(3, "X" to "Wie beim letzten Mal.", "X" to "Und weiter.")
        voices.save(3, mapOf("X" to lea))
        run(3)
        assertEquals("Ida Jung", labels(3)["X"], "the next episode knows her")
    }

    @Test
    fun aChoiceSurvivesTheNextAnalysisEvenWhenTheSpeakersAreNumberedAnew() = runTest {
        episode(1, "S1" to "Guten Tag.", "S2" to "Hallo.", "S1" to "Also.", "S2" to "Gut.")
        choose(1, "S2", "Max von der Post")
        choose(1, "S1", null)
        episode(1, "S2" to "Guten Tag.", "S1" to "Hallo.", "S2" to "Also.", "S1" to "Gut.")
        run(1)
        assertEquals(mapOf("S1" to "Max von der Post", "S2" to null), labels(1))
    }

    @Test
    fun leftUnnamedAndTakenBack() = runTest {
        introductionsNameTheSpeakersAndTeachTheBookTheirVoices()
        choose(1, "S1", null)
        assertEquals(mapOf("S0" to "Gustav Holm", "S1" to null), labels(1))
        assertEquals(listOf("Gustav Holm"), library.load(SHOW).people.map { it.name })
        namer().undo(sem, 1, "S1") { saveChoice(1, it) }
        assertEquals("Lea Sommer", labels(1)["S1"])
    }

    @Test
    fun theDiarizerSplitOnePersonTheListenerNamesBothHalves() = runTest {
        episode(1, "S1" to "Guten Tag.", "S2" to "Hallo.", "S3" to "Also.")
        choose(1, "S1", "Gustav Holm")
        choose(1, "S3", "Gustav Holm")
        assertEquals("Gustav Holm", labels(1)["S1"])
        assertEquals("Gustav Holm", labels(1)["S3"])
    }

    @Test
    fun withRecognitionOffAChoiceNamesButTeachesNothing() = runTest {
        episode(1, "S1" to "Ich bin Gustav Holm.", "S2" to "Hallo.")
        voices.save(1, mapOf("S2" to lea))
        choose(1, "S2", "Lea Sommer", on = false)
        // S5-60: the introduction names S1 without any voice.
        assertEquals(mapOf("S1" to "Gustav Holm", "S2" to "Lea Sommer"), labels(1))
        assertTrue(library.shows().isEmpty())
        run(1, on = false)
        assertEquals("Lea Sommer", labels(1)["S2"])
    }

    @Test
    fun choosingDoesNotMakeTheNextAnalysisRepeatTheStage() = runTest {
        introductionsNameTheSpeakersAndTeachTheBookTheirVoices()
        choose(1, "S1", "Ida Jung")
        assertTrue(run(1).ran.isEmpty())
        assertEquals("Ida Jung", labels(1)["S1"])
    }

    private companion object {
        const val TURN_MS = 20_000L
        const val SHOW = 7L
    }
}
