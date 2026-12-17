/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.analysis

import app.semapod.sema.core.pipeline.StageId
import app.semapod.sema.core.pipeline.StageTime
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

@RunWith(RobolectricTestRunner::class)
class AnalysisTimesTest {
    @get:Rule
    val folder = TemporaryFolder()

    @Test
    fun timesAreReadBackPerEpisodeAndABrokenLineIsIgnored() = runTest {
        val file = File(folder.root, "no/times.jsonl")
        val times = AnalysisTimes(file)
        val asr = StageTime(StageId.ASR, 1_000, 61_000, StageTime.Result.DONE, mapOf("listen" to 59_000L))
        times.add(7, asr)
        times.add(8, asr.copy(endedMs = 2_000))
        file.appendText("{\"episode\":7,")
        assertEquals(60_000L, AnalysisTimes(file).durations()[7L]?.totalMs)
        assertEquals(1_000L, times.durations()[8L]?.stages?.get(StageId.ASR))
        assertEquals(2, times.changes.value)
        assertEquals(7L to asr, AnalysisTimes.decode(AnalysisTimes.encode(7, asr)))
        assertNull(AnalysisTimes.decode("{}"))
    }

    @Test
    fun theFileDoesNotGrowForever() = runTest {
        val file = File(folder.root, "times.jsonl")
        val line = AnalysisTimes.encode(1, StageTime(StageId.ADS, 0, 1, StageTime.Result.DONE))
        file.writeText((1..9_000).joinToString("\n", postfix = "\n") { line })
        AnalysisTimes(file).add(2, StageTime(StageId.ADS, 0, 1, StageTime.Result.DONE))
        assertEquals(AnalysisTimes.KEEP, file.readLines().size)
    }
}
