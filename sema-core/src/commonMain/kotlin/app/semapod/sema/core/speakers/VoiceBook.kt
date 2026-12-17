/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.core.speakers

import app.semapod.sema.core.people.PersonNames
import app.semapod.sema.core.pipeline.Hashing
import kotlin.math.sqrt

/** One episode's voice of a person: the diarizer's embedding of their speech in [episodeId]. */
class Print(val episodeId: Long, val voice: FloatArray)

/** A person whose voice the show's [VoiceBook] knows, from at most [VoiceBook.MAX_PRINTS] episodes. */
class KnownVoice(val name: String, val prints: List<Print>)

/**
 * S3-03c (ADR-024 §6): the voices one show's speakers were surely named with, per person. Immutable: every change
 * returns a new book that the [VoiceLibrary] stores encrypted. Bounded: at most [MAX_PRINTS] episodes per person,
 * the least typical print dropped first (a print far from the person's others is more likely a diarization slip
 * than their voice), and at most [MAX_PEOPLE] people, the one learned longest ago dropped first.
 */
class VoiceBook(val people: List<KnownVoice> = emptyList()) {
    val isEmpty: Boolean get() = people.isEmpty()

    /** [name]'s voice in [episodeId] added; an earlier print of the same episode is replaced. */
    fun learn(name: String, episodeId: Long, voice: FloatArray): VoiceBook {
        val key = PersonNames.key(name)
        val known = people.firstOrNull { PersonNames.key(it.name) == key }
        val prints = (known?.prints.orEmpty().filter { it.episodeId != episodeId } + Print(episodeId, voice))
            .let(::typical)
        val others = people.filter { it !== known }
        val kept = (others + KnownVoice(known?.name ?: name, prints))
            .sortedByDescending { p -> p.prints.maxOf { it.episodeId } }
            .take(MAX_PEOPLE)
        return VoiceBook(kept)
    }

    /** Without [name]'s voice (the listener deleted the person, or said the name was wrong). */
    fun forget(name: String): VoiceBook {
        val key = PersonNames.key(name)
        return VoiceBook(people.filter { PersonNames.key(it.name) != key })
    }

    /** [voice] is not [name]'s, the listener says: their prints that sound like it were someone else's. */
    fun notTheirs(name: String, voice: FloatArray): VoiceBook {
        val key = PersonNames.key(name)
        return keeping { p, print ->
            PersonNames.key(p.name) != key || cosine(print.voice, voice) < SpeakerNaming.VOICE_MIN
        }
    }

    private fun keeping(keep: (KnownVoice, Print) -> Boolean) = VoiceBook(
        people.mapNotNull { p ->
            p.prints.filter { keep(p, it) }.takeIf { it.isNotEmpty() }?.let { KnownVoice(p.name, it) }
        },
    )

    /** Without anything learned from [episodeId] (its names were corrected, or it is gone). */
    fun forgetEpisode(episodeId: Long): VoiceBook = keeping { _, print -> print.episodeId != episodeId }

    /** Each person's similarity to [voice], best first: the highest cosine over their prints. */
    fun match(voice: FloatArray): List<Pair<String, Float>> = people
        .map { p -> p.name to p.prints.maxOf { cosine(it.voice, voice) } }
        .sortedByDescending { it.second }

    /**
     * Changes when what the book knows changes, apart from [except]'s own prints: an episode's naming re-runs when
     * other episodes taught the book something, not because it taught the book itself.
     */
    fun fingerprint(except: Long): String = Hashing.fnv1a64Hex(
        forgetEpisode(except).people.sortedBy { PersonNames.key(it.name) }.joinToString(";") { p ->
            PersonNames.key(p.name) + "=" + p.prints.map { it.episodeId }.sorted()
        },
    )

    companion object {
        const val MAX_PRINTS = 6
        const val MAX_PEOPLE = 40

        /** Cosine similarity; the diarizer's vectors need not be unit length. Zero vectors score 0. */
        fun cosine(a: FloatArray, b: FloatArray): Float {
            if (a.size != b.size) return 0f
            var dot = 0.0
            var na = 0.0
            var nb = 0.0
            for (i in a.indices) {
                dot += a[i].toDouble() * b[i]
                na += a[i].toDouble() * a[i]
                nb += b[i].toDouble() * b[i]
            }
            return if (na == 0.0 || nb == 0.0) 0f else (dot / sqrt(na * nb)).toFloat()
        }

        /** At most [MAX_PRINTS]: the print least like the others goes first, until the rest fit. */
        private fun typical(prints: List<Print>): List<Print> {
            var kept = prints
            while (kept.size > MAX_PRINTS) {
                val odd = kept.minBy { p -> kept.filter { it !== p }.sumOf { cosine(it.voice, p.voice).toDouble() } }
                kept = kept.filter { it !== odd }
            }
            return kept
        }
    }
}

/**
 * Where the show's [VoiceBook]s live: encrypted, outside the database and every backup (ADR-024 §3, the app's
 * `EncryptedVoiceLibrary`). Saving an empty book deletes it.
 */
interface VoiceLibrary {
    suspend fun load(podcastId: Long): VoiceBook

    suspend fun save(podcastId: Long, book: VoiceBook)

    /** The shows with a book. */
    suspend fun shows(): List<Long>

    companion object {
        /** Remembers nothing (speaker recognition off, tests). */
        val NONE: VoiceLibrary = object : VoiceLibrary {
            override suspend fun load(podcastId: Long) = VoiceBook()

            override suspend fun save(podcastId: Long, book: VoiceBook) = Unit

            override suspend fun shows() = emptyList<Long>()
        }
    }
}

/** Deleting a person wipes their voice from every show's book. */
suspend fun VoiceLibrary.forgetPerson(name: String) {
    for (id in shows()) {
        val book = load(id)
        val without = book.forget(name)
        if (without.people.size != book.people.size) save(id, without)
    }
}

/** Everyone any show's book knows, by name, with the number of shows: what Settings lists to delete. */
suspend fun VoiceLibrary.everyone(): List<Pair<String, Int>> = shows().flatMap { load(it).people }
    .groupBy { PersonNames.key(it.name) }.values.map { it.first().name to it.size }
    .sortedBy { PersonNames.key(it.first) }

/** For tests and the emulator. */
class InMemoryVoiceLibrary : VoiceLibrary {
    private val books = mutableMapOf<Long, VoiceBook>()

    override suspend fun load(podcastId: Long) = books[podcastId] ?: VoiceBook()

    override suspend fun save(podcastId: Long, book: VoiceBook) {
        if (book.isEmpty) books.remove(podcastId) else books[podcastId] = book
    }

    override suspend fun shows() = books.keys.toList()
}
