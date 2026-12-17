/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.player.playback

import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import app.semapod.ai.api.EnhancerStream
import app.semapod.sema.dsp.SpeechEnhanceProcessor
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap

/** Whether an episode plays with "clean up speech" (S3-06a), bound by the app: the podcast's switch × the tier. */
fun interface EnhanceSource {
    fun observe(episodeId: Long): Flow<Boolean>
}

/**
 * Opens enhancement streams (`sampleRate`, `attenuationLimitDb`), bound by the app to the router's
 * [app.semapod.ai.api.SpeechEnhancer]; null when this device has none.
 */
fun interface EnhancerStreams {
    fun factory(): ((sampleRate: Int, attenuationLimitDb: Float) -> EnhancerStream)?
}

/**
 * Glue between the player and [SpeechEnhanceProcessor] (S3-06a, ADR-020): keeps the switch of the current and the
 * next queue item (a gapless transition starts right), and the strength preference. The processor reads both at
 * each flush; when the current item's switch or the strength changes, a seek in place applies it at once.
 */
@UnstableApi
class SpeechEnhancement(
    private val source: EnhanceSource,
    streams: EnhancerStreams,
    private val strong: Flow<Boolean>,
    private val scope: CoroutineScope,
) {
    private val on = ConcurrentHashMap<String, Boolean>()

    @Volatile private var limitDb = GENTLE_DB
    val processor = SpeechEnhanceProcessor(
        enabled = { id -> switchOf(id) == true },
        streams = { streams.factory()?.let { f -> { rate -> f(rate, limitDb) } } },
        limitDb = { limitDb },
    )
    private val ids = MutableStateFlow<List<String>>(emptyList())

    @kotlin.OptIn(ExperimentalCoroutinesApi::class)
    fun attach(player: Player) {
        val update = { ids.value = listOfNotNull(player.currentMediaItem, player.nextItem()).map { it.mediaId } }
        player.addListener(
            object : Player.Listener {
                override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) = update()

                override fun onTimelineChanged(timeline: androidx.media3.common.Timeline, reason: Int) = update()
            },
        )
        update()
        scope.launch {
            strong.map { if (it) STRONG_DB else GENTLE_DB }.distinctUntilChanged().collect { db ->
                val changed = db != limitDb
                limitDb = db
                if (changed && switchOf(player.currentMediaItem?.mediaId) == true) player.applyNow()
            }
        }
        scope.launch {
            ids.flatMapLatest { wanted ->
                val flows = wanted.mapNotNull { id ->
                    id.toLongOrNull()?.let { source.observe(it).map { s -> id to s } }
                }
                if (flows.isEmpty()) flowOf(emptyList()) else combine(flows) { it.toList() }
            }.collect { pairs ->
                val current = player.currentMediaItem?.mediaId
                val before = switchOf(current)
                on.keys.retainAll(pairs.map { it.first }.toSet())
                pairs.forEach { (id, s) -> on[id] = s }
                // The current item's switch flipped while it plays: re-flush so the processor follows now.
                val after = switchOf(current)
                if (before != null && after != null && before != after) player.applyNow()
            }
        }
    }

    /** The switch of [mediaId]; null when unknown, or without a current item (ConcurrentHashMap takes no null key). */
    private fun switchOf(mediaId: String?): Boolean? = mediaId?.let { on[it] }

    private fun Player.applyNow() {
        if (playbackState != Player.STATE_IDLE && currentMediaItem != null) seekTo(currentPosition)
    }

    private fun Player.nextItem(): MediaItem? = nextMediaItemIndex.takeIf { it >= 0 }?.let { getMediaItemAt(it) }

    companion object {
        /** ADR-020's default: at most 12 dB of noise removed, so the voice keeps its room. */
        const val GENTLE_DB = 12f

        /** "Strong": no limit (libDF treats ≥ 100 dB as none). */
        const val STRONG_DB = 100f
    }
}
