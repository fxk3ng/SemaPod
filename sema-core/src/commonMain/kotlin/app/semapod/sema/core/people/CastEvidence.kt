/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.core.people

import app.semapod.sema.core.text.Lexicons
import app.semapod.sema.core.text.Phrases
import app.semapod.sema.core.text.TextLanguage

/**
 * One episode's title, notes and feed, read once for [CastEvidence] (S3-03b): the names each kind of evidence
 * points at.
 */
class CastMaterial(
    info: EpisodeInfo,
    recent: List<EpisodeCast>,
    titles: List<String> = emptyList(),
    /** Who the episode's opening says presents it ([SpokenOpening]); empty without a transcript. */
    val spokenHosts: List<String> = emptyList(),
) {
    val title: String = PeopleCandidates.NUMBERING.replace(info.title.orEmpty(), "").trim()
    val notes: String = info.notes.orEmpty().take(NOTES_CHARS)

    /** Title and notes: every name the cast may contain appears here, or in the feed. */
    val text: String = "$title\n$notes"
    val textWords: Set<String> = words(text)

    /** Czech notes call the guest "host". */
    private val czech = TextLanguage.of(text, CZECH_HITS)?.language == "cs"

    /** The episode has its own `podcast:person` hosts: they are this episode's, not the show's. */
    val ownHosts: Boolean = info.episodePersons.any { PeopleCandidates.feedRole(it.role) == PersonRole.HOST }
    private val feed = info.episodePersons.ifEmpty { info.podcastPersons }.filterNot { p ->
        // A broadcaster that names itself as the host of its shows.
        p.name.trim().let { it == info.author?.trim() && it.none(Char::isLowerCase) && ' ' !in it }
    }
    val listedHosts: List<String> = feed.named(PersonRole.HOST)
    val listedGuests: List<String> = feed.named(PersonRole.GUEST)
    val regulars: List<String> = CastEvidence.regulars(recent)

    /** Everyone who hosted one of the show's recent episodes, for the opening's spelling (S5-60). */
    val recentHosts: List<String> = recent.flatMap { it.hosts }.distinctBy(PersonNames::key)
    val candidates: List<PersonCandidate> =
        PeopleCandidates.of(info.title, info.notes, info.episodePersons, info.podcastPersons, info.author)

    /** The show's title (not its publisher: "Bayerischer Rundfunk" names no host). */
    val showWords: Set<String> = words(info.show.orEmpty())

    /** "Gute Zeilen – Der Literatur-Podcast mit Jule Zander", "Das Interview. Mit Philip Bremer". */
    val showHosts: List<String> =
        PeopleCandidates.namesAfter(info.show.orEmpty(), PeopleCandidates.TITLE_CONNECTOR) { true }

    /** "… - mit Jan A. Karon", "(feat. X)", "Gast: X", "X im Gespräch": named as taking part. */
    val titleGuests: List<String> =
        PeopleCandidates.namesAfter(title, PeopleCandidates.TITLE_CONNECTOR, ::startsSegment) +
            PeopleCandidates.namesAfter(title, STRONG_TITLE) { true } + namesBefore(title, TAKES_PART) +
            BRACKETS.findAll(title).flatMap { b ->
                PeopleCandidates.namesAfter(b.groupValues[1], PeopleCandidates.TITLE_CONNECTOR) { true }
            } +
            otherLanguages(title, GUESTS)

    /** "zu Gast ist X", "im Gespräch mit X", "joined by X", "X ist heute mein Gast". */
    val notesGuests: List<String> =
        PeopleCandidates.namesAfter(notes, STRONG_NOTES) { true } + namesBefore(notes, TAKES_PART) +
            otherLanguages(notes, GUESTS) + hostTalksTo()

    /**
     * Weak hints, one list each: names in the title outside a guest position (leading, in parentheses), the title
     * speaking to someone, the notes opening by introducing someone, softer notes cues ("spricht mit").
     */
    val hints: List<List<String>> = listOf(
        PeopleCandidates.fromTitle(info.title.orEmpty()),
        listOfNotNull(PeopleCandidates.addressed(info.title.orEmpty())),
        listOfNotNull(PeopleCandidates.introduced(notes)),
        PeopleCandidates.fromNotes(notes),
    )

    /** S5-53: who stands where this show's titles ([titles]) put its guests; nobody who is the episode's subject. */
    val habitGuests: List<String> = TitleHabit.names(title, TitleHabit.slots(titles)).let { names ->
        val subjects = PeopleCandidates.namesAfter(text, SUBJECT) { true }.map(PersonNames::key)
        names.filter { PersonNames.key(it) !in subjects && !LIFESPAN.containsMatchIn(text) }
    }

    /** "Moderation: X", "hosted by X". */
    val hostCued: List<String> =
        PeopleCandidates.namesAfter(text, HOST_CUE) { !czech } + otherLanguages(text, HOSTS)

    /**
     * A host signing the notes: "Euer Tim Pritlove", or a line that is only a name right after thanks or a greeting
     * ("Vielen Dank! …" / "Milena Preradovic"). A bare name line elsewhere is a heading or a link label.
     */
    val signatures: List<String> = notes.lines().map { it.trim() }.filter { it.isNotEmpty() }
        .zipWithNext().mapNotNull { (before, line) ->
            val signedOff = SIGN_WORD.containsMatchIn(line) || THANKS.containsMatchIn(before)
            SIGN_OFF.replace(line, "").trim().trimEnd('.', ',', '!').takeIf { signedOff }?.let(PersonNames::clean)
        }

    private fun List<FeedPerson>.named(role: PersonRole) =
        filter { PeopleCandidates.feedRole(it.role) == role }.map { it.name.trim() }.filter { it.isNotEmpty() }

    /** "mit" names a guest where a title segment starts ("… – mit X", "#12 mit X"), not in "Streit mit X". */
    private fun startsSegment(before: String): Boolean {
        val b = before.trimEnd()
        return b.isEmpty() || b.last() in SEPARATORS || b.last().isDigit()
    }

    /** [cue]'s phrases in the languages of [Lexicons] (S5-47), also for names in scripts without capitals. */
    private fun otherLanguages(text: String, cue: Regex): List<String> =
        PeopleCandidates.namesAfter(text, cue) { true } + PlainScriptNames.after(text, cue)

    /**
     * "Dana Amos speaks with X", "Dana Amos and X talk about …", when Dana Amos hosts the show. Anyone else who speaks
     * with someone is news.
     */
    private fun hostTalksTo(): List<String> {
        val hosts = listedHosts + showHosts + regulars +
            candidates.filter { it.source == PersonSource.AUTHOR }.map { it.name }
        val names = hosts.flatMap { listOf(it, it.substringAfterLast(' ')) }.filter { it.length >= MIN_PART }.distinct()
        if (names.isEmpty()) return emptyList()
        val host = names.joinToString("|", prefix = "(?:", postfix = ")", transform = Regex::escape)
        val together = Regex("$host$TOGETHER").findAll(notes).mapNotNull { PersonNames.clean(it.groupValues[1]) }
        return PeopleCandidates.namesAfter(notes, Regex(host + TALKS)) { true } + together
    }

    /** The name that ends right before each match: "Jan Karon zu Gast", "Anna Berg joins us". */
    private fun namesBefore(text: String, cue: Regex): List<String> = cue.findAll(text).mapNotNull { m ->
        val tokens = text.substring(0, m.range.first).trimEnd().split(Regex("""\s+""")).takeLast(MAX_NAME)
        tokens.takeLastWhile { t ->
            val ends = t.last() in ".,;:!?" && !PersonNames.isInitial(t) // "Bismarck." ends a sentence before
            !ends && (PersonNames.isNameToken(t) || t in PersonNames.PARTICLES)
        }
            .dropWhile { it in PersonNames.PARTICLES }.joinToString(" ").let(PersonNames::clean)
    }.toList()

    companion object {
        const val NOTES_CHARS = 4_000
        private const val MAX_NAME = 5
        private const val SEPARATORS = "-–—|:([/•,.!?…„“\"'”»«"
        private val BRACKETS = Regex("""[(\[]([^()\[\]]+)[)\]]""")
        private const val TOGETHER =
            """ (?:und|and|&) ((?:[^\s,.:;!?]+ ){1,4}?)(?:sprechen|reden|diskutieren|analysieren|unterhalten sich|""" +
                """talk|speak|discuss|chat|break down)(?=\s)"""
        private const val TALKS =
            """ (?:speaks|talks|sits down|chats|meets(?: up)?|spricht|redet|unterhält sich|trifft sich)""" +
                """(?: heute| today)? (?:with|to|mit)(?=\s)"""

        fun words(text: String): Set<String> =
            PersonNames.key(text).split(Regex("""[^\p{L}]+""")).filter { it.isNotEmpty() }.toSet()

        private val GUESTS = checkNotNull(Phrases.regex(Lexicons.anyOf { it.people.guest }))
        private val HOSTS = checkNotNull(Phrases.regex(Lexicons.anyOf { it.people.host }))
        private const val CZECH_HITS = 4

        private val STRONG_TITLE = Regex(
            """(?:^|[\s(])(?:im Gespräch mit|Interview mit|interview with|in conversation with|zu Gast:?|""" +
                """Gast:?|Gästin:?|Gäste:?|Guests?:?|feat\.?|featuring|ft\.)(?=[\s:])""",
            RegexOption.IGNORE_CASE,
        )
        private val STRONG_NOTES = Regex(
            """(?:^|[\s(])(?:zu Gast(?: ist| sind| war| waren)?(?: heute)?|""" +
                """(?:mein|meine|unser|unsere)[nr]? (?:heutiger |heutige )?(?:Gast|Gästin|Gäste)""" +
                """(?: heute)?(?: ist| sind| war| waren)?(?: heute)?|""" +
                """Gäste:|Gast:|Gästin:|Guests?:|(?:my|our) (?:special )?guests?(?: is| are| today)?|""" +
                """im Gespräch mit|Interview mit|interview with|in conversation with|joined by|""" +
                """(?:ich|wir) (?:spreche|sprechen|rede|reden|unterhalte mich|unterhalten uns)(?: heute)? mit|""" +
                """(?:spreche|sprechen|rede|reden) (?:ich|wir)(?: heute)? mit|begrüße ich|begrüßen wir|""" +
                """(?:I|we) (?:talk|speak|sit down|chat)(?: today)? (?:to|with))(?=[\s:])""",
            RegexOption.IGNORE_CASE,
        )
        private val TAKES_PART = Regex(
            """\s(?:(?:ist|war|is|was)(?: heute| today)? (?:zu Gast|mein Gast|unser Gast|meine Gästin|""" +
                """my guest|our guest|bei uns|bei mir)|joins (?:me|us|the show)|stops by|""" +
                """zu Gast|im Gespräch|im Interview)\b""",
            RegexOption.IGNORE_CASE,
        )

        /** Case matters: "he hosts The Russia Contingency podcast" is no host cue, "Hosts: …" is. */
        private val HOST_CUE = Regex(
            """(?:^|[\s(])(?:Moderation:|[Mm]oderiert von|Hosts?:|Gastgeber(?:in)?:|[Hh]osted by|[Pp]resented by|""" +
                """[Pp]räsentiert von|[Yy]our hosts?|[Ee]ure? Hosts?)(?=[\s:])""",
        )

        /** "Heute geht es um X", "the life of X": the episode is about them. */
        private val SUBJECT = Regex(
            """(?:^|[\s(])(?:geht es um|dreht sich (?:alles )?um|handelt von|(?:das )?Leben von|Geschichte von|""" +
                """(?:Porträt|Portrait) (?:von|über|of)|the (?:life|story|rise|fall|death|legacy) of|""" +
                """biography of|Biograf?ph?ie von)(?=[\s:])""",
            RegexOption.IGNORE_CASE,
        )

        /** "(1821–1881)", "* 1821": a historical figure, who no longer gives interviews. */
        private val LIFESPAN = Regex("""\b1[0-9]\d{2}\s*[-–]\s*(?:1\d{3}|20\d{2})\b|\*\s*1[0-8]\d{2}\b""")
        private val THANKS = Regex(
            """(?i)\b(?:danke|dankeschön|vielen dank|grüße|grüßen|bis bald|bis zum nächsten mal|thanks|thank you|""" +
                """cheers|best|regards|see you)\b""",
        )
        private val SIGN_WORD = Regex(
            """^(?:[-–—]\s*)?(?:euer|eure|dein|deine|your|yours|cheers|best|viele grüße|liebe grüße|beste grüße|""" +
                """herzlich(?:st)?)\b""",
            RegexOption.IGNORE_CASE,
        )
        private val SIGN_OFF = Regex(
            """^(?:[-–—]\s*)?(?:(?:euer|eure|dein|deine|your|yours|cheers|best|viele grüße|liebe grüße|""" +
                """beste grüße|herzlich(?:st)?)\s*,?\s+)?""",
            RegexOption.IGNORE_CASE,
        )
    }
}

/**
 * S3-03b (Felix, 2026-12-11): who hosts an episode and who is a guest, from its title, notes and feed, never from a
 * model's say-so alone. A guest needs evidence that they take part ([CastMaterial.titleGuests],
 * [CastMaterial.notesGuests], the feed); a person the episode is only about has none, however often the notes name
 * them. A host needs evidence too: the feed, the show's name or author, a signature, a host cue, or hosting the show
 * regularly and being named. Weaker hints (a name leading the title, in parentheses, the notes opening on someone)
 * are just how an episode about someone reads too ("Elon Musk: …"), so a guest needs two of them, or the place where
 * the show's titles name its guests ([TitleHabit], S5-53), and the model's agreement (a guest, not merely
 * mentioned) when there is a model.
 */
object CastEvidence {
    private const val REGULAR_SHARE = 0.5
    private const val MAX_NAMES = 6
    private const val MIN_HINTS = 2

    /** The episode's cast; [answer] is the model's reading (null without a model). */
    fun decide(m: CastMaterial, answer: CastAnswer?): EpisodeCast {
        val why = LinkedHashMap<String, String>()
        val pool = pool(m, answer)
        val found = (listed(m, answer, why) + pool.filter { n -> host(n, m)?.also { why.putIfAbsent(n, it) } != null })
            .distinctBy(PersonNames::key).ifEmpty { m.regulars.onEach { why[it] = "regular" } }
        val hosts = SpokenOpening.replace(m, pool, found, why) ?: found
        val guests = pool.filter { n -> hosts.none { same(it, n) } }.filter { n ->
            invited(n, m, answer)?.also { why[n] = it } != null
        }
        val cast = hosts.distinctBy(PersonNames::key).take(MAX_NAMES) + guests.take(MAX_NAMES)
        return EpisodeCast(hosts.take(MAX_NAMES), guests.take(MAX_NAMES), why.filterKeys { it in cast })
    }

    /** Why [name] is a guest, with the model's [answer] weighed in, or null: not enough to call them one. */
    private fun invited(name: String, m: CastMaterial, answer: CastAnswer?): String? {
        val evidence = guest(name, m) ?: return null
        val denied = answer?.mentioned.orEmpty().any { same(it, name) }
        val agreed = answer?.guests.orEmpty().any { same(it, name) } && !denied
        return when {
            evidence.startsWith(STRONG) -> evidence

            // Only the model tells a name from what merely reads like one ("Große Koalition: …").
            evidence == HABIT -> (if (agreed) "$HABIT, model" else HABIT).takeIf { !denied }

            else -> evidence.takeIf { (agreed || answer == null) && hints(name, m) >= MIN_HINTS }
        }
    }

    /** Why [name] hosts the episode (besides the feed's list, [listed]), or null. */
    fun host(name: String, m: CastMaterial): String? = when {
        m.showHosts.any { same(it, name) } -> "show title"

        // A title names a host by first name or surname ("Holm ruft an"); a middle word ("Software Freedom
        // Conservancy" in "Free as in Freedom") is an organisation's (S5-75).
        m.showWords.isNotEmpty() && ends(name).any { it.length > MIN_PART && it in m.showWords } -> "show name"

        m.signatures.any { same(it, name) } -> "signature"

        m.hostCued.any { same(it, name) } -> "host cue"

        m.regulars.any { same(it, name) } && said(name, m) -> "regular, named"

        // A newsroom lists its whole desk as author; the notes' credit ("Moderiert von …") names this episode's.
        m.hostCued.isEmpty() && m.signatures.isEmpty() &&
            m.candidates.any { it.source == PersonSource.AUTHOR && same(it.name, name) } -> "author"

        else -> null
    }

    /** "strong: …" when [name] is named as taking part, "weak: …" for hints only, null without either. */
    fun guest(name: String, m: CastMaterial): String? = when {
        m.listedGuests.any { same(it, name) } -> "$STRONG feed"
        m.titleGuests.any { same(it, name) } -> "$STRONG title"
        m.notesGuests.any { same(it, name) } -> "$STRONG notes"
        m.habitGuests.any { same(it, name) } -> HABIT
        hints(name, m) > 0 -> "weak: ${hints(name, m)} hints"
        else -> null
    }

    /** How many kinds of weak hint ([CastMaterial.hints]) name [name]. */
    private fun hints(name: String, m: CastMaterial) = m.hints.count { l -> l.any { same(it, name) } }

    /**
     * The feed's hosts: those the notes credit ("Moderiert von …", a signature), even when the episode lists all of
     * a show's hosts as its own; else the episode's own; else of the show's (rotating hosts) those named that the
     * model picks, those named, those who hosted most recent episodes, all of them.
     */
    private fun listed(m: CastMaterial, answer: CastAnswer?, why: MutableMap<String, String>): List<String> {
        val named = m.listedHosts.filter { said(it, m) }
        val steps = listOf(
            "feed, credited" to { m.listedHosts.filter { h -> (m.hostCued + m.signatures).any { same(it, h) } } },
            "feed" to { if (m.ownHosts) m.listedHosts else emptyList() },
            "feed, model" to { named.filter { h -> answer?.hosts.orEmpty().any { same(it, h) } } },
            "feed, named" to { named },
            "feed, regular" to { m.listedHosts.filter { h -> m.regulars.any { same(it, h) } } },
            "feed" to { m.listedHosts },
        )
        for ((reason, step) in steps) {
            val hosts = step()
            if (hosts.isNotEmpty()) return hosts.onEach { why[it] = reason }
        }
        return emptyList()
    }

    /** Every name in play, spelled as the feed or the text has it. */
    private fun pool(m: CastMaterial, answer: CastAnswer?): List<String> = (
        m.listedHosts + m.listedGuests + m.showHosts + m.candidates.map { it.name } + m.titleGuests +
            m.notesGuests + m.habitGuests +
            m.hostCued + m.signatures + answer?.hosts.orEmpty() + answer?.guests.orEmpty()
        ).distinctBy(PersonNames::key)

    /** Names that hosted at least half of [recent] (newest first), most often first. */
    fun regulars(recent: List<EpisodeCast>): List<String> {
        if (recent.isEmpty()) return emptyList()
        val counts = recent.flatMap { c -> c.hosts.distinctBy(PersonNames::key) }.groupBy(PersonNames::key)
        return counts.values.filter { it.size >= recent.size * REGULAR_SHARE }.sortedByDescending { it.size }
            .map { it.first() }
    }

    /**
     * A model's [name] as one of [known] (same name, or a first or last name only one of them has), or as written
     * when it occurs in [text]; null when it is neither: a name the model made up.
     */
    fun resolve(name: String, known: List<String>, text: String): String? {
        val key = PersonNames.key(name)
        val single = key.split(' ').singleOrNull()?.takeIf { it.length >= MIN_PART }
        return when {
            key.isEmpty() -> null

            else -> known.firstOrNull { PersonNames.key(it) == key }
                ?: single?.let { s -> known.filter { s in parts(it) }.distinctBy(PersonNames::key) }?.singleOrNull()
                ?: name.trim().takeIf { " $key " in " ${PersonNames.key(text)} " }
        }
    }

    /** Whether the title or notes say [name]'s first or last name as a word. */
    private fun said(name: String, m: CastMaterial): Boolean {
        val p = parts(name)
        return p.isNotEmpty() && (p.first() in m.textWords || p.last() in m.textWords)
    }

    fun same(a: String, b: String) = PersonNames.key(a) == PersonNames.key(b)

    const val STRONG = "strong:"

    /** Named where the show's titles name its guests, and no model asked. */
    const val HABIT = "title pattern"
}

/** A first or last name counts as one from here. */
private const val MIN_PART = 3

private fun parts(name: String) = CastMaterial.words(name).filter { it.length >= MIN_PART }.toList()

/** The first and the last word of [name]: first name and surname. */
private fun ends(name: String) =
    CastMaterial.words(name).toList().let { listOfNotNull(it.firstOrNull(), it.lastOrNull()) }
