/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.core.summary

import app.semapod.sema.core.text.Lexicons
import app.semapod.sema.core.text.TextLanguage
import kotlin.math.ln

/**
 * Chapter titles without a model (S5-12): the words that set each chapter apart from the episode's others
 * (TF-IDF over the chapters), e.g. "Waffenlieferungen · Afrika · Zukunft". The last resort when the LLM has no
 * usable answer or there is none on the phone; better than "Chapter 3".
 */
object KeywordTitle {
    private const val MAX_WORDS = 3
    private const val MIN_LENGTH = 4
    private const val MIN_COUNT = 2
    private const val LANGUAGE_CHARS = 2_000
    private const val MIN_HITS = 4

    /** Longer is a whole clause of a script without spaces. */
    private const val MAX_LENGTH = 30

    /** Two Chinese, Japanese or Korean characters make a word. */
    private fun minLength(word: String) = if (word.first() >= '\u3040') 2 else MIN_LENGTH

    /** Capitalised mid-sentence (German nouns, names in any language): more likely what the chapter is about. */
    private const val CAPITAL_BONUS = 1.5
    private const val SEPARATOR = " · "

    private val WORD = Regex("""\p{L}[\p{L}\p{M}\p{Nd}'’-]*""")

    /** One title per chapter text; "" where no word stands out. */
    fun titles(chapters: List<String>): List<String> {
        val stop = stopWords(chapters)
        val counted = chapters.map { count(it, stop) }
        val df = counted.flatMap { it.keys }.groupingBy { it }.eachCount()
        val n = chapters.size
        return counted.map { words ->
            words.values.filter { it.count >= MIN_COUNT }
                .sortedByDescending { w ->
                    val idf = ln(1.0 + n.toDouble() / (df[w.key] ?: 1))
                    w.count * idf * (if (w.capitalised) CAPITAL_BONUS else 1.0)
                }
                .take(MAX_WORDS)
                .joinToString(SEPARATOR) { it.surface }
        }
    }

    private class Word(val key: String) {
        var count = 0
        var capitals = 0
        private val forms = mutableMapOf<String, Int>()

        val capitalised get() = capitals * 2 > count

        /** The most common spelling (capitalised on a tie), with a capital first letter, as in a title. */
        val surface get() = forms.entries.maxWith(compareBy({ it.value }, { it.key.first().isUpperCase() })).key
            .replaceFirstChar { it.uppercaseChar() }

        fun add(form: String, midSentence: Boolean) {
            count++
            if (midSentence && form.first().isUpperCase()) capitals++
            forms[form] = (forms[form] ?: 0) + 1
        }
    }

    /** German and English always, and those of the language the chapters are in (S5-47). */
    private fun stopWords(chapters: List<String>): Set<String> = STOP +
        Lexicons.of(TextLanguage.of(chapters.joinToString("\n") { it.take(LANGUAGE_CHARS) }, MIN_HITS))
            ?.stopWords.orEmpty()

    private fun count(text: String, stop: Set<String>): Map<String, Word> {
        val words = mutableMapOf<String, Word>()
        WORD.findAll(text).forEach { m ->
            val form = m.value.trimEnd('-', '\'', '’')
            val key = form.lowercase()
            if (form.length < minLength(form) || form.length > MAX_LENGTH || key in stop) return@forEach
            val before = text.substring(0, m.range.first).trimEnd()
            val midSentence = before.isNotEmpty() && before.last() !in ".!?:]\n。！？"
            words.getOrPut(key) { Word(key) }.add(form, midSentence)
        }
        return words
    }

    /** German and English words of four letters or more that say nothing about a topic. */
    private val STOP = (
        "aber also auch bisschen dann darauf darum dass dein deine dem denen denn dessen diese diesem diesen dieser " +
            "dieses doch dort dran drauf durch eben eigentlich einem einen einer eines einfach einmal etwas euch " +
            "ganz gar gerade gesagt gibt glaube habe haben halt hast hatte hatten heute hier immer irgendwie jetzt " +
            "kann kannst keine keinen klar kommt können könnte machen macht mich mehr meine meinen meiner mein " +
            "mich mir muss müssen nach natürlich nicht nichts noch oder ohne schon sehr sein seine sich sind " +
            "sogar sondern total über uns unsere unter viel viele vielleicht wahrscheinlich waren wäre warum weil " +
            "weiß weißt wenn werden wieder will wird wirklich wissen wollen würde würden zwar zwei drei " +
            "ja nein okay genau richtig sagen sagt sage geht gehen gesehen finde findest denke denkst " +
            "about after again also because been before being could does doing done even from going gonna " +
            "have here into just know kind like little look make many more much only other over really right " +
            "said same some something sort than that their them then there these they thing things think this " +
            "those through very want well were what when where which while will with would yeah your " +
            "actually people okay maybe mean pretty stuff talk talking"
        ).split(' ').filter { it.isNotEmpty() }.toSet()
}
