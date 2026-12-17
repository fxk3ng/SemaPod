/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.speakers

import app.semapod.sema.core.people.PersonNames
import app.semapod.sema.core.speakers.VoiceStore
import app.semapod.sema.core.speakers.everyone
import app.semapod.sema.core.speakers.forgetPerson
import app.semapod.sema.data.SemaPodDatabase
import javax.inject.Inject

/**
 * S3-03d: whose voices this phone knows, and deleting them. Deleting a person wipes their voice from every show's
 * book and from every episode where a speaker carries their name; the name itself stays in the transcripts.
 */
class LearnedVoices @Inject constructor(
    private val db: SemaPodDatabase,
    private val voices: VoiceStore,
    private val library: EncryptedVoiceLibrary,
) {
    /** Everyone by name, with the number of shows they were learned in. */
    suspend fun people(): List<Pair<String, Int>> = library.everyone()

    suspend fun forget(name: String) {
        library.forgetPerson(name)
        val key = PersonNames.key(name)
        db.semDao().labelledSpeakers().filter { PersonNames.key(it.label) == key }
            .groupBy({ it.episodeId }, { it.speakerId })
            .forEach { (episodeId, ids) ->
                val stored = voices.load(episodeId)
                if (stored.keys.any { it in ids }) voices.save(episodeId, stored - ids.toSet())
            }
    }

    /** Every show's book and every episode's voices. */
    suspend fun forgetAll() {
        library.clear()
        (voices as? EncryptedVoices)?.clear()
    }
}
