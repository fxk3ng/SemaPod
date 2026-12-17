/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.core.text

import app.semapod.ai.api.LanguageTag
import app.semapod.sema.core.sem.SemWord
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TextLanguageTest {
    private val german = "Und dann ist es so, dass wir nicht wissen, was die Regierung mit dem Geld macht. " +
        "Ich glaube, das ist auch eine Frage, die wir uns schon lange stellen, aber es hat sich nichts getan. "
    private val english = "And then it is so that we do not know what the government does with the money. " +
        "I think that is also a question we have been asking for a long time, but nothing has changed. "

    private fun words(text: String, lang: String?) =
        text.split(' ').filter { it.isNotEmpty() }.map { SemWord(it, 0, 0, 1f, lang = lang) }

    @Test
    fun aTranscriptIsInTheLanguageItsFunctionWordsSay() {
        assertEquals("de", TextLanguage.of(german.repeat(5))?.value)
        assertEquals("en", TextLanguage.of(english.repeat(5))?.value)
        assertNull(TextLanguage.of("Kurz."), "too little to say")
    }

    /** NACHTSCHICHT: a German publisher transcript whose words had lost their language got English titles. */
    @Test
    fun theEpisodeLanguageFollowsWhatIsSpokenNotMissingOrWrongTags() {
        assertEquals("de", TextLanguage.ofEpisode(words(german.repeat(5), null)).value)
        assertEquals("de", TextLanguage.ofEpisode(words(german.repeat(5), "en")).value)
        assertEquals("de-AT", TextLanguage.ofEpisode(words(german.repeat(5), "de-AT")).value)
        assertEquals("en", TextLanguage.ofEpisode(emptyList()).value)
        assertEquals("fr", TextLanguage.ofEpisode(words("Bonjour", "fr")).value, "too short: the tags decide")
    }

    @Test
    fun anAnswerInTheWrongLanguageIsCaughtAnUnclearOneIsNot() {
        val de = LanguageTag.of("de")
        assertTrue(
            TextLanguage.clearlyNot("Why the future is African. The hosts talk about the growth of the continent.", de),
        )
        assertFalse(
            TextLanguage.clearlyNot("Warum die Zukunft afrikanisch ist. Die beiden reden über das Wachstum.", de),
        )
        assertFalse(TextLanguage.clearlyNot("Bitcoin, Tesla, SpaceX", de), "names only: no verdict")
        assertFalse(TextLanguage.clearlyNot("The future is African", LanguageTag.of("ja")), "unknown language: pass")
    }
}
