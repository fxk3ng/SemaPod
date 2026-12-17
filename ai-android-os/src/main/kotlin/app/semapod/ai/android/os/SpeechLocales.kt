/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.ai.android.os

import app.semapod.ai.api.LanguageTag
import java.util.Locale

/**
 * Which recognizer locales to try for an episode language. ML Kit speech wants a region ("de-DE"), while feeds
 * usually declare only the language ("de"): try the device's region for that language, then the language's main
 * region, then the bare language.
 */
object SpeechLocales {
    /** Every language the recogniser might know, with the region to ask for when a feed names none. */
    private val mainRegion = mapOf(
        "af" to "ZA", "am" to "ET", "ar" to "SA", "az" to "AZ", "be" to "BY", "bg" to "BG", "bn" to "BD",
        "bs" to "BA", "ca" to "ES", "cs" to "CZ", "cy" to "GB", "da" to "DK", "de" to "DE", "el" to "GR",
        "en" to "US", "es" to "ES", "et" to "EE", "eu" to "ES", "fa" to "IR", "fi" to "FI", "fil" to "PH",
        "fr" to "FR", "ga" to "IE", "gl" to "ES", "gu" to "IN", "he" to "IL", "hi" to "IN", "hr" to "HR",
        "hu" to "HU", "hy" to "AM", "id" to "ID", "is" to "IS", "it" to "IT", "ja" to "JP", "jv" to "ID",
        "ka" to "GE", "kk" to "KZ", "km" to "KH", "kn" to "IN", "ko" to "KR", "lo" to "LA", "lt" to "LT",
        "lv" to "LV", "mk" to "MK", "ml" to "IN", "mn" to "MN", "mr" to "IN", "ms" to "MY", "my" to "MM",
        "nb" to "NO", "ne" to "NP", "nl" to "NL", "pa" to "IN", "pl" to "PL", "pt" to "BR", "ro" to "RO",
        "ru" to "RU", "si" to "LK", "sk" to "SK", "sl" to "SI", "sq" to "AL", "sr" to "RS", "su" to "ID",
        "sv" to "SE", "sw" to "KE", "ta" to "IN", "te" to "IN", "th" to "TH", "tr" to "TR", "uk" to "UA",
        "ur" to "PK", "uz" to "UZ", "vi" to "VN", "zh" to "CN", "zu" to "ZA",
    )

    /** Norwegian feeds say "no", the recogniser "nb". */
    private val synonyms = mapOf("no" to "nb", "nn" to "nb", "tl" to "fil", "cmn" to "zh")

    /** ML Kit's own names for Mandarin. */
    private val mandarin = listOf("cmn-Hans-CN", "cmn-Hant-TW")

    /** S5-46: one entry per language; [candidates] tries the regions. */
    val languages: List<String> get() = mainRegion.keys.toList()

    fun candidates(lang: LanguageTag?, device: Locale): List<Locale> {
        val tag = lang?.value ?: return listOf(device)
        val language = lang.language.lowercase().let { synonyms[it] ?: it }
        return buildList {
            if ('-' in tag) add(Locale.forLanguageTag(tag))
            if (device.language == language && device.country.isNotEmpty()) add(locale(language, device.country))
            if (language == "zh") addAll(mandarin(tag))
            mainRegion[language]?.let { add(locale(language, it)) }
            add(locale(language, ""))
        }.distinct()
    }

    /** Traditional script first for Taiwan and Hong Kong. */
    private fun mandarin(tag: String): List<Locale> {
        val traditional = listOf("TW", "HK", "Hant").any { it in tag.split('-') }
        return (if (traditional) mandarin.reversed() else mandarin).map(Locale::forLanguageTag)
    }

    // Locale.of needs API 36.
    private fun locale(language: String, region: String): Locale =
        Locale.Builder().setLanguage(language).setRegion(region).build()
}
