/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.core.ads

import kotlin.test.Test
import kotlin.test.assertEquals

class AdCuesTest {
    @Test
    fun englishReads() {
        assertEquals(setOf(AdCues.SPONSOR), AdCues.of("This episode is brought to you by Acme."))
        assertEquals(
            setOf(AdCues.CODE, AdCues.URL, AdCues.OFFER),
            AdCues.of("Go to acme.com/max and use code MAX for 20% off"),
        )
        assertEquals(setOf(AdCues.URL), AdCues.of("that's acme dot com slash podcast"))
    }

    /** Kettle (Vox) opens every spot this way; seen on the Pixel 2026-12-07. */
    @Test
    fun voxSpotOpenersAndSmallPrint() {
        assertEquals(setOf(AdCues.SPONSOR), AdCues.of("Support for the show comes from Quince."))
        assertEquals(
            setOf(AdCues.DISCLAIMER),
            AdCues.of("It's happening with Ripple for informational purposes only."),
        )
        assertEquals(setOf(AdCues.DISCLAIMER), AdCues.of("Restrictions apply."))
        assertEquals(setOf(AdCues.DISCLAIMER), AdCues.of("Es gelten die Teilnahmebedingungen."))
        assertEquals(emptySet(), AdCues.of("The terms of the deal apply to everyone, he said."))
    }

    @Test
    fun germanReads() {
        assertEquals(setOf(AdCues.SPONSOR), AdCues.of("Diese Folge wird unterstützt von Beispiel."))
        assertEquals(
            setOf(AdCues.CODE, AdCues.OFFER, AdCues.URL),
            AdCues.of("Mit dem Gutscheincode NACHT gibt es 15 Prozent Rabatt auf beispiel.de"),
        )
        assertEquals(setOf(AdCues.OFFER), AdCues.of("Jetzt einen Monat kostenlos testen."))
    }

    @Test
    fun conversationHasNone() {
        assertEquals(emptySet(), AdCues.of("Putin würde es niemals wagen, die NATO anzugreifen."))
        assertEquals(emptySet(), AdCues.of("The code of conduct matters, and so does the dot product."))
        // Bitfunk 2026-12-06: an episode about advertising, and its outro.
        assertEquals(emptySet(), AdCues.of("dann kriege Ich werbung nicht nur für sportssendungen sondern auch"))
        assertEquals(emptySet(), AdCues.of("dann schreibt uns gerne E-Mail an bitfunk at bf.de"))
        assertEquals(emptySet(), AdCues.of("Er hat Anzeige erstattet, unterstützt durch seinen Partner."))
    }
}
