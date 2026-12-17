/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.core.search

import app.semapod.ai.api.AiProviders
import app.semapod.ai.api.DefaultCapabilityRouter
import app.semapod.ai.fake.FakeEmbedder
import app.semapod.sema.core.publisher.Chapter
import app.semapod.sema.core.publisher.ChapterPrecedence
import app.semapod.sema.core.publisher.ChapterSource
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class LibrarySearchTest {
    private fun ch(start: Long, title: String) = Chapter(start, null, title, ChapterSource.AI)

    private val chapters = mapOf(
        1L to listOf(ch(0, "Intro"), ch(600_000, "Rye starters"), ch(1_800_000, "Listener mail")),
        2L to listOf(ch(0, "News"), ch(300_000, "Baking")),
        3L to emptyList(),
    )

    private fun hit(ep: Long, ms: Long, s: String = "x") = SearchHit(ep, ms, ms + 10_000, s)

    @Test
    fun hitsGroupIntoChapterCardsRankedByFusion() {
        val lexical = listOf(
            hit(1, 610_000, "${Snippet.OPEN}rye${Snippet.CLOSE} flour"),
            hit(1, 700_000),
            hit(1, 900_000),
            hit(2, 10_000),
            hit(3, 50_000),
        )
        val semantic = listOf(hit(2, 400_000, "about bread"), hit(1, 650_000, "starter talk"))
        val cards = ResultFusion.cards(lexical, semantic, chapters, max = 10)

        // ep1 "Rye starters": 3 word hits (lexical rank 1) + meaning rank 2 → first.
        assertEquals(listOf(1L to 1, 2L to 1, 2L to 0, 3L to -1), cards.map { it.episodeId to it.chapterIndex })
        with(cards[0]) {
            assertEquals("Rye starters", chapterTitle)
            assertEquals(600_000L, chapterStartMs)
            assertEquals(610_000L, hitMs) // the first word hit, not the meaning hit
            assertEquals(3, textHits)
            assertEquals(setOf(MatchKind.TEXT, MatchKind.MEANING), matches)
        }
        with(cards[1]) {
            assertEquals(setOf(MatchKind.MEANING), matches)
            assertEquals("about bread", snippet)
            assertEquals(0, textHits)
        }
        with(cards.last()) {
            assertEquals(null, chapterTitle) // no chapters: the episode is the card
            assertEquals(0L, chapterStartMs)
        }
        assertEquals(2, ResultFusion.cards(lexical, semantic, chapters, max = 2).size)
    }

    @Test
    fun snippetMarkersBecomeRanges() {
        val (text, ranges) = Snippet.parse(
            "…the ${Snippet.OPEN}Rye${Snippet.CLOSE} and ${Snippet.OPEN}rye${Snippet.CLOSE}…",
        )
        assertEquals("…the Rye and rye…", text)
        assertEquals(listOf(5..7, 13..15), ranges)
        assertEquals("a b" to emptyList(), Snippet.parse("a${Snippet.CLOSE} ${Snippet.OPEN}${Snippet.CLOSE}b"))
    }

    @Test
    fun chapterPrecedenceAndLookup() {
        val user = listOf(ch(0, "mine").copy(source = ChapterSource.USER))
        val pub = listOf(ch(0, "pub").copy(source = ChapterSource.PUBLISHER), ch(5, "hidden").copy(toc = false))
        val ai = chapters.getValue(1L)
        assertEquals(user, ChapterPrecedence.effective(user, pub, ai))
        assertEquals(listOf("pub"), ChapterPrecedence.effective(emptyList(), pub, ai).map { it.title })
        assertEquals(ai, ChapterPrecedence.effective(emptyList(), emptyList(), ai.reversed()))
        assertEquals(1, ChapterPrecedence.indexAt(ai, 600_000))
        assertEquals(-1, ChapterPrecedence.indexAt(emptyList(), 5))
    }

    @Test
    fun searchUsesTheRoutersEmbedderAndFallsBackToWordsOnly() = runTest {
        val index = RecordingIndex()
        val router = DefaultCapabilityRouter(AiProviders(embedders = listOf(FakeEmbedder(dim = 8))))
        val withMeaning = LibrarySearch(index, router).search("sourdough starter")
        assertTrue(withMeaning.semanticUsed)
        assertEquals(""""sourdough" "starter*"""", index.lastMatch)
        assertEquals("fake-embedder" to 8, index.lastModel)
        assertEquals(setOf(MatchKind.TEXT, MatchKind.MEANING), withMeaning.cards.single().matches)

        assertFalse(LibrarySearch(index, router).search("sou").semanticUsed) // too short to embed
        val noEmbedder = LibrarySearch(index, DefaultCapabilityRouter(AiProviders())).search("sourdough")
        assertFalse(noEmbedder.semanticUsed)
        assertEquals(setOf(MatchKind.TEXT), noEmbedder.cards.single().matches)
        assertTrue(LibrarySearch(index, null).search("  ?! ").cards.isEmpty())
    }

    private class RecordingIndex : SearchIndex {
        var lastMatch: String? = null
        var lastModel: Pair<String, Int>? = null

        override suspend fun lexical(match: String, limit: Int, person: String?): List<SearchHit> {
            lastMatch = match
            return listOf(SearchHit(1, 0, 1_000, "word"))
        }

        override suspend fun semantic(
            query: FloatArray,
            modelId: String,
            limit: Int,
            minScore: Float,
            person: String?,
        ): List<SearchHit> {
            lastModel = modelId to query.size
            return listOf(SearchHit(1, 500, 1_500, "meaning"))
        }

        override suspend fun chapters(episodeId: Long) = emptyList<Chapter>()
    }
}
