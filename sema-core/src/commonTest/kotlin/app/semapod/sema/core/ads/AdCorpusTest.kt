/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.core.ads

import app.semapod.sema.core.ads.AdScoring.Span
import app.semapod.sema.core.sem.AdType
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class AdCorpusTest {
    private val labelled = """
        { "name": "Show – Ep 1", "durationMs": 3600000, "labeledBy": "felix",
          "truth": [ { "startMs": 0, "endMs": 30000, "kind": "preroll" },
                     { "startMs": 1800000, "endMs": 1860000, "kind": "host_read", "note": "promo code" } ],
          "detected": [ { "startMs": 0, "endMs": 30000, "type": "PREROLL", "confidence": 0.92, "signals": ["llm"] },
                        { "startMs": 900000, "endMs": 920000, "type": "MIDROLL", "confidence": 0.5 } ],
          "chapters": [ { "startMs": 1790000, "endMs": 1865000, "title": "Sponsors" },
                        { "startMs": 1865000, "title": "Interview" } ],
          "extra": "ignored" }
    """.trimIndent()

    @Test
    fun aLabelledEpisodeParsesAndScores() {
        val c = AdCorpus.parse(labelled)
        assertEquals("Show – Ep 1", c.name)
        assertEquals(listOf(Span(0, 30_000), Span(1_800_000, 1_860_000)), c.truth)
        assertEquals(AdType.PREROLL, c.detected.first().type)
        assertEquals(setOf("llm"), c.detected.first().signals)
        assertNull(c.chapters[1].endMs)
        // The weak detection doesn't skip; the sponsor chapter covers the host read (and 15 s of content).
        assertEquals(listOf(Span(0, 30_000), Span(1_790_000, 1_865_000)), c.skipped)
        val s = c.score()!!
        assertEquals(1.0, s.recall)
        assertEquals(15_000L, s.falseSkipMs)
    }

    @Test
    fun unlabelledIsNotScoredButEmptyTruthIs() {
        val unlabelled = AdCorpus.parse("""{ "name": "u", "durationMs": 1000, "truth": null }""")
        assertNull(unlabelled.score())
        val noAds = AdCorpus.parse("""{ "name": "n", "durationMs": 1000, "truth": [] }""")
        assertEquals(1.0, noAds.score()!!.recall)
    }
}
