/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.core.summary

import app.semapod.ai.api.LanguageTag
import app.semapod.ai.api.NoProviderException
import app.semapod.sema.core.chapters.AdChapters
import app.semapod.sema.core.chapters.PublisherChaptersSource
import app.semapod.sema.core.llm.Chunker
import app.semapod.sema.core.llm.LlmOutputException
import app.semapod.sema.core.llm.LlmRunner
import app.semapod.sema.core.llm.MapReduce
import app.semapod.sema.core.llm.TextUnit
import app.semapod.sema.core.pipeline.Hashing
import app.semapod.sema.core.pipeline.LlmPause
import app.semapod.sema.core.pipeline.PipelineStage
import app.semapod.sema.core.pipeline.StageContext
import app.semapod.sema.core.pipeline.StageId
import app.semapod.sema.core.prompts.LanguageNames
import app.semapod.sema.core.prompts.Prompts
import app.semapod.sema.core.publisher.Chapter
import app.semapod.sema.core.publisher.ChapterSource
import app.semapod.sema.core.sem.ChapterNote
import app.semapod.sema.core.sem.EpisodeSummary
import app.semapod.sema.core.sem.KeyQuote
import app.semapod.sema.core.sem.SemanticEpisodeModel
import app.semapod.sema.core.sem.Utterance
import app.semapod.sema.core.text.Lexicons
import app.semapod.sema.core.text.TextLanguage
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * Stage 10 (PLAN S2-08): chapter titles and summaries, an episode TL;DR with key topics, and key quotes.
 *
 * - Chapters: the AI chapters (titled here) or, when the publisher has chapters, the publisher's (their titles
 *   stay; the summaries become [ChapterNote]s). Without either, the episode is one chapter.
 * - A chapter whose transcript fits one call gets one call; a longer one is map-reduced (notes per part, condensed
 *   until they fit, then title and summary from the notes).
 * - Transcript lines carry utterance numbers, and the model picks quotes *by number*: quote text, speaker and
 *   timestamps always come from the SEM, never from generated text.
 * - Output is in the episode's language, or in [outputLanguage] (the UI language) when the user asks for that.
 */
class SummaryStage(
    private val llm: LlmRunner,
    private val publisher: PublisherChaptersSource,
    private val outputLanguage: () -> LanguageTag? = { null },
) : PipelineStage {
    override val id = StageId.SUMMARIES

    // 2 (S2-14): a model that was busy no longer ends as "skip:no llm"; reruns the episodes that did.
    // 3 (S5-12): an unusable answer no longer fails the episode; chapters always get a title (model or keywords).
    // 4 (S5-12b): ads are not content: ad chapters are labelled, ad utterances never reach the model.
    // 5 (S5-12c): the language is what the transcript is in, and answers in another language are sent back.
    override val version = 5

    override suspend fun inputHash(ctx: StageContext): String {
        val pub = publisher.chapters(ctx.episodeId).filter { it.toc }.joinToString("|") { "${it.startMs}:${it.title}" }
        return ctx.upstreamHash(
            StageId.MERGE,
            StageId.CHAPTERS,
            StageId.ADS,
            extra = "out=${outputLanguage()};pub=${Hashing.fnv1a64Hex(pub)};${Prompts.versionKey(*PROMPT_IDS)}",
        )
    }

    override suspend fun run(ctx: StageContext, inputHash: String) {
        val sem = ctx.sem.load(ctx.episodeId)
        if (sem.utterances.isEmpty()) {
            ctx.sem.saveSummaries(
                ctx.episodeId,
                null,
                EpisodeSummary(emptyList(), null, emptyList(), null),
                ctx.stageRecord("skip:empty", version, inputHash),
            )
            return
        }
        val lang = TextLanguage.ofEpisode(sem.words)
        val out = outputLanguage() ?: lang
        try {
            summarise(ctx, inputHash, sem, lang, out)
        } catch (e: NoProviderException) {
            LlmPause.ifForNow(e) // busy or in the background: continue later, keeping the titles made so far
            // No model on this phone: the AI chapters keep their places, titled by their keywords (S2-12, S5-12),
            // ad breaks by their label (S5-12b).
            val ai = sem.chapters.filter { it.source == ChapterSource.AI }.sortedBy { it.startMs }
            val split = Split(sem, ai.map { it.startMs }, out)
            val titles = split.keywords.mapIndexed { i, k -> split.adLabel(i) ?: k }
            ctx.sem.saveSummaries(
                ctx.episodeId,
                ai.zip(titles) { c, t -> c.copy(title = t) }.takeIf { it.isNotEmpty() },
                EpisodeSummary(emptyList(), null, emptyList(), null),
                ctx.stageRecord("skip:no llm", version, inputHash),
            )
        }
    }

    /** Each chapter's utterances, numbered as in the SEM, from [starts] (sorted) to the next start. */
    private fun chapterUtterances(sem: SemanticEpisodeModel, starts: List<Long>) = starts.mapIndexed { i, start ->
        val end = starts.getOrNull(i + 1) ?: Long.MAX_VALUE
        sem.utterances.withIndex().filter { (_, u) -> u.startMs >= start && u.startMs < end }
    }

    /**
     * The chapters from [starts] split into content and ads (S5-12b): [content] is each chapter without its ad
     * utterances, what the model and the keywords see; [adLabel] names a chapter that is mostly ad.
     */
    private inner class Split(sem: SemanticEpisodeModel, private val starts: List<Long>, private val out: LanguageTag) {
        private val ads = AdChapters(sem.ads)
        private val parts = chapterUtterances(sem, starts)
        private val isAd = parts.map { us ->
            us.isNotEmpty() && ads.share(us.map { it.value }) >= AdChapters.AD_CHAPTER_SHARE
        }
        val content = parts.map { us -> us.filterNot { ads.isAd(it.value) } }
        val keywords = KeywordTitle.titles(content.map { us -> us.joinToString(" ") { it.value.text } })

        fun adLabel(i: Int): String? =
            if (isAd[i]) ads.label(starts[i], starts.getOrNull(i + 1) ?: Long.MAX_VALUE, out) else null
    }

    private suspend fun summarise(
        ctx: StageContext,
        inputHash: String,
        sem: SemanticEpisodeModel,
        lang: LanguageTag,
        out: LanguageTag,
    ) {
        val providers = mutableSetOf<String>()
        val job = Job(sem, lang, out) { providers += it }

        val ai = sem.chapters.filter { it.source == ChapterSource.AI }.sortedBy { it.startMs }
        val pub = if (ai.isEmpty()) {
            publisher.chapters(ctx.episodeId).filter {
                it.toc
            }.sortedBy { it.startMs }
        } else {
            emptyList()
        }
        val starts = (ai.ifEmpty { pub }).map { it.startMs }.ifEmpty { listOf(0L) }
        val split = Split(sem, starts, out)
        var fallbacks = 0
        val results = split.content.mapIndexed { i, utterances ->
            ctx.checkpoint()
            val ad = split.adLabel(i)
            // S5-12: one unusable answer (a safety filter, broken JSON) costs this chapter its summary, not the
            // episode its analysis; the title then comes from a title-only question, or from the keywords.
            val text = when {
                ad != null -> ChapterText(ad, "", null)

                else -> try {
                    job.chapter(utterances)
                } catch (@Suppress("SwallowedException") e: LlmOutputException) {
                    fallbacks++
                    ChapterText(job.titleOnly(utterances) ?: split.keywords[i], "", null)
                }
            }
            ctx.progress((i + 1f) / (starts.size + 1))
            text.takeIf { it.title.isNotBlank() } ?: text.copy(title = split.keywords[i])
        }
        val titles = if (pub.isNotEmpty()) pub.map { it.title } else results.map { it.title }
        // The episode's TL;DR, topics and quotes come from the content chapters only.
        val content = results.indices.filter { split.adLabel(it) == null }
        val episode = try {
            job.episode(content.map { titles[it] }, content.map { results[it] })
        } catch (@Suppress("SwallowedException") e: LlmOutputException) {
            fallbacks++
            EpisodeText(emptyList(), emptyList(), emptyList())
        }
        val aiChapters = if (pub.isEmpty()) {
            starts.zip(results) { s, r -> Chapter(s, null, r.title, ChapterSource.AI, summary = r.summary) }
        } else {
            null
        }
        val summary = summaryOf(sem, out, episode, pub, results)
        val modelId = providers.sorted().joinToString("+").ifEmpty { "cache" } +
            (if (fallbacks > 0) " ($fallbacks unusable)" else "")
        ctx.sem.saveSummaries(ctx.episodeId, aiChapters, summary, ctx.stageRecord(modelId, version, inputHash))
    }

    private fun summaryOf(
        sem: SemanticEpisodeModel,
        out: LanguageTag,
        episode: EpisodeText,
        pub: List<Chapter>,
        results: List<ChapterText>,
    ) = EpisodeSummary(
        tldr = episode.tldr,
        summary = null,
        keyTopics = episode.topics,
        lang = out.value,
        quotes = episode.quotes.map { idx ->
            sem.utterances[idx].let { KeyQuote(it.startMs, it.endMs, it.speakerId, it.text) }
        },
        chapterNotes = if (pub.isNotEmpty()) {
            pub.zip(results) { c, r -> ChapterNote(c.startMs, r.summary) }.filter { it.summary.isNotBlank() }
        } else {
            emptyList()
        },
    )

    private data class ChapterText(val title: String, val summary: String, val quote: Int?)

    private data class EpisodeText(val tldr: List<String>, val topics: List<String>, val quotes: List<Int>)

    /** One run's helpers, bound to the episode and languages. */
    private inner class Job(
        private val sem: SemanticEpisodeModel,
        private val lang: LanguageTag,
        out: LanguageTag,
        private val onProvider: (String) -> Unit,
    ) {
        private val outName = LanguageNames.english(out)
        private val outVars = mapOf("outputLanguage" to outName)
        private val promptLang = out
        private val labels = sem.speakers.associate { it.id to (it.label ?: it.id) }

        private fun line(i: Int, u: Utterance) = "[$i] ${labels[u.speakerId] ?: u.speakerId}: ${u.text}"

        suspend fun chapter(utterances: List<IndexedValue<Utterance>>): ChapterText {
            if (utterances.isEmpty()) return ChapterText("", "", null)
            val range = utterances.map { it.index }.toSet() // not the ads between them (S5-12b)
            val units = utterances.map { (i, u) -> TextUnit(i, line(i, u)) }
            val count = llm.tokenCounter(lang)
            val single = Prompts.get("chapter-summary", promptLang)
            val budget = llm.contentBudget(single, outVars, lang)
            val transcript = units.joinToString("\n") { it.text }
            return if (count(transcript) <= budget) {
                val prompt = single.render(outVars + ("transcript" to transcript))
                llm.json("summaries-chapter", prompt, CHAPTER_SCHEMA, lang, CHAPTER_MAX_OUTPUT, onProvider) {
                    decodeChapter(it) { q -> q in range }.also { c -> inLanguage("${c.title}. ${c.summary}") }
                }
            } else {
                long(units, range, count)
            }
        }

        private suspend fun long(units: List<TextUnit>, range: Set<Int>, count: suspend (String) -> Int): ChapterText {
            val notesPrompt = Prompts.get("chapter-notes", promptLang)
            val chunks = Chunker(count).pack(units, llm.contentBudget(notesPrompt, outVars, lang))
            val parts = MapReduce(Chunker(count)).map(chunks) { chunk ->
                val prompt = notesPrompt.render(outVars + ("transcript" to chunk.text))
                llm.json("summaries-notes", prompt, NOTES_SCHEMA, lang, NOTES_MAX_OUTPUT, onProvider) { e ->
                    val o = e.jsonObject
                    o.getValue("notes").jsonPrimitive.content.trim() to quoteIndex(o["quote"]) { q -> q in range }
                }
            }
            val quotes = parts.mapNotNull { it.second }.distinct().take(MAX_QUOTE_CANDIDATES)
            val quotesText = quotes.joinToString("\n") { line(it, sem.utterances[it]) }.ifEmpty { "(none)" }
            val final = Prompts.get("chapter-from-notes", promptLang)
            val budget = llm.contentBudget(final, outVars, lang) - count(quotesText)
            val notes = parts.map { it.first }
            val joined = if (count(notes.joinToString("\n")) <= budget) {
                notes.joinToString("\n")
            } else {
                val condense = Prompts.get("notes-condense", promptLang)
                MapReduce(Chunker(count)).reduce(notes, budget) { group ->
                    llm.text(
                        "summaries-condense",
                        condense.render(outVars + ("notes" to group.joinToString("\n"))),
                        lang,
                        NOTES_MAX_OUTPUT,
                        onProvider,
                    )
                }
            }
            val prompt = final.render(outVars + mapOf("notes" to joined, "quotes" to quotesText))
            return llm.json(
                "summaries-chapter-notes",
                prompt,
                CHAPTER_SCHEMA,
                lang,
                CHAPTER_MAX_OUTPUT,
                onProvider,
            ) { e ->
                decodeChapter(e) { q -> q in quotes }.also { c -> inLanguage("${c.title}. ${c.summary}") }
            }
        }

        /** S5-12: just a title, from the start of the chapter that fits one call; null when that fails too. */
        @Suppress("SwallowedException") // the caller falls back to keywords
        suspend fun titleOnly(utterances: List<IndexedValue<Utterance>>): String? {
            val template = Prompts.get("chapter-title", promptLang)
            val count = llm.tokenCounter(lang)
            val budget = llm.contentBudget(template, outVars, lang)
            val lines = mutableListOf<String>()
            for ((i, u) in utterances) {
                lines += line(i, u)
                if (lines.size % TITLE_COUNT_EVERY == 0 && count(lines.joinToString("\n")) > budget) {
                    lines.subList(lines.size - TITLE_COUNT_EVERY, lines.size).clear()
                    break
                }
            }
            if (lines.isEmpty()) return null
            val prompt = template.render(outVars + ("transcript" to lines.joinToString("\n")))
            return try {
                TitleCleaner.clean(llm.text("summaries-title", prompt, lang, TITLE_MAX_OUTPUT, onProvider))
                    ?.takeIf { it.isNotBlank() && !looksLikeRefusal(it) && !TextLanguage.clearlyNot(it, promptLang) }
            } catch (e: LlmOutputException) {
                null
            }
        }

        /**
         * S5-12c: an answer clearly in another language goes back to the model with this complaint (Gemini Nano
         * wrote English titles for German episodes); the runner asks again, then the stage falls back.
         */
        fun inLanguage(answer: String) {
            require(!TextLanguage.clearlyNot(answer, promptLang)) { "write it in $outName, not in another language" }
        }

        suspend fun episode(titles: List<String>, chapters: List<ChapterText>): EpisodeText {
            val template = Prompts.get("episode-tldr", promptLang)
            val count = llm.tokenCounter(lang)
            val candidates = chapters.mapNotNull { it.quote }.distinct().take(MAX_QUOTE_CANDIDATES)
            val quotesText = candidates.joinToString("\n") { line(it, sem.utterances[it]) }.ifEmpty { "(none)" }
            val budget = llm.contentBudget(template, outVars, lang) - count(quotesText)
            val full = titles.zip(chapters).mapIndexed { i, (t, c) -> "${i + 1}. $t: ${c.summary}" }
            val chaptersText =
                fit(full, budget, count) ?: fit(titles.mapIndexed { i, t -> "${i + 1}. $t" }, budget, count)
                    ?: titles.take(1).joinToString()
            val prompt = template.render(outVars + mapOf("chapters" to chaptersText, "quotes" to quotesText))
            return llm.json("summaries-episode", prompt, EPISODE_SCHEMA, lang, EPISODE_MAX_OUTPUT, onProvider) { e ->
                val o = e.jsonObject
                inLanguage(o.getValue("tldr").jsonArray.joinToString(" ") { it.jsonPrimitive.content })
                EpisodeText(
                    tldr = o.getValue("tldr").jsonArray.map {
                        oneLine(it.jsonPrimitive.content)
                    }.filter { it.isNotEmpty() }.take(TLDR_BULLETS),
                    topics = o["topics"]?.jsonArray?.map {
                        oneLine(it.jsonPrimitive.content)
                    }?.filter { it.isNotEmpty() }?.take(MAX_TOPICS).orEmpty(),
                    quotes = o["quotes"]?.jsonArray?.mapNotNull {
                        quoteIndex(it) { q -> q in candidates }
                    }?.distinct()?.take(MAX_QUOTES).orEmpty(),
                )
            }
        }

        private suspend fun fit(lines: List<String>, budget: Int, count: suspend (String) -> Int): String? =
            lines.joinToString("\n").takeIf { count(it) <= budget }
    }

    private fun decodeChapter(e: JsonElement, allowedQuotes: (Int) -> Boolean): ChapterText {
        val o = e.jsonObject
        val summary = oneLine(o.getValue("summary").jsonPrimitive.content)
        require(summary.isNotEmpty()) { "summary must not be empty" }
        return ChapterText(
            TitleCleaner.clean(o.getValue("title").jsonPrimitive.content).orEmpty(),
            summary,
            quoteIndex(o["quote"], allowedQuotes),
        )
    }

    /** A quote number the model gave, if [allowed]; anything else (text, out of range) is ignored. */
    private fun quoteIndex(e: JsonElement?, allowed: (Int) -> Boolean): Int? {
        val n = (e as? JsonPrimitive)?.takeIf { it !is JsonNull }?.let {
            it.intOrNull
                ?: it.content.trim('[', ']', ' ').toIntOrNull()
        }
        return n?.takeIf(allowed)
    }

    private fun oneLine(s: String) = s.replace(Regex("\\s+"), " ").trim().trimStart('-', '•', '*', ' ')

    companion object {
        /**
         * A refusal or an explanation instead of a title (S5-12): the safety filter's "I can't help with that",
         * an apology, or far more words than a title has. The keywords serve better.
         */
        fun looksLikeRefusal(title: String): Boolean {
            val t = title.lowercase()
            return REFUSALS.any { t.startsWith(it) } || OTHER_REFUSALS.any { it.isNotEmpty() && t.startsWith(it) } ||
                title.split(' ').size > MAX_TITLE_WORDS
        }

        private val OTHER_REFUSALS = Lexicons.anyOf { it.refusal }.flatMap { it.split('|') }

        private val REFUSALS = listOf(
            "sorry", "i'm sorry", "i am sorry", "i can't", "i cannot", "i'm unable", "i am unable", "i'm not able",
            "as an ai", "unfortunately", "entschuldigung", "es tut mir leid", "tut mir leid", "leider",
            "ich kann", "ich bin nicht", "als ki",
        )
        private const val MAX_TITLE_WORDS = 12
        private val PROMPT_IDS =
            arrayOf(
                "chapter-summary",
                "chapter-notes",
                "notes-condense",
                "chapter-from-notes",
                "episode-tldr",
                "chapter-title",
            )
        private const val TITLE_MAX_OUTPUT = 32

        /** Lines added between token counts while filling the title prompt (counting each line is slow). */
        private const val TITLE_COUNT_EVERY = 10
        private const val CHAPTER_MAX_OUTPUT = 160
        private const val NOTES_MAX_OUTPUT = 160
        private const val EPISODE_MAX_OUTPUT = 256
        private const val TLDR_BULLETS = 3
        private const val MAX_TOPICS = 5
        private const val MAX_QUOTES = 3
        private const val MAX_QUOTE_CANDIDATES = 20

        const val CHAPTER_SCHEMA = """{"type":"object","required":["title","summary"],"properties":{
            "title":{"type":"string","maxLength":120},"summary":{"type":"string","maxLength":600}}}"""
        const val NOTES_SCHEMA = """{"type":"object","required":["notes"],"properties":{"notes":{"type":"string"}}}"""
        const val EPISODE_SCHEMA = """{"type":"object","required":["tldr"],"properties":{
            "tldr":{"type":"array","minItems":1,"maxItems":5,"items":{"type":"string","maxLength":300}},
            "topics":{"type":"array","items":{"type":"string"}},"quotes":{"type":"array"}}}"""
    }
}

/**
 * Cleans a generated chapter title: wrapping quotes, markdown, "Chapter 3:" prefixes, trailing punctuation, extra
 * whitespace; cut at a word boundary past [MAX_LENGTH]. Null when nothing is left.
 */
object TitleCleaner {
    const val MAX_LENGTH = 70
    private val NUMBER_PREFIX =
        Regex(
            """^(?:(?:chapter|kapitel|chapitre|capítulo|capitolo|capitolul|hoofdstuk|rozdział|kapitola|глава|""" +
                """розділ|bölüm|luku|fejezet|κεφάλαιο|bab|chương|part|teil|partie|parte|część|часть|частина)\s*\d+|""" +
                """第\s*\d+\s*[章话話回部]|\d+\s*장)\s*[：:.\-–—]\s*""",
            RegexOption.IGNORE_CASE,
        )
    private const val QUOTES = "\"'“”„‟«»‹›‘’`"

    fun clean(raw: String): String? {
        var t = raw.replace(Regex("\\s+"), " ").trim().replace("**", "").replace("__", "")
        t = t.removePrefix("Title:").removePrefix("title:").trim()
        t = t.trim { it in QUOTES || it.isWhitespace() }
        t = NUMBER_PREFIX.replace(t, "")
        t = t.trimEnd('.', '!', ';', ',', ':', ' ').trim { it in QUOTES || it.isWhitespace() }
        if (t.length >
            MAX_LENGTH
        ) {
            t = t.take(MAX_LENGTH).substringBeforeLast(' ').trimEnd(',', ';', ':', '-', '–') + "…"
        }
        return t.ifEmpty { null }
    }
}
