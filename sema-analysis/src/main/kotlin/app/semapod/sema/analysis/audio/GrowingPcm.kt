/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.analysis.audio

import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.util.concurrent.ConcurrentHashMap

/**
 * S5-27b (ADR-023): the decoded 16 kHz PCM of a stream's cached start, grown as the start grows. Each [extend]
 * decodes only what is new: it continues a few seconds before the stored end and aligns on the stored tail, as a
 * stopped full decode does ([Resume]); the tail of a file cut mid-frame is redone the next time. A stored decode of
 * another fill of the stream, or one that can't be aligned, starts over.
 */
class GrowingPcm(private val dir: File) {
    private val locks = ConcurrentHashMap<Long, Mutex>()

    /** [source]: the cached start, a file that only grows; [fill]: which fetch of the stream it is. */
    suspend fun extend(episodeId: Long, source: File, fill: String): FilePcmSource =
        locks.getOrPut(episodeId) { Mutex() }.withLock {
            withContext(Dispatchers.IO) {
                dir.mkdirs()
                val pcm = File(dir, "$episodeId.pcm16")
                val meta = File(dir, "$episodeId.meta")
                val stored = meta.takeIf { it.isFile && pcm.isFile }?.readText()?.split(' ')
                    ?.takeIf { it.size == META_FIELDS && it[1] == fill }
                val count = if (stored != null && stored[2] == source.length().toString()) {
                    stored[0].toLong() // nothing new since the last time
                } else {
                    decode(source, pcm, resumeFrom = if (stored != null) pcm.length() / 2 else 0L)
                        .also { meta.writeText("$it $fill ${source.length()}") }
                }
                FilePcmSource(pcm, count)
            }
        }

    fun release(episodeId: Long) {
        File(dir, "$episodeId.pcm16").delete()
        File(dir, "$episodeId.meta").delete()
    }

    private suspend fun decode(source: File, pcm: File, resumeFrom: Long): Long {
        val resume = if (resumeFrom > 0) Resume.plan(pcm, resumeFrom) else null
        return try {
            decodeInto(source, pcm, resume)
        } catch (e: SpliceException) {
            Log.w(TAG, "can't continue the look-ahead decode of ${source.name}, starting over", e)
            decodeInto(source, pcm, resume = null)
        }
    }

    private suspend fun decodeInto(source: File, pcm: File, resume: Resume?): Long {
        if (resume == null) {
            pcm.delete()
        } else {
            RandomAccessFile(pcm, "rw").use { it.setLength(resume.atSample * 2) }
        }
        return BufferedOutputStream(FileOutputStream(pcm, true), OUT_BUFFER).use { out ->
            PlatformDecoder(source, resume, onProgress = {}).decodeTo(out)
        }
    }

    private companion object {
        const val TAG = "GrowingPcm"
        const val META_FIELDS = 3 // samples, fill, source bytes
        const val OUT_BUFFER = 256 * 1024
    }
}
