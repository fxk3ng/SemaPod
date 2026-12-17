/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.ui.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.ListItem
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.semapod.R
import app.semapod.ui.theme.Interaction
import app.semapod.ui.theme.RowSwipe

@Composable
fun GesturesRoute(modifier: Modifier = Modifier, viewModel: GesturesViewModel = hiltViewModel()) {
    val now by viewModel.interaction.collectAsStateWithLifecycle()
    GesturesSection(now, viewModel::update, modifier)
}

/** Each gesture with what it does; the two row swipes are a choice each. */
@Composable
fun GesturesSection(now: Interaction, onChange: ((Interaction) -> Interaction) -> Unit, modifier: Modifier = Modifier) {
    var choosing by rememberSaveable { mutableStateOf<Boolean?>(null) } // true: right swipe, false: left
    Column(modifier) {
        SectionHeader(stringResource(R.string.gestures_motion))
        Toggle(R.string.gestures_animations, R.string.gestures_animations_summary, now.animations) { on ->
            onChange { it.copy(animations = on) }
        }
        Toggle(R.string.gestures_haptics, R.string.gestures_haptics_summary, now.haptics) { on ->
            onChange { it.copy(haptics = on) }
        }
        SectionHeader(stringResource(R.string.gestures_player))
        Toggle(R.string.gestures_player_swipe, R.string.gestures_player_swipe_summary, now.playerSwipe) { on ->
            onChange { it.copy(playerSwipe = on) }
        }
        Toggle(R.string.gestures_double_tap, R.string.gestures_double_tap_summary, now.doubleTapSeek) { on ->
            onChange { it.copy(doubleTapSeek = on) }
        }
        Toggle(R.string.gestures_cover_swipe, R.string.gestures_cover_swipe_summary, now.coverSwipeChapters) { on ->
            onChange { it.copy(coverSwipeChapters = on) }
        }
        Toggle(R.string.gestures_mini_swipe, R.string.gestures_mini_swipe_summary, now.miniSwipeSeek) { on ->
            onChange { it.copy(miniSwipeSeek = on) }
        }
        SectionHeader(stringResource(R.string.gestures_lists))
        Toggle(R.string.gestures_pull, R.string.gestures_pull_summary, now.pullToRefresh) { on ->
            onChange { it.copy(pullToRefresh = on) }
        }
        ListItem(
            content = { Text(stringResource(R.string.gestures_swipe_right)) },
            supportingContent = { Text(swipeLabel(now.swipeRight)) },
            modifier = Modifier.clickable { choosing = true },
        )
        ListItem(
            content = { Text(stringResource(R.string.gestures_swipe_left)) },
            supportingContent = { Text(swipeLabel(now.swipeLeft)) },
            modifier = Modifier.clickable { choosing = false },
        )
    }
    choosing?.let { right ->
        ChoiceDialog(
            stringResource(if (right) R.string.gestures_swipe_right else R.string.gestures_swipe_left),
            RowSwipe.entries,
            if (right) now.swipeRight else now.swipeLeft,
            { swipeLabel(it) },
            { s -> onChange { if (right) it.copy(swipeRight = s) else it.copy(swipeLeft = s) } },
            { choosing = null },
        )
    }
}

@Composable
private fun Toggle(title: Int, summary: Int, checked: Boolean, onChange: (Boolean) -> Unit) {
    ListItem(
        content = { Text(stringResource(title)) },
        supportingContent = { Text(stringResource(summary)) },
        trailingContent = { Switch(checked = checked, onCheckedChange = null) },
        modifier = Modifier.clickable(role = Role.Switch) { onChange(!checked) },
    )
}

@Composable
internal fun swipeLabel(swipe: RowSwipe): String = stringResource(
    when (swipe) {
        RowSwipe.OFF -> R.string.gestures_swipe_off
        RowSwipe.PLAY_NEXT -> R.string.episode_play_next
        RowSwipe.ADD_TO_QUEUE -> R.string.episode_add_to_queue
        RowSwipe.TOGGLE_PLAYED -> R.string.gestures_swipe_played
        RowSwipe.TOGGLE_FAVORITE -> R.string.gestures_swipe_favorite
        RowSwipe.DOWNLOAD -> R.string.gestures_swipe_download
    },
)
