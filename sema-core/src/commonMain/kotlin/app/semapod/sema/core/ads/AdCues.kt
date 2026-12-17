/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.core.ads

import app.semapod.ai.api.LanguageTag
import app.semapod.sema.core.text.Lexicon
import app.semapod.sema.core.text.Lexicons
import app.semapod.sema.core.text.Phrases

/**
 * Words that ad reads use and conversation rarely does (S3-01, signal a), in English and German, and since S5-47 in
 * the languages of [Lexicons]. On their own they
 * prove nothing ("Werbung" can be the topic, a news story names a web address), so they only raise the confidence
 * of a passage the classifier already calls an ad ([AdFusion]).
 */
object AdCues {
    /** "Sponsored by", "präsentiert von", "Werbepartner": the read says what it is. */
    const val SPONSOR = "sponsor"

    /** A promo or discount code. */
    const val CODE = "code"

    /** A web address, written or spoken ("example.com/podcast", "punkt de slash"). */
    const val URL = "url"

    /** A price offer: "20 % off", "Prozent Rabatt", "free trial", "gratis testen". */
    const val OFFER = "offer"

    /** Legal small print that only ads carry: "for informational purposes only", "terms apply", "es gelten …". */
    const val DISCLAIMER = "disclaimer"

    private val PATTERNS = mapOf(
        // Phrases that introduce a paid read. Not the bare words ("Werbung", "Anzeige", "supported by", "Partner"):
        // shows talk about advertising, police reports and partners (Bitfunk on smart-TV ads, 2026-12-06).
        SPONSOR to Regex(
            """\b(sponsored by|brought to you by|today'?s sponsor|our sponsors?|thanks to .{1,40} for sponsoring|""" +
                """(?:episode|show|podcast) is (?:supported|presented) by|""" +
                """support for (?:this|the) (?:show|podcast|episode)|""" +
                """werbepartner|unser(?:em|en)? sponsor|(?:präsentiert|unterstützt|gesponsert) von|""" +
                """bezahlte (?:werbung|partnerschaft)|werbung in eigener sache|in kooperation mit|""" +
                """partner (?:dieser|der heutigen) folge)\b""",
            RegexOption.IGNORE_CASE,
        ),
        CODE to Regex(
            """\b(promo ?code|discount code|coupon code|use (?:the )?code|with (?:the )?code|""" +
                """(?:rabatt|gutschein|aktions)-? ?code|mit dem code|code [A-Z0-9]{3,}\b)""",
            RegexOption.IGNORE_CASE,
        ),
        URL to Regex(
            """(\b[\w-]{2,}\.(?:com|de|at|ch|io|net|org|co|fm)(?:/[\w-]+)?\b|""" +
                """\b(?:dot|punkt) (?:com|de|at|ch|io|net|org)\b|\bslash [\w-]+)""",
            RegexOption.IGNORE_CASE,
        ),
        OFFER to Regex(
            """(\d+ ?(?:%|percent|prozent) (?:off|rabatt|günstiger)|\bfree trial\b|\bfirst month free\b|""" +
                """\b(?:kostenlos|gratis) (?:testen|ausprobieren)\b|\bersten monat\b|\bfor free\b)""",
            RegexOption.IGNORE_CASE,
        ),
        DISCLAIMER to Regex(
            """\b(for informational purposes only|(?:terms|restrictions|conditions|exclusions) (?:may )?apply|""" +
                """see (?:site|website|store) for details|not available in all (?:states|areas|countries)|""" +
                """past performance (?:is|does) not|member fdic|""" +
                """es gelten die (?:teilnahme|geschäfts)?bedingungen|nur solange der vorrat reicht|""" +
                """alle angaben ohne gewähr|teilnahmebedingungen unter)\b""",
            RegexOption.IGNORE_CASE,
        ),
    )

    /** Contact lines ("mail us at show@example.com") name addresses that aren't ads. */
    private val CONTACT =
        Regex(
            """\b(e-?mail|mail an|schreibt uns|schreib uns|write to us|email us|contact us)\b""",
            RegexOption.IGNORE_CASE,
        )

    /** Whether the cues of [lang] are known; without, a missing cue says nothing. */
    fun knows(lang: LanguageTag): Boolean = lang.language in LANGUAGES || Lexicons.of(lang) != null

    private val LANGUAGES = setOf("de", "en")

    /** A language's own phrases, compiled once. */
    private class Own(lexicon: Lexicon) {
        val patterns: Map<String, Regex> = with(lexicon.ads) {
            mapOf(SPONSOR to sponsor, CODE to code, URL to url, OFFER to offer, DISCLAIMER to disclaimer)
        }.mapNotNull { (cue, phrase) -> Phrases.regex(listOf(phrase))?.let { cue to it } }.toMap()
        val contact: Regex? = Phrases.regex(listOf(lexicon.ads.contact))
    }

    private val own: Map<Lexicon, Lazy<Own>> = Lexicons.every.associateWith { lazy { Own(it) } }

    /** The cues in [text]: the German and English ones everywhere, and those of the episode's [lang]. */
    fun of(text: String, lang: LanguageTag? = null): Set<String> {
        val mine = Lexicons.of(lang)?.let { own.getValue(it).value }
        val found = PATTERNS.filterValues { it.containsMatchIn(text) }.keys +
            mine?.patterns.orEmpty().filterValues { it.containsMatchIn(text) }.keys
        val contact = CONTACT.containsMatchIn(text) || mine?.contact?.containsMatchIn(text) == true
        return if (contact) found - URL else found
    }
}
