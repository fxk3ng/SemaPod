/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.core.prompts

import app.semapod.ai.api.LanguageTag
import app.semapod.sema.core.llm.PromptLibrary
import app.semapod.sema.core.llm.PromptTemplate

/** The prompt files in `sema-core/prompts/`, compiled in by `:sema-core:generatePrompts`. */
object Prompts {
    val library = PromptLibrary(GeneratedPrompts.ALL)

    fun get(id: String, lang: LanguageTag?): PromptTemplate = library.get(id, lang)

    /** Ids and versions of the given prompts, for stage input hashes: a new prompt version re-runs the stage. */
    fun versionKey(vararg ids: String): String = GeneratedPrompts.ALL.filter {
        it.id in ids
    }.sortedBy { "${it.id}.${it.lang}" }.joinToString(",") { "${it.id}.${it.lang}@${it.version}" }
}

/** English names of languages, for "Write in German" in prompts; unknown tags are passed through. */
object LanguageNames {
    private val NAMES = mapOf(
        "af" to "Afrikaans", "am" to "Amharic", "ar" to "Arabic", "az" to "Azerbaijani", "be" to "Belarusian",
        "bg" to "Bulgarian", "bn" to "Bengali", "bs" to "Bosnian", "ca" to "Catalan", "cs" to "Czech", "cy" to "Welsh",
        "da" to "Danish", "de" to "German", "el" to "Greek", "en" to "English", "es" to "Spanish", "et" to "Estonian",
        "eu" to "Basque", "fa" to "Persian", "fi" to "Finnish", "fil" to "Filipino", "fr" to "French", "ga" to "Irish",
        "gl" to "Galician", "gu" to "Gujarati", "he" to "Hebrew", "hi" to "Hindi", "hr" to "Croatian",
        "hu" to "Hungarian", "hy" to "Armenian", "id" to "Indonesian", "is" to "Icelandic", "it" to "Italian",
        "ja" to "Japanese", "jv" to "Javanese", "ka" to "Georgian", "kk" to "Kazakh", "km" to "Khmer",
        "kn" to "Kannada", "ko" to "Korean", "lo" to "Lao", "lt" to "Lithuanian", "lv" to "Latvian",
        "mk" to "Macedonian", "ml" to "Malayalam", "mn" to "Mongolian", "mr" to "Marathi", "ms" to "Malay",
        "my" to "Burmese", "nb" to "Norwegian", "ne" to "Nepali", "nl" to "Dutch", "nn" to "Norwegian",
        "no" to "Norwegian", "pa" to "Punjabi", "pl" to "Polish", "pt" to "Portuguese", "ro" to "Romanian",
        "ru" to "Russian", "si" to "Sinhala", "sk" to "Slovak", "sl" to "Slovenian", "sq" to "Albanian",
        "sr" to "Serbian", "su" to "Sundanese", "sv" to "Swedish", "sw" to "Swahili", "ta" to "Tamil",
        "te" to "Telugu", "th" to "Thai", "tr" to "Turkish", "uk" to "Ukrainian", "ur" to "Urdu", "uz" to "Uzbek",
        "vi" to "Vietnamese", "yue" to "Cantonese", "zh" to "Chinese", "zu" to "Zulu",
    )
    private val REGIONS = mapOf(
        "pt-BR" to "Brazilian Portuguese",
        "en-GB" to "British English",
        "zh-TW" to "Traditional Chinese",
    )

    fun english(lang: LanguageTag): String = REGIONS[lang.value] ?: NAMES[lang.language] ?: lang.value
}
