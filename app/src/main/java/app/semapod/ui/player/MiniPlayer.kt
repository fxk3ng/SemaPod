/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.ui.player

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.spring
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import app.semapod.R
import app.semapod.player.playback.PlaybackProblem
import app.semapod.player.playback.PlayerUiState
import app.semapod.ui.common.Artwork
import app.semapod.ui.common.rememberGestureFeedback
import app.semapod.ui.theme.LocalInteraction
import app.semapod.ui.theme.SemaPodTheme
import kotlinx.coroutines.launch
import kotlin.math.abs

/**
 * Bar above the navigation bar while something is loaded; tap opens the full player. S5-24: pushing it up opens the
 * player too, and a sideways swipe skips back (right) or forward (left), as set in Settings → Gestures & motion.
 */
@Composable
fun MiniPlayer(state: PlayerUiState, actions: PlayerActions, onOpen: () -> Unit, modifier: Modifier = Modifier) {
    val openLabel = stringResource(R.string.player_open)
    Surface(tonalElevation = 3.dp, modifier = modifier.fillMaxWidth().miniPlayerGestures(actions, onOpen)) {
        Column {
            LinearProgressIndicator(
                progress = { progressOf(state) },
                modifier = Modifier.fillMaxWidth(),
                drawStopIndicator = {},
            )
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .clickable(onClick = onOpen)
                    .semantics { contentDescription = openLabel }
                    .padding(start = 12.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
            ) {
                Artwork(state.artworkUri, 44.dp, Modifier.padding(end = 12.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        state.title ?: stringResource(R.string.player_nothing_playing),
                        style = MaterialTheme.typography.titleSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    val problem = state.problem
                    (problem?.let { stringResource(it.messageRes()) } ?: state.podcastTitle)?.let {
                        Text(
                            it,
                            style = MaterialTheme.typography.bodySmall,
                            color = if (problem != null) {
                                MaterialTheme.colorScheme.error
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                IconButton(onClick = actions.seekBack) {
                    Icon(
                        painterResource(R.drawable.ic_replay),
                        (state.seekBackMs / MS_PER_S_LONG).toInt().let {
                            pluralStringResource(R.plurals.player_seek_back, it, it)
                        },
                    )
                }
                PlayPauseButton(state, actions.togglePlayPause)
            }
        }
    }
}

@Composable
internal fun PlayPauseButton(state: PlayerUiState, onClick: () -> Unit, modifier: Modifier = Modifier) {
    IconButton(onClick = onClick, modifier = modifier) {
        if (state.showPause) {
            Icon(painterResource(R.drawable.ic_pause), stringResource(R.string.player_pause))
        } else {
            Icon(painterResource(R.drawable.ic_play), stringResource(R.string.player_play))
        }
        // Buffering: the button already says "pause" (it will play); the ring says it is waiting for audio.
        if (state.isBuffering && state.showPause) CircularProgressIndicator(Modifier.size(40.dp), strokeWidth = 2.dp)
    }
}

/** S5-02: what the listener reads when playback failed; the play button tries again. */
internal fun PlaybackProblem.messageRes(): Int = when (this) {
    PlaybackProblem.OFFLINE -> R.string.player_problem_offline
    PlaybackProblem.UNAVAILABLE -> R.string.player_problem_unavailable
    PlaybackProblem.UNPLAYABLE -> R.string.player_problem_unplayable
    PlaybackProblem.OTHER -> R.string.player_problem_other
}

/** S5-24: up opens, sideways skips; the bar follows the finger a little and springs back. */
@Composable
private fun Modifier.miniPlayerGestures(actions: PlayerActions, onOpen: () -> Unit): Modifier {
    val settings = LocalInteraction.current
    if (!settings.playerSwipe && !settings.miniSwipeSeek) return this
    val feedback = rememberGestureFeedback()
    val scope = rememberCoroutineScope()
    val shift = remember { Animatable(Offset.Zero, Offset.VectorConverter) }
    val threshold = with(LocalDensity.current) { MINI_SWIPE.toPx() }
    val open by rememberUpdatedState(onOpen)
    return pointerInput(settings.playerSwipe, settings.miniSwipeSeek, feedback, actions) {
        var total = Offset.Zero
        detectDragGestures(
            onDragStart = { total = Offset.Zero },
            onDragEnd = {
                when (MiniSwipe.of(total, threshold)) {
                    MiniSwipe.UP -> if (settings.playerSwipe) open()
                    MiniSwipe.LEFT -> if (settings.miniSwipeSeek) actions.seekForward()
                    MiniSwipe.RIGHT -> if (settings.miniSwipeSeek) actions.seekBack()
                    null -> Unit
                }
                if (MiniSwipe.of(total, threshold) != null) feedback.confirm()
                scope.launch { shift.animateTo(Offset.Zero, spring()) }
            },
            onDragCancel = { scope.launch { shift.animateTo(Offset.Zero, spring()) } },
        ) { change, drag ->
            change.consume()
            total += drag
            scope.launch { shift.snapTo(Offset(total.x * MINI_DAMPING, total.y.coerceAtMost(0f) * MINI_DAMPING)) }
        }
    }.graphicsLayer {
        translationX = shift.value.x
        translationY = shift.value.y
    }
}

/** Which way a finished drag on the mini player went, if far enough and clearly one way. */
internal enum class MiniSwipe {
    UP,
    LEFT,
    RIGHT,
    ;

    companion object {
        fun of(drag: Offset, threshold: Float): MiniSwipe? = when {
            -drag.y > threshold && -drag.y > abs(drag.x) -> UP
            abs(drag.x) > threshold && abs(drag.x) > abs(drag.y) -> if (drag.x < 0) LEFT else RIGHT
            else -> null
        }
    }
}

private val MINI_SWIPE = 48.dp
private const val MINI_DAMPING = 0.4f

internal fun progressOf(state: PlayerUiState): Float {
    val d = state.durationMs ?: return 0f
    return if (d <= 0) 0f else (state.positionMs.toFloat() / d).coerceIn(0f, 1f)
}

private const val MS_PER_S_LONG = 1_000L

@Preview
@Composable
private fun MiniPlayerPreview() {
    SemaPodTheme {
        MiniPlayer(
            PlayerUiState(
                connected = true,
                episodeId = 1,
                title = "Ep. 12: Crossing the Col",
                podcastTitle = "Ridge Talk",
                isPlaying = true,
                showPause = true,
                positionMs = 1_200_000,
                durationMs = 3_600_000,
            ),
            PlayerActions(),
            onOpen = {},
        )
    }
}

/** The circular arrow with the skip length (S1-12: set in Settings) inside it. */
@Composable
internal fun SeekIcon(icon: Int, label: Int, lengthMs: Long) {
    val seconds = (lengthMs / MS_PER_S_LONG).toInt()
    // Part of the drawing: it has to stay inside the circle, so it doesn't grow with the phone's font size.
    val digits = with(LocalDensity.current) { 9.dp.toSp() }
    Box(contentAlignment = Alignment.Center) {
        Icon(painterResource(icon), pluralStringResource(label, seconds, seconds), Modifier.size(36.dp))
        Text(
            seconds.toString(),
            style = MaterialTheme.typography.labelSmall.copy(fontSize = digits),
            modifier = Modifier.padding(top = 3.dp).clearAndSetSemantics {},
        )
    }
}
