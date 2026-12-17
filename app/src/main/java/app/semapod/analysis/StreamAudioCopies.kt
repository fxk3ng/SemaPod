/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.analysis

import android.content.Context
import android.util.Log
import app.semapod.player.playback.StreamCache
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton

/**
 * S5-27 (ADR-023): a streamed episode whose file is complete in the [StreamCache] is analysed from a copy of those
 * bytes, the ones that play. The copy exists while the analysis needs it and goes when it is complete; a later run
 * copies again, and the fixed modification time keeps the copy the same file to the pipeline.
 */
@Singleton
class StreamAudioCopies @Inject constructor(@ApplicationContext context: Context, private val cache: StreamCache) {
    private val dir = File(context.filesDir, DIRECTORY)

    /** The copy, made now if needed; null while the cache doesn't hold the whole file. */
    suspend fun file(episodeId: Long): File? = withContext(Dispatchers.IO) {
        val target = File(dir, "$episodeId.audio")
        try {
            dir.mkdirs()
            target.takeIf { cache.copyComplete(episodeId, it) }
        } catch (e: IOException) {
            Log.w(TAG, "no copy of streamed episode $episodeId", e)
            target.delete()
            null
        }
    }

    suspend fun release(episodeId: Long) {
        withContext(Dispatchers.IO) { File(dir, "$episodeId.audio").delete() }
    }

    private companion object {
        const val TAG = "StreamAudioCopies"
        const val DIRECTORY = "analysis-stream"
    }
}
