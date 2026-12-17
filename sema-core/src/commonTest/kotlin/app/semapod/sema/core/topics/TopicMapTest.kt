/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.core.topics

import app.semapod.sema.core.chapters.LexicalEmbedder
import app.semapod.sema.core.sem.Vector
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class TopicMapTest {
    private val embedder = LexicalEmbedder()

    /** Everyday talk every chapter has, so only the unusual words can tell them apart. */
    private val talk = "Guten Tag zusammen, heute sprechen wir darüber, erzähl mal, spannend, vielen Dank dafür. "

    private fun chapter(episode: Long, at: Long, title: String, text: String) = ChapterVector(
        ChapterRef(episode, title, at),
        at + 60_000,
        "$title. $text",
        Vector.of(embedder.vector(talk + text)),
    )

    private val bread = listOf(
        "Der Sauerteig braucht Roggen, Wasser und Geduld im Ofen. Sauerteig will Wärme.",
        "Roggen und Weizen: Der Teig geht auf, Sauerteig mit Hefe, dann in den Ofen.",
        "Brot backen im Ofen, Kruste, Sauerteig, Mehl und Roggen.",
        "Mehl sieben, Teig kneten, Sauerteig füttern, Roggen mahlen.",
    ).mapIndexed { i, t -> chapter(i + 1L, 0, "Sauerteig $i", t) }

    private val rail = listOf(
        "Die Lokomotive fährt auf der Strecke, der Fahrplan der Bahn stimmt nicht.",
        "Bahnhof, Gleis und Lokomotive: Der Fahrplan und die Strecke nach Norden.",
        "Eine alte Lokomotive, Dampf, Gleis und Strecke, der Bahnhof im Tal.",
        "Nachtzug, Fahrplan, Gleis, Lokomotive und Schaffner am Bahnhof.",
    ).mapIndexed { i, t -> chapter(i + 1L, 60_000, "Lokomotive $i", t) }

    private val others = listOf(
        "Ein Gespräch über Gletscher und Schnee in den Alpen.",
        "Das Orchester probt eine Symphonie mit neuem Dirigenten.",
    ).mapIndexed { i, t -> chapter(i + 10L, 0, "Anderes $i", t) }

    @Test
    fun chaptersOnTheSameThingFindEachOtherAcrossEpisodes() {
        val topics = TopicMap(bread + rail + others).topics()
        val groups = topics.map { t -> t.chapters.map { it.title.substringBefore(' ') }.distinct() }
        assertTrue(listOf("Sauerteig") in groups, "$groups")
        assertTrue(listOf("Lokomotive") in groups, "$groups")
        val label = topics.first { it.chapters.first().title.startsWith("Sauerteig") }.label
        assertTrue("Sauerteig" in label, label)
    }

    @Test
    fun theSameLibraryGivesTheSameMap() {
        val all = bread + rail + others
        assertEquals(TopicMap(all).topics(), TopicMap(all).topics())
    }

    @Test
    fun oneEpisodeOrAHandfulIsNoMap() {
        assertEquals(emptyList(), TopicMap(bread).topics())
        val one = (bread + rail + others).map { it.copy(ref = it.ref.copy(episodeId = 1)) }
        assertEquals(emptyList(), TopicMap(one).topics())
    }

    @Test
    fun theThreadGoesOnInAnotherEpisode() {
        // A library big enough for a match to stand out from it.
        val filler = listOf(
            "Gletscher", "Symphonie", "Steuern", "Segeln", "Imkerei", "Schach", "Vulkane", "Theater", "Laufen", "Käse",
            "Mond", "Garten", "Wolle", "Tauchen",
        ).mapIndexed { i, w -> chapter(i + 20L, 0, w, "$w und wieder $w, Teil $w$i, ganz anders als$i sonst$i.") }
        val map = TopicMap(listOf(bread[0], bread[2], rail[1]) + filler)
        assertEquals(listOf(bread[2].ref), map.near(setOf(bread[0].ref)))
        assertEquals(emptyList(), map.near(emptySet()))
        assertEquals(emptyList(), TopicMap(bread).near(setOf(bread[0].ref)))
    }

    @Test
    fun keptTopicsComeBackAndRubbishDoesNot() {
        val kept = KeptTopics("1/2", listOf(Topic("Brot", bread.map { it.ref })))
        assertEquals(kept, KeptTopics.parse(kept.toJson()))
        assertEquals(null, KeptTopics.parse(kept.toJson().dropLast(5)))
    }

    @Test
    fun wordsEverybodyUsesCountLeast() {
        val common = Vector.of(floatArrayOf(1f, 1f, 0f, 0f))
        val other = Vector.of(floatArrayOf(1f, 0f, 1f, 0f))
        val third = Vector.of(floatArrayOf(1f, 0f, 0f, 1f))
        val (a, b) = TopicMap.spread(listOf(common, other, third))
        assertTrue(a cosine b < common cosine other)
    }
}
