/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.ui.player

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.semapod.R
import app.semapod.player.playback.PlayerUiState
import app.semapod.sema.core.publisher.Chapter
import app.semapod.ui.common.Artwork
import app.semapod.ui.common.GestureFeedback
import app.semapod.ui.common.rememberGestureFeedback
import app.semapod.ui.theme.LocalInteraction
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * The cover, title and show (S5-22: on the left in landscape). S5-24: a double tap on the cover's left or right half
 * skips back or forward; a sideways swipe goes to the previous or next chapter; each as set in Settings.
 */
@Composable
internal fun NowPlayingTitle(
    look: PlayerLook,
    state: PlayerUiState,
    actions: PlayerActions,
    chapters: List<Chapter>,
    modifier: Modifier = Modifier,
    coverMax: Dp? = null,
    /** S5-62: the podcast's page; null while the episode's podcast isn't known. */
    onOpenPodcast: (() -> Unit)? = null,
) {
    Column(modifier.padding(horizontal = 24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        if (look.artwork == ArtworkSize.HIDDEN) {
            Spacer(Modifier.height(16.dp))
        } else {
            val size = coverMax?.let { minOf(it, look.artwork.dp.dp) } ?: look.artwork.dp.dp
            Cover(state, actions, chapters, size, Modifier.padding(vertical = 16.dp))
        }
        Text(
            state.title ?: stringResource(R.string.player_nothing_playing),
            style = MaterialTheme.typography.titleLarge,
            textAlign = TextAlign.Center,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        state.podcastTitle?.let {
            val open = onOpenPodcast
            Text(
                it,
                style = MaterialTheme.typography.bodyMedium,
                // Coloured like a link where it leads to the podcast, as on the episode page.
                color = if (open !=
                    null
                ) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
                textAlign = TextAlign.Center,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 4.dp).then(
                    if (open != null) {
                        Modifier.clickable(onClickLabel = stringResource(R.string.player_open_podcast), onClick = open)
                    } else {
                        Modifier
                    },
                ),
            )
        }
        state.problem?.let {
            Text(
                stringResource(it.messageRes()),
                color = MaterialTheme.colorScheme.error,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(top = 8.dp),
            )
        }
    }
}

/** Which side was double tapped last, for the bubble that says what happened; [n] restarts its timer. */
private data class SkipShown(val forward: Boolean, val n: Int)

@Composable
private fun Cover(
    state: PlayerUiState,
    actions: PlayerActions,
    chapters: List<Chapter>,
    size: Dp,
    modifier: Modifier = Modifier,
) {
    val settings = LocalInteraction.current
    val feedback = rememberGestureFeedback()
    val scope = rememberCoroutineScope()
    val shift = remember { Animatable(0f) }
    var shown by remember { mutableStateOf<SkipShown?>(null) }
    val threshold = with(LocalDensity.current) { SWIPE.toPx() }
    // The gesture handlers live as long as the cover; these keep them reading the current values.
    val position by rememberUpdatedState(state.positionMs)
    val chapterList by rememberUpdatedState(chapters)
    val swipe = ChapterSwipe(
        chapters = { chapterList },
        position = { position },
        labels = stringResource(R.string.gestures_chapter_previous) to stringResource(R.string.gestures_chapter_next),
        threshold = threshold,
    )
    val gestures = Modifier
        .doubleTapSeek(settings.doubleTapSeek, actions, feedback) { forward ->
            shown = SkipShown(forward, (shown?.n ?: 0) + 1)
        }
        .swipeChapters(settings.coverSwipeChapters && chapters.size > 1, swipe, actions, feedback) { dx, done ->
            scope.launch { if (done) shift.animateTo(0f, spring()) else shift.snapTo(dx * DAMPING) }
        }
    Box(modifier.testTag(COVER_TAG), contentAlignment = Alignment.Center) {
        Artwork(state.artworkUri, size, gestures.graphicsLayer { translationX = shift.value })
        val side = if (shown?.forward == true) Alignment.CenterEnd else Alignment.CenterStart
        SkipBubble(shown, state, Modifier.align(side))
    }
    shown?.let { s ->
        LaunchedEffect(s) {
            delay(BUBBLE_MS)
            shown = null
        }
    }
}

/** Left half: back; right half: forward. [onSkip] gets whether it went forward. */
private fun Modifier.doubleTapSeek(
    on: Boolean,
    actions: PlayerActions,
    feedback: GestureFeedback,
    onSkip: (forward: Boolean) -> Unit,
): Modifier = if (!on) {
    this
} else {
    pointerInput(feedback, actions) {
        detectTapGestures(onDoubleTap = { at ->
            val forward = at.x > size.width / 2
            if (forward) actions.seekForward() else actions.seekBack()
            feedback.tick()
            onSkip(forward)
        })
    }
}

/** What a chapter swipe reads when it ends, and its TalkBack labels (previous, next). */
private class ChapterSwipe(
    val chapters: () -> List<Chapter>,
    val position: () -> Long,
    val labels: Pair<String, String>,
    val threshold: Float,
) {
    fun target(dragged: Float): Long? = when {
        dragged < -threshold -> ChapterJump.next(chapters(), position())
        dragged > threshold -> ChapterJump.previous(chapters(), position())
        else -> null
    }
}

/**
 * Sideways: next (left) or previous (right) chapter past the threshold. [onShift] follows the finger (`done` false)
 * and, at the end, brings the cover back (`done` true). TalkBack gets the same as two actions.
 */
private fun Modifier.swipeChapters(
    on: Boolean,
    swipe: ChapterSwipe,
    actions: PlayerActions,
    feedback: GestureFeedback,
    onShift: (dx: Float, done: Boolean) -> Unit,
): Modifier = if (!on) {
    this
} else {
    pointerInput(feedback, actions, swipe.threshold) {
        var dragged = 0f
        detectHorizontalDragGestures(
            onDragStart = { dragged = 0f },
            onDragEnd = {
                swipe.target(dragged)?.let {
                    actions.seekTo(it)
                    feedback.confirm()
                }
                onShift(0f, true)
            },
            onDragCancel = { onShift(0f, true) },
        ) { change, dx ->
            change.consume()
            dragged += dx
            onShift(dragged, false)
        }
    }.semantics {
        customActions = listOf(
            CustomAccessibilityAction(swipe.labels.first) {
                ChapterJump.previous(swipe.chapters(), swipe.position())?.let(actions.seekTo) != null
            },
            CustomAccessibilityAction(swipe.labels.second) {
                ChapterJump.next(swipe.chapters(), swipe.position())?.let(actions.seekTo) != null
            },
        )
    }
}

/** "−15 s" or "+30 s" over the tapped half, for a moment. */
@Composable
private fun SkipBubble(shown: SkipShown?, state: PlayerUiState, modifier: Modifier = Modifier) {
    val last = remember { mutableStateOf(SkipShown(false, 0)) }
    shown?.let { last.value = it }
    val animate = LocalInteraction.current.animations
    AnimatedVisibility(
        visible = shown != null,
        modifier = modifier.padding(horizontal = 12.dp),
        enter = if (animate) fadeIn() + scaleIn(initialScale = BUBBLE_SCALE) else EnterTransition.None,
        exit = if (animate) fadeOut() else ExitTransition.None,
    ) {
        val forward = last.value.forward
        val seconds = ((if (forward) state.seekForwardMs else state.seekBackMs) / MS_PER_S).toInt()
        Surface(
            shape = CircleShape,
            color = MaterialTheme.colorScheme.inverseSurface.copy(alpha = BUBBLE_ALPHA),
            contentColor = MaterialTheme.colorScheme.inverseOnSurface,
        ) {
            Text(
                if (forward) {
                    pluralStringResource(R.plurals.player_bubble_forward, seconds, seconds)
                } else {
                    pluralStringResource(R.plurals.player_bubble_back, seconds, seconds)
                },
                style = MaterialTheme.typography.labelLarge,
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
            )
        }
    }
}

internal const val COVER_TAG = "player_cover"
private val SWIPE = 56.dp
private const val DAMPING = 0.35f
private const val BUBBLE_MS = 700L
private const val BUBBLE_SCALE = 0.8f
private const val BUBBLE_ALPHA = 0.85f
private const val MS_PER_S = 1_000L
