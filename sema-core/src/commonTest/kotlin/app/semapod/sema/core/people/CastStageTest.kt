/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.core.people

import app.semapod.ai.api.AiProviders
import app.semapod.ai.api.DefaultCapabilityRouter
import app.semapod.sema.core.llm.InMemoryLlmCache
import app.semapod.sema.core.llm.LlmRunner
import app.semapod.sema.core.llm.ScriptedLlm
import app.semapod.sema.core.llm.ok
import app.semapod.sema.core.pipeline.InMemoryChunks
import app.semapod.sema.core.pipeline.InMemorySem
import app.semapod.sema.core.pipeline.PipelineOutcome
import app.semapod.sema.core.pipeline.PipelineRunner
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** S3-03b v2: hosts and guests from the title, the notes and the feed; the model proposes, the evidence decides. */
class CastStageTest {
    /**
     * Built like the episode Felix tested (2026-12-11), names changed: the guest is named in the title, the notes are
     * about a politician he met, and the host signs the notes. Gemini Nano made the guest a host and the politician
     * the guest.
     */
    private val felixsCase = EpisodeInfo(
        podcastId = 1,
        show = "PUNKT.BERGMANN Podcast",
        title = "#384: „Tourette und Massenpsychose“ - mit Jan A. Korn",
        notes = """
            „Tourette und Massenhysterie“ beschreibt diese Woche in Magdeburg. Der Journalist Jan A. Korn war bei der
            Vereidigung des neuen Ministerpräsidenten Ulf Sieger und fragt sich, wie man künftig noch diskutieren soll.
            Ein Gespräch auch über den Filz in Sachsen-Anhalt und Medienanstalten, die Journalisten ins Visier nehmen.
            Ich würde mich freuen, wenn ihr meine unabhängige journalistische Arbeit unterstützt. Vielen Dank!
            Milena Bergmann
            Name: Milena Bergmann
        """.trimIndent(),
        episodePersons = emptyList(),
        podcastPersons = emptyList(),
        author = "PUNKT.BERGMANN",
    )
    private val nanosAnswer = """{"hosts":["Jan A. Korn","Milena Bergmann"],"guests":["Ulf Sieger"],"mentioned":[]}"""

    private val rotating = listOf(
        FeedPerson("Anna Berg", "host"),
        FeedPerson("Carl Dorn", "host"),
        FeedPerson("Eva Fink", "host"),
    )
    private val rotation = EpisodeInfo(
        podcastId = 2,
        show = "Rotation",
        title = "Why bridges fall (with Gustav Holm)",
        notes = "Anna and Carl talk to Gustav Holm, a structural engineer, about the Morandi bridge.",
        episodePersons = emptyList(),
        podcastPersons = rotating,
        author = "Big Network Media",
    )

    /** An episode about someone who isn't in it. */
    private val portrait = EpisodeInfo(
        podcastId = 3,
        show = "Köpfe",
        title = "Elon Musk: Der Mann, der Twitter kaufte",
        notes = "Heute geht es um Elon Musk und seine Firmen. Anna Berg erzählt, wie Elon Musk Twitter übernahm.",
        episodePersons = emptyList(),
        podcastPersons = listOf(FeedPerson("Anna Berg", "host")),
        author = "Köpfe Media",
    )

    private suspend fun cast(
        info: EpisodeInfo,
        answer: String?,
        recent: List<EpisodeCast> = emptyList(),
        ask: Boolean = true,
        titles: List<String> = emptyList(),
    ): Pair<EpisodeCast, String> {
        val sem = InMemorySem()
        val source = object : CastSource {
            override suspend fun info(episodeId: Long) = info

            override suspend fun recent(podcastId: Long, except: Long, limit: Int) = recent.take(limit)

            override suspend fun titles(podcastId: Long, except: Long, limit: Int) = titles.take(limit)
        }
        val llm = answer?.let { a ->
            LlmRunner(
                DefaultCapabilityRouter(AiProviders(llm = listOf(ScriptedLlm("nano") { _, _ -> ok(a) }))),
                InMemoryLlmCache(),
            )
        }
        assertIs<PipelineOutcome.Done>(
            PipelineRunner(listOf(CastStage(CastReader(llm, source) { ask })), sem, InMemoryChunks()) { 1L }.run(EP),
        )
        val cast = checkNotNull(EpisodeCast.decode(sem.artifact(EP, EpisodeCast.KEY)))
        return cast to sem.stages(EP).getValue("cast").modelId
    }

    @Test
    fun felixsEpisodeTheTitlesGuestIsTheGuestTheSigningHostTheHostThePoliticianNobody() = runTest {
        val (cast, model) = cast(felixsCase, nanosAnswer)
        assertEquals(listOf("Milena Bergmann"), cast.hosts)
        assertEquals(listOf("Jan A. Korn"), cast.guests)
        assertEquals("llm:nano", model)
        assertEquals("strong: title", cast.why["Jan A. Korn"])
        assertEquals("show name", cast.why["Milena Bergmann"])
    }

    @Test
    fun felixsEpisodeComesOutTheSameWithoutAModel() = runTest {
        val (cast, model) = cast(felixsCase, answer = null)
        assertEquals(listOf("Milena Bergmann"), cast.hosts)
        assertEquals(listOf("Jan A. Korn"), cast.guests)
        assertEquals("rules", model)
    }

    @Test
    fun aPersonTheEpisodeIsAboutIsNoGuestWhateverTheModelSays() = runTest {
        val claims = """{"hosts":["Anna Berg"],"guests":["Elon Musk"],"mentioned":[]}"""
        val (cast, _) = cast(portrait, claims)
        assertEquals(listOf("Anna Berg"), cast.hosts)
        assertTrue(cast.guests.isEmpty()) // one weak hint (the title leads with him): not enough
        assertTrue(cast(portrait, answer = null).first.guests.isEmpty())
    }

    private val interviews = listOf(
        "Ida Lund: How rivers think",
        "Tom Reed: The last lighthouse",
        "Why we sleep badly",
        "Mara Voss: Bread and time",
        "#12 Noah Kern: Maps that lie",
        "Eva Fink: The sound of snow",
        "Ben Adler: Walking home",
        "Questions and answers",
    )

    /** S5-53: in an interview show the name that leads the title is the guest, if the model doesn't object. */
    @Test
    fun theGuestStandsWhereTheShowsTitlesNameTheirGuests() = runTest {
        val info = rotation.copy(title = "Gustav Holm: Why bridges fall", notes = "About the Morandi bridge.")
        val agrees = """{"hosts":[],"guests":["Gustav Holm"],"mentioned":[]}"""
        val objects = """{"hosts":[],"guests":[],"mentioned":["Gustav Holm"]}"""
        assertEquals(listOf("Gustav Holm"), cast(info, agrees, titles = interviews).first.guests)
        assertTrue(cast(info, agrees).first.guests.isEmpty()) // a show that usually doesn't do that
        assertTrue(cast(info, objects, titles = interviews).first.guests.isEmpty())
        val rules = cast(info, answer = null, titles = interviews).first
        assertEquals(listOf("Gustav Holm"), rules.guests)
        // Without a model the place alone vouches for the name: Wikidata has to know it.
        val shown = rules.applyTo(emptyList()).associate { it.name to it.source }
        assertEquals(PersonSource.TITLE, shown["Gustav Holm"])
    }

    @Test
    fun whoTheEpisodeIsAboutIsNoGuestInAnInterviewShowEither() = runTest {
        assertTrue(cast(portrait, answer = null, titles = interviews).first.guests.isEmpty())
        val historic = portrait.copy(notes = "Elon Musk (1821–1881) war Seefahrer.")
        assertTrue(cast(historic, answer = null, titles = interviews).first.guests.isEmpty())
    }

    @Test
    fun ofTheShowsRotatingHostsThoseTheNotesNameHostThisEpisode() = runTest {
        val answer = """{"hosts":["Anna","Carl Dorn","Zoe Quill"],"guests":["Gustav Holm"],"mentioned":[]}"""
        val (cast, _) = cast(rotation, answer)
        assertEquals(listOf("Anna Berg", "Carl Dorn"), cast.hosts) // Eva Fink hosts other episodes
        assertEquals(listOf("Gustav Holm"), cast.guests) // "(with Gustav Holm)"
    }

    @Test
    fun withoutHostsNamedTheShowsRegularHostsStand() = runTest {
        val quiet = rotation.copy(notes = "Gustav Holm is a structural engineer.")
        val recent = listOf(
            EpisodeCast(listOf("Eva Fink", "Carl Dorn"), emptyList()),
            EpisodeCast(listOf("Eva Fink"), emptyList()),
            EpisodeCast(listOf("Anna Berg"), emptyList()),
        )
        assertEquals(listOf("Eva Fink"), cast(quiet, answer = null, recent = recent).first.hosts)
    }

    @Test
    fun aGuestOnHintsOnlyNeedsTwoOfThemAndTheModelsYes() = runTest {
        val weak = rotation.copy(
            title = "Gustav Holm: why bridges fall",
            notes = "Gustav Holm is a structural engineer.",
        )
        val mentioned = """{"hosts":[],"guests":[],"mentioned":["Gustav Holm"]}"""
        assertTrue(cast(weak, mentioned).first.guests.isEmpty())
        val guest = """{"hosts":[],"guests":["Gustav Holm"],"mentioned":[]}"""
        assertEquals(listOf("Gustav Holm"), cast(weak, guest).first.guests) // leading title + intro: two hints
    }

    @Test
    fun withNothingReadingTheCastTheModelIsNotAsked() = runTest {
        val (cast, model) = cast(felixsCase, nanosAnswer, ask = false)
        assertEquals("rules", model)
        assertEquals(listOf("Jan A. Korn"), cast.guests)
    }

    @Test
    fun guestsNamedInTheNotesAsTakingPart() {
        val notes = "Im Gespräch mit dem Historiker Paul Ritter über Otto von Bismarck. Lea Sommer ist heute zu Gast."
        val m = CastMaterial(rotation.copy(title = "Bismarck", notes = notes), emptyList())
        assertEquals(listOf("Paul Ritter", "Lea Sommer"), m.notesGuests)
        val title = CastMaterial(rotation.copy(title = "Mein Streit mit Elon Musk", notes = ""), emptyList())
        assertTrue(title.titleGuests.isEmpty()) // "mit" inside a phrase isn't a guest position
    }

    private fun guests(title: String, notes: String = "", show: String = "Flusswelten", author: String = "Ida Lund") =
        CastEvidence.decide(
            CastMaterial(EpisodeInfo(1, show, title, notes, emptyList(), emptyList(), author), emptyList()),
            null,
        ).guests

    /** S5-58, forms real titles take (names invented): each lost its guest or made one out of a headline. */
    @Test
    fun guestsInTheFormsTitlesReallyTake() {
        val amos = listOf("Dana Amos")
        assertEquals(amos, guests("Wie Flüsse denken (mit Dana Amos)"))
        assertEquals(amos, guests("Wie Flüsse denken (mit Gästin Dana Amos)"))
        assertEquals(amos, guests("Wie Flüsse denken? (m. Dana Amos)"))
        assertEquals(amos, guests("Ein Spaß am Fluss (Ahoi ...!- Spezial mit Dana Amos)"))
        assertEquals(amos, guests("Der Streit um das Wehr. Mit Dana Amos (1/2)"))
        assertEquals(amos, guests("Rivers Rise, Dams Break, and Guest Dana Amos"))
        assertEquals(amos, guests("Wie Flüsse denken (mit der Psychologin Dana Amos)"))
        assertEquals(listOf("Dana Warning"), guests("Wie Flüsse denken (mit Dana Warning)")) // a surname, too
        assertEquals(emptyList(), guests("Der Streit mit Dana Amos"))
        assertEquals(emptyList(), guests("Tom Reed on Dams: “With Great Rivers Comes Mud”"))
    }

    @Test
    fun guestsInTheFormsNotesReallyTake() {
        val amos = listOf("Dana Amos")
        assertEquals(amos, guests("Flüsse", "Mein heutiger Gast ist Dana Amos."))
        assertEquals(amos, guests("Dams", "Ida Lund speaks with Dana Amos, a river engineer, about dams."))
        assertEquals(amos, guests("Dams", "Then, New York City Mayor Dana Amos stops by to talk about dams."))
        assertEquals(amos, guests("Fleuves", "L'invité du Monde des fleuves est l’écrivain Dana Amos pour son livre."))
        assertEquals(amos, guests("Deiche", "Ida Lund und Dana Amos sprechen über den Bruch des Wehrs."))
        assertEquals(amos, guests("Dams", "Lund and Dana Amos discuss what comes next."))
        assertEquals(emptyList(), guests("Deiche", "Tom Reed und Dana Amos sprechen im Landtag miteinander."))
        assertEquals(emptyList(), guests("Dams", "Tom Reed speaks with Dana Amos on the phone, aides say."))
    }

    /** S5-78: "<host> meets with X" in the notes makes X the guest. */
    @Test
    fun theHostMeetsTheGuest() {
        val notes = "In this episode Ida Lund meets with Tom Reed, the project's lawyer. They talk about dams."
        val host = listOf(FeedPerson("Ida Lund", "host"))
        val info = EpisodeInfo(1, "River Talk", "Dams", notes, emptyList(), host, "")
        val cast = CastEvidence.decide(CastMaterial(info, emptyList()), null)
        assertEquals(listOf("Ida Lund") to listOf("Tom Reed"), cast.hosts to cast.guests)
    }

    /** S5-75: the show title names a host by first name or surname, not by an organisation's middle word. */
    @Test
    fun onlyAFirstNameOrSurnameTiesANameToTheShowTitle() {
        val info = EpisodeInfo(1, "Clear as in Water", "Two requests", "", emptyList(), emptyList(), "Clear Water")
        val m = CastMaterial(info, emptyList())
        assertEquals(null, CastEvidence.host("River Water Trust", m))
        assertEquals("show name", CastEvidence.host("Ida Water", m))
        assertEquals("show name", CastEvidence.host("Clear Lund", m))
    }

    @Test
    fun aBroadcasterThatNamesItselfAsTheHostIsNone() {
        val self = listOf(FeedPerson("RTXY", "host"))
        val info = EpisodeInfo(1, "Fleuves", "Les digues", "", emptyList(), self, "RTXY")
        assertEquals(emptyList(), CastEvidence.decide(CastMaterial(info, emptyList()), null).hosts)
    }

    @Test
    fun theCastDecidesWhoOfTheListedPeopleTheEpisodeShows() {
        val candidates = PeopleCandidates.of(rotation.title, rotation.notes, emptyList(), rotating, rotation.author)
        val cast = EpisodeCast(listOf("Anna Berg", "Ida Jung"), listOf("Gustav Holm", "Carl Dorn"))
        val people = cast.applyTo(candidates)
        val hosts = people.filter { it.role == PersonRole.HOST }.map { it.name }.toSet()
        assertEquals(setOf("Anna Berg", "Ida Jung"), hosts)
        val guests = people.filter { it.role == PersonRole.GUEST }.map { it.name }.toSet()
        assertEquals(setOf("Gustav Holm", "Carl Dorn"), guests)
        assertTrue(people.none { it.name == "Eva Fink" }) // hosts other episodes
        assertEquals(PersonSource.CAST, people.single { it.name == "Ida Jung" }.source)
    }

    /** Felix (2026-12-11): one or more hosts, with no guest, one or several; the rules must cover each. */
    @Test
    fun everyMixOfHostsAndGuests() = runTest {
        for (c in mixes()) {
            val (cast, _) = cast(c.info, c.answer)
            assertEquals(c.hosts, cast.hosts, c.info.title)
            assertEquals(c.guests, cast.guests, c.info.title)
        }
    }

    private data class Mix(
        val info: EpisodeInfo,
        val answer: String?,
        val hosts: List<String>,
        val guests: List<String>,
    )

    private fun episode(
        show: String,
        title: String,
        notes: String,
        hosts: List<String> = emptyList(),
        author: String = "Some Media GmbH",
    ) = EpisodeInfo(9, show, title, notes, emptyList(), hosts.map { FeedPerson(it, "host") }, author)

    private fun mixes(): List<Mix> {
        val holm = """{"hosts":["Gustav Holm"],"guests":[],"mentioned":["Olaf Kanzler"]}"""
        val lage = listOf("Anna Berg", "Carl Dorn")
        val rotating = "Zu Gast: Eva Fink, über Zölle.\nModeriert von Anna Berg\n" +
            "Unsere Hosts sind Anna Berg, Carl Dorn und Eva Fink."
        return listOf(
            // one host, no guest; the notes talk about a politician; the show's name backs the model's host
            Mix(
                episode("Holm ruft an", "Steuern", "Gustav Holm telefoniert. Es geht um Olaf Kanzler."),
                holm,
                listOf("Gustav Holm"),
                emptyList(),
            ),
            // two hosts, no guest
            Mix(episode("Lage", "Die Wahl", "Anna Berg und Carl Dorn über Ulf S.", lage), null, lage, emptyList()),
            // one host, two guests
            Mix(
                episode("Holm ruft an", "Folge 13 – mit Lea Sommer und Paul Ritter", "Gustav Holm über Häfen."),
                holm,
                listOf("Gustav Holm"),
                listOf("Lea Sommer", "Paul Ritter"),
            ),
            // two hosts, one guest
            Mix(
                episode("Lage", "Bahn", "Anna Berg und Carl Dorn. Zu Gast ist Ida Jung.", lage),
                null,
                lage,
                listOf("Ida Jung"),
            ),
            // two hosts, two guests
            Mix(
                episode("Lage", "Gäste: Ida Jung und Max Weber", "Anna Berg und Carl Dorn.", lage),
                null,
                lage,
                listOf("Ida Jung", "Max Weber"),
            ),
            // rotating hosts, all named in the boilerplate; the credit decides
            Mix(
                episode("Börse heute", "Zölle", rotating, listOf("Anna Berg", "Carl Dorn", "Eva Fink")),
                null,
                listOf("Anna Berg"),
                listOf("Eva Fink"),
            ),
            // a newsroom: the author field lists the whole desk, the credit names this episode's host
            Mix(
                episode(
                    "Markt am Abend",
                    "Zinsen",
                    "Moderiert von Carl Dorn\nProduziert von Max Rex",
                    author = "Anna Berg, Carl Dorn, Eva Fink",
                ),
                null,
                listOf("Carl Dorn"),
                emptyList(),
            ),
        )
    }

    @Test
    fun rolesAreLookedUpByNameKey() {
        val cast = EpisodeCast(listOf("Anna Berg"), listOf("Gustav Holm"))
        assertEquals(PersonRole.HOST, cast.roleOf("anna  berg"))
        assertEquals(PersonRole.GUEST, cast.roleOf("Gustav Holm"))
        assertNull(cast.roleOf("Eva Fink"))
    }

    private companion object {
        const val EP = 5L
    }
}
