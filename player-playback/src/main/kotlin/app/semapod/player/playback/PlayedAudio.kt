/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.player.playback

import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import javax.inject.Inject
import javax.inject.Singleton

/** S5-26: the copy of an episode's audio the player opened: its length in bytes, and whether it was on the phone. */
data class OpenedAudio(val bytes: Long, val local: Boolean)

/**
 * What the player actually opened, per episode (S5-26, ADR-023). With dynamically inserted ads every fetch of a
 * stream can be another file; detected ads may only skip when the opened copy is the one the analysis heard, and
 * the byte length is what tells them apart. The player's data sources report here through [dataSources].
 */
// UnstableApi: DataSource, DataSpec and custom cache keys (Media3 1.11); re-check on Media3 bumps (ADR-007).
@OptIn(UnstableApi::class)
@Singleton
class PlayedAudio @Inject constructor() {
    private val opened = MutableStateFlow<Map<Long, OpenedAudio>>(emptyMap())

    fun observe(episodeId: Long): Flow<OpenedAudio?> = opened.map { it[episodeId] }.distinctUntilChanged()

    internal fun record(episodeId: Long, audio: OpenedAudio) = opened.update { it + (episodeId to audio) }

    /** [upstream], measuring every open of an episode's audio (items carry [keyOf] as their cache key). */
    fun dataSources(upstream: DataSource.Factory): DataSource.Factory =
        DataSource.Factory { Measuring(upstream.createDataSource(), ::record) }

    companion object {
        private const val PREFIX = "episode-"

        /** The custom cache key of an episode's media item; it reaches the data source as [DataSpec.key]. */
        fun keyOf(episodeId: Long) = "$PREFIX$episodeId"

        fun idOf(key: String?): Long? = key?.removePrefix(PREFIX)?.takeIf { it != key }?.toLongOrNull()

        /**
         * The whole file's length from one open: where the read started plus what is left. Only for an open to the
         * end whose length the source knows (a chunked response doesn't say).
         */
        fun totalOf(spec: DataSpec, opened: Long): Long? = if (spec.length == C.LENGTH_UNSET.toLong() &&
            opened != C.LENGTH_UNSET.toLong()
        ) {
            spec.position + opened
        } else {
            null
        }

        fun isLocal(uri: Uri): Boolean = uri.scheme == null || uri.scheme == "file" || uri.scheme == "content"
    }
}

@OptIn(UnstableApi::class)
private class Measuring(private val upstream: DataSource, private val record: (Long, OpenedAudio) -> Unit) :
    DataSource {
    override fun open(dataSpec: DataSpec): Long {
        val opened = upstream.open(dataSpec)
        val id = PlayedAudio.idOf(dataSpec.key)
        val total = PlayedAudio.totalOf(dataSpec, opened)
        if (id != null && total != null) record(id, OpenedAudio(total, PlayedAudio.isLocal(dataSpec.uri)))
        return opened
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int = upstream.read(buffer, offset, length)

    override fun addTransferListener(transferListener: TransferListener) =
        upstream.addTransferListener(transferListener)

    override fun getUri(): Uri? = upstream.uri

    override fun getResponseHeaders(): Map<String, List<String>> = upstream.responseHeaders

    override fun close() = upstream.close()
}
