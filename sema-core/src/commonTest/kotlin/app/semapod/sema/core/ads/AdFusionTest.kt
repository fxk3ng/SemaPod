/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.core.ads

import app.semapod.sema.core.sem.AdType
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class AdFusionTest {
    /** 100 lines of 10 s each: a 1000 s episode. Line 40 carries a code, line 60 nothing special. */
    private val lines = List(100) { i ->
        val text = when (i) {
            40 -> "Use code SEMA at acme.com for 20 percent off."
            41 -> "Acme makes great socks."
            else -> "We talk about topic $i."
        }
        TranscriptLine(i * 10_000L, i * 10_000L + 9_500, text)
    }

    @Test
    fun overlappingAndAdjacentSpansMerge() {
        val merged = AdFusion.merge(
            listOf(LineSpan(10, 12), LineSpan(13, 15, "Acme"), LineSpan(14, 20), LineSpan(30, 31)),
        )
        assertEquals(listOf(LineSpan(10, 20, "Acme"), LineSpan(30, 31)), merged)
    }

    @Test
    fun classifierPlusCuesSkipsClassifierAloneOnlyMarks() {
        val ads = AdFusion.fuse(lines, listOf(LineSpan(38, 41, "Acme"), LineSpan(58, 61)), synced = true)
        val (read, plain) = ads
        assertEquals(380_000L to 419_500L, read.startMs to read.endMs)
        assertEquals("Acme", read.sponsor)
        assertEquals(AdType.HOST_READ, read.type)
        assertEquals(AdFusion.MAX_CONFIDENCE, read.confidence) // 0.65 + code 0.2 + url 0.15 + offer 0.1, capped
        assertTrue("cue:code" in read.signals && "llm" in read.signals)
        assertEquals(AdFusion.LLM_BASE, plain.confidence)
        assertTrue(plain.confidence < SKIP && read.confidence >= SKIP)
    }

    @Test
    fun positionLengthAndTimelineAdjustTheConfidence() {
        val preRoll = AdFusion.fuse(lines, listOf(LineSpan(0, 3)), synced = true).single()
        assertEquals(AdFusion.LLM_BASE + AdFusion.POSITION, preRoll.confidence, EPS)
        val long = AdFusion.fuse(lines, listOf(LineSpan(20, 50)), synced = true).single() // 5 min with the code
        assertEquals(AdFusion.MAX_CONFIDENCE - AdFusion.LONG_PENALTY, long.confidence, EPS)
        val unsynced = AdFusion.fuse(lines, listOf(LineSpan(39, 41)), synced = false).single()
        assertTrue(unsynced.confidence < SKIP, "feed-timeline words must not skip by themselves")
    }

    @Test
    fun withoutClassifierStrongCuesOnlyMark() {
        val ad = AdFusion.fuse(lines, spans = null, synced = true).single()
        assertEquals(390_000L to 419_500L, ad.startMs to ad.endMs)
        assertEquals(AdFusion.CUES_ONLY, ad.confidence)
    }

    @Test
    fun tooShortAndEmptyGiveNothing() {
        val short = listOf(TranscriptLine(0, 3_000, "Sponsored by Acme."))
        assertEquals(emptyList(), AdFusion.fuse(short, listOf(LineSpan(0, 0)), synced = true))
        assertEquals(emptyList(), AdFusion.fuse(emptyList(), emptyList(), synced = true))
    }

    private companion object {
        const val SKIP = 0.8f
        const val EPS = 1e-4f
    }

    @Test
    fun aRememberedReadSkipsWithoutTheClassifierAndAgreementAddsUp() {
        val hit = MemoryHit(LineSpan(20, 24, "Acme"), containment = 0.9f)
        val alone = AdFusion.fuse(lines, spans = null, synced = true, memory = listOf(hit))
            .single { "memory" in it.signals }
        assertTrue(alone.confidence >= 0.8f, "confidence ${alone.confidence}")
        val withLlm = AdFusion.fuse(lines, listOf(LineSpan(21, 24)), synced = true, memory = listOf(hit)).single()
        assertTrue("llm" in withLlm.signals && "memory" in withLlm.signals)
        assertEquals(
            20 to 24,
            lines.indexOfFirst { it.startMs == withLlm.startMs } to lines.indexOfFirst { it.endMs == withLlm.endMs },
        )
    }

    @Test
    fun aKnownSponsorIsAStrongCue() {
        val plain = List(10) { TranscriptLine(it * 5_000L, it * 5_000L + 4_000, "Wir reden über Thema $it.") }
            .toMutableList().apply { this[5] = TranscriptLine(25_000, 29_000, "Und jetzt ein Wort zu Ölmühle Müller.") }
        val without = AdFusion.fuse(plain, listOf(LineSpan(4, 6)), synced = true).single()
        val with = AdFusion.fuse(
            plain,
            listOf(LineSpan(4, 6)),
            synced = true,
            sponsors = setOf("Ölmühle Müller"),
        ).single()
        assertTrue(without.confidence < 0.8f && with.confidence >= 0.8f, "${without.confidence} → ${with.confidence}")
        assertTrue("cue:${AdFusion.KNOWN_SPONSOR}" in with.signals)
    }

    /** Kettle 23991's second break, in shape: odoo, Tanium 10 s later, then 40 s the model missed, then base44. */
    @Test
    fun adsOfOneBreakBecomeContiguousAndASpotBetweenTwoIsFilled() {
        val kettle = List(300) { i ->
            val text = when (i) {
                102 -> "Try for free today at odoo.com kettle."
                109 -> "Learn more at tanium.com kettle."
                112 -> "It's happening with Ripple for informational purposes only."
                116 -> "Go to base44.com kettle for 30 off."
                else -> "We talk about topic $i."
            }
            TranscriptLine(i * 10_000L, i * 10_000L + 9_500, text)
        }
        val ads = AdFusion.fuse(
            kettle,
            listOf(LineSpan(100, 103, "odoo"), LineSpan(105, 109, "Tanium"), LineSpan(115, 116, "base44")),
            synced = true,
        )
        assertEquals(
            listOf(
                1_000_000L to 1_050_000L,
                1_050_000L to 1_099_500L,
                1_099_500L to 1_150_000L,
                1_150_000L to 1_169_500L,
            ),
            ads.map { it.startMs to it.endMs },
        )
        val between = ads[2]
        assertEquals(AdFusion.BETWEEN_CUED, between.confidence)
        assertTrue(AdFusion.BETWEEN in between.signals && "cue:${AdCues.DISCLAIMER}" in between.signals)
        assertTrue(ads.all { it.confidence >= SKIP })
    }

    @Test
    fun onlyASpotSizedGapBetweenTwoSkippedAdsIsFilledAndWithoutACueOnlyMarked() {
        fun ad(s: Long, e: Long, c: Float = 0.9f) = app.semapod.sema.core.sem.AdSegment(s, e, AdType.HOST_READ, "x", c)
        val bare = AdFusion.closeBreaks(listOf(ad(0, 30_000), ad(90_000, 120_000))) { _, _ -> emptySet() }
        assertEquals(AdFusion.BETWEEN_BARE, bare[1].confidence)
        assertTrue(bare[1].confidence < SKIP)
        val far = AdFusion.closeBreaks(listOf(ad(0, 30_000), ad(200_000, 230_000))) { _, _ -> setOf("url") }
        assertEquals(2, far.size)
        val unsure = AdFusion.closeBreaks(listOf(ad(0, 30_000, 0.65f), ad(60_000, 90_000))) { _, _ -> setOf("url") }
        assertEquals(2, unsure.size)
    }

    /** Kettle 23991's outro (2026-12-07): the show's own promo was remembered and skipped with the credits. */
    @Test
    fun theShowPromotingItselfIsMarkedNeverSkippedAndIsNoKnownSponsor() {
        val outro = lines.toMutableList().apply {
            this[90] =
                TranscriptLine(900_000, 909_500, "Send us your questions at kettleshow.com, and use code KETTLE.")
        }
        val ads = AdFusion.fuse(outro, listOf(LineSpan(89, 91, "Kettle")), synced = true, show = "Kettle")
        val self = ads.single { it.startMs == 890_000L }
        assertEquals(SelfPromo.CONFIDENCE, self.confidence)
        assertTrue(SelfPromo.SIGNAL in self.signals)
        assertEquals(
            AdFusion.MAX_CONFIDENCE,
            AdFusion.fuse(outro, listOf(LineSpan(89, 91, "Kettle")), synced = true).single { it.startMs == 890_000L }
                .confidence,
        )
        assertTrue(SelfPromo.isShow("Stand der Dinge", "Stand der Dinge - der Politik-Podcast"))
        assertTrue(SelfPromo.isShow("Kettle, kettle", "Kettle"))
        assertTrue(!SelfPromo.isShow("base44.com kettle", "Kettle")) // the show's name as a promo code
        assertTrue(!SelfPromo.isShow("Tanium, Kettle", "Kettle"))
        assertTrue(!SelfPromo.isShow("Acme", null))
        assertTrue(
            ShowAdMemory(listOf(ReadPrint("Kettle", emptyList()), ReadPrint("Quince", emptyList())), "Kettle")
                .sponsors == setOf("Quince"),
        )
    }

    /** A remembered spot (S3-01g) is an ad of its own, and an ad it overlaps takes its edges into one. */
    @Test
    fun spotsHeardBeforeBecomeAdsAndJoinTheReadsTheyOverlap() {
        val spots = listOf(SpotHit(395_000, 425_000, "Acme", 400), SpotHit(700_000, 730_000, null, 90))
        val ads = AdFusion.fuse(lines, listOf(LineSpan(40, 41, "Acme")), synced = true, spots = spots)
        assertEquals(listOf(395_000L to 425_000L, 700_000L to 730_000L), ads.map { it.startMs to it.endMs })
        assertTrue(SpotPrints.SIGNAL in ads[0].signals && "llm" in ads[0].signals)
        assertEquals(SpotPrints.CONFIDENCE, ads[1].confidence)
        assertEquals(spots.map(SpotHit::toAd), AdFusion.fuse(emptyList(), null, synced = true, spots = spots))
    }

    /**
     * S3-01n, Kaffee & Krümel on the Pixel (2026-12-08): a Girocard read from 20:50 to 24:07 drifted into
     * an anecdote; the model found 20:57–22:42 (skipped) and the sign-off 23:56–24:06 (0.65, only marked).
     */
    @Test
    fun aReadThatDriftsIntoAnAnecdoteStaysOneAdWhenItReturnsToTheSponsor() {
        val read = listOf(
            "Diese Werbung hilft, das zu finanzieren. Mein heutiger Werbepartner ist die Girocard.",
            "Rund 100 Millionen Karten sind im Umlauf, die meist akzeptierte Karte hierzulande.",
            "Bezahlen mit Girocard ist einfach sicher und schnell, mit Karte oder Smartphone.",
            "Mir ist passiert, dass innerhalb von 24 Stunden unsere Karten eingezogen wurden.",
            "Nicki stand irgendwo in Kasachstan an einem kuriosen Automaten.",
            "Ich war kurze Zeit später in Berlin in der Torstraße, da wurde meine Karte eingezogen.",
            "Die digitale Girocard gibt es zum Beispiel bei Sparkassen und Volksbanken.",
            "Einfach in der Banking App hinterlegen und an der Kasse ans Terminal halten.",
            "Alle Infos zur Girocard findet ihr unter girocard.eu und jetzt viel Spaß mit der Folge!",
        )
        val talk = List(10) { "Wir reden weiter über die Sendung, Teil $it." }
        val all = (talk + read + talk).mapIndexed { i, t -> TranscriptLine(i * 20_000L, i * 20_000L + 19_500, t) }
        val ads = AdFusion.fuse(all, listOf(LineSpan(10, 12, "Girocard"), LineSpan(18, 18, "girocard")), synced = true)
        val ad = ads.single()
        assertEquals(200_000L, ad.startMs)
        assertEquals(379_500L, ad.endMs)
        assertTrue(ad.confidence >= SKIP && AdFusion.SAME_SPONSOR in ad.signals, ad.toString())
    }

    @Test
    fun piecesOfOneSponsorJoinOnlyWhenTheGapNamesItOneSkipsAndTheyAreClose() {
        fun ad(s: Long, e: Long, c: Float, sponsor: String? = "Girocard", signals: Set<String> = emptySet()) =
            app.semapod.sema.core.sem.AdSegment(s, e, AdType.HOST_READ, sponsor, c, signals)
        val named = { _: Long, _: Long -> "die digitale Girocard gibt es bei Sparkassen" }
        val none = { _: Long, _: Long -> emptySet<String>() }
        assertEquals(
            1,
            AdFusion.closeBreaks(listOf(ad(0, 60_000, 0.85f), ad(130_000, 140_000, 0.65f)), named, none).size,
        )
        // The gap only talks about something else: two ads.
        val other = { _: Long, _: Long -> "wir reden über Wetten, dass..?" }
        assertEquals(
            2,
            AdFusion.closeBreaks(listOf(ad(0, 60_000, 0.85f), ad(130_000, 140_000, 0.65f)), other, none).size,
        )
        // Neither piece skips, too far apart, another sponsor, the show itself: two ads each.
        assertEquals(
            2,
            AdFusion.closeBreaks(listOf(ad(0, 60_000, 0.65f), ad(130_000, 140_000, 0.65f)), named, none).size,
        )
        assertEquals(
            2,
            AdFusion.closeBreaks(listOf(ad(0, 60_000, 0.85f), ad(250_000, 260_000, 0.65f)), named, none).size,
        )
        assertEquals(
            2,
            AdFusion.closeBreaks(listOf(ad(0, 60_000, 0.85f), ad(130_000, 140_000, 0.65f, "mydays")), named, none).size,
        )
        val self = setOf(SelfPromo.SIGNAL)
        assertEquals(
            2,
            AdFusion.closeBreaks(listOf(ad(0, 60_000, 0.85f), ad(130_000, 140_000, 0.6f, signals = self)), named, none)
                .size,
        )
    }
}
