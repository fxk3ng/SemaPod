/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.core.people

enum class PersonRole { HOST, GUEST }

enum class PersonSource {
    /** `podcast:person` of the episode or the show. */
    FEED,

    /** The show's author, when it reads like a person's name. */
    AUTHOR,

    /** "(John Larkin)", "… mit Jonas Winterfeld", "#452 – Dana Amos: …". */
    TITLE,

    /** "Gast: …", "joined by …" in the show notes. */
    NOTES,

    /** The title speaks to the guest: "Bist du der Neue im Stadtrat, Wim Martensen? (159)" (S4-06b). */
    ADDRESSED,

    /** The notes open by introducing someone: "David Marlowe is an AI researcher, …" (S4-06b). */
    INTRO,

    /** Confirmed by the episode's cast check from its title and notes (S3-03b), e.g. a host the feed doesn't list. */
    CAST,
    ;

    /**
     * Shown even when Wikidata doesn't know the name: the pattern itself says it is a person in the episode. Loose
     * title patterns ([TITLE]) aren't, because "Dana Amos Returns" reads like a name followed by a colon.
     */
    val strong: Boolean get() = this != TITLE
}

/** A `podcast:person` as stored from the feed. */
data class FeedPerson(
    val name: String,
    val role: String? = null,
    val imageUrl: String? = null,
    val href: String? = null,
)

/** Someone who speaks in an episode, before the Wikidata lookup (S4-06a). */
data class PersonCandidate(
    val name: String,
    val role: PersonRole,
    val source: PersonSource,
    val imageUrl: String? = null,
    val href: String? = null,
) {
    val key: String get() = PersonNames.key(name)
}

/**
 * The people of an episode, from what the feed says: `podcast:person` first, else the show's author as host, and
 * guests named in the title or the show notes. Pure text rules; Wikidata's human filter and exact-name match
 * ([PersonMatcher]) drop what only looks like a name ("with Chronic Pain").
 */
object PeopleCandidates {
    const val MAX = 8

    fun of(
        title: String?,
        notes: String?,
        episodePersons: List<FeedPerson>,
        podcastPersons: List<FeedPerson>,
        podcastAuthor: String?,
    ): List<PersonCandidate> {
        val feed = episodePersons.ifEmpty { podcastPersons }.mapNotNull(::fromFeed)
        val hosts = feed.filter { it.role == PersonRole.HOST }.ifEmpty {
            podcastAuthor.orEmpty().split(AUTHOR_SPLIT).mapNotNull(PersonNames::clean)
                .map { PersonCandidate(it, PersonRole.HOST, PersonSource.AUTHOR) }
        }
        // Stronger sources first: a name found twice keeps the first source.
        val guests = feed.filter { it.role == PersonRole.GUEST } +
            listOfNotNull(addressed(title.orEmpty())).map {
                PersonCandidate(it, PersonRole.GUEST, PersonSource.ADDRESSED)
            } +
            fromNotes(notes.orEmpty()).map { PersonCandidate(it, PersonRole.GUEST, PersonSource.NOTES) } +
            listOfNotNull(introduced(notes.orEmpty())).map {
                PersonCandidate(it, PersonRole.GUEST, PersonSource.INTRO)
            } +
            fromTitle(title.orEmpty()).map { PersonCandidate(it, PersonRole.GUEST, PersonSource.TITLE) }
        val hostKeys = hosts.map { it.key }.toSet()
        return (hosts + guests.filter { it.key !in hostKeys }).distinctBy { it.key }.take(MAX)
    }

    /** A `podcast:person` role as host or guest; null for producer, editor, …: not heard in the episode. */
    internal fun feedRole(role: String?): PersonRole? = when (role?.trim()?.lowercase()) {
        null, "", "host", "co-host", "cohost" -> PersonRole.HOST
        "guest" -> PersonRole.GUEST
        else -> null
    }

    private fun fromFeed(p: FeedPerson): PersonCandidate? {
        val role = feedRole(p.role)
        val name = p.name.trim()
        return if (role == null ||
            name.isEmpty()
        ) {
            null
        } else {
            PersonCandidate(name, role, PersonSource.FEED, p.imageUrl, p.href)
        }
    }

    /** Names in "(…)", after "mit/with/feat./Gast", and a leading "Name Surname:" or "Name Surname – …". */
    internal fun fromTitle(title: String): List<String> {
        val t = title.replace(NUMBERING, "").trim()
        val names = mutableListOf<String>()
        PARENS.findAll(t).forEach { m ->
            val inner = m.groupValues[1].trim()
            val name = PersonNames.clean(inner)
            if (name != null) names += name else names += afterConnectors(inner, TITLE_CONNECTOR)
        }
        names += afterConnectors(PARENS.replace(t, " "), TITLE_CONNECTOR)
        LEADING.find(t)?.groupValues?.get(1)?.trim()?.let(PersonNames::clean)?.let { names += it }
        return names.distinctBy(PersonNames::key)
    }

    /** The name a question or call in the title ends on: "…, Carla Winter? (161)", "Was nun, Herr Merz?". */
    internal fun addressed(title: String): String? {
        val t = title.replace(TRAILING_NUMBER, "").trim()
        val m = ADDRESS.find(t) ?: return null
        val words = m.groupValues[1].trim().split(SPACES).dropWhile { it.lowercase().trimEnd('.') in HONORIFICS }
        return words.joinToString(" ").takeIf(PersonNames::looksLikeName)
    }

    /**
     * The person the notes open with, when they are introduced: "X is a/an …", "X ist Journalistin", "X ist der
     * Gründer von …". An article or a job word must follow, so news openers like "Friedrich Merz ist unter Druck"
     * stay out.
     */
    internal fun introduced(notes: String): String? {
        val tokens = notes.trimStart().take(INTRO_CHARS).split(SPACES)
        val name = tokens.takeWhile { PersonNames.isNameToken(it) || it in PersonNames.PARTICLES }.take(MAX_NAME)
        val rest = tokens.drop(name.size)
        val verb = rest.getOrNull(0)?.lowercase()
        val next = rest.getOrNull(1)?.lowercase()?.trimEnd(',', '.')
        val after = rest.getOrNull(2)?.lowercase()?.trimEnd(',', '.')
        val introduces = verb in INTRO_VERBS && next != null &&
            (next in INDEFINITE || next in JOBS || (next in DEFINITE && after in JOBS))
        return name.joinToString(" ").takeIf { introduces && PersonNames.looksLikeName(it) }
    }

    internal fun fromNotes(notes: String): List<String> =
        afterConnectors(notes.take(NOTES_CHARS), NOTES_CONNECTOR).distinctBy(PersonNames::key)

    /** After each connector: one name, then more joined by "und", "and", "&" or ",". */
    private fun afterConnectors(text: String, connector: Regex): List<String> = namesAfter(text, connector) { true }

    /**
     * The names read after each match of [connector] in [text] whose preceding text passes [where] (S3-03b: "mit"
     * only where a title segment starts).
     */
    internal fun namesAfter(text: String, connector: Regex, where: (before: String) -> Boolean): List<String> =
        connector.findAll(text).filter { where(text.substring(0, it.range.first)) }.flatMap { m ->
            // One line: "Moderation: Joana Jäschke" / "Redaktionsschluss: …" are two things, not one name.
            val rest = text.substring(m.range.last + 1).trimStart(':', ' ', '\t')
            val line = if (rest.startsWith('\n')) rest.trimStart().substringBefore('\n') else rest.substringBefore('\n')
            NameReader().read(line.split(SPACES).filter { it.isNotEmpty() }.take(MAX_TOKENS))
        }.toList()

    /** Reads names off tokens: skips a lead-in ("der Journalist"), then names joined by "und", "and", "&", ",". */
    private class NameReader {
        private val names = mutableListOf<String>()
        private val current = mutableListOf<String>()
        private var skipped = 0
        private var done = false

        fun read(tokens: List<String>): List<String> {
            for (raw in tokens) {
                if (done) break
                step(raw)
            }
            if (current.isNotEmpty()) close()
            return names
        }

        private fun step(raw: String) {
            // An initial keeps its dot ("Jan A. Karon"); other words lose trailing punctuation.
            val token = if (PersonNames.isInitial(
                    raw,
                )
            ) {
                raw
            } else {
                raw.trimEnd(',', ';', '.', ':', '!', '?', ')', '"', '“', '”')
            }
            when {
                current.isEmpty() && names.isEmpty() && skipped < MAX_SKIPPED && leadsIn(raw) ->
                    skipped++

                token.lowercase() in JOINERS && current.isNotEmpty() -> done = !close()

                PersonNames.isNameToken(token) || (token in PersonNames.PARTICLES && current.isNotEmpty()) ->
                    add(raw, token)

                else -> done = true
            }
        }

        /** Also "l’écrivain", where the article sticks to the job. */
        private fun leadsIn(raw: String) = raw.lowercase().removePrefix("l’").removePrefix("l'") in LEAD_WORDS

        /** A comma closes this name and allows another; other punctuation ends the list. */
        private fun add(raw: String, token: String) {
            current += token
            val ends = raw != token && !PersonNames.isInitial(raw)
            when {
                raw.endsWith(",") -> done = !close()
                ends -> done = true
            }
        }

        /** Keeps the collected words when they make a name; false when they don't. */
        private fun close(): Boolean {
            val name = PersonNames.clean(current.joinToString(" "))
            current.clear()
            return (name != null).also { if (name != null) names += name }
        }
    }

    private const val NOTES_CHARS = 3000
    private const val MAX_SKIPPED = 3

    /** Articles, titles and jobs before a name: "der Journalist Jonas Winterfeld", "Dr. Jane Doe". */
    private val LEAD_WORDS = setOf(
        "der", "die", "den", "dem", "the", "our", "my", "unser", "unsere", "unseren", "dr.", "dr", "prof.", "prof",
        "professor", "professorin", "journalist", "journalistin", "autor", "autorin", "author", "writer",
        "historian", "historiker", "historikerin", "politiker", "politikerin", "wissenschaftler",
        "wissenschaftlerin", "scientist", "ceo", "founder", "gründer", "gründerin", "experte", "expertin",
        "kollege", "kollegin", "comedian", "schriftsteller", "schriftstellerin", "investor", "unternehmer",
        "unternehmerin", "bestsellerautor", "bestsellerautorin", "moderator", "moderatorin", "reporter",
        "reporterin", "korrespondent", "korrespondentin", "economist", "ökonom", "ökonomin", "arzt", "ärztin",
        "gast", "gästin", "guest",
        "virologe", "virologin", "physiker", "physikerin", "biologe", "biologin", "philosoph", "philosophin",
        // Articles, titles and jobs in other languages (S5-47).
        "le", "la", "les", "notre", "el", "los", "las", "nuestro", "nuestra", "il", "lo", "nostro", "nostra", "o", "a",
        "os", "nosso", "nossa", "de", "het", "onze", "vår", "vores", "pan", "pani", "pán", "paní", "bay", "bayan",
        "journaliste", "autrice", "auteur", "écrivain", "écrivaine", "chercheur", "chercheuse", "docteur", "docteure",
        "periodista", "escritor", "escritora", "autora", "investigador", "investigadora", "doctor", "doctora",
        "giornalista", "scrittore", "scrittrice", "autore", "ricercatore", "ricercatrice", "dottor", "dottoressa",
        "jornalista", "pesquisador", "pesquisadora", "doutor", "doutora", "schrijver", "schrijfster", "onderzoeker",
        "journalisten", "författaren", "forskaren", "forfatteren", "forskeren", "toimittaja", "kirjailija", "tutkija",
        "dziennikarz", "dziennikarka", "pisarz", "pisarka", "autorka", "novinář", "novinářka", "spisovatel",
        "spisovatelka", "журналист", "журналистка", "писатель", "писательница", "журналіст", "журналістка",
        "письменник", "письменниця", "gazeteci", "yazar", "jurnalist", "jurnalista", "scriitor", "scriitoare",
        "újságíró", "író", "jurnalis", "penulis", "nhà", "báo", "văn",
    )
    private const val MAX_TOKENS = 16
    private const val MAX_NAME = 5
    private const val INTRO_CHARS = 200
    private val TRAILING_NUMBER = Regex("""\s*[(\[]\s*(?:#|Nr\.?\s*|Folge\s+)?\d+\s*[)\]]\s*$""")
    private val ADDRESS = Regex(""",\s*([^,?!]{4,60}?)\s*[?!]+$""")
    private val HONORIFICS = setOf("herr", "frau", "mr", "mrs", "ms", "dr", "prof")
    private val INTRO_VERBS = setOf("is", "was", "ist", "war")
    private val INDEFINITE = setOf("a", "an", "ein", "eine", "einer")
    private val DEFINITE = setOf("the", "der", "die")

    /** [LEAD_WORDS] without articles, possessives and academic titles: the jobs that introduce someone. */
    private val JOBS by lazy {
        LEAD_WORDS - NOT_JOBS
    }
    private val NOT_JOBS by lazy {
        setOf("der", "die", "den", "dem", "the", "our", "my", "unser", "unsere", "unseren", "dr.", "dr", "prof.")
            .plus("prof")
    }
    private val AUTHOR_SPLIT = Regex("""\s*(?:,|&|\+|/|\bund\b|\band\b)\s*""")
    internal val NUMBERING =
        Regex("""^\s*(?:#|Nr\.?\s*|Folge\s+|Episode\s+|Ep\.?\s*)?\d+\s*[-–—:.|]\s*""", RegexOption.IGNORE_CASE)
    private val PARENS = Regex("""\(([^()]{3,80})\)""")
    private val LEADING = Regex("""^([^:–—|]{4,48})\s*(?::|\s[–—|-]\s)""")
    private val SPACES = Regex("""\s+""")
    private val JOINERS = setOf(
        "und", "and", "&", "+", "et", "y", "e", "i", "en", "og", "och", "ja", "és", "a", "și", "ve", "и", "і", "й",
        "та", "και", "dan", "và",
    )
    internal val TITLE_CONNECTOR =
        Regex(
            """(?<![^\s(\[])(?:mit|with|feat\.?|featuring|ft\.|Gast:?|Gästin:?|Guest:?|w/|(?<=\()m\.)(?=\s)""",
            RegexOption.IGNORE_CASE,
        )
    private val NOTES_CONNECTOR = Regex(
        """(?:^|[\s(])(?:zu Gast(?: ist| sind)?|mein(?:e)? Gast(?: ist)?|Gäste|Gast|Guests?|""" +
            """im Gespräch mit|Interview mit|spricht mit|sprechen mit|joined by|in conversation with|""" +
            """interview with|talks? (?:to|with)|speaks? with|my guest is|meets? (?:up )?with|sits? down with|""" +
            """chats? with|trifft sich mit|unterhält sich mit|redet mit)(?=[\s:])""",
        RegexOption.IGNORE_CASE,
    )
}
