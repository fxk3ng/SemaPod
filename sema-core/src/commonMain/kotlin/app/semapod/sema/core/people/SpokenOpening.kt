/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.core.people

import app.semapod.sema.core.sem.SemWord
import app.semapod.sema.core.speakers.NameSpotter

/**
 * S5-60 (Felix, 2026-12-15): who presents this episode, as its opening says: "Kettle Morning, die Schlagzeilen des
 * Tages mit Dana Amos und Tom Reed". Shows that rotate their presenters often name them nowhere else; the feed's
 * author is then the show's founder, who may not be there that day.
 *
 * The show's name, then within [MAX_GAP] words "mit", "with" (…) and one or two full names, in the first
 * [OPENING_MS]. Not when the words between say that someone is being talked to ("spreche ich mit"), nor when a guest
 * is announced ("… zu Gast"). Speech recognition writes surnames in lower case at times; they count.
 */
object SpokenOpening {
    const val OPENING_MS = 90_000L

    /** Changes with these rules: the casts of episodes with presenters in their opening are read again. */
    const val RULES = 3
    private const val MAX_GAP = 10
    private const val PREFIX = 6
    private const val MIN_SHOW_WORD = 5
    private const val AFTER = 3

    private val WITH = setOf("mit", "with", "avec", "con", "met", "med")
    private val AND = setOf("und", "and", "&", "et", "y", "e", "en", "och", "og", "sowie")
    private val PARTICLES = setOf("von", "van", "zu", "de", "da", "di", "del", "der", "den", "le", "la", "ten", "ter")

    /** Words between the show's name and "mit" that make the name a guest's: "spreche ich mit", "zu Gast". */
    private val TALKING_TO = setOf(
        "spreche", "spricht", "sprechen", "sprach", "rede", "redet", "reden", "unterhalte", "unterhalten", "talk",
        "talking", "talks", "speak", "speaking", "chat", "chatting", "gast", "gaste", "gastin", "guest", "guests",
    )
    private val GUEST_AFTER = setOf("gast", "gastin", "gaste", "guest", "guests")

    /** Not a name's first word: articles, pronouns, "heute". */
    private val NOT_NAMES = setOf(
        "der", "die", "das", "dem", "den", "des", "ein", "eine", "einem", "einer", "meinem", "meiner", "meinen",
        "unserem", "unserer", "unseren", "ihrem", "ihrer", "seinem", "seiner", "euch", "uns", "mir", "dir", "ihm",
        "ihr", "ihnen", "allen", "heute", "jetzt", "the", "a", "an", "my", "our", "me", "us", "his", "her", "their",
        "today", "you", "everyone", "all", "special",
    )

    /** Words of show names that name no show in particular. */
    private val GENERIC = setOf(
        "podcast", "podcasts", "radio", "talk", "nachrichten", "interview", "magazin", "folge", "episode", "daily",
        "weekly", "update", "news", "stunde", "morgen", "abend", "politik",
    )

    /** The presenters named in [words]' opening; empty when it names none. */
    fun hosts(words: List<SemWord>, show: String?): List<String> {
        val showWords = CastMaterial.words(show.orEmpty()).filter { it.length >= MIN_SHOW_WORD && it !in GENERIC }
        val tokens = words.asSequence().filter { it.startMs < OPENING_MS }
            .flatMap { w -> w.text.split(' ', '\n', '\t').asSequence() }.filter { it.isNotBlank() }.toList()
        val keys = tokens.map(::key)
        return keys.indices.asSequence().filter { i -> showWords.any { same(it, keys[i]) } }
            .mapNotNull { after(tokens, keys, it) }.firstOrNull().orEmpty()
    }

    /** The names after the show's name at [at], or null when the words there name nobody presenting. */
    private fun after(tokens: List<String>, keys: List<String>, at: Int): List<String>? {
        val end = minOf(keys.size, at + 1 + MAX_GAP)
        val with = (at + 1 until end).firstOrNull { keys[it] in WITH }
            ?.takeUnless { w -> (at + 1 until w).any { keys[it] in TALKING_TO } }
            ?: return null
        val names = mutableListOf<String>()
        var next: Int? = with + 1
        var k = with + 1
        while (next != null) {
            val found = name(tokens, keys, next)
            found?.let { (n, after) ->
                names += n
                k = after
            }
            next = found?.second?.takeIf { it < keys.size && keys[it] in AND && !ends(tokens[it - 1]) }?.plus(1)
        }
        val guest = (k until minOf(keys.size, k + AFTER)).any { keys[it] in GUEST_AFTER }
        return names.takeIf { it.isNotEmpty() && !guest }
    }

    /** A first name, particles, and a surname from [k] on; with the index after it. */
    private fun name(tokens: List<String>, keys: List<String>, k: Int): Pair<String, Int>? {
        val first = tokens.getOrNull(k)?.let(::clean)?.takeIf { f ->
            f.isNotEmpty() && f.first().isUpperCase() && keys[k] !in NOT_NAMES && !ends(tokens[k])
        } ?: return null
        var j = k + 1
        val parts = mutableListOf(first)
        while (j < keys.size && keys[j] in PARTICLES && !ends(tokens[j])) parts += clean(tokens[j++])
        val last = tokens.getOrNull(j)?.let(::clean)?.takeIf { l ->
            l.length >= 2 && l.first().isLetter() && keys[j] !in NOT_NAMES && keys[j] !in AND && keys[j] !in WITH
        }
        return last?.let { (parts + it.replaceFirstChar(Char::uppercaseChar)).joinToString(" ") to j + 1 }
    }

    /**
     * The presenters the opening names ([CastMaterial.spokenHosts]), spelled as [published] or recent episodes have
     * them, with the hosts the episode itself credits among [found] (its own feed entry, the notes); null when the
     * opening names nobody but guests. They replace hosts taken from the show's author or from habit, who may not be
     * there that day.
     */
    internal fun replace(
        m: CastMaterial,
        published: List<String>,
        found: List<String>,
        why: MutableMap<String, String>,
    ): List<String>? = m.spokenHosts.filterNot { CastEvidence.guest(it, m)?.startsWith(CastEvidence.STRONG) == true }
        .map { n -> spelled(n, published, m.recentHosts) }
        .takeIf { it.isNotEmpty() }
        ?.let { spoken ->
            val credited = found.filter { why[it] in CREDITED || (m.ownHosts && why[it] == "feed") }
            spoken.onEach { why[it] = OPENING } + credited.filterNot { c -> spoken.any { CastEvidence.same(it, c) } }
        }

    /**
     * [name] as the feed, title or notes ([published]) spell it; else, of its spellings in [recent] episodes' casts
     * and its own, always the same one, whichever episode is analysed first. The recognizer spells one presenter
     * differently every day ("Ida Mberg", "Ida M'berg"): the same first name and a surname a letter or two off.
     */
    fun spelled(name: String, published: List<String>, recent: List<String>): String {
        fun parts(n: String) = PersonNames.key(n).replace("'", "").replace("’", "").split(' ')
        val p = parts(name)
        fun alike(k: String) = CastEvidence.same(k, name) || parts(k).let { q ->
            q.size == p.size && q.size >= 2 && q.first() == p.first() && NameSpotter.close(q.last(), p.last())
        }
        return published.firstOrNull(::alike) ?: (recent.filter(::alike) + name).minBy(PersonNames::key)
    }

    const val OPENING = "opening"

    /** Hosts the episode credits itself, not the show. */
    private val CREDITED = setOf("feed, credited", "signature", "host cue")

    private fun same(showWord: String, word: String) = showWord == word ||
        (word.length >= PREFIX && showWord.length >= PREFIX && showWord.take(PREFIX) == word.take(PREFIX))

    private fun clean(token: String) = token.trim { !it.isLetterOrDigit() && it != '\'' && it != '’' && it != '-' }
        .trim('\'', '’', '-')

    private fun key(token: String) = PersonNames.key(clean(token))

    /** A sentence or clause ends with [token]. */
    private fun ends(token: String) = token.trimEnd().lastOrNull()?.let { it in ".!?,;:" } == true
}
