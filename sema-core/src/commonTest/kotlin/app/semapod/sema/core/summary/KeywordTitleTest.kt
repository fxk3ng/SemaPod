/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.core.summary

import kotlin.test.Test
import kotlin.test.assertEquals

class KeywordTitleTest {
    @Test
    fun theWordsThatSetAChapterApartBecomeItsTitle() {
        val titles = KeywordTitle.titles(
            listOf(
                "Wir reden heute über Waffen. Die Waffen kommen aus Europa, und Europa liefert sie auch.",
                "Dann geht es um Afrika. In Afrika wächst die Bevölkerung, Afrika ist jung, und Europa altert.",
            ),
        )
        assertEquals("Waffen · Europa", titles[0])
        assertEquals("Afrika", titles[1].substringBefore(" · "))
    }

    @Test
    fun fillerWordsAndOneOffsDontMakeATitle() {
        assertEquals(
            listOf(""),
            KeywordTitle.titles(listOf("Also, das ist halt wirklich so, also wirklich, halt einfach so. Genau.")),
        )
    }

    @Test
    fun englishWordsGetACapitalLikeATitle() {
        assertEquals(listOf("Sourdough · Starter"), KeywordTitle.titles(listOf("sourdough starter, sourdough starter")))
    }

    @Test
    fun aRefusalIsNoTitle() {
        assertEquals(true, SummaryStage.looksLikeRefusal("Sorry."))
        assertEquals(true, SummaryStage.looksLikeRefusal("Leider kann ich dazu nichts sagen"))
        assertEquals(false, SummaryStage.looksLikeRefusal("Warum die Zukunft afrikanisch ist"))
    }

    /** S5-47: without the French list, "nous" and "cette" would win. */
    @Test
    fun theLanguagesOwnFillerWordsDontMakeATitle() {
        val text = "Nous avons visité cette fromagerie, et nous avons goûté cette tomme dans cette fromagerie. " +
            "Cette tomme, nous la trouvons très bonne, et vous aussi, je pense que les gens sont contents avec elle."
        val title = KeywordTitle.titles(listOf(text)).single().lowercase()
        assertEquals(true, "fromagerie" in title && "tomme" in title, title)
        assertEquals(false, "nous" in title || "cette" in title, title)
    }

    @Test
    fun refusalsInOtherLanguagesAreNoTitleEither() {
        assertEquals(true, SummaryStage.looksLikeRefusal("Je ne peux pas vous aider avec cela."))
        assertEquals(false, SummaryStage.looksLikeRefusal("Je cuisine avec ma mère"))
    }
}
