/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.core.chapters

import app.semapod.ai.api.Embedder
import app.semapod.ai.api.LanguageTag
import app.semapod.ai.api.ProviderTier
import app.semapod.ai.api.Support
import app.semapod.sema.core.pipeline.Hashing
import app.semapod.sema.core.text.Lexicons
import app.semapod.sema.core.text.Scripts
import app.semapod.sema.core.text.TextLanguage
import kotlin.math.ln
import kotlin.math.sqrt

/**
 * The fallback text embedder (S2-12): lexical, pure Kotlin, on every phone. A bag of light-stemmed content words,
 * hashed into [dim] signed buckets, log-weighted and L2-normalised. That is TextTiling's own measure (Hearst 1997:
 * lexical cohesion between neighbouring blocks), so [TopicSegmenter] can place chapters without a neural model.
 * It knows no synonyms: a topic told in other words looks new, and search through it matches words, not meaning.
 * Stop words are dropped in German, English and the languages of [Lexicons]; others keep theirs, which only flattens
 * the contrast. Scripts with many endings or without spaces get their own cut ([stem], S5-47), chosen by the letters
 * alone, so a search and the passage it looks for are always cut alike.
 */
class LexicalEmbedder(override val dim: Int = DIM) : Embedder {
    override val id = "lexical-hash/v1"
    override val tier = ProviderTier.BUNDLED_CPU

    /** Any language works; those whose stop words are known work better. */
    override suspend fun supports(lang: LanguageTag?) = if (lang == null || lang.language in STOP_LANGUAGES ||
        Lexicons.of(lang) != null
    ) {
        Support.FULL
    } else {
        Support.DEGRADED
    }

    override suspend fun embed(texts: List<String>): List<FloatArray> {
        val lang = TextLanguage.of(texts.joinToString("\n") { it.take(LANGUAGE_CHARS) }, minHits = 2)
        return texts.map { vector(it, lang) }
    }

    fun vector(text: String, lang: LanguageTag? = null): FloatArray {
        val counts = HashMap<String, Int>()
        tokens(text, lang).forEach { counts[it] = (counts[it] ?: 0) + 1 }
        val v = FloatArray(dim)
        if (counts.isEmpty()) {
            v[0] = 1f // no content words: all such blocks look alike, and nothing divides by zero
            return v
        }
        counts.forEach { (term, n) ->
            val h = Hashing.fnv1a64(term)
            val bucket = ((h ushr 1) % dim).toInt()
            val sign = if (h and 1L == 0L) 1f else -1f
            v[bucket] += sign * (1f + ln(n.toFloat()))
        }
        val norm = sqrt(v.sumOf { (it * it).toDouble() }).toFloat()
        if (norm == 0f) v[0] = 1f else for (i in v.indices) v[i] /= norm
        return v
    }

    companion object {
        const val DIM = 1024
        private val STOP_LANGUAGES = setOf("de", "en")
        private const val MIN_LENGTH = 3
        private const val MIN_STEM = 4

        private const val LANGUAGE_CHARS = 500

        internal fun tokens(text: String, lang: LanguageTag? = null): List<String> {
            val stop = Lexicons.of(lang)?.stopWords.orEmpty()
            return text.lowercase().split(NO_WORD).filter { it !in STOP && it !in stop && !it.all(Char::isDigit) }
                .flatMap(Scripts::pieces).filter {
                    it.length >= MIN_LENGTH || it.any { c -> c >= EAST_ASIAN }
                }.map(::stem)
        }

        private val NO_WORD = Regex("""[^\p{L}\p{M}\p{N}]+""")

        /** Chinese, Japanese and Korean: two characters are a word. */
        private const val EAST_ASIAN = '\u3040'
        private val HANGUL = '\uAC00'..'\uD7AF'
        private val GREEK_CYRILLIC = '\u0370'..'\u052F'
        private const val HANGUL_STEM = 2
        private const val SHORT_WORD = 6
        private const val SHORT_WORD_STEM = 4
        private const val LONG_WORD_STEM = 5

        /**
         * The beginning of the word that its forms share. Korean: two syllables, what follows are mostly particles.
         * Greek and Cyrillic: four or five letters, their endings are many. Else one common German or English ending
         * off, keeping at least [MIN_STEM] letters.
         */
        internal fun stem(word: String): String = when (word.firstOrNull()) {
            null -> word
            in HANGUL -> word.take(HANGUL_STEM)
            in GREEK_CYRILLIC -> word.take(if (word.length <= SHORT_WORD) SHORT_WORD_STEM else LONG_WORD_STEM)
            else -> withoutEnding(word)
        }

        private fun withoutEnding(word: String): String {
            val suffix = SUFFIXES.firstOrNull { word.endsWith(it) && word.length - it.length >= MIN_STEM }
            return if (suffix == null) word else word.dropLast(suffix.length)
        }

        private val SUFFIXES = listOf(
            "ungen", "ung", "heit", "keit", "lich", "isch", "ern", "en", "er", "es", "em", "e",
            "ing", "ies", "ed", "ly", "s",
        )

        private val STOP = (
            "the and for are but not you all any can had her was one our out has have him his how its may new now " +
                "see who did get got let say she too use that this with from they will would there their what " +
                "about which when your them then than been were into just like some could other more very also " +
                "only well yeah okay really think know going right because actually something thing things kind " +
                "lot much people time yes gonna want mean said thats dont its im youre were theyre doesnt didnt " +
                "der die das und den dem des ein eine einen einem einer eines ist sind war waren wird werden " +
                "nicht auch auf aus bei mit nach von vor zum zur für über unter durch gegen ohne sich sie ich " +
                "wir ihr ihm ihn uns euch man mir mich dir dich was wer wie wo wann warum noch schon nur sehr " +
                "dann denn doch ja nein aber oder wenn weil dass als also mal so hat habe haben hatte hätte " +
                "kann können muss müssen soll sollen will wollen würde wurde worden sein seine ihre ihren " +
                "dieser diese dieses diesen jetzt hier immer einfach genau eben halt gibt gar ganz viel viele " +
                "mehr alle alles etwas nichts irgendwie quasi sozusagen eigentlich natürlich klar okay ach äh ähm"
            ).split(' ').toHashSet()
    }
}
