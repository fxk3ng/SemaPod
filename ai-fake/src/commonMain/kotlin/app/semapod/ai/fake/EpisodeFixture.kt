/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.ai.fake

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * Ground truth for one test episode. Fakes replay it deterministically, so pipeline tests in sema-core can
 * assert exact chapters, ads and speakers. Times in ms. Golden fixtures live in testdata/ (S2).
 */
@Serializable
data class EpisodeFixture(
    val language: String,
    val durationMs: Long,
    val words: List<FixtureWord> = emptyList(),
    val regions: List<FixtureRegion> = emptyList(),
    val turns: List<FixtureTurn> = emptyList(),
    /** LLM replies: the first rule whose [LlmRule.match] occurs in the prompt wins. */
    val llm: List<LlmRule> = emptyList(),
    val llmDefault: String = "{}",
    /** Words per ASR segment. */
    val segmentWords: Int = DEFAULT_SEGMENT_WORDS,
) {
    companion object {
        const val DEFAULT_SEGMENT_WORDS = 12
        private val json = Json { ignoreUnknownKeys = true }

        fun parse(text: String): EpisodeFixture = json.decodeFromString(serializer(), text)
    }
}

@Serializable
data class FixtureWord(val w: String, val s: Long, val e: Long, val c: Float = 1f)

@Serializable
data class FixtureRegion(val s: Long, val e: Long, val kind: String)

@Serializable
data class FixtureTurn(val s: Long, val e: Long, val speaker: String)

@Serializable
data class LlmRule(val match: String, val response: String)
