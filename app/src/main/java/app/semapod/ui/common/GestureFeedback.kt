/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.ui.common

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import app.semapod.ui.theme.LocalInteraction

/** S5-24: the tick when a gesture takes effect; silent when Settings → Gestures & motion turns it off. */
class GestureFeedback internal constructor(private val haptics: HapticFeedback?) {
    fun confirm() {
        haptics?.performHapticFeedback(HapticFeedbackType.GestureThresholdActivate)
    }

    fun tick() {
        haptics?.performHapticFeedback(HapticFeedbackType.SegmentTick)
    }
}

@Composable
fun rememberGestureFeedback(): GestureFeedback {
    val on = LocalInteraction.current.haptics
    val haptics = LocalHapticFeedback.current
    return remember(on, haptics) { GestureFeedback(haptics.takeIf { on }) }
}
