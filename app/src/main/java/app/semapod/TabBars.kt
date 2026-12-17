/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.windowInsetsBottomHeight
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarDefaults
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.SaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.semapod.player.playback.PlayerUiState
import app.semapod.ui.player.MiniPlayer
import app.semapod.ui.player.PlayerActions

// The tab bar at the bottom (phones) or the rail at the side (600 dp and wider), and the mini player (S5-05).

/**
 * The bottom bar: [tab] selected (null: none, the rail has the tabs), sliding away while the content scrolls down
 * when [hideOnScroll], back on scrolling up and whenever [shownAgainOn] changes (another tab or page).
 */
internal class BarSetup(val tab: Tab?, val onTab: (Tab) -> Unit, val hideOnScroll: Boolean, val shownAgainOn: Any)

@Composable
internal fun MainScaffold(
    player: PlayerUiState,
    actions: PlayerActions,
    bar: BarSetup,
    onOpenPlayer: () -> Unit,
    modifier: Modifier = Modifier,
    /** False in the full player (S5-18): it is the player, only the tab bar goes under it. */
    mini: Boolean = true,
    content: @Composable (PaddingValues) -> Unit,
) {
    val threshold = with(LocalDensity.current) { HIDE_AFTER.toPx() }
    val visibility = remember(threshold) { BarVisibility(threshold) }
    visibility.enabled = bar.hideOnScroll && bar.tab != null
    LaunchedEffect(bar.shownAgainOn, visibility.enabled) { visibility.shown = true }
    Scaffold(
        modifier = modifier.nestedScroll(visibility.connection),
        bottomBar = { BottomBars(player.takeIf { mini }, actions, bar, visibility.shown, onOpenPlayer) },
        content = content,
    )
}

/** Hides the bar after [thresholdPx] of scrolling down in a row, shows it after as much scrolling up. */
@Stable
internal class BarVisibility(private val thresholdPx: Float) {
    var shown by mutableStateOf(true)
    var enabled = true
    private var run = 0f

    /**
     * Watches the content's scrolling without taking any of it. S5-22: only what the content really scrolled hides
     * the bar (a page that can't scroll kept losing it to a drag); a pull at the top, which nothing consumes,
     * brings it back.
     */
    val connection = object : NestedScrollConnection {
        override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
            follow(if (consumed.y < 0f) consumed.y else consumed.y + available.y.coerceAtLeast(0f))
            return Offset.Zero
        }
    }

    fun follow(dy: Float) {
        if (!enabled || dy == 0f) return
        run = if (run * dy > 0f) run + dy else dy
        when {
            run < -thresholdPx -> shown = false
            run > thresholdPx -> shown = true
        }
    }
}

/** Drops the saved state of pages that were closed, so opening one again starts at its top. */
@Composable
internal fun ForgetClosedPages(holder: SaveableStateHolder, open: Set<String>) {
    val known = remember { mutableSetOf<String>() }
    LaunchedEffect(open) {
        (known - open).forEach(holder::removeState)
        known.clear()
        known += open
    }
}

@Composable
internal fun TabRail(tab: Tab, onTab: (Tab) -> Unit) {
    NavigationRail {
        LocalTabs.current.forEach { t ->
            NavigationRailItem(
                selected = t == tab,
                onClick = { onTab(t) },
                icon = { Icon(painterResource(t.icon), contentDescription = null) },
                label = { Text(stringResource(t.label)) },
            )
        }
    }
}

/** Mini player (while something is loaded) above the tab bar; the bar slides down out of sight when not [shown]. */
@Composable
private fun BottomBars(
    player: PlayerUiState?,
    actions: PlayerActions,
    bar: BarSetup,
    shown: Boolean,
    onOpenPlayer: () -> Unit,
) {
    Column {
        if (player?.episodeId != null) MiniPlayer(player, actions, onOpen = onOpenPlayer)
        val tab = bar.tab
        if (tab != null) {
            AnimatedVisibility(
                visible = shown,
                enter = slideInVertically { it } + expandVertically(expandFrom = Alignment.Top),
                exit = slideOutVertically { it } + shrinkVertically(shrinkTowards = Alignment.Top),
            ) {
                NavigationBar(windowInsets = WindowInsets(0, 0, 0, 0)) {
                    LocalTabs.current.forEach { t ->
                        NavigationBarItem(
                            selected = t == tab,
                            onClick = { bar.onTab(t) },
                            icon = { Icon(painterResource(t.icon), contentDescription = null) },
                            // Up to five tabs: a long word must not wrap on a narrow phone.
                            label = { Text(stringResource(t.label), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        )
                    }
                }
            }
        }
        // The gesture or button area under the bar, in the bar's colour whether or not the bar is out.
        val under = if (tab != null) NavigationBarDefaults.containerColor else Color.Transparent
        Spacer(Modifier.fillMaxWidth().background(under).windowInsetsBottomHeight(WindowInsets.navigationBars))
    }
}

/** Scrolling down this far in one go hides the tab bar; up as far brings it back. */
private val HIDE_AFTER = 24.dp
