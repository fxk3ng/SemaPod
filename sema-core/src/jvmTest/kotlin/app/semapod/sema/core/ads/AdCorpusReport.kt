/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.core.ads

import java.io.File
import java.util.Locale
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * S3-01m: scores every `*.ads.json` in the corpus directory and writes `report.txt` next to them. Runs only on
 * request: `./gradlew :sema-core:jvmTest -PadCorpus --tests '*AdCorpusReport*'` (default directory
 * `testdata/ads-local/`, git-ignored; `-PadCorpus=<dir>` for another).
 */
class AdCorpusReport {
    @Test
    fun report() {
        val dir = System.getProperty("semapod.adCorpus")?.let(::File) ?: return
        val cases = dir.listFiles { f -> f.name.endsWith(".ads.json") }.orEmpty()
            .sortedBy { it.name }
            .map { AdCorpus.parse(it.readText()) }
        val text = AdReportTable.render(cases)
        println(text)
        File(dir, "report.txt").writeText(text + "\n")
    }

    @Test
    fun theTablePoolsAndJudgesTheTargets() {
        val labelled = AdCorpus.parse(
            """{ "name": "a", "durationMs": 3600000, "truth": [ { "startMs": 0, "endMs": 30000 } ],
                 "detected": [ { "startMs": 0, "endMs": 30000, "type": "PREROLL", "confidence": 0.9 } ] }""",
        )
        val text = AdReportTable.render(listOf(labelled, AdCorpus.parse("""{ "name": "u", "durationMs": 1 }""")))
        assertTrue("ALL (1 labelled, 1 not)" in text, text)
        assertTrue("1/1" in text && "1.00" in text, text)
        assertTrue(text.endsWith("→ meets"), text)
    }
}

/** One row per labelled episode, then all of them pooled against PLAN S3-01's targets. */
internal object AdReportTable {
    private const val NAME = 44
    private const val MS_PER_S = 1_000.0
    private const val PERCENT = 100
    private const val ROW = "%-${NAME}s %6s %7s %8s %9s %8s  %s"

    fun render(cases: List<AdCase>): String {
        val scored = cases.mapNotNull { c -> c.score()?.let { c to it } }
        val total = AdScoring.pool(scored.map { it.second })
        val verdict = if (total.meetsTargets) "meets" else "misses"
        return buildString {
            appendLine(f(ROW, "episode", "ads", "recall", "time", "falseSkip", "edgeMed", "labelled by"))
            scored.forEach { (c, s) -> appendLine(row(c.name.take(NAME), s, c.labeledBy)) }
            appendLine(row("ALL (${scored.size} labelled, ${cases.size - scored.size} not)", total, null))
            val target = "recall ≥ ${AdScore.TARGET_RECALL}, false skips < ${pct(AdScore.TARGET_FALSE_SKIP)}"
            append("Targets: $target → $verdict")
        }
    }

    private fun row(name: String, s: AdScore, by: String?) = f(
        ROW,
        name,
        "${s.found}/${s.hits.size}",
        f("%.2f", s.recall),
        pct(s.timeRecall),
        pct(s.falseSkipRate),
        s.medianEdgeErrorMs?.let { f("%.1f s", it / MS_PER_S) } ?: "–",
        by ?: "",
    )

    private fun pct(x: Double) = f("%.1f %%", x * PERCENT)

    private fun f(pattern: String, vararg args: Any?) = String.format(Locale.ROOT, pattern, *args)
}
