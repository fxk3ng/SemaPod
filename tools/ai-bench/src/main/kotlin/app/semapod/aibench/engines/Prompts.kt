/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.aibench.engines

import app.semapod.aibench.data.LlmCase
import app.semapod.aibench.data.LlmTask
import org.json.JSONObject
import java.util.Locale

/**
 * Bench prompts. English instructions, content in the episode language; output is a small JSON object.
 * The input is fenced between <<< and >>> so fakes and scorers can find it.
 */
object Prompts {
    const val MAX_OUTPUT_TOKENS = 64

    fun build(case: LlmCase): String {
        val language = Locale.forLanguageTag(case.lang).getDisplayLanguage(Locale.ENGLISH)
        return when (case.task) {
            LlmTask.AD_CLASSIFY ->
                """
                |You classify podcast transcript excerpts. "ad" means a paid advertisement or sponsor read,
                |including ads read by the host. Everything else is "content".
                |Answer with JSON only: {"label": "ad" or "content", "confidence": a number from 0 to 1}.
                |Excerpt ($language):
                |<<<
                |${case.input}
                |>>>
                """.trimMargin()

            LlmTask.CHAPTER_TITLE ->
                """
                |Write a chapter title for this podcast transcript excerpt. Be specific: name the actual topic,
                |no filler such as "Introduction" or "Discussion". At most 8 words, written in $language.
                |Answer with JSON only: {"title": "..."}.
                |<<<
                |${case.input}
                |>>>
                """.trimMargin()
        }
    }

    fun fencedInput(prompt: String): String = prompt.substringAfter("<<<", "").substringBefore(">>>", "")

    /** First {...} object in [text], parsed, or null if the model produced no valid JSON. */
    fun parseJson(text: String): JSONObject? {
        val start = text.indexOf('{')
        val end = text.lastIndexOf('}')
        if (start < 0 || end <= start) return null
        return runCatching { JSONObject(text.substring(start, end + 1)) }.getOrNull()
    }
}
