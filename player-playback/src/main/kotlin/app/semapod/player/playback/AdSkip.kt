/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.player.playback

import android.util.Log
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/** A stretch of an episode the player jumps over (S3-02: an inserted ad), in the played file's time. */
data class SkipSegment(val startMs: Long, val endMs: Long) {
    /** Open-ended: the rest of the episode. */
    val toEnd: Boolean get() = endMs == TO_END

    companion object {
        const val TO_END = Long.MAX_VALUE
    }
}

/** What the player does at a detected ad (S3-02). */
enum class AdSkipMode {
    /** Jump over it (with a short undo). */
    AUTO,

    /** Offer a "Skip ad" button while it plays; the listener decides. */
    BUTTON,

    /** Only mark it on the timeline. */
    MARK,
    ;

    companion object {
        /** The stored name, or what the S3-02a on/off switch meant when there is none yet. */
        fun from(stored: String?, legacySkipAds: Boolean): AdSkipMode =
            entries.firstOrNull { it.name == stored } ?: if (legacySkipAds) AUTO else MARK
    }
}

/** The stretches to skip in an episode, live. The app binds it: it knows the detected ads. */
fun interface SkipSegments {
    fun observe(episodeId: Long): Flow<List<SkipSegment>>
}

/**
 * When to jump (S3-02). Inside a segment, playback jumps to its end, whether it got there by playing on, by
 * starting or resuming there, or by a seek. Seeking back into a segment that was already skipped means "let me
 * hear it", so that segment plays from then on, as does an undone skip. Under [MIN_JUMP_MS] left, it plays on.
 */
class AdSkipPolicy {
    private var segments: List<SkipSegment> = emptyList()
    private val skipped = mutableSetOf<SkipSegment>()
    private val waived = mutableSetOf<SkipSegment>()

    /** New segments for the same episode; skips and waivers of unchanged segments are kept. */
    fun update(next: List<SkipSegment>) {
        segments = merge(next)
        skipped.retainAll(segments.toSet())
        waived.retainAll(segments.toSet())
    }

    /** Another episode. */
    fun reset() {
        segments = emptyList()
        skipped.clear()
        waived.clear()
    }

    /** The segment to jump over from [positionMs], or null. */
    fun target(positionMs: Long): SkipSegment? = segments.firstOrNull {
        positionMs >= it.startMs && positionMs < it.endMs - MIN_JUMP_MS && it !in waived
    }

    fun skipped(segment: SkipSegment) {
        skipped += segment
    }

    /** The listener moved to [positionMs]. */
    fun seeked(positionMs: Long) {
        segments.firstOrNull { positionMs >= it.startMs && positionMs < it.endMs }
            ?.takeIf { it in skipped }
            ?.let { waived += it }
    }

    fun waive(segment: SkipSegment) {
        waived += segment
    }

    companion object {
        const val MIN_JUMP_MS = 1_000L

        /** Segments closer than this are one: a jump that lands in the next ad just to jump again sounds broken. */
        const val MERGE_GAP_MS = 1_500L

        fun merge(list: List<SkipSegment>): List<SkipSegment> = list.filter { it.endMs > it.startMs }
            .sortedBy { it.startMs }
            .fold(mutableListOf()) { acc, s ->
                val last = acc.lastOrNull()
                if (last != null && s.startMs - last.endMs < MERGE_GAP_MS) {
                    acc[acc.lastIndex] = last.copy(endMs = maxOf(last.endMs, s.endMs))
                } else {
                    acc += s
                }
                acc
            }
    }
}

/**
 * Applies [AdSkipPolicy] to the player: follows the current episode's segments and checks the position every
 * [TICK_MS] while playing, so at most that much of an ad slips through (at 1×) beyond the detector's own margin.
 * [AdSkipMode.AUTO] jumps; [AdSkipMode.BUTTON] only sets [offer] until the listener calls [skipOffered].
 * A [filter] for the episode (S3-04: hear one person only) jumps in every mode, without a notice to undo.
 */
internal class AdSkipper(
    private val player: Player,
    private val scope: CoroutineScope,
    private val sources: Set<SkipSegments>,
    private val mode: () -> AdSkipMode,
    private val onSkip: (SkipSegment) -> Unit,
    private val onOffer: (SkipSegment?) -> Unit = {},
    /** Wraps the jump's seek (S3-02d: [SkipTransition]); by default the seek alone. */
    private val transition: suspend (seek: () -> Unit) -> Unit = { it() },
    private val filter: Flow<SpeakerFilter?> = flowOf(null),
    /** S4-08: how much of the episode an ad skip spared the listener; negative when they undo it. */
    private val onSaved: (Long) -> Unit = {},
) : Player.Listener {
    private val policy = AdSkipPolicy()
    private var watch: Job? = null
    private var ticker: Job? = null
    private var jumping = false
    private var ads: List<SkipSegment> = emptyList()
    private var focus: List<SkipSegment>? = null
    private var lastSavedMs = 0L
    var last: SkipSegment? = null
        private set

    /** The ad playing now that the listener may skip ([AdSkipMode.BUTTON]). */
    var offer: SkipSegment? = null
        private set

    fun attach() {
        player.addListener(this)
        follow(player.currentMediaItem)
        if (player.isPlaying) tick()
    }

    /** The listener tapped "Skip ad". */
    fun skipOffered() {
        offer?.let(::jump)
    }

    /** The mode changed: re-evaluate now rather than at the next tick. */
    fun modeChanged() {
        if (mode() != AdSkipMode.BUTTON) setOffer(null)
        applySegments()
    }

    /** Plays the last skipped segment after all, from its start. */
    fun undo() {
        val s = last ?: return
        policy.waive(s)
        last = null
        onSaved(-lastSavedMs)
        player.seekTo(s.startMs)
    }

    override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) = follow(mediaItem)

    override fun onIsPlayingChanged(isPlaying: Boolean) {
        if (isPlaying) tick() else ticker?.cancel()
    }

    override fun onPositionDiscontinuity(
        oldPosition: Player.PositionInfo,
        newPosition: Player.PositionInfo,
        reason: Int,
    ) {
        if (reason == Player.DISCONTINUITY_REASON_SEEK) policy.seeked(newPosition.positionMs)
    }

    private fun follow(item: MediaItem?) {
        watch?.cancel()
        policy.reset()
        last = null
        setOffer(null)
        ads = emptyList()
        focus = null
        val id = item?.mediaId?.toLongOrNull() ?: return
        val marked = if (sources.isEmpty()) {
            flowOf(emptyList())
        } else {
            combine(sources.map { it.observe(id) }) { lists -> lists.flatMap { it } }
        }
        val focused = filter.map { f -> f?.takeIf { it.episodeId == id }?.skips }.distinctUntilChanged()
        watch = scope.launch {
            combine(marked, focused, ::Pair).collect { (segments, skips) ->
                Log.i(TAG, "episode $id: ${segments.size} segments, one speaker only: ${skips != null}")
                val focusedNow = skips != null && skips != focus
                ads = segments
                focus = skips
                applySegments(focusedNow)
            }
        }
    }

    private fun applySegments(focusedNow: Boolean = false) {
        val skips = focus
        policy.update(if (skips != null && mode() == AdSkipMode.AUTO) skips + ads else skips ?: ads)
        if (skips != null) {
            last = null
            setOffer(null)
        }
        // Chosen after the person's last turn: ending the episode on the spot is not what the tap meant.
        if (focusedNow) policy.target(player.currentPosition)?.takeIf { it.toEnd }?.let(policy::waive)
        check()
    }

    private fun tick() {
        ticker?.cancel()
        ticker = scope.launch {
            while (isActive) {
                check()
                delay(TICK_MS)
            }
        }
    }

    // Paused inside an ad, the offer stays: the listener may still skip it.
    private fun check() {
        if (!player.isPlaying) return
        val segment = policy.target(player.currentPosition)
        when {
            focus != null || mode() == AdSkipMode.AUTO -> segment?.let(::jump)
            mode() == AdSkipMode.BUTTON -> setOffer(segment)
        }
    }

    private fun jump(segment: SkipSegment) {
        if (jumping) return // the transition is still fading out for this jump
        val end = if (segment.toEnd) player.duration.takeIf { it != C.TIME_UNSET } ?: return else segment.endMs
        val focused = focus != null
        Log.i(TAG, "jump ${segment.startMs}-${segment.endMs} from ${player.currentPosition}")
        policy.skipped(segment)
        if (!focused) {
            lastSavedMs = (end - player.currentPosition).coerceAtLeast(0)
            onSaved(lastSavedMs)
        }
        last = segment.takeUnless { focused }
        setOffer(null)
        jumping = true
        scope.launch {
            try {
                transition { player.seekTo(end) }
            } finally {
                jumping = false
            }
            if (!focused) onSkip(segment)
        }
    }

    private fun setOffer(segment: SkipSegment?) {
        if (segment == offer) return
        offer = segment
        onOffer(segment)
    }

    private companion object {
        const val TAG = "AdSkipper"
        const val TICK_MS = 100L
    }
}
