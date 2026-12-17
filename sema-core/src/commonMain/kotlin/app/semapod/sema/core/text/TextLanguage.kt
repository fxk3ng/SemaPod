/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.core.text

import app.semapod.ai.api.LanguageTag
import app.semapod.sema.core.sem.SemWord

/**
 * The language of a text from its function words (S5-12c). A podcast transcript has thousands of them, so the
 * profile is unambiguous for the languages below and those of [Lexicons]; short texts (a title, a summary) decide only
 * when the evidence is clear. Where the script alone names the language, it decides ([Scripts]). No model, no network,
 * the same answer every time.
 */
object TextLanguage {
    private val WORD = Regex("""\p{L}+(?:['’]\p{L}+)?""")

    private val STOP: Map<String, Set<String>> = mapOf(
        "de" to "der die das und ist nicht ich du wir sie es ein eine einen dem den des mit auf für von zu im auch " +
            "aber dass wenn wie was noch nur schon oder sich bei aus nach mal ja so doch dann hat haben sind war",
        "en" to "the and is are was were not you we they it a an of to in on for with that this but if what " +
            "just so have has had do does i be been there their or about from at by",
        "fr" to "le la les et est sont pas je tu nous vous ils elle un une des du de dans pour avec que qui " +
            "ce cette mais si on au aux sur très bien",
        "es" to "el la los las y es son no yo tú nosotros ellos un una unos de del en para con que qué pero si " +
            "por como muy también está",
        "it" to "il lo la gli le e è sono non io tu noi voi loro un una di del della in per con che ma se come " +
            "anche questo molto sì",
        "nl" to "de het een en is zijn niet ik je jij wij we ze van te in op voor met dat dit maar als wat ook " +
            "nog wel er",
        "pt" to "o a os as e é são não eu tu nós eles um uma de do da em para com que mas se como também muito " +
            "está isso",
        "sv" to "och är inte jag du vi de det en ett av till på för med att som men om vad också har var",
        "pl" to "i jest nie ja ty my oni to w na z że do jak ale się tak co już czy",
    ).mapValues { (_, v) -> v.split(' ').toSet() } +
        (Lexicons.languages - Scripts.known).associateWith { Lexicons.of(it)!!.functionWords }

    private val ALL_STOP: Set<String> = STOP.values.flatten().toSet()

    /** The function words of any language in a text, with their number. */
    private class Hits(words: Sequence<String>) {
        private val words: Map<String, Int> = words.filter { it in ALL_STOP }.groupingBy { it }.eachCount()
        val perLanguage: Map<String, Int> = STOP.mapValues { (_, stop) -> count { it in stop } }.filterValues { it > 0 }

        /** Hits among the words [a] has and [b] hasn't: what tells Danish from Norwegian. */
        fun only(a: String, b: String): Int = count { it in STOP.getValue(a) && it !in STOP.getValue(b) }

        private fun count(which: (String) -> Boolean) = words.entries.sumOf { (w, n) -> if (which(w)) n else 0 }
    }

    /**
     * The language of [text], or null when it isn't clear: the best language needs [minHits] function words and
     * at least [RATIO] times the runner-up's, or clearly more of the words only one of the two has.
     */
    fun of(text: String, minHits: Int = MIN_HITS_LONG): LanguageTag? =
        Scripts.language(text.take(SAMPLE_CHARS), minHits)?.let(LanguageTag::of)
            ?: decide(hits(text), minHits)

    private fun hits(text: String) = Hits(WORD.findAll(text).map { it.value.lowercase() })

    /** The language of a transcript, from up to [SAMPLE] of its words. */
    fun of(words: List<SemWord>): LanguageTag? {
        val sample = words.take(SAMPLE)
        return Scripts.language(sample.joinToString("") { it.text }, MIN_HITS_LONG)?.let(LanguageTag::of)
            ?: decide(
                Hits(
                    sample.asSequence().map {
                        it.text.lowercase().trim(',', '.', '!', '?', ':', ';')
                    },
                ),
                MIN_HITS_LONG,
            )
    }

    /**
     * True when [answer] is clearly in another language than [expected] (S5-12c: Gemini Nano wrote English titles for
     * German episodes). Unclear answers and languages this object doesn't know pass.
     */
    fun clearlyNot(answer: String, expected: LanguageTag): Boolean {
        val script = Scripts.language(answer, MIN_HITS_LONG)
        if (script != null) return expected.language in known && !Scripts.compatible(script, expected.language)
        val hits = hits(answer)
        val other = decide(hits, MIN_HITS_SHORT)
        return expected.language in known && other != null && other.language != expected.language &&
            (hits.perLanguage[expected.language] ?: 0) * RATIO <= (hits.perLanguage[other.language] ?: 0)
    }

    private val known = STOP.keys + Scripts.known

    /** The best language must beat every close one, by its total or by the words the other doesn't have. */
    private fun decide(hits: Hits, minHits: Int): LanguageTag? {
        val ranked = hits.perLanguage.entries.sortedByDescending { it.value }
        val winner = ranked.firstOrNull { a ->
            a.value >= minHits && ranked.all { b ->
                a.key == b.key || a.value >= b.value * RATIO || hits.clearly(a.key, b.key, minHits)
            }
        }
        return winner?.let { LanguageTag.of(it.key) }
    }

    private fun Hits.clearly(a: String, b: String, minHits: Int): Boolean {
        val own = only(a, b)
        return own * OWN_SHARE >= minHits && own >= only(b, a) * OWN_RATIO
    }

    /**
     * The language the LLM stages work in for an episode: what the transcript says it is; else the words' own tags
     * (ASR windows, the feed's language on publisher transcripts); else English. One rule for every stage and every
     * podcast, so a German and an English episode analysed side by side can't mix.
     */
    fun ofEpisode(words: List<SemWord>): LanguageTag {
        val tagged = words.asSequence().take(SAMPLE).mapNotNull { it.lang }.groupingBy { it }.eachCount()
            .maxByOrNull { it.value }?.key?.let { runCatching { LanguageTag.of(it) }.getOrNull() }
        val spoken = of(words)
        return when {
            spoken == null -> tagged ?: LanguageTag.of("en")

            // Keep the feed's region (de-AT) when it agrees with what is spoken.
            tagged != null && Scripts.compatible(spoken.language, tagged.language) -> tagged

            else -> spoken
        }
    }

    private const val SAMPLE = 3_000
    private const val MIN_HITS_LONG = 30
    private const val MIN_HITS_SHORT = 4
    private const val RATIO = 2

    /** Close languages: this many times the other's own words, and at least a third of the hits asked for. */
    private const val OWN_RATIO = 3
    private const val OWN_SHARE = 3
    private const val SAMPLE_CHARS = 20_000
}
