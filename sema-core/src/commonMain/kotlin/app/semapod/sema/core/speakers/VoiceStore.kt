/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.core.speakers

/**
 * S3-03a (ADR-024): the voice embeddings of an episode's speakers, by speaker id. Voices are biometric-like data:
 * the app keeps them encrypted, outside the database and out of backups (Felix, 2026-12-11), never in the SEM.
 */
interface VoiceStore {
    suspend fun save(episodeId: Long, voices: Map<String, FloatArray>)

    suspend fun load(episodeId: Long): Map<String, FloatArray>

    /** The voices and the [savePiece]s. */
    suspend fun forget(episodeId: Long)

    /** S5-42: one finished piece of a diarization in progress, encrypted like the voices in it. */
    suspend fun savePiece(episodeId: Long, key: String, piece: ByteArray) = Unit

    suspend fun loadPiece(episodeId: Long, key: String): ByteArray? = null

    /** The diarization is finished: its pieces aren't needed any more. */
    suspend fun forgetPieces(episodeId: Long) = Unit

    companion object {
        /** Keeps nothing (tests, and builds without speaker recognition). */
        val NONE = object : VoiceStore {
            override suspend fun save(episodeId: Long, voices: Map<String, FloatArray>) = Unit

            override suspend fun load(episodeId: Long) = emptyMap<String, FloatArray>()

            override suspend fun forget(episodeId: Long) = Unit
        }
    }
}

/** In memory, for tests. */
class InMemoryVoices : VoiceStore {
    private val voices = mutableMapOf<Long, Map<String, FloatArray>>()
    val pieces = mutableMapOf<Pair<Long, String>, ByteArray>()

    override suspend fun save(episodeId: Long, voices: Map<String, FloatArray>) {
        this.voices[episodeId] = voices
    }

    override suspend fun load(episodeId: Long) = voices[episodeId].orEmpty()

    override suspend fun forget(episodeId: Long) {
        voices.remove(episodeId)
        forgetPieces(episodeId)
    }

    override suspend fun savePiece(episodeId: Long, key: String, piece: ByteArray) {
        pieces[episodeId to key] = piece
    }

    override suspend fun loadPiece(episodeId: Long, key: String) = pieces[episodeId to key]

    override suspend fun forgetPieces(episodeId: Long) {
        pieces.keys.removeAll { it.first == episodeId }
    }
}
