/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.analysis.audio

import app.semapod.sema.data.sem.SemArtifactEntity
import app.semapod.sema.data.sem.SemDao

/**
 * S5-55 (ADR-030): the identity of the audio an episode was analysed with ("bytes:mtime"), kept with the analysis.
 * With it, stages that have heard the audio stay done after the file is deleted, and the same file fetched again
 * (equal length, as `AudioMatch` compares copies) isn't analysed again.
 */
interface KnownAudio {
    suspend fun get(episodeId: Long): String?

    suspend fun put(episodeId: Long, fingerprint: String)

    companion object {
        val NONE = object : KnownAudio {
            override suspend fun get(episodeId: Long): String? = null

            override suspend fun put(episodeId: Long, fingerprint: String) = Unit
        }
    }
}

/** An artifact of the analysis, so clearing the analysis forgets it too. */
class StoredKnownAudio(private val dao: SemDao) : KnownAudio {
    override suspend fun get(episodeId: Long): String? = dao.artifact(episodeId, KEY)

    override suspend fun put(episodeId: Long, fingerprint: String) =
        dao.saveChoice(SemArtifactEntity(episodeId, KEY, fingerprint))

    companion object {
        const val KEY = "audio_known"
    }
}
