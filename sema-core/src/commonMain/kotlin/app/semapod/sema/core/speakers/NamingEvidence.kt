/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.core.speakers

import app.semapod.sema.core.people.PersonNames
import app.semapod.sema.core.text.Lexicons

/** The text and voice votes of [SpeakerNaming], for speakers in [talking]. */
internal class NamingEvidence(
    private val input: NamingInput,
    private val spotter: NameSpotter,
    private val votes: Votes,
    private val talking: Set<String>,
) {
    private val turns = input.utterances.filter { it.speakerId in talking }
    private val words = turns.map { NameSpotter.tokens(it.text) }
    private val heard = words.map(spotter::heard)

    fun collect() {
        introductions()
        addressed()
        voices()
        opening()
        RoleWording.vote(input, turns, words, votes)
    }

    /** "Ich bin Gustav Holm", "I'm Anna"; "hier ist …", "this is …" only where the turn starts. */
    private fun introductions() {
        turns.forEachIndexed { i, turn ->
            for (h in heard[i]) {
                if (introduces(words[i], h.at)) votes.add(turn.speakerId, spotter.display(h.key), INTRODUCTION, INTRO)
            }
        }
    }

    private val phrases = Lexicons.of(input.language)?.people
    private val self = SELF + phrases(phrases?.self)
    private val opening = OPENING_SELF + phrases(phrases?.opening)
    private val welcome = WELCOME + phrases?.welcome.orEmpty().split(' ').map(PersonNames::key)

    /** "ik ben|ik heet" → the words of each, folded like the transcript's. */
    private fun phrases(text: String?): List<List<String>> =
        text.orEmpty().split('|').map(NameSpotter::tokens).filter { it.isNotEmpty() }

    /** Whether the words before [at] introduce oneself. */
    private fun introduces(w: List<String>, at: Int): Boolean {
        val before = w.subList(maxOf(0, at - PHRASE), at)
        val anywhere = self.any { p -> before.takeLast(p.size) == p }
        val start = w.subList(0, at).dropWhile { it in GREETING }
        return anywhere || opening.any { p -> start == p }
    }

    /**
     * A name at the end of a turn calls on the next speaker; a name at the start of a turn answers the one before.
     * Saying a name more than once outside an introduction counts against being that person.
     */
    private fun addressed() {
        for (i in turns.indices) {
            val speaker = turns[i].speakerId
            val next = turns.getOrNull(i + 1)?.speakerId?.takeIf { it != speaker }
            val previous = turns.getOrNull(i - 1)?.speakerId?.takeIf { it != speaker }
            for (h in heard[i]) {
                if (introduces(words[i], h.at)) continue
                val name = spotter.display(h.key)
                if (next != null && h.at >= words[i].size - END_WORDS) votes.add(next, name, ADDRESSED, CALL)
                if (previous != null && h.at < START_WORDS) votes.add(previous, name, ADDRESSED, CALL)
                votes.add(speaker, name, SAID, AGAINST)
            }
        }
    }

    /** The show's voice book: one person clearly closest, above [SpeakerNaming.VOICE_MIN]. */
    private fun voices() {
        val heardLong = input.speakers.filter { it.talkTimeMs >= SpeakerNaming.MIN_VOICE_MS }
        for (s in heardLong) {
            val ranked = input.voices[s.id]?.let(input.book::match).orEmpty()
            val best = ranked.firstOrNull() ?: continue
            val margin = best.second - (ranked.getOrNull(1)?.second ?: 0f)
            if (best.second >= SpeakerNaming.VOICE_MIN && margin >= SpeakerNaming.VOICE_MARGIN) {
                val span = SpeakerNaming.VOICE_SURE - SpeakerNaming.VOICE_MIN
                val weight = (VOICE_BASE + (best.second - SpeakerNaming.VOICE_MIN) / span * VOICE_BASE).coerceAtMost(1f)
                votes.add(s.id, best.first, VOICE, weight)
            }
        }
    }

    /** Who welcomes the listeners first is a host, and no guest. */
    private fun opening() {
        val hosts = input.cast.hosts
        val i = turns.indices.firstOrNull { turns[it].startMs <= OPENING_MS && words[it].any { w -> w in welcome } }
            ?: return
        val speaker = turns[i].speakerId
        val each = if (hosts.size == 1) OPENING_ONE else OPENING_SEVERAL
        hosts.forEach { votes.add(speaker, it, OPENING, each) }
        input.cast.guests.forEach { votes.add(speaker, it, OPENING, -OPENING_ONE) }
        welcomed(speaker)
    }

    /** [host] names the episode's only guest at the start, and one other person speaks: the guest. */
    private fun welcomed(host: String) {
        val guest = input.cast.guests.singleOrNull() ?: return
        val named = turns.indices.any { i ->
            turns[i].speakerId == host && turns[i].startMs <= OPENING_MS &&
                heard[i].any { it.key == PersonNames.key(guest) }
        }
        val main = SpeakerNaming.main(input.speakers)
        if (named && main.size == 2 && host in main) votes.add((main - host).single(), guest, WELCOMED, GUEST)
    }

    private fun NameSpotter.display(key: String) = display[key] ?: key

    private companion object {
        const val INTRODUCTION = "introduction"
        const val ADDRESSED = "addressed"
        const val SAID = "said"
        const val VOICE = "voice"
        const val OPENING = "opening"
        const val WELCOMED = "welcomed"
        const val INTRO = 0.9f
        const val CALL = 0.2f
        const val AGAINST = -0.15f
        const val VOICE_BASE = 0.5f
        const val OPENING_ONE = 0.5f
        const val OPENING_SEVERAL = 0.25f
        const val GUEST = 0.6f
        const val OPENING_MS = 240_000L
        const val END_WORDS = 10
        const val START_WORDS = 4
        const val PHRASE = 4

        val SELF = listOf(
            listOf("ich", "bin"), listOf("ich", "heisse"), listOf("mein", "name", "ist"), listOf("i'm"),
            listOf(
                "i’m",
            ),
            listOf("i", "am"), listOf("my", "name", "is"), listOf("je", "suis"), listOf("je", "m'appelle"),
        )
        val OPENING_SELF = listOf(
            listOf("hier", "ist"),
            listOf("hier", "spricht"),
            listOf("this", "is"),
            listOf("it's"),
            listOf("c'est"),
        )
        val GREETING = setOf(
            "hallo", "hi", "hey", "und", "ja", "guten", "tag", "abend", "morgen", "moin", "servus", "hello", "and",
            "welcome", "willkommen", "herzlich", "liebe", "leute", "everyone", "everybody", "folks", "bonjour",
            // Other languages' (S5-47), folded like the transcript's words.
            "bonsoir", "salut", "hola", "buenas", "buenos", "dias", "tardes", "noches", "ciao", "salve", "buongiorno",
            "ola", "bom", "dia", "boa", "tarde", "noite", "buna", "ziua", "bon", "goedemorgen", "goedemiddag",
            "goedenavond", "hoi", "hej", "hejsan", "hei", "moi", "terve", "god", "czesc", "dzien", "dobry", "ahoj",
            "den", "привет", "здравствуйте", "добрый", "день", "вечер", "привіт", "вітаю", "добрий", "вечір",
            "szia", "sziasztok", "udv", "merhaba", "selam", "selamlar", "herkese", "γεια", "σας", "halo", "hai",
            "xin", "chao", "مرحبا", "أهلا", "नमस्ते", "안녕하세요",
        ).map(PersonNames::key).toSet()
        val WELCOME = setOf("willkommen", "welcome", "begrusse", "begrussen", "bienvenue", "herzlich")
    }
}
