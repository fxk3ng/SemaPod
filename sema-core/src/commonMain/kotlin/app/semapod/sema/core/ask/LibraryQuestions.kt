/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.core.ask

import app.semapod.ai.api.LanguageTag
import app.semapod.ai.api.NoProviderException
import app.semapod.sema.core.chapters.LexicalEmbedder
import app.semapod.sema.core.llm.LlmOutputException
import app.semapod.sema.core.llm.LlmRunner
import app.semapod.sema.core.prompts.LanguageNames
import app.semapod.sema.core.prompts.Prompts
import app.semapod.sema.core.search.SearchHit
import app.semapod.sema.core.search.SearchIndex
import app.semapod.sema.core.text.TextLanguage
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.math.ln

/** What was said around a place that has to do with a question. [chapterTitle] is null without chapters. */
data class Passage(val episodeId: Long, val chapterTitle: String?, val startMs: Long, val text: String)

/**
 * An answer with where it comes from. [text] is null when no model could answer, and empty when it found no answer
 * in the passages; the passages stand either way.
 */
data class LibraryAnswer(val text: String?, val sources: List<Passage>, val others: List<Passage>)

/** The transcripts' words between two times. */
fun interface SpokenText {
    suspend fun between(episodeId: Long, startMs: Long, endMs: Long): String
}

/**
 * "Ask your library" (S4-08d): finds the passages with the question's unusual words, then lets the on-device model
 * answer from those passages alone and name them. An answer that names none of them is not shown: it would be
 * the model's own knowledge or an invention.
 */
class LibraryQuestions(private val index: SearchIndex, private val spoken: SpokenText, private val llm: LlmRunner) {
    /** [uiLang]: the answer's language when the question's own isn't clear. */
    suspend fun ask(question: String, uiLang: LanguageTag): LibraryAnswer {
        val passages = passages(question)
        if (passages.isEmpty()) return LibraryAnswer("", emptyList(), emptyList())
        val lang = TextLanguage.of(question, minHits = 2) ?: uiLang
        val template = Prompts.get("library-answer", lang)
        val vars = mapOf(
            "question" to question.trim().take(MAX_QUESTION),
            "outputLanguage" to LanguageNames.english(lang),
        )
        return try {
            val budget = llm.contentBudget(template, vars, lang)
            val shown = fit(passages, budget, llm.tokenCounter(lang))
            val (text, numbers) = llm.json(
                "library-answer",
                template.render(vars + ("passages" to numbered(shown))),
                SCHEMA,
                lang,
                MAX_OUTPUT,
            ) { e ->
                val answer = e.jsonObject.getValue("answer").jsonPrimitive.content.trim()
                val sources = e.jsonObject.getValue("sources").jsonArray.map { it.jsonPrimitive.int }.distinct()
                require(
                    sources.all {
                        it in 1..shown.size
                    },
                ) { "sources must be passage numbers from 1 to ${shown.size}" }
                require(answer.isEmpty() || sources.isNotEmpty()) { "name the passages the answer comes from" }
                answer to sources
            }
            val sources = if (text.isEmpty()) emptyList() else numbers.map { passages[it - 1] }
            LibraryAnswer(text, sources, passages - sources.toSet())
        } catch (_: NoProviderException) {
            LibraryAnswer(null, emptyList(), passages)
        } catch (_: LlmOutputException) {
            LibraryAnswer(null, emptyList(), passages)
        }
    }

    /** The chapters with the most of the question's words, rare words counting more; one passage from each. */
    internal suspend fun passages(question: String): List<Passage> {
        val found = LexicalEmbedder.tokens(question).distinct().take(MAX_WORDS)
            .map { index.lexical("\"$it*\"", HITS) }.filter { it.isNotEmpty() }
        val chapters = found.flatten().map { it.episodeId }.distinct().associateWith { index.chapters(it) }

        fun place(h: SearchHit) = h.episodeId to chapters.getValue(h.episodeId).indexOfLast { it.startMs <= h.startMs }
        val score = HashMap<Pair<Long, Int>, Double>()
        val hits = HashMap<Pair<Long, Int>, MutableList<SearchHit>>()
        found.forEach { of ->
            val places = of.groupBy(::place)
            // A word said in every other chapter says little about the question.
            val weight = ln(1 + HITS.toDouble() / places.size)
            places.forEach { (p, h) ->
                score[p] = (score[p] ?: 0.0) + weight
                hits.getOrPut(p) { mutableListOf() } += h
            }
        }
        return score.entries.sortedWith(
            compareByDescending<Map.Entry<Pair<Long, Int>, Double>> { it.value }
                .thenByDescending { hits.getValue(it.key).size }.thenByDescending { it.key.first },
        )
            .take(MAX_PASSAGES)
            .map { (p, _) -> passage(p.first, chapters.getValue(p.first).getOrNull(p.second)?.title, hits.getValue(p)) }
            .filter { it.text.isNotBlank() }
    }

    /** The words around where the question's words are closest together. */
    private suspend fun passage(episodeId: Long, title: String?, hits: List<SearchHit>): Passage {
        val best = hits.maxBy { h -> hits.count { it.startMs in h.startMs until h.startMs + AFTER_MS } }
        val from = (best.startMs - BEFORE_MS).coerceAtLeast(0)
        return Passage(
            episodeId,
            title,
            best.startMs,
            spoken.between(episodeId, from, best.startMs + AFTER_MS).replace(Regex("\\s+"), " ").trim(),
        )
    }

    /** The best passages that fit, each shortened to an even share when they are too long together. */
    private suspend fun fit(all: List<Passage>, budget: Int, count: suspend (String) -> Int): List<Passage> {
        val tokens = count(numbered(all))
        if (tokens <= budget) return all
        val share = budget.toDouble() / tokens
        return all.map { it.copy(text = it.text.take((it.text.length * share * MARGIN).toInt()) + "…") }
    }

    private fun numbered(all: List<Passage>): String =
        all.mapIndexed { i, p -> "[${i + 1}] ${p.chapterTitle?.let { "($it) " }.orEmpty()}${p.text}" }
            .joinToString("\n\n")

    private companion object {
        const val MAX_WORDS = 8
        const val HITS = 200
        const val MAX_PASSAGES = 5
        const val BEFORE_MS = 10_000L
        const val AFTER_MS = 60_000L
        const val MAX_QUESTION = 300
        const val MAX_OUTPUT = 200
        const val MARGIN = 0.9
        const val SCHEMA = """{"type":"object","required":["answer","sources"],"properties":{
            "answer":{"type":"string","maxLength":700},"sources":{"type":"array","items":{"type":"integer"}}}}"""
    }
}
