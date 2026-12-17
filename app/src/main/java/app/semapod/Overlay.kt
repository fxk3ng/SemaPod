/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod

import androidx.activity.compose.BackHandler
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.IntOffset
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.semapod.player.playback.PlayerUiState
import app.semapod.sema.data.playback.QueuedEpisode
import app.semapod.ui.clips.ClipStart
import app.semapod.ui.player.PlayerActions
import app.semapod.ui.player.QueueScreen
import app.semapod.ui.transcript.TranscriptRoute
import kotlinx.coroutines.flow.Flow

// What covers the tabs (transcript, queue, player) and how screens give way to each other (S5-24).

/** What covers the tabs: the clip editor, the transcript, the queue, the player, or nothing. */
internal sealed interface Overlay {
    data class Clip(val start: ClipStart) : Overlay

    data class Transcript(val episodeId: Long) : Overlay

    data object Queue : Overlay

    data object Player : Overlay

    data object None : Overlay

    companion object {
        fun of(transcript: Long?, queue: Boolean, player: Boolean, clip: ClipStart? = null): Overlay = when {
            clip != null -> Clip(clip)
            transcript != null -> Transcript(transcript)
            queue -> Queue
            player -> Player
            else -> None
        }
    }
}

/** S5-24: how one overlay gives way to the next; nothing moves when animations are off. */
internal fun overlayMotion(from: Overlay, to: Overlay, animate: Boolean): ContentTransform {
    if (!animate) return EnterTransition.None togetherWith ExitTransition.None
    val rise = tween<IntOffset>(MOTION_MS)
    val fade = tween<Float>(MOTION_MS)
    return when {
        // The player rises a little as it fades in over the tabs (its tab bar stays where the tabs' is).
        to == Overlay.Player && from == Overlay.None ->
            (slideInVertically(rise) { it / RISE_PART } + fadeIn(fade)) togetherWith fadeOut(fade)

        from == Overlay.Player && to == Overlay.None ->
            fadeIn(fade) togetherWith (slideOutVertically(rise) { it / RISE_PART } + fadeOut(fade))

        // The clip editor (S4-05) lies over all others: in from the end edge, and back to what was there.
        to is Overlay.Clip -> (slideInHorizontally(rise) { it } + fadeIn(fade)) togetherWith fadeOut(fade)

        from is Overlay.Clip -> fadeIn(fade) togetherWith (slideOutHorizontally(rise) { it } + fadeOut(fade))

        // Queue and transcript come in from the end edge and leave the same way.
        to is Overlay.Transcript || to == Overlay.Queue ->
            (slideInHorizontally(rise) { it } + fadeIn(fade)) togetherWith fadeOut(fade)

        from is Overlay.Transcript || from == Overlay.Queue ->
            fadeIn(fade) togetherWith (slideOutHorizontally(rise) { it } + fadeOut(fade))

        else -> fadeIn(fade) togetherWith fadeOut(fade)
    }
}

/** Pages deeper than before slide in from the end; going back slides them out; another tab cross-fades. */
internal fun pageMotion(from: Shown, to: Shown, animate: Boolean): ContentTransform {
    if (!animate) return EnterTransition.None togetherWith ExitTransition.None
    val slide = tween<IntOffset>(MOTION_MS)
    val fade = tween<Float>(MOTION_MS)
    val deeper = to.pages.keys.size - from.pages.keys.size
    return when {
        deeper > 0 -> (slideInHorizontally(slide) { it / SLIDE_PART } + fadeIn(fade)) togetherWith fadeOut(fade)
        deeper < 0 -> fadeIn(fade) togetherWith (slideOutHorizontally(slide) { it / SLIDE_PART } + fadeOut(fade))
        else -> fadeIn(fade) togetherWith fadeOut(fade)
    }
}

private const val MOTION_MS = 260
private const val RISE_PART = 6
private const val SLIDE_PART = 4

@Composable
internal fun TranscriptOverlay(
    episodeId: Long,
    player: PlayerUiState,
    actions: PlayerActions,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    onClip: ((ClipStart) -> Unit)? = null,
) {
    BackHandler(onBack = onBack)
    // Another episode than the player's: no line is current, and a tap plays it from there.
    val current = episodeId == player.episodeId
    // S5-22: lines of a readable length on a wide or turned screen.
    ReadableWidth(modifier) {
        TranscriptRoute(
            episodeId = episodeId,
            positionMs = if (current) player.positionMs else NOT_PLAYING_MS,
            durationMs = if (current) player.durationMs else null,
            onSeek = if (current) actions.seekTo else { ms -> actions.playFrom(episodeId, ms) },
            onBack = onBack,
            modifier = it,
            onClip = onClip?.let { open ->
                { from, to -> open(ClipStart(episodeId, from, to, player.durationMs.takeIf { current })) }
            },
        )
    }
}

@Composable
internal fun QueueOverlay(
    queueFlow: Flow<List<QueuedEpisode>>,
    currentEpisodeId: Long?,
    actions: PlayerActions,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    BackHandler(onBack = onBack)
    val queue by queueFlow.collectAsStateWithLifecycle(emptyList())
    ReadableWidth(modifier) { QueueScreen(queue, currentEpisodeId, actions, onBack = onBack, it) }
}

/** A full screen kept to [MAX_CONTENT] wide and centred, as the tabs are (S5-22). */
@Composable
private fun ReadableWidth(modifier: Modifier = Modifier, content: @Composable (Modifier) -> Unit) {
    Box(
        modifier.fillMaxSize().background(MaterialTheme.colorScheme.background),
        contentAlignment = Alignment.TopCenter,
    ) {
        content(Modifier.fillMaxSize().widthIn(max = MAX_CONTENT))
    }
}

@Composable
internal fun KeepScreenOn(on: Boolean) {
    val view = LocalView.current
    DisposableEffect(view, on) {
        view.keepScreenOn = on
        onDispose { view.keepScreenOn = false }
    }
}

/** Before every line: nothing in the transcript is "now". */
private const val NOT_PLAYING_MS = -1L
