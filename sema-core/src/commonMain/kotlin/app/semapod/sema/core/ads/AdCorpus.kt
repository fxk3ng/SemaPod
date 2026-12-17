/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.core.ads

import app.semapod.sema.core.ads.AdScoring.Span
import app.semapod.sema.core.sem.AdSegment
import app.semapod.sema.core.sem.AdType
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long

/**
 * S3-01m: one labelled episode of the ad corpus. `scripts/export_ads.py` writes the phone's detections and the
 * publisher's chapters; a person fills `truth` with the real ads (start, end in ms; `kind` and `note` are free).
 * `truth: null` means not labelled yet; an empty list means labelled, no ads. The report is `AdCorpusReport` (jvmTest).
 *
 * ```json
 * { "name": "...", "durationMs": 3600000, "labeledBy": "felix",
 *   "truth": [ { "startMs": 0, "endMs": 31000, "kind": "preroll", "note": "..." } ],
 *   "detected": [ { "startMs": 0, "endMs": 30500, "type": "PREROLL", "confidence": 0.9, "signals": ["llm"] } ],
 *   "chapters": [ { "startMs": 0, "endMs": 60000, "title": "Intro" } ] }
 * ```
 */
data class AdCase(
    val name: String,
    val durationMs: Long,
    val truth: List<Span>?,
    val detected: List<AdSegment>,
    val chapters: List<SponsorChapters.Chapter>,
    val labeledBy: String?,
) {
    /** What the player skips by default in this episode. */
    val skipped: List<Span>
        get() = AdScoring.skipped(detected, SponsorChapters.find(chapters, durationMs))

    /** The score against [truth], null while unlabelled. */
    fun score(): AdScore? = truth?.let { AdScoring.score(it, skipped, durationMs) }
}

object AdCorpus {
    private val json = Json { ignoreUnknownKeys = true }

    fun parse(text: String): AdCase {
        val o = json.parseToJsonElement(text).jsonObject
        return AdCase(
            name = o.string("name") ?: "?",
            durationMs = o.getValue("durationMs").jsonPrimitive.long,
            truth = (o["truth"] as? JsonArray)?.map { it.jsonObject.let { t -> Span(t.ms("startMs"), t.ms("endMs")) } },
            detected = o.array("detected").map {
                val d = it.jsonObject
                AdSegment(
                    startMs = d.ms("startMs"),
                    endMs = d.ms("endMs"),
                    type = AdType.valueOf(d.string("type") ?: AdType.MIDROLL.name),
                    sponsor = d.string("sponsor"),
                    confidence = d.getValue("confidence").jsonPrimitive.content.toFloat(),
                    signals = d.array("signals").map { s -> s.jsonPrimitive.content }.toSet(),
                )
            },
            chapters = o.array("chapters").map {
                val c = it.jsonObject
                SponsorChapters.Chapter(
                    c.ms("startMs"),
                    c["endMs"]?.jsonPrimitive?.contentOrNull?.toLong(),
                    c.string("title") ?: "",
                )
            },
            labeledBy = o.string("labeledBy"),
        )
    }

    private fun JsonObject.string(key: String): String? = this[key]?.jsonPrimitive?.contentOrNull

    private fun JsonObject.ms(key: String): Long = getValue(key).jsonPrimitive.long

    private fun JsonObject.array(key: String): List<kotlinx.serialization.json.JsonElement> =
        (this[key] as? JsonArray)?.jsonArray ?: emptyList()
}
