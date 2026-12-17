/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.speakers

import app.semapod.sema.core.speakers.KnownVoice
import app.semapod.sema.core.speakers.Print
import app.semapod.sema.core.speakers.VoiceBook
import app.semapod.sema.core.speakers.VoiceLibrary
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import javax.crypto.SecretKey

/**
 * S3-03c (ADR-024 §6): each show's [VoiceBook], one file per show in `noBackupFilesDir/voicebook`, sealed like the
 * episode voices ([SealedFile], the same Keystore key): outside the database and every backup. A book that can't be
 * read (the key is gone after a restore to another phone) is empty: the next analyses learn the voices again.
 */
class EncryptedVoiceLibrary(private val dir: File, private val key: () -> SecretKey = EncryptedVoices::keystoreKey) :
    VoiceLibrary {
    override suspend fun load(podcastId: Long): VoiceBook = withContext(Dispatchers.IO) {
        SealedFile.read(file(podcastId), key())?.let(::decode) ?: VoiceBook()
    }

    override suspend fun save(podcastId: Long, book: VoiceBook): Unit = withContext(Dispatchers.IO) {
        if (book.isEmpty) file(podcastId).delete() else SealedFile.write(file(podcastId), encode(book), key())
    }

    override suspend fun shows(): List<Long> = withContext(Dispatchers.IO) {
        dir.listFiles().orEmpty().mapNotNull { it.name.removeSuffix(SUFFIX).takeIf { _ -> it.name.endsWith(SUFFIX) } }
            .mapNotNull(String::toLongOrNull)
    }

    /** Everything learned, of every show (Settings → forget learned voices). */
    suspend fun clear(): Unit = withContext(Dispatchers.IO) {
        dir.listFiles().orEmpty().forEach { it.delete() }
    }

    private fun file(podcastId: Long) = File(dir, "$podcastId$SUFFIX")

    private fun encode(book: VoiceBook): ByteArray = ByteArrayOutputStream().also { bytes ->
        DataOutputStream(bytes).use { out ->
            out.writeInt(book.people.size)
            book.people.forEach { p ->
                out.writeUTF(p.name)
                out.writeInt(p.prints.size)
                p.prints.forEach { print ->
                    out.writeLong(print.episodeId)
                    out.writeInt(print.voice.size)
                    print.voice.forEach(out::writeFloat)
                }
            }
        }
    }.toByteArray()

    private fun decode(bytes: ByteArray): VoiceBook = DataInputStream(ByteArrayInputStream(bytes)).use { input ->
        VoiceBook(
            List(input.readInt()) {
                val name = input.readUTF()
                KnownVoice(
                    name,
                    List(input.readInt()) {
                        val episode = input.readLong()
                        Print(episode, FloatArray(input.readInt()) { input.readFloat() })
                    },
                )
            },
        )
    }

    private companion object {
        const val SUFFIX = ".book"
    }
}
