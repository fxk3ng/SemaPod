/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.speakers

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import app.semapod.sema.core.speakers.VoiceStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.security.KeyStore
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey

/**
 * S3-03a (ADR-024): episode voices, AES-256-GCM under a key that never leaves the Android Keystore, one file per
 * episode in `noBackupFilesDir/voices`: outside the database, so outside the app's backup zip, and never in the
 * system's cloud backup. A file that can't be read (the key is gone, e.g. after a restore to another phone) counts as
 * no voices: the speakers stay, only recognising them again needs the next analysis.
 */
class EncryptedVoices(private val dir: File, private val key: () -> SecretKey = ::keystoreKey) : VoiceStore {
    override suspend fun save(episodeId: Long, voices: Map<String, FloatArray>): Unit = withContext(Dispatchers.IO) {
        if (voices.isEmpty()) file(episodeId).delete() else SealedFile.write(file(episodeId), encode(voices), key())
    }

    override suspend fun load(episodeId: Long): Map<String, FloatArray> = withContext(Dispatchers.IO) {
        SealedFile.read(file(episodeId), key())?.let(::decode).orEmpty()
    }

    /** Every episode's voices (Settings → forget voices). */
    suspend fun clear(): Unit = withContext(Dispatchers.IO) {
        dir.listFiles().orEmpty().forEach { it.delete() }
    }

    override suspend fun forget(episodeId: Long): Unit = withContext(Dispatchers.IO) {
        file(episodeId).delete()
        forgetPieces(episodeId)
    }

    override suspend fun savePiece(episodeId: Long, key: String, piece: ByteArray): Unit = withContext(Dispatchers.IO) {
        SealedFile.write(File(dir, "$episodeId.$key$PIECE"), piece, secret())
    }

    override suspend fun loadPiece(episodeId: Long, key: String): ByteArray? = withContext(Dispatchers.IO) {
        SealedFile.read(File(dir, "$episodeId.$key$PIECE"), secret())
    }

    override suspend fun forgetPieces(episodeId: Long): Unit = withContext(Dispatchers.IO) {
        dir.listFiles { f -> f.name.startsWith("$episodeId.") && f.name.endsWith(PIECE) }.orEmpty().forEach {
            it.delete()
        }
    }

    private fun secret() = key()

    private fun file(episodeId: Long) = File(dir, "$episodeId.voices")

    private fun encode(voices: Map<String, FloatArray>): ByteArray = ByteArrayOutputStream().also { bytes ->
        DataOutputStream(bytes).use { out ->
            out.writeInt(voices.size)
            voices.forEach { (id, v) ->
                out.writeUTF(id)
                out.writeInt(v.size)
                v.forEach(out::writeFloat)
            }
        }
    }.toByteArray()

    private fun decode(bytes: ByteArray): Map<String, FloatArray> = DataInputStream(ByteArrayInputStream(bytes)).use {
        List(it.readInt()) { _ -> it.readUTF() to FloatArray(it.readInt()) { _ -> it.readFloat() } }.toMap()
    }

    companion object {
        private const val ALIAS = "semapod-voices"
        private const val KEY_BITS = 256
        private const val PIECE = ".piece"

        /** The app's voice key in the Android Keystore, made on first use. */
        fun keystoreKey(): SecretKey {
            val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
            (store.getEntry(ALIAS, null) as? KeyStore.SecretKeyEntry)?.let { return it.secretKey }
            val spec = KeyGenParameterSpec.Builder(
                ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(KEY_BITS)
                .build()
            return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").run {
                init(spec)
                generateKey()
            }
        }
    }
}
