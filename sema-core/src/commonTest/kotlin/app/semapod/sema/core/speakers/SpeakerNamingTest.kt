/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.core.speakers

import app.semapod.ai.api.LanguageTag
import app.semapod.sema.core.people.EpisodeCast
import app.semapod.sema.core.people.PersonRole
import app.semapod.sema.core.sem.SemSpeaker
import app.semapod.sema.core.sem.Utterance
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SpeakerNamingTest {
    /** Turns of (speaker, text), 20 s each, back to back. */
    private fun turns(vararg t: Pair<String, String>) = t.mapIndexed { i, (s, text) ->
        Utterance(s, i * TURN_MS, (i + 1) * TURN_MS, text, 0, 0)
    }

    /** Each speaker's talk time from [turns]. */
    private fun speakers(turns: List<Utterance>) = turns.groupBy { it.speakerId }.map { (id, u) ->
        SemSpeaker(id, null, talkTimeMs = u.sumOf { it.endMs - it.startMs })
    }

    private fun names(
        turns: List<Utterance>,
        cast: EpisodeCast,
        voices: Map<String, FloatArray> = emptyMap(),
        book: VoiceBook = VoiceBook(),
        show: String? = "Holm ruft an",
        speakers: List<SemSpeaker> = speakers(turns),
    ) = SpeakerNaming.name(NamingInput(speakers, turns, cast, voices, book, show))

    @Test
    fun oneHostNoGuestTheHostIntroducesHimself() {
        val t = turns(
            "S0" to "Hallo und herzlich willkommen, ich bin Gustav Holm.",
            "S0" to "Heute geht es um Olaf Kanzler und seine Steuern.",
            "S0" to "Olaf Kanzler hat gesagt, die Steuern sinken.",
        )
        val n = names(t, EpisodeCast(listOf("Gustav Holm"), emptyList()))
        assertEquals("Gustav Holm", n.getValue("S0").name)
        assertEquals(PersonRole.HOST, n.getValue("S0").role)
        assertTrue(n.getValue("S0").sure)
        assertEquals(1, n.size)
    }

    /** S5-60: the transcript misspells the guest's name; "mein heutiger Gast" and the thanks tell the roles. */
    @Test
    fun theRolesAreToldByHowTheySpeak() {
        val cast = EpisodeCast(listOf("Tom Reed"), listOf("Mychajlo Lund"))
        val hosting = turns(
            "A" to "Ich bin wieder unterwegs, diesmal im Norden.",
            "A" to "Mein heutiger Gast ist Michaelio Lunt, er hat die Häfen aufgebaut.",
            "B" to "Die Lage ist nicht schlechter als im vergangenen Jahr.",
            "A" to "Wie hat sich das verändert?",
            "B" to "Wir müssen mit mehr Arbeit rechnen.",
        )
        val n = names(hosting, cast)
        assertEquals("Tom Reed" to "Mychajlo Lund", n["A"]?.name to n["B"]?.name)
        val thanking = turns(
            "A" to "Darüber reden wir heute.",
            "B" to "Danke für die Einladung.",
            "A" to "Gerne. Wie war die Woche?",
            "B" to "Lang, sehr lang.",
        )
        val m = names(thanking, cast)
        assertEquals("Tom Reed" to "Mychajlo Lund", m["A"]?.name to m["B"]?.name)
        // Two guests: the wording can't tell which one.
        val two = names(hosting, cast.copy(guests = listOf("Mychajlo Lund", "Ida Jung")))
        assertEquals(null, two["B"])
    }

    /** S5-77: no welcome, no introduction; the host presents the guest ("Today I am here with …"). */
    @Test
    fun theHostPresentsTheGuestWithoutAWelcome() {
        val cast = EpisodeCast(listOf("Ida Lund"), listOf("Tom Reed"))
        val t = turns(
            "A" to "Thank you for listening to River Talk. Today I am here with my colleague Tom Reed.",
            "A" to "You have a background in hydrology, Tom. How did you get here?",
            "B" to "First of all, hello Ida and hello everyone. I studied rivers for years.",
            "A" to "That sounds like a long way.",
            "B" to "It was, and it still is.",
        )
        val n = names(t, cast, show = "River Talk")
        assertEquals("Ida Lund" to "Tom Reed", n["A"]?.name to n["B"]?.name)
    }

    @Test
    fun twoHostsNoGuestEachSaysWhoTheyAre() {
        val t = turns(
            "S0" to "Willkommen zur Lage, ich bin Anna Berg",
            "S1" to "und ich bin Carl Dorn, hallo",
            "S0" to "Heute reden wir über Ulf Sieger",
            "S1" to "Ja, Ulf Sieger war diese Woche überall",
        )
        val n = names(t, EpisodeCast(listOf("Anna Berg", "Carl Dorn"), emptyList()), show = "Lage")
        assertEquals("Anna Berg", n.getValue("S0").name)
        assertEquals("Carl Dorn", n.getValue("S1").name)
        assertEquals(2, n.size)
    }

    @Test
    fun oneHostTwoGuestsFromIntroductionsAndBeingAskedByName() {
        val t = turns(
            "S0" to "Herzlich willkommen, mein Name ist Gustav Holm. Bei mir sind zwei Gäste.",
            "S1" to "Hallo, ich bin Lea Sommer, Hafenmeisterin.",
            "S0" to "Und was sagt der Lotse dazu, Paul?",
            "S2" to "Das sehe ich anders.",
            "S0" to "Lea, was sagst du? Und dann noch einmal du, Paul",
            "S2" to "Ganz kurz noch dazu.",
            "S1" to "Ich finde, wir brauchen mehr Kräne. Paul",
            "S2" to "Genau, so ist es.",
        )
        val cast = EpisodeCast(listOf("Gustav Holm"), listOf("Lea Sommer", "Paul Ritter"))
        val n = names(t, cast)
        assertEquals("Gustav Holm", n.getValue("S0").name)
        assertEquals("Lea Sommer", n.getValue("S1").name)
        assertEquals(PersonRole.GUEST, n.getValue("S1").role)
        assertEquals("Paul Ritter", n.getValue("S2").name)
        assertFalse(n.getValue("S2").sure, "only being asked: named, but not taught to the voice book")
    }

    @Test
    fun twoHostsOneGuestTheGuestIsTheOneLeft() {
        val t = turns(
            "S0" to "Willkommen, ich bin Anna Berg.",
            "S1" to "Und ich bin Carl Dorn.",
            "S2" to "Danke für die Einladung.",
            "S2" to "Die Bahn hat ein Problem mit den Weichen.",
        )
        val n = names(t, EpisodeCast(listOf("Anna Berg", "Carl Dorn"), listOf("Ida Jung")), show = "Lage")
        assertEquals("Ida Jung", n.getValue("S2").name)
        assertEquals("the one left", n.getValue("S2").source)
        assertFalse(n.getValue("S2").sure)
    }

    @Test
    fun twoHostsTwoGuestsWithoutEvidenceForTheGuestsTheyStayUnnamed() {
        val t = turns(
            "S0" to "Willkommen, ich bin Anna Berg.",
            "S1" to "Und ich bin Carl Dorn.",
            "S2" to "Schön, hier zu sein.",
            "S3" to "Danke auch von mir.",
        )
        val cast = EpisodeCast(listOf("Anna Berg", "Carl Dorn"), listOf("Ida Jung", "Max Weber"))
        val n = names(t, cast, show = "Lage")
        assertEquals(setOf("S0", "S1"), n.keys, "two guests, two voices: which is which is not known")
    }

    /** S5-59: the feed names two hosts, one of them asks; the recogniser writes "Jungk". */
    @Test
    fun theOneGuestAHostWelcomesIsTheOtherMainVoice() {
        val t = turns(
            "S0" to "Herzlich willkommen, heute ist Ida Jungk zu Gast. Schön, dass Sie da sind.",
            "S1" to "Danke für die Einladung.",
            "S0" to "Wie war die Woche?",
            "S1" to "Lang, aber gut.",
        )
        val cast = EpisodeCast(listOf("Anna Berg", "Carl Dorn"), listOf("Ida Jung"))
        val n = names(t, cast, show = "Lage")
        assertEquals("Ida Jung", n.getValue("S1").name)
        assertEquals(PersonRole.GUEST, n.getValue("S1").role)
        assertFalse(n.getValue("S1").sure)
        assertEquals(setOf("S1"), n.keys, "which of the two hosts asks is not known")
    }

    @Test
    fun withAThirdMainVoiceTheWelcomedGuestIsNotGuessed() {
        val t = turns(
            "S0" to "Herzlich willkommen, heute ist Ida Jung zu Gast.",
            "S1" to "Danke für die Einladung.",
            "S2" to "Schön, dass es klappt.",
        )
        val cast = EpisodeCast(listOf("Anna Berg", "Carl Dorn", "Eva Falk"), listOf("Ida Jung"))
        assertTrue(names(t, cast, show = "Lage").isEmpty())
    }

    @Test
    fun aPersonTheEpisodeIsAboutNamesNobody() {
        val t = turns(
            "S0" to "Willkommen. Elon Musk hat Twitter gekauft.",
            "S1" to "Ich bin Elon Musk, hat er damals gesagt.",
        )
        assertTrue(names(t, EpisodeCast(emptyList(), emptyList())).isEmpty())
    }

    @Test
    fun aSpeakerWithAFewSecondsIsNotNamedFromText() {
        val t = listOf(Utterance("S0", 0, 5_000, "Ich bin Gustav Holm.", 0, 0))
        assertTrue(names(t, EpisodeCast(listOf("Gustav Holm"), emptyList())).isEmpty())
    }

    @Test
    fun theVoiceBookNamesAKnownVoiceOnlyWhenOnePersonIsClearlyClosest() {
        val anna = floatArrayOf(1f, 0f, 0f)
        val carl = floatArrayOf(0f, 1f, 0f)
        val book = VoiceBook().learn("Anna Berg", 1, anna).learn("Carl Dorn", 1, carl)
        val t = turns("S0" to "Heute geht es um Weichen.", "S1" to "Und um Signale.", "S2" to "Und um Züge.")
        val voices = mapOf(
            "S0" to floatArrayOf(0.95f, 0.1f, 0f),
            "S1" to floatArrayOf(0.7f, 0.7f, 0.1f), // between the two: no name
            "S2" to floatArrayOf(0f, 0f, 1f), // nobody the book knows
        )
        val n = names(t, EpisodeCast(emptyList(), emptyList()), voices, book, show = "Lage")
        assertEquals("Anna Berg", n.getValue("S0").name)
        assertEquals("voice", n.getValue("S0").source)
        assertTrue(n.getValue("S0").sure)
        assertEquals(setOf("S0"), n.keys)
    }

    @Test
    fun twoSpeakersCalledTheSameAreLeftUnnamed() {
        val t = turns(
            "S0" to "Was meinst du, Lea",
            "S1" to "Gute Frage.",
            "S0" to "Und du, Lea",
            "S2" to "Auch eine gute Frage.",
            "S0" to "Danke, Lea",
            "S1" to "Gern.",
            "S0" to "Und nochmal, Lea",
            "S2" to "Gern auch.",
        )
        val n = names(t, EpisodeCast(emptyList(), listOf("Lea Sommer")))
        assertNull(n["S1"])
        assertNull(n["S2"])
    }

    @Test
    fun thePublishersLabelWins() {
        val t = turns("S0" to "Ich bin Gustav Holm.", "S1" to "Hallo.")
        val n = SpeakerNaming.name(
            NamingInput(
                speakers(t),
                t,
                EpisodeCast(listOf("Gustav Holm"), emptyList()),
                show = "Holm ruft an",
                publisher = mapOf("S1" to "Gustav Holm"),
            ),
        )
        assertEquals("Gustav Holm", n.getValue("S1").name)
        assertEquals("publisher", n.getValue("S1").source.substringBefore('+'))
        assertNull(n["S0"])
    }

    @Test
    fun theArtifactRoundTrips() {
        val names = mapOf("S0" to SpeakerName("Anna Berg", PersonRole.HOST, "introduction", 0.9f))
        assertEquals(names, SpeakerNaming.decode(SpeakerNaming.encode(names)))
        assertTrue(SpeakerNaming.decode("not json").isEmpty())
    }

    private companion object {
        const val TURN_MS = 20_000L
    }

    /** S5-47: "I am …" in the episode's language, and only in that one. */
    @Test
    fun peopleIntroduceThemselvesInOtherLanguages() {
        val cast = EpisodeCast(listOf("Mara Delorme"), listOf("Paul Verdier"))
        fun named(lang: String, host: String, guest: String): Map<String, String?> {
            val t = turns("S0" to host, "S1" to guest, "S0" to "…", "S1" to "…")
            val input =
                NamingInput(speakers(t), t, cast, emptyMap(), VoiceBook(), null, language = LanguageTag.of(lang))
            return SpeakerNaming.name(input).mapValues { it.value.name }
        }
        val both = mapOf("S0" to "Mara Delorme", "S1" to "Paul Verdier")
        val introductions = listOf(
            listOf("fr", "Bonjour, je suis Mara Delorme.", "Bonjour, je m'appelle Paul Verdier."),
            listOf("es", "Hola, soy Mara Delorme.", "Hola, me llamo Paul Verdier."),
            listOf("pl", "Cześć, nazywam się Mara Delorme.", "Dzień dobry, jestem Paul Verdier."),
            listOf("tr", "Merhaba, ben Mara Delorme.", "Merhaba, ben Paul Verdier."),
            listOf("ru", "Привет, я Mara Delorme.", "Здравствуйте, меня зовут Paul Verdier."),
            listOf("hi", "नमस्ते, मेरा नाम Mara Delorme है", "नमस्ते, मैं Paul Verdier हूं"),
            listOf("nl", "Hallo, ik ben Mara Delorme.", "Hallo, mijn naam is Paul Verdier."),
        )
        val found = introductions.associate { (lang, host, guest) -> lang to named(lang, host, guest) }
        assertEquals(found.mapValues { both }, found)
    }
}
