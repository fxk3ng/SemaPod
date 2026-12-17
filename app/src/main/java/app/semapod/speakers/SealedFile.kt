/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.speakers

import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.IOException
import java.security.GeneralSecurityException
import javax.crypto.Cipher
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * ADR-024 §3: a file sealed with AES-256-GCM: format byte, IV length, IV, ciphertext with its tag. Written to a
 * `.part` file and renamed, so a kill leaves the old file or the new one, never half of one.
 */
internal object SealedFile {
    fun write(file: File, plain: ByteArray, key: SecretKey) {
        file.parentFile?.mkdirs()
        val cipher = Cipher.getInstance(TRANSFORMATION).apply { init(Cipher.ENCRYPT_MODE, key) }
        val sealed = cipher.doFinal(plain)
        val part = File(file.parentFile, file.name + ".part")
        DataOutputStream(part.outputStream().buffered()).use { out ->
            out.writeByte(FORMAT)
            out.writeByte(cipher.iv.size)
            out.write(cipher.iv)
            out.write(sealed)
        }
        if (!part.renameTo(file)) throw IOException("can't store ${file.name}")
    }

    /** The plain bytes; null when the file is missing, of another format, or not readable with [key]. */
    fun read(file: File, key: SecretKey): ByteArray? {
        if (!file.isFile) return null
        return try {
            DataInputStream(file.inputStream().buffered()).use { input ->
                if (input.readByte().toInt() != FORMAT) return@use null
                val iv = ByteArray(input.readByte().toInt()).also { input.readFully(it) }
                val cipher = Cipher.getInstance(TRANSFORMATION)
                cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TAG_BITS, iv))
                cipher.doFinal(input.readBytes())
            }
        } catch (e: GeneralSecurityException) {
            android.util.Log.w(TAG, "${file.name} unreadable: ${e.javaClass.simpleName}")
            null
        }
    }

    private const val TAG = "SealedFile"
    private const val TRANSFORMATION = "AES/GCM/NoPadding"
    private const val TAG_BITS = 128
    private const val FORMAT = 1
}
