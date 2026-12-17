/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.ui.theme

import android.content.Context
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.core.content.edit
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject
import javax.inject.Singleton

/** S5-24: what a swipe across an episode row does, one choice per direction. */
enum class RowSwipe { OFF, PLAY_NEXT, ADD_TO_QUEUE, TOGGLE_PLAYED, TOGGLE_FAVORITE, DOWNLOAD }

/**
 * S5-24: gestures and motion, Settings → Gestures & motion. Every gesture has a button doing the same, so turning
 * one off loses nothing; the defaults are on.
 */
data class Interaction(
    /** Page changes, the player sliding up, list rows moving, progress gliding. Off: every change is instant. */
    val animations: Boolean = true,
    /** A short tick when a gesture takes effect (seek, chapter, swipe action). */
    val haptics: Boolean = true,
    /** Pull the full player down to close it; push the mini player up to open it. */
    val playerSwipe: Boolean = true,
    /** Double tap the cover's left or right half: back or forward by the skip lengths. */
    val doubleTapSeek: Boolean = true,
    /** Swipe the cover sideways: previous or next chapter. */
    val coverSwipeChapters: Boolean = true,
    /** Swipe the mini player sideways: back or forward by the skip lengths. */
    val miniSwipeSeek: Boolean = true,
    /** Pull down at the top of the Episodes tab to look for new episodes. */
    val pullToRefresh: Boolean = true,
    /** Row swipe to the right (from the start edge) and to the left. */
    val swipeRight: RowSwipe = RowSwipe.PLAY_NEXT,
    val swipeLeft: RowSwipe = RowSwipe.TOGGLE_PLAYED,
)

/** The settings above, for every composable without passing them down. */
val LocalInteraction = staticCompositionLocalOf { Interaction() }

@Singleton
class InteractionStore @Inject constructor(@ApplicationContext context: Context) {
    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private val state = MutableStateFlow(read())
    val interaction: StateFlow<Interaction> = state.asStateFlow()

    private fun read(): Interaction {
        val d = Interaction()
        return Interaction(
            animations = prefs.getBoolean(ANIMATIONS, d.animations),
            haptics = prefs.getBoolean(HAPTICS, d.haptics),
            playerSwipe = prefs.getBoolean(PLAYER_SWIPE, d.playerSwipe),
            doubleTapSeek = prefs.getBoolean(DOUBLE_TAP, d.doubleTapSeek),
            coverSwipeChapters = prefs.getBoolean(COVER_SWIPE, d.coverSwipeChapters),
            miniSwipeSeek = prefs.getBoolean(MINI_SWIPE, d.miniSwipeSeek),
            pullToRefresh = prefs.getBoolean(PULL, d.pullToRefresh),
            swipeRight = swipe(prefs.getString(SWIPE_RIGHT, null)) ?: d.swipeRight,
            swipeLeft = swipe(prefs.getString(SWIPE_LEFT, null)) ?: d.swipeLeft,
        )
    }

    fun update(transform: (Interaction) -> Interaction) {
        val next = transform(state.value)
        prefs.edit {
            putBoolean(ANIMATIONS, next.animations)
            putBoolean(HAPTICS, next.haptics)
            putBoolean(PLAYER_SWIPE, next.playerSwipe)
            putBoolean(DOUBLE_TAP, next.doubleTapSeek)
            putBoolean(COVER_SWIPE, next.coverSwipeChapters)
            putBoolean(MINI_SWIPE, next.miniSwipeSeek)
            putBoolean(PULL, next.pullToRefresh)
            putString(SWIPE_RIGHT, next.swipeRight.name)
            putString(SWIPE_LEFT, next.swipeLeft.name)
        }
        state.value = next
    }

    private fun swipe(name: String?) = RowSwipe.entries.firstOrNull { it.name == name }

    private companion object {
        const val PREFS = "interaction"
        const val ANIMATIONS = "animations"
        const val HAPTICS = "haptics"
        const val PLAYER_SWIPE = "player_swipe"
        const val DOUBLE_TAP = "double_tap_seek"
        const val COVER_SWIPE = "cover_swipe_chapters"
        const val MINI_SWIPE = "mini_swipe_seek"
        const val PULL = "pull_to_refresh"
        const val SWIPE_RIGHT = "swipe_right"
        const val SWIPE_LEFT = "swipe_left"
    }
}
