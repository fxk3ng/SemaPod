/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.ui.player

import android.content.Context
import androidx.compose.ui.unit.dp
import androidx.core.content.edit
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject
import javax.inject.Singleton

enum class ArtworkSize(val dp: Int) {
    LARGE(dp = 240),

    /** More room for the chapter list. */
    SMALL(dp = 120),
    HIDDEN(dp = 0),
}

/** How the full player looks (S1-20, Settings → Player). Kept on the phone between launches. */
data class PlayerLook(
    val artwork: ArtworkSize = ArtworkSize.LARGE,
    /** The screen stays on while the player or a transcript is open: reading along, or a car mount. */
    val keepScreenOn: Boolean = false,
    /** Right of the seek bar: the time left (−12:30) or the episode's length. */
    val showRemaining: Boolean = true,
)

@Singleton
class PlayerLookStore @Inject constructor(@ApplicationContext context: Context) {
    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private val state = MutableStateFlow(
        PlayerLook(
            artwork = ArtworkSize.entries.firstOrNull { it.name == prefs.getString(KEY_ARTWORK, null) }
                ?: ArtworkSize.LARGE,
            keepScreenOn = prefs.getBoolean(KEY_SCREEN_ON, false),
            showRemaining = prefs.getBoolean(KEY_REMAINING, true),
        ),
    )
    val look: StateFlow<PlayerLook> = state.asStateFlow()

    fun update(transform: (PlayerLook) -> PlayerLook) {
        val next = transform(state.value)
        state.value = next
        prefs.edit {
            putString(KEY_ARTWORK, next.artwork.name)
            putBoolean(KEY_SCREEN_ON, next.keepScreenOn)
            putBoolean(KEY_REMAINING, next.showRemaining)
        }
    }

    private companion object {
        const val PREFS = "player_look"
        const val KEY_ARTWORK = "artwork"
        const val KEY_SCREEN_ON = "keep_screen_on"
        const val KEY_REMAINING = "show_remaining"
    }
}
