/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.core.text

import app.semapod.ai.api.LanguageTag
import app.semapod.ai.api.Support
import app.semapod.sema.core.ads.AdCues
import app.semapod.sema.core.ads.SponsorChapters
import app.semapod.sema.core.chapters.LexicalEmbedder
import app.semapod.sema.core.people.CastEvidence
import app.semapod.sema.core.people.CastMaterial
import app.semapod.sema.core.people.EpisodeInfo
import app.semapod.sema.core.prompts.LanguageNames
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/** S5-47: the same checks for every language SemaPod has word lists for. */
class LexiconsTest {
    private val samples = LanguageSamples.ALL

    /** What [found] gives for a language, where it isn't what is [expected]: one look shows every language. */
    private fun <T> failing(expected: (String, Sample) -> T, found: (String, Sample) -> T): Map<String, T> =
        samples.filter { (lang, s) -> expected(lang, s) != found(lang, s) }.mapValues { (lang, s) -> found(lang, s) }

    private fun info(notes: String) = EpisodeInfo(
        podcastId = 1,
        show = null,
        title = "12",
        notes = notes,
        episodePersons = emptyList(),
        podcastPersons = emptyList(),
        author = null,
    )

    @Test
    fun everyLanguageHasASample() = assertEquals(Lexicons.languages, samples.keys)

    @Test
    fun theLanguageOfATalkIsRecognised() {
        assertEquals(emptyMap(), failing({ lang, _ -> lang }) { _, s -> TextLanguage.of(s.talk, 4)?.value })
        assertEquals(emptyMap(), failing({ lang, _ -> lang }) { _, s -> TextLanguage.of(s.talk.repeat(6))?.value })
    }

    @Test
    fun anAdReadHasCuesAndATalkHasNone() {
        val strong = setOf(AdCues.SPONSOR, AdCues.CODE, AdCues.OFFER)
        val read = failing({ _, _ -> strong }) { lang, s -> AdCues.of(s.ad, LanguageTag.of(lang)) intersect strong }
        assertEquals(emptyMap(), read)
        assertEquals(emptyMap(), failing({ _, _ -> emptySet() }) { lang, s -> AdCues.of(s.talk, LanguageTag.of(lang)) })
        assertTrue(samples.keys.all { AdCues.knows(LanguageTag.of(it)) })
    }

    @Test
    fun theGuestInTheNotesIsFound() {
        val found = failing({ _, s -> listOf(s.guest) }) { _, s ->
            CastEvidence.decide(CastMaterial(info(s.notes), emptyList()), null).guests
        }
        assertEquals(emptyMap(), found)
    }

    @Test
    fun whatSaysNothingAboutATopicIsDropped() = runTest {
        val embedder = LexicalEmbedder()
        for ((lang, s) in samples) {
            val tag = LanguageTag.of(lang)
            assertEquals(Support.FULL, embedder.supports(tag))
            val words = LexicalEmbedder.tokens(s.talk)
            assertTrue(LexicalEmbedder.tokens(s.talk, tag).size <= words.size, lang)
            assertTrue(words.isNotEmpty(), lang)
        }
    }

    @Test
    fun adChaptersAreRecognisedByTheirTitle() {
        val missed = Lexicons.every.map { it.ad }.filterNot(SponsorChapters::isSponsor)
        assertEquals(emptyList(), missed)
    }

    @Test
    fun theModelIsToldEveryLanguageByItsEnglishName() {
        samples.keys.forEach { assertNotEquals(it, LanguageNames.english(LanguageTag.of(it))) }
    }
}
