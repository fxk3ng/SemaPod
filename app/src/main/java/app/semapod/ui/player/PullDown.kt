/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.ui.player

import androidx.compose.animation.core.animate
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import app.semapod.ui.common.rememberGestureFeedback
import app.semapod.ui.theme.LocalInteraction
import kotlinx.coroutines.launch

/**
 * S5-24: how far the full player is pulled down. A pull starts on anything that doesn't scroll (top bar, cover) or
 * on the list once it is at its top; let go past [closeAtPx], or flung down, and the player closes; otherwise it
 * springs back.
 */
@Stable
internal class PullDown(private val closeAtPx: Float, private val flingPx: Float) {
    var offset by mutableFloatStateOf(0f)
        private set

    fun drag(dy: Float): Float {
        val before = offset
        offset = (offset + dy).coerceAtLeast(0f)
        return offset - before
    }

    /** True: close. False: it went back. */
    suspend fun release(velocity: Float, animateBack: Boolean): Boolean {
        if (offset > closeAtPx || (offset > 0f && velocity > flingPx)) return true
        if (animateBack) animate(offset, 0f) { v, _ -> offset = v } else offset = 0f
        return false
    }

    /** Takes the list's leftover pull at its top, and gives a push up back to the pull first. */
    val connection = object : NestedScrollConnection {
        override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset =
            if (offset > 0f && available.y < 0f && source == NestedScrollSource.UserInput) {
                Offset(0f, drag(available.y))
            } else {
                Offset.Zero
            }

        override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset =
            if (available.y > 0f &&
                source == NestedScrollSource.UserInput
            ) {
                Offset(0f, drag(available.y))
            } else {
                Offset.Zero
            }
    }
}

@Composable
internal fun Modifier.pullDownToClose(onClose: () -> Unit): Modifier {
    val settings = LocalInteraction.current
    if (!settings.playerSwipe) return this
    val density = LocalDensity.current
    val pull = remember(density) { with(density) { PullDown(CLOSE_AT.toPx(), FLING.toPx()) } }
    val scope = rememberCoroutineScope()
    val feedback = rememberGestureFeedback()
    val close by rememberUpdatedState(onClose)
    val release: suspend (Float) -> Unit = { v ->
        if (pull.release(v, settings.animations)) {
            feedback.confirm()
            close()
        }
    }
    val fling = remember(pull) {
        object : NestedScrollConnection by pull.connection {
            override suspend fun onPreFling(available: Velocity): Velocity {
                if (pull.offset <= 0f) return Velocity.Zero
                release(available.y)
                return available
            }
        }
    }
    return nestedScroll(fling)
        .draggable(
            rememberDraggableState { pull.drag(it) },
            Orientation.Vertical,
            onDragStopped = { v -> scope.launch { release(v) } },
        )
        .graphicsLayer {
            translationY = pull.offset
            alpha = 1f - (pull.offset / size.height.coerceAtLeast(1f)) * FADE
        }
}

private val CLOSE_AT = 140.dp
private val FLING = 1_200.dp
private const val FADE = 0.6f
