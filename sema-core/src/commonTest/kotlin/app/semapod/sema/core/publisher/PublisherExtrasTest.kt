/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.core.publisher

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class PublisherExtrasTest {
    @Test
    fun highlightsComeBackInTheOrderOfTheEpisode() {
        val late = Highlight(90_000, 30_000, "The wrong fork")
        val early = Highlight(5_000, 12_500)
        val stored = PublisherExtras.encodeHighlights(listOf(late, early))
        assertEquals(listOf(early, late), PublisherExtras.highlights(stored))
    }

    @Test
    fun recommendationsKeepThePublishersOrder() {
        val podcasts = listOf(
            RecommendedPodcast("https://feeds.example.org/valley.xml", "Valley Voices"),
            RecommendedPodcast("https://feeds.example.org/a.xml"),
        )
        assertEquals(podcasts, PublisherExtras.recommended(PublisherExtras.encodeRecommended(podcasts)))
    }

    @Test
    fun nothingStaysNothing() {
        assertNull(PublisherExtras.encodeHighlights(emptyList()))
        assertNull(PublisherExtras.encodeRecommended(emptyList()))
        assertEquals(emptyList(), PublisherExtras.highlights(null))
        assertEquals(emptyList(), PublisherExtras.highlights("{broken"))
        assertEquals(emptyList(), PublisherExtras.recommended("""[{"title":"no address"}]"""))
    }
}
