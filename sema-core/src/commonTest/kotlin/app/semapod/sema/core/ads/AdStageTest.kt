/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.core.ads

import app.semapod.ai.api.AiProviders
import app.semapod.ai.api.AiUnavailableException
import app.semapod.ai.api.DefaultCapabilityRouter
import app.semapod.ai.api.LlmRequest
import app.semapod.sema.core.llm.InMemoryLlmCache
import app.semapod.sema.core.llm.LlmRunner
import app.semapod.sema.core.llm.ScriptedLlm
import app.semapod.sema.core.llm.ok
import app.semapod.sema.core.pipeline.InMemoryChunks
import app.semapod.sema.core.pipeline.InMemorySem
import app.semapod.sema.core.pipeline.PipelineOutcome
import app.semapod.sema.core.pipeline.PipelinePaused
import app.semapod.sema.core.pipeline.PipelineRunner
import app.semapod.sema.core.pipeline.PipelineStage
import app.semapod.sema.core.pipeline.StageContext
import app.semapod.sema.core.pipeline.StageId
import app.semapod.sema.core.sem.AdSegment
import app.semapod.sema.core.sem.AdType
import app.semapod.sema.core.sem.SemWord
import app.semapod.sema.core.sem.StageRecord
import app.semapod.sema.core.tuning.AdSearch
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class AdStageTest {
    /** 40 talk sentences and a 5-sentence read after the 20th; a word every 400 ms. */
    private val sentences = List(20) { "Heute sprechen wir ausführlich über das wichtige Thema Nummer $it." } +
        listOf(
            "Diese Folge wird unterstützt von Acme, dem besten Sockenhersteller überhaupt.",
            "Acme Socken halten warm und sind besonders bequem im Winter.",
            "Mit dem Code SEMA gibt es zwanzig Prozent Rabatt bei Acme.",
            "Einfach auf acme.de gehen und den Code SEMA eingeben bitte.",
            "Vielen Dank an Acme für die Unterstützung dieser Folge heute.",
        ) +
        List(20) { "Danach sprechen wir ausführlich über das wichtige Thema Nummer ${it + 20}." }
    private val words = sentences.flatMap { it.split(" ") }.mapIndexed { i, w ->
        val start = 40_000L + i * 400L // after a 40 s inserted pre-roll
        SemWord(w, start, start + 300, 0.8f, lang = "de")
    }
    private val readFirstWord = sentences.take(20).sumOf { it.split(" ").size }
    private val readStartMs = words[readFirstWord].startMs
    private val readEndMs = words[readFirstWord + sentences.subList(20, 25).sumOf { it.split(" ").size } - 1].endMs
    private val preRoll = AdSegment(0, 40_000, AdType.DAI, null, 0.9f, setOf("sync"))

    /** Marks the lines that mention Acme, like a well-behaved model; windows are small, so the read spans two. */
    private fun model() = ScriptedLlm("nano", maxInputTokens = 500) { req, _ -> ok(answer(req)) }

    private fun answer(req: LlmRequest): String {
        val acme = Regex("""\[(\d+)] ([^\n]*)""").findAll(req.prompt)
            .filter { "Acme" in it.groupValues[2] || "acme" in it.groupValues[2] || "SEMA" in it.groupValues[2] }
            .map { it.groupValues[1].toInt() }.toList()
        if (acme.isEmpty()) return """{"ads": []}"""
        return """{"ads": [{"first": ${acme.min()}, "last": ${acme.max()}, "sponsor": "Acme", """ +
            """"quote": "Mit dem Code SEMA gibt es zwanzig Prozent Rabatt"}]}"""
    }

    private suspend fun run(
        llm: ScriptedLlm?,
        syncModel: String = "mlkit-speech-basic",
        search: AdSearch = AdSearch.EVERYWHERE,
    ): Pair<InMemorySem, PipelineOutcome> {
        val sem = InMemorySem()
        sem.saveSynced(EP, words, listOf(preRoll), "sync", "{}", StageRecord("sync", syncModel, 2, "h", 1))
        val router = DefaultCapabilityRouter(AiProviders(llm = listOfNotNull(llm)))
        val stage = AdStage(LlmRunner(router, InMemoryLlmCache()), router) { search }
        val outcome = PipelineRunner(listOf(stage), sem, InMemoryChunks()) { 1L }.run(EP)
        return sem to outcome
    }

    @Test
    fun aReadWithCuesIsFoundToTheSentenceAndSkippableAndTheInsertedAdStays() = runTest {
        val llm = model()
        val (sem, _) = run(llm)
        val model = sem.load(EP)
        val read = model.ads.single { it.type == AdType.HOST_READ }
        assertEquals(readStartMs to readEndMs, read.startMs to read.endMs)
        assertEquals("Acme", read.sponsor)
        assertTrue(read.confidence >= SKIP, "confidence ${read.confidence}")
        assertEquals(preRoll, model.ads.single { it.type == AdType.DAI })
        assertEquals("nano", model.stages.getValue(StageId.ADS.key).modelId)
        assertTrue(llm.requests.size >= 2, "expected several windows, got ${llm.requests.size}")
    }

    /** S5-45: fewer questions, and a read that names its sponsor is found to the same sentence. */
    @Test
    fun searchingOnlyLikelyPlacesAsksLessAndFindsTheSameRead() = runTest {
        val everywhere = model()
        val likely = model()
        val (all, _) = run(everywhere)
        val (some, _) = run(likely, search = AdSearch.LIKELY)
        val (fewer, full) = likely.requests.size to everywhere.requests.size
        assertTrue(fewer < full, "$fewer of $full")
        assertEquals(all.load(EP).ads, some.load(EP).ads)
    }

    @Test
    fun likelyWindowsAreTheHintedOnesTheirNeighboursAndBothEnds() {
        val windows = List(10) { it * 10..it * 10 + 12 } // neighbours overlap by three lines
        assertEquals(setOf(0, 9), AdStage.likelyWindows(windows, emptyList()))
        assertEquals(setOf(0, 4, 5, 6, 9), AdStage.likelyWindows(windows, listOf(55)))
        assertEquals(setOf(0, 1, 2, 9), AdStage.likelyWindows(windows, listOf(5, 11)))
        assertEquals(emptySet(), AdStage.likelyWindows(emptyList(), emptyList()))
    }

    /** S5-44: a later early pass knows more of the episode; what the model has read already isn't asked again. */
    @Test
    fun aSecondEarlyPassAsksOnlyAboutTheNewStretches() = runTest {
        val llm = model()
        val router = DefaultCapabilityRouter(AiProviders(llm = listOf(llm)))
        val ads = AdStage(LlmRunner(router, InMemoryLlmCache()), router)
        val start = words.first { it.startMs >= readStartMs - 20_000 }.startMs
        val region = words.filter { it.startMs in start..readEndMs + 20_000 }
        val before = words.filter { it.endMs < start - TranscriptLines.RUN_GAP_MS }
        val sem = InMemorySem()
        val asked = mutableListOf<Int>()
        val asr = object : PipelineStage {
            override val id = StageId.ASR
            override val version = 1

            override suspend fun inputHash(ctx: StageContext) = "a"

            override suspend fun run(ctx: StageContext, inputHash: String) {
                listOf(region, before + region).forEach {
                    val found = ads.early(ctx, it)
                    assertEquals(listOf(readStartMs to readEndMs), found.map { ad -> ad.startMs to ad.endMs })
                    asked += llm.requests.size
                }
                ctx.sem.saveWords(ctx.episodeId, words, ctx.stageRecord("rec", version, inputHash))
            }
        }
        PipelineRunner(listOf(asr), sem, InMemoryChunks()) { 1L }.run(EP)
        assertTrue(llm.requests.drop(asked[0]).isNotEmpty())
        assertTrue(llm.requests.drop(asked[0]).none { "acme.de" in it.prompt }, "the read was asked again")
    }

    /** S3-01h: ASR hands over the ad regions' words; their ads count at once, and the full pass replaces them. */
    @Test
    fun anEarlyPassStoresAdsTheFullPassReplacesAndNeverOverwritesAFullPass() = runTest {
        val sem = InMemorySem()
        sem.saveSynced(EP, emptyList(), listOf(preRoll), "sync", "{}", StageRecord("sync", "skip:x", 2, "h", 1))
        val router = DefaultCapabilityRouter(AiProviders(llm = listOf(model())))
        val ads = AdStage(LlmRunner(router, InMemoryLlmCache()), router)
        var asrInput = "a"
        val asr = object : PipelineStage {
            override val id = StageId.ASR
            override val version = 1

            override suspend fun inputHash(ctx: StageContext) = asrInput

            override suspend fun run(ctx: StageContext, inputHash: String) {
                ads.early(ctx, words)
                ctx.sem.saveWords(ctx.episodeId, words, ctx.stageRecord("rec", version, inputHash))
            }
        }
        PipelineRunner(listOf(asr), sem, InMemoryChunks()) { 1L }.run(EP)
        val early = sem.load(EP)
        assertTrue(early.ads.single { it.type == AdType.HOST_READ }.confidence >= SKIP)
        assertEquals(preRoll, early.ads.single { it.type == AdType.DAI })
        assertTrue(early.stages.getValue(StageId.ADS.key).modelId.startsWith(AdStage.EARLY))

        PipelineRunner(listOf(asr, ads), sem, InMemoryChunks()) { 2L }.run(EP)
        assertEquals("nano", sem.load(EP).stages.getValue(StageId.ADS.key).modelId) // the full pass ran

        asrInput = "b" // ASR runs again (e.g. a new recognizer): its early pass keeps the full result
        PipelineRunner(listOf(asr), sem, InMemoryChunks()) { 3L }.run(EP)
        assertEquals("nano", sem.load(EP).stages.getValue(StageId.ADS.key).modelId)
    }

    /**
     * 2026-12-07, 38004: ASR resumed with AICore busy, and its early pass replaced a 0.95 read with cues at 0.6
     * (not skipped) and dropped two marks. A busy early pass keeps what the earlier one found.
     */
    @Test
    fun aBusyEarlyPassKeepsWhatAnEarlierOneFound() = runTest {
        val sem = InMemorySem()
        sem.saveSynced(EP, emptyList(), listOf(preRoll), "sync", "{}", StageRecord("sync", "skip:x", 2, "h", 1))
        fun stage(llm: ScriptedLlm): AdStage {
            val router = DefaultCapabilityRouter(AiProviders(llm = listOf(llm)))
            return AdStage(LlmRunner(router, InMemoryLlmCache()), router)
        }
        var ads = stage(ScriptedLlm("nano", maxInputTokens = 500) { req, _ -> ok(answer(req)) })
        val asr = object : PipelineStage {
            override val id = StageId.ASR
            override val version = 1

            override suspend fun inputHash(ctx: StageContext) = "a"

            override suspend fun run(ctx: StageContext, inputHash: String) {
                ads.early(ctx, words)
                throw PipelinePaused("interrupted") // ASR goes on later
            }
        }
        PipelineRunner(listOf(asr), sem, InMemoryChunks()) { 1L }.run(EP)
        val first = sem.load(EP).ads.single { it.type == AdType.HOST_READ }
        assertTrue(first.confidence >= SKIP, "$first")

        ads = stage(
            ScriptedLlm("nano") { _, _ ->
                throw AiUnavailableException(AiUnavailableException.Reason.BUSY, "background")
            },
        )
        PipelineRunner(listOf(asr), sem, InMemoryChunks()) { 2L }.run(EP)
        val model = sem.load(EP)
        assertEquals("early:cues:busy", model.stages.getValue(StageId.ADS.key).modelId)
        val read = model.ads.filter { it.type == AdType.HOST_READ }.maxBy { it.confidence }
        assertTrue(read.confidence >= first.confidence && AdStage.KEPT in read.signals, "$read")
        assertTrue(read.startMs <= first.startMs && read.endMs >= first.endMs, "$read")
    }

    /** A full pass whose model fails on the read's windows doesn't demote the read the early pass could skip. */
    @Test
    fun anEarlySkipSurvivesAFullPassThatFailedOnItsWindows() = runTest {
        val sem = InMemorySem()
        sem.saveSynced(EP, emptyList(), listOf(preRoll), "sync", "{}", StageRecord("sync", "skip:x", 2, "h", 1))
        fun stage(llm: ScriptedLlm): AdStage {
            val router = DefaultCapabilityRouter(AiProviders(llm = listOf(llm)))
            return AdStage(LlmRunner(router, InMemoryLlmCache()), router)
        }
        val ads = stage(ScriptedLlm("nano", maxInputTokens = 500) { req, _ -> ok(answer(req)) })
        val asr = object : PipelineStage {
            override val id = StageId.ASR
            override val version = 1

            override suspend fun inputHash(ctx: StageContext) = "a"

            override suspend fun run(ctx: StageContext, inputHash: String) {
                ads.early(ctx, words)
                ctx.sem.saveWords(ctx.episodeId, words, ctx.stageRecord("rec", version, inputHash))
            }
        }
        PipelineRunner(listOf(asr), sem, InMemoryChunks()) { 1L }.run(EP)
        assertTrue(sem.load(EP).ads.single { it.type == AdType.HOST_READ }.confidence >= SKIP)

        val failing = stage(
            ScriptedLlm("nano", maxInputTokens = 500) { req, _ ->
                ok(
                    if ("Acme" in
                        req.prompt
                    ) {
                        "no json"
                    } else {
                        answer(req)
                    },
                )
            },
        )
        PipelineRunner(listOf(asr, failing), sem, InMemoryChunks()) { 2L }.run(EP)
        val model = sem.load(EP)
        assertTrue(model.stages.getValue(StageId.ADS.key).modelId.contains("failed"))
        val read = model.ads.filter { it.type == AdType.HOST_READ }.maxBy { it.confidence }
        assertTrue(read.confidence >= SKIP && AdStage.KEPT in read.signals, "$read")
        assertTrue(read.startMs <= readStartMs && read.endMs >= readEndMs - 1_000, "$read")
        assertEquals(preRoll, model.ads.single { it.type == AdType.DAI })
    }

    @Test
    fun withoutAnLlmCuesOnlyMark() = runTest {
        val (sem, _) = run(llm = null)
        val model = sem.load(EP)
        val marks = model.ads.filter { it.type == AdType.HOST_READ }
        assertTrue(marks.isNotEmpty() && marks.all { it.confidence < SKIP })
        assertTrue(model.stages.getValue(StageId.ADS.key).modelId.startsWith("cues:"))
    }

    @Test
    fun aWindowWithUnusableAnswersCountsAsNoAdsTheOthersStay() = runTest {
        var calls = 0
        val flaky = ScriptedLlm("nano", maxInputTokens = 500) { req, _ ->
            calls++
            ok(if ("Thema Nummer 0." in req.prompt) "not json at all" else answer(req))
        }
        val (sem, _) = run(flaky)
        val model = sem.load(EP)
        assertEquals(1, model.ads.count { it.type == AdType.HOST_READ })
        assertTrue(model.stages.getValue(StageId.ADS.key).modelId.endsWith("(1 failed)"))
    }

    @Test
    fun aCuesFallbackIsRetriedWhileAModelExists() = runTest {
        val (sem, _) = run(ScriptedLlm("nano") { _, _ -> ok("never json") })
        assertTrue(sem.load(EP).stages.getValue(StageId.ADS.key).modelId.startsWith("cues:"))
        val router = DefaultCapabilityRouter(AiProviders(llm = listOf(model())))
        val stage = AdStage(LlmRunner(router, InMemoryLlmCache()), router)
        val again = PipelineRunner(listOf(stage), sem, InMemoryChunks()) { 2L }.run(EP)
        assertEquals(listOf(StageId.ADS), (again as PipelineOutcome.Done).ran)
        assertEquals("nano", sem.load(EP).stages.getValue(StageId.ADS.key).modelId)
    }

    @Test
    fun feedTimelineWordsOnlyMark() = runTest {
        val (sem, _) = run(model(), syncModel = "skip:no recognizer")
        val read = sem.load(EP).ads.single { it.type == AdType.HOST_READ }
        assertTrue(read.confidence < SKIP)
    }

    /** S3-01 d: episode 1 analysed with the model leaves a print; episode 2 (same read, no model) finds it. */
    @Test
    fun aReadRememberedFromAnEarlierEpisodeSkipsWithoutTheModel() = runTest {
        val (sem, _) = run(model())
        val prints = ReadPrints.decode(sem.artifact(EP, ReadPrints.ARTIFACT_KEY)!!)
        assertEquals(listOf("Acme"), prints.map { it.sponsor })
        sem.saveSynced(EP2, words, emptyList(), "sync", "{}", StageRecord("sync", "mlkit-speech-basic", 2, "h", 1))
        val router = DefaultCapabilityRouter(AiProviders(llm = emptyList()))
        val memory = AdMemory { id -> if (id == EP2) ShowAdMemory(prints) else ShowAdMemory.EMPTY }
        val stage = AdStage(LlmRunner(router, InMemoryLlmCache()), router, memory)
        PipelineRunner(listOf(stage), sem, InMemoryChunks()) { 2L }.run(EP2)
        val read = sem.load(EP2).ads.single { it.type == AdType.HOST_READ }
        assertTrue("memory" in read.signals && read.confidence >= SKIP, "${read.signals} ${read.confidence}")
        assertEquals(readStartMs to readEndMs, read.startMs to read.endMs)
    }

    /** S5-60: a new episode of the show changes the memory; the ads of the older ones stay as they are. */
    @Test
    fun aGrowingMemoryDoesNotFindTheAdsAgain() = runTest {
        val (sem, _) = run(model())
        val prints = ReadPrints.decode(sem.artifact(EP, ReadPrints.ARTIFACT_KEY)!!)
        val router = DefaultCapabilityRouter(AiProviders(llm = listOf(model())))
        val stage = AdStage(LlmRunner(router, InMemoryLlmCache()), router, { ShowAdMemory(prints) })
        val again = PipelineRunner(listOf(stage), sem, InMemoryChunks()) { 2L }.run(EP)
        assertEquals(emptyList(), (again as PipelineOutcome.Done).ran)
    }

    @Test
    fun aBusyModelPausesInsteadOfSettlingForCues() = runTest {
        val busy = ScriptedLlm("nano") { _, _ ->
            throw AiUnavailableException(AiUnavailableException.Reason.BUSY, "background")
        }
        val (sem, outcome) = run(busy)
        assertIs<PipelineOutcome.Paused>(outcome)
        assertEquals(null, sem.load(EP).stages[StageId.ADS.key])
    }

    @Test
    fun decodeDropsRangesOutsideTheWindowAndUnquotedOnes() {
        val lines = List(12) { TranscriptLine(it * 5_000L, it * 5_000L + 4_000, "Wir reden über Thema $it.") }
            .toMutableList().also { it[4] = TranscriptLine(20_000, 24_000, "Mit dem Code SEMA gibt es Rabatt.") }
        val json = kotlinx.serialization.json.Json.parseToJsonElement(
            """{"ads": [{"first": 3, "last": 5, "sponsor": "Sema", "quote": "mit dem Code SEMA"}, """ +
                """{"first": 9, "last": 12, "sponsor": "X", "quote": "Thema 9"}, """ +
                """{"first": 6, "last": 4, "sponsor": "X", "quote": "Thema"}, """ +
                """{"first": 7, "last": 8, "sponsor": "Max", "quote": "use code MAX for twenty percent off"}, """ +
                // Bitfunk and Signal Stories on the Pixel: the model flagged talk with no brand behind it.
                """{"first": 1, "last": 2, "sponsor": "unspecified (implied advertising)", "quote": "Thema 1"}, """ +
                """{"first": 1, "last": 2, "sponsor": "N/A", "quote": "Wir reden über Thema 1"}, """ +
                """{"first": 1, "last": 2, "quote": "Wir reden über Thema 1"}]}""",
        )
        assertEquals(listOf(LineSpan(3, 5, "Sema")), AdStage.decode(json, 0..10, lines))
    }

    private companion object {
        const val EP = 7L
        const val EP2 = 8L
        const val SKIP = 0.8f
    }
}
