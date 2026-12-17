/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.core.people

/** What reads like a person's name, and the key two spellings of one name share. */
object PersonNames {
    /** "von", "van", "de", …: lower-case parts inside a name. */
    val PARTICLES =
        setOf("von", "van", "de", "der", "den", "da", "di", "du", "zu", "al", "bin", "el", "la", "le", "ten", "ter")

    /** Two to five parts, at least two of them capitalised name words, none a word that names a show or company. */
    fun looksLikeName(text: String): Boolean {
        val parts = text.trim().split(' ').filter { it.isNotEmpty() }
        val words = parts.filter { it !in PARTICLES }
        return parts.size in 2..MAX_PARTS && parts.first() !in PARTICLES && parts.last() !in PARTICLES &&
            words.size >= 2 && words.none { !isInitial(it) && it.lowercase().trimEnd('.') in NOT_NAMES } &&
            words.all { isNameToken(it) } && words.any { !isInitial(it) }
    }

    /** "Anna", "O’Neil", "Jean-Luc", "J.": a capital, then letters (and ' ’ - .). Not "NASA" or "COVID". */
    fun isNameToken(token: String): Boolean {
        val capital = token.isNotEmpty() && token.first().isUpperCase() && token.first().isLetter()
        val letters = token.filter(Char::isLetter)
        val word = token.length >= 2 && token.all { it.isLetter() || it in "'’-." } &&
            (letters.length <= 2 || letters.drop(1).any(Char::isLowerCase))
        // "Amos’s Week" is a headline, not a name.
        return capital && (isInitial(token) || word) && !token.endsWith("’s") && !token.endsWith("'s")
    }

    fun isInitial(token: String) = token.length == 2 && token[0].isUpperCase() && token[1] == '.'

    /**
     * [text] without the job, title or role around the name, or null when no name is left (S3-03b):
     * "Bundesdigitalminister Karsten Wildner" → "Karsten Wildner", "Karim Behrens Executive Producer" →
     * "Karim Behrens", "Justus Benning, Politikredakteur …" → "Justus Benning", "ABC-Sportreporter Host" → null.
     */
    fun clean(text: String): String? {
        val all = text.substringBefore(',').trim().split(' ').filter { it.isNotEmpty() }
        val office = all.dropLast(2).indexOfLast { it.lowercase() in OFFICES } // "New York City Mayor Dana Amos"
        val parts = all.drop(office + 1)
            .dropWhile { isRole(it) || it.lowercase().trimEnd('.') in HONORIFICS }
            .dropLastWhile { it.lowercase().trimEnd('.', ':') in TRAILING_ROLES }
        return parts.joinToString(" ").takeIf(::looksLikeName)
    }

    /** A job word, also as the end of a compound: "Analystin", "EU-Korrespondentin", "Wall-Street-Journal-Reporter". */
    private fun isRole(token: String): Boolean {
        val t = token.lowercase().trimEnd('.', ':', ',').substringAfterLast('-')
        return t in TRAILING_ROLES || ROLE_ENDINGS.any { t.endsWith(it) }
    }

    /** Lower case, accents folded, spaces collapsed: "Jürgen  Müller" and "Jurgen Muller" share a key. */
    fun key(name: String): String = buildString {
        for (c in name.trim().lowercase()) {
            when {
                c.isWhitespace() -> if (isNotEmpty() && last() != ' ') append(' ')
                c == 'ß' -> append("ss")
                else -> append(FOLD[c] ?: c)
            }
        }
    }.trimEnd()

    private const val MAX_PARTS = 5
    private val FOLD = mapOf(
        'ä' to 'a', 'á' to 'a', 'à' to 'a', 'â' to 'a', 'ã' to 'a', 'å' to 'a', 'ö' to 'o', 'ó' to 'o', 'ò' to 'o',
        'ô' to 'o', 'õ' to 'o', 'ø' to 'o', 'ü' to 'u', 'ú' to 'u', 'ù' to 'u', 'û' to 'u', 'é' to 'e', 'è' to 'e',
        'ê' to 'e', 'ë' to 'e', 'í' to 'i', 'ì' to 'i', 'î' to 'i', 'ï' to 'i', 'ñ' to 'n', 'ç' to 'c', 'ś' to 's',
        'ş' to 's', 'ș' to 's', 'ț' to 't', 'ţ' to 't', 'ă' to 'a', 'ą' to 'a', 'ę' to 'e', 'ě' to 'e', 'ė' to 'e',
        'ğ' to 'g', 'ı' to 'i', 'ń' to 'n', 'ň' to 'n', 'ő' to 'o', 'ű' to 'u', 'ů' to 'u', 'ź' to 'z', 'ż' to 'z',
        'ď' to 'd', 'ť' to 't', 'đ' to 'd', 'æ' to 'a', 'ё' to 'е',
        'š' to 's', 'ł' to 'l', 'ž' to 'z', 'ć' to 'c', 'č' to 'c', 'ř' to 'r', 'ý' to 'y', '’' to '\'',
    )

    /** Words in show and company names, and title words that follow "with" without being a name. */
    private val NOT_NAMES = setOf(
        "the", "der", "die", "das", "ein", "eine", "a", "an", "podcast", "podcasts", "radio", "media", "medien",
        "gmbh", "news", "show", "fm", "studio", "studios", "productions", "production", "network", "inc", "ltd",
        "llc", "verlag", "times", "daily", "magazin", "magazine", "zeitung", "team", "redaktion", "group", "gruppe",
        "official", "music", "records", "tv", "channel", "spezial", "special", "teil", "part", "folge", "episode",
        "staffel", "season", "live", "bonus", "update", "trailer", "q&a", "ama",
        // S3-03b, from link labels and lead-ins in real notes: "Contact Buzzcast", "Thema …", "Zwei Filmemacher".
        "contact", "kontakt", "wishlist", "method", "agent", "diaries", "interview", "thema", "hello", "hallo",
        "fellow", "senior", "research", "zwei", "drei", "vier", "was", "wie", "warum", "wer", "executive",
        "mit", "with", "rundfunk", "deutschlandfunk", "funk", "sender", "hotel", "audible",
        "original", "originals", "introducing",
        // S5-58, from headlines in capitals: "RiverX Call It Off", "Dana Amos Returns".
        "it", "its", "is", "are", "off", "how", "why", "what", "when", "who", "this", "that", "your", "we", "you",
        "not", "returns", "says", "hits", "wins", "extra",
    )

    private val OFFICES = setOf(
        "mayor", "president", "senator", "governor", "secretary", "ceo", "congressman", "congresswoman", "ambassador",
        "correspondent", "columnist",
    )
    private val HONORIFICS =
        setOf("ra", "general", "dr", "prof", "professor", "professorin", "herr", "frau", "mr", "mrs", "ms", "sir")
    private val TRAILING_ROLES = setOf(
        "host", "hosts", "co-host", "cohost", "producer", "executive", "moderator", "moderatorin", "moderation",
        "redaktion", "gast", "guest",
    )

    /** Ends of German and English job words; long enough not to end a surname. */
    private val ROLE_ENDINGS = listOf(
        "minister", "ministerin", "korrespondent", "korrespondentin", "reporter", "reporterin", "analyst",
        "analystin", "wissenschaftler", "wissenschaftlerin", "ökonom", "ökonomin", "ökonomen", "seelsorger",
        "seelsorgerin", "inhaber", "inhaberin", "redakteur", "redakteurin", "redaktor", "redaktorin", "journalist",
        "journalistin", "experte", "expertin", "präsident", "präsidentin", "sprecher", "sprecherin", "forscher",
        "forscherin", "moderator", "moderatorin", "gründer", "gründerin", "berater", "beraterin", "direktor",
        "direktorin", "anwalt", "anwältin", "historiker", "historikerin", "politiker", "politikerin", "autorin",
        "psychologe", "psychologin", "musiker", "musikerin", "soziologe", "soziologin", "physiker", "physikerin",
        "biologe", "biologin", "comedian", "mediziner", "medizinerin", "unternehmer", "unternehmerin",
        "chefin", "producer", "editor", "founder", "correspondent", "researcher", "politologe", "politologin",
    )
}
