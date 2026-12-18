/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.core.speakers

import app.semapod.sema.core.sem.Utterance

/**
 * S5-60: one host, one guest, two main voices, and the roles are told by how they speak at the start: "mein heutiger
 * Gast ist …", "darüber spreche ich heute mit …" is the host's; "danke für die Einladung" the guest's. The name needn't
 * be heard: a recognizer or a publisher's transcript misspells it ("Ida Jang" for Ida Jung).
 */
internal object RoleWording {
    const val ROLE = "role"
    private const val WEIGHT = 0.6f
    private const val START_MS = 240_000L

    private val HOSTING = listOf(
        "mein gast", "meine gaste", "mein heutiger gast", "meine heutige gastin", "meine gastin", "unser gast",
        "unser heutiger gast", "spreche ich heute mit", "spreche ich mit", "zu gast ist", "bei mir ist heute",
        "my guest", "our guest", "joining me", "joins me", "i'm joined by", "with me today",
        // S5-77: "Today I am here with my colleague …". Not a bare "I am here with": a guest may say it.
        "today i am here with", "today i'm here with", "i am here today with", "i'm here today with",
        "here with my colleague", "heute bin ich hier mit", "heute sitze ich hier mit",
    ).map(NameSpotter::tokens)
    private val THANKING = listOf(
        "danke fur die einladung",
        "vielen dank fur die einladung",
        "danke dass ich da sein darf",
        "danke dass ich hier sein darf",
        "thanks for having me",
        "thank you for having me",
        "great to be here",
    ).map(NameSpotter::tokens)

    /** [words] are the folded tokens of each of [turns]. */
    fun vote(input: NamingInput, turns: List<Utterance>, words: List<List<String>>, votes: Votes) {
        val host = input.cast.hosts.singleOrNull()
        val guest = input.cast.guests.singleOrNull()
        val main = SpeakerNaming.main(input.speakers).toSet()
        if (host == null || guest == null || main.size != 2) return
        val side = side(main, early(turns, words, HOSTING) intersect main, early(turns, words, THANKING) intersect main)
            ?: return
        votes.add(side, host, ROLE, WEIGHT)
        votes.add((main - side).single(), guest, ROLE, WEIGHT)
    }

    /** The host's voice among the two [main] ones, if the wording says so without contradiction. */
    private fun side(main: Set<String>, hosting: Set<String>, thanking: Set<String>): String? = when {
        hosting.size == 1 && hosting.single() !in thanking -> hosting.single()
        hosting.isEmpty() && thanking.size == 1 -> (main - thanking).single()
        else -> null
    }

    /** Who says one of [phrases] in the first minutes. */
    private fun early(turns: List<Utterance>, words: List<List<String>>, phrases: List<List<String>>): Set<String> =
        turns.indices
            .filter { i ->
                turns[i].startMs <= START_MS &&
                    phrases.any { p -> words[i].windowed(p.size).any { it == p } }
            }
            .map { turns[it].speakerId }.toSet()
}
