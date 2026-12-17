/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.core.text

import app.semapod.ai.api.LanguageTag

/**
 * Every language with its own word lists (S5-47). German and English aren't here: their phrases came first, were
 * tuned on real episodes and stay where they are used; they apply to every episode, whatever its language. The other
 * lists were written for this, not taken from episodes, and no native speaker has checked them.
 */
object Lexicons {
    private val all: Map<String, Lexicon> = mapOf(
        "nl" to DUTCH,
        "sv" to SWEDISH,
        "da" to DANISH,
        "nb" to NORWEGIAN,
        "fr" to FRENCH,
        "es" to SPANISH,
        "it" to ITALIAN,
        "pt" to PORTUGUESE,
        "ro" to ROMANIAN,
        "ca" to CATALAN,
        "pl" to POLISH,
        "cs" to CZECH,
        "ru" to RUSSIAN,
        "uk" to UKRAINIAN,
        "fi" to FINNISH,
        "hu" to HUNGARIAN,
        "tr" to TURKISH,
        "el" to GREEK,
        "id" to INDONESIAN,
        "vi" to VIETNAMESE,
        "ar" to ARABIC,
        "hi" to HINDI,
        "ja" to JAPANESE,
        "zh" to CHINESE,
        "ko" to KOREAN,
        "th" to THAI,
    )

    val languages: Set<String> get() = all.keys
    val every: Collection<Lexicon> get() = all.values

    /** Null for German, English and languages without a list. */
    fun of(lang: LanguageTag?): Lexicon? = of(lang?.language)

    fun of(language: String?): Lexicon? = all[SAME[language] ?: language]

    /** [phrase] of every language, for texts too short to tell theirs. */
    fun anyOf(phrase: (Lexicon) -> String): List<String> = all.values.map(phrase)

    /** Languages close enough to share a list. */
    private val SAME = mapOf("no" to "nb", "nn" to "nb", "sk" to "cs", "ms" to "id", "cmn" to "zh", "yue" to "zh")
}
