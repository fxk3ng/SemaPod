/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.ui.common

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.rememberUpdatedState
import app.semapod.ui.theme.LocalInteraction

/** A progress that glides to each new value (analysis steps arrive in jumps); jumps when animations are off. */
@Composable
fun rememberSmoothProgress(target: Float): State<Float> = if (LocalInteraction.current.animations) {
    animateFloatAsState(target.coerceIn(0f, 1f), tween(PROGRESS_MS), label = "progress")
} else {
    rememberUpdatedState(target.coerceIn(0f, 1f))
}

private const val PROGRESS_MS = 600
