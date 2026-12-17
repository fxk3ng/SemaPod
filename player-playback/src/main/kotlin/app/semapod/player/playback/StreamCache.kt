/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.player.playback

import android.content.Context
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.cache.Cache
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.ContentMetadata
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.OutputStream
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Streamed audio, kept once it was fetched (S5-27, ADR-023). Streams play through this cache, the prefetch fills
 * it ahead of the play head, and a complete file is what the analysis reads, so what is analysed is byte for byte
 * what plays, dynamically inserted ads included. Keyed by episode ([PlayedAudio.keyOf]); 1 GB, least recently
 * used out first (Felix, 2026-12-11), apart from the downloads and their limit.
 */
// UnstableApi: the cache classes (Media3 1.11); re-check on Media3 bumps (ADR-007).
@OptIn(UnstableApi::class)
@Singleton
class StreamCache @Inject constructor(@ApplicationContext private val context: Context) {
    /** One instance per folder (SimpleCache refuses a second); opened on first use, off the main thread. */
    val cache: Cache by lazy {
        SimpleCache(
            File(context.noBackupFilesDir, DIRECTORY),
            LeastRecentlyUsedCacheEvictor(MAX_BYTES),
            StandaloneDatabaseProvider(context),
        )
    }

    /**
     * Audio hosts see what they see of a download (S5-35): the app's name and version, not Android's own user agent,
     * which names the phone model; and redirects between http and https are followed.
     */
    private val http = DefaultHttpDataSource.Factory()
        .setUserAgent(userAgent(context))
        .setAllowCrossProtocolRedirects(true)

    /** Reads and fills the cache; the network for what it doesn't hold. */
    fun cached(): CacheDataSource.Factory = CacheDataSource.Factory().setCache(cache).setUpstreamDataSourceFactory(http)

    /**
     * For the player: files and content URIs as before, http(s) through the cache. The cache opens on the first
     * source made (a loader thread), not here: opening it reads its index from disk.
     */
    fun playback(): DataSource.Factory =
        DefaultDataSource.Factory(context, DataSource.Factory { cached().createDataSource() })

    /** S4-10: what the cache holds. Opens it, so not on the main thread. */
    val bytes: Long get() = cache.cacheSpace

    /** S4-10: empties the cache, except for [keep]: the queue, which holds the episode that may be playing. */
    fun clear(keep: Collection<Long>) {
        val kept = keep.map(PlayedAudio::keyOf).toSet()
        cache.keys.filter { it !in kept }.forEach(cache::removeResource)
    }

    /** The whole file's length once a fetch told it; null before. */
    fun length(episodeId: Long): Long? =
        ContentMetadata.getContentLength(cache.getContentMetadata(PlayedAudio.keyOf(episodeId))).takeIf { it > 0 }

    fun isComplete(episodeId: Long): Boolean =
        length(episodeId)?.let { cache.isCached(PlayedAudio.keyOf(episodeId), 0, it) } == true

    /**
     * Copies a complete file out of the cache to [target], without the network. The copy's modification time is
     * fixed, so the analysis sees the same file each time it is copied again ([COPY_MTIME]). False if incomplete.
     */
    fun copyComplete(episodeId: Long, target: File): Boolean {
        val total = length(episodeId)?.takeIf { isComplete(episodeId) } ?: return false
        if (target.length() != total || target.lastModified() != COPY_MTIME) copy(episodeId, total, target)
        return true
    }

    private fun copy(episodeId: Long, total: Long, target: File) {
        val part = File(target.path + ".part")
        val source = CacheDataSource.Factory().setCache(cache).setCacheWriteDataSinkFactory(null).createDataSource()
        try {
            source.open(DataSpec.Builder().setUri("cache://$episodeId").setKey(PlayedAudio.keyOf(episodeId)).build())
            part.outputStream().use { out -> copy(source, out) }
        } finally {
            source.close()
        }
        if (part.length() != total) throw IOException("cache copy of $episodeId: ${part.length()} of $total bytes")
        if (!part.renameTo(target)) throw IOException("cannot move the copy of $episodeId into place")
        target.setLastModified(COPY_MTIME)
    }

    /** S5-27b: how many bytes from the file's start are cached without a gap; 0 while the length is unknown. */
    fun prefixLength(episodeId: Long): Long =
        length(episodeId)?.let { cache.getCachedLength(PlayedAudio.keyOf(episodeId), 0, it) }?.coerceAtLeast(0) ?: 0

    /**
     * S5-27b: brings [target] up to the cached start of the file ([prefixLength]), appending only what it lacks;
     * the caller names [target] after one fill of the stream, so what it holds is always the start of that fill.
     * Returns the bytes [target] holds.
     */
    fun appendPrefix(episodeId: Long, target: File): Long {
        val prefix = prefixLength(episodeId)
        if (target.length() > prefix) target.delete() // the cache let part of it go: start over
        val have = target.length()
        if (prefix > have) {
            val source = CacheDataSource.Factory().setCache(cache).setCacheWriteDataSinkFactory(null).createDataSource()
            val spec = DataSpec.Builder().setUri("cache://$episodeId").setKey(PlayedAudio.keyOf(episodeId))
                .setPosition(have).setLength(prefix - have).build()
            try {
                source.open(spec)
                FileOutputStream(target, true).use { out -> copy(source, out) }
            } finally {
                source.close()
            }
        }
        return target.length()
    }

    private fun copy(source: DataSource, out: OutputStream) {
        val buffer = ByteArray(BUFFER)
        while (true) {
            val n = source.read(buffer, 0, buffer.size)
            if (n == C.RESULT_END_OF_INPUT) break
            out.write(buffer, 0, n)
        }
    }

    /**
     * Drops an incomplete file whose oldest part is older than [STALE_MS]: a host that inserts ads may serve
     * another fill by now, and the rest fetched from it wouldn't fit the start (ADR-023). A complete file stays.
     */
    fun forgetIfStale(episodeId: Long, nowMs: Long) {
        val key = PlayedAudio.keyOf(episodeId)
        val spans = cache.getCachedSpans(key)
        if (spans.isEmpty() || isComplete(episodeId)) return
        val oldest = spans.mapNotNull { it.file?.lastModified() }.minOrNull() ?: return
        if (nowMs - oldest > STALE_MS) cache.removeResource(key)
    }

    companion object {
        private fun userAgent(context: Context): String {
            val version = context.packageManager.getPackageInfo(context.packageName, 0).versionName
            return listOfNotNull("SemaPod", version).joinToString("/")
        }

        const val DIRECTORY = "stream-audio"
        const val MAX_BYTES = 1L shl 30
        const val STALE_MS = 24 * 60 * 60 * 1_000L

        /** 2001-09-09: any fixed time; only its sameness matters. */
        const val COPY_MTIME = 1_000_000_000_000L
        private const val BUFFER = 64 * 1024
    }
}

/** Told when a streamed episode's file is complete in the cache (S5-27): the app starts the analysis. */
fun interface StreamCacheListener {
    suspend fun completed(episodeId: Long)

    /** S5-27b: more of the file's start is cached (the prefetch's window moved on); not yet complete. */
    suspend fun grew(episodeId: Long) = Unit
}

/** Whether the prefetch may fetch an episode's stream ahead (the app: where the analysis would run anyway). */
fun interface StreamPrefetchGate {
    suspend fun allows(episodeId: Long): Boolean
}
