/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.analysis.audio

import java.io.File

/** The audio an analysis listens to: a download or a stream's copy, and what is [known] of it once it is gone. */
internal class SourceAudio(private val known: KnownAudio, private val audioFile: suspend (Long) -> File?) {
    suspend fun file(episodeId: Long): File? = audioFile(episodeId)?.takeIf { it.isFile }

    /** The identity of [file], or the one it was analysed with: gone since, or fetched again with the same length. */
    suspend fun stamp(episodeId: Long, file: File?): String? {
        val heard = known.get(episodeId)
        return if (file == null || heard?.substringBefore(':') == file.length().toString()) {
            heard
        } else {
            "${file.length()}:${file.lastModified()}"
        }
    }
}

/** Where [MediaCodecPcmStore] keeps an episode's decoded audio; every name starts with the episode's id. */
internal class PcmFiles(private val dir: File) {
    /** Also the pieces of a decode that didn't finish. */
    fun all(id: Long): List<File> = dir.listFiles { f -> f.name.startsWith("$id.") }.orEmpty().toList()

    fun pcm(id: Long) = File(dir, "$id.pcm16")

    fun meta(id: Long) = File(dir, "$id.meta")

    fun head(id: Long) = File(dir, "$id.pcm16$HEAD")

    fun headMeta(id: Long) = File(dir, "$id.pcm16$HEAD.meta")

    companion object {
        const val HEAD = ".head"
    }
}
