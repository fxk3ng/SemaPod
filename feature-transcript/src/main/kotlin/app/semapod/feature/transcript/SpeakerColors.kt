/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.feature.transcript

import androidx.compose.ui.graphics.Color

/**
 * Speaker colours: assigned in order of first appearance, so the host (who usually speaks first) always gets the
 * first colour and colours stay stable while a transcript grows. Eight hues of equal lightness that keep ≥ 4.5:1
 * contrast against both the light and the dark surface when used for the speaker label.
 */
object SpeakerColors {
    private val LIGHT =
        listOf(0xFF00658E, 0xFF8B4A00, 0xFF3A6A00, 0xFF8E2C6E, 0xFF5B53A8, 0xFF006A60, 0xFFA2332B, 0xFF6A5F00)
    private val DARK =
        listOf(0xFF7FD0FF, 0xFFFFB77C, 0xFF9DD86A, 0xFFFFADE0, 0xFFC6BFFF, 0xFF6FDACA, 0xFFFFB4AA, 0xFFE0C95A)

    fun assign(speakerIds: List<String?>): Map<String, Int> =
        speakerIds.filterNotNull().distinct().withIndex().associate { (i, id) -> id to i % LIGHT.size }

    fun color(slot: Int, dark: Boolean): Color = Color((if (dark) DARK else LIGHT)[slot % LIGHT.size])
}
