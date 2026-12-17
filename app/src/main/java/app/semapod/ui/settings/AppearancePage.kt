/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.ui.settings

import androidx.annotation.StringRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.semapod.R
import app.semapod.ui.theme.Appearance
import app.semapod.ui.theme.Corners
import app.semapod.ui.theme.Lettering
import app.semapod.ui.theme.Look
import app.semapod.ui.theme.Surfaces
import app.semapod.ui.theme.ThemeMode
import app.semapod.ui.theme.UiSize
import app.semapod.ui.theme.seeds

/** Settings → Appearance: light or dark (S5-10); themes, colours, shapes, letters and size (S5-32). */
@Composable
fun AppearanceRoute(modifier: Modifier = Modifier, viewModel: AppearanceViewModel = hiltViewModel()) {
    val appearance by viewModel.appearance.collectAsStateWithLifecycle()
    val preferences by viewModel.preferences.collectAsStateWithLifecycle()
    Column(modifier) {
        AppearancePage(appearance, viewModel::update)
        TabSettings(preferences.todayTab, viewModel::setTodayTab)
    }
}

/** S5-39: the one tab that isn't there by default. */
@Composable
internal fun TabSettings(today: Boolean, onToday: (Boolean) -> Unit, modifier: Modifier = Modifier) {
    Column(modifier) {
        SectionHeader(stringResource(R.string.settings_tabs))
        ListItem(
            content = { Text(stringResource(R.string.settings_today_tab)) },
            supportingContent = { Text(stringResource(R.string.settings_today_tab_summary)) },
            trailingContent = { Switch(checked = today, onCheckedChange = null) },
            modifier = Modifier.toggleable(value = today, role = Role.Switch, onValueChange = onToday),
        )
    }
}

/** Every change applies to the whole app at once, so the page is its own preview. */
@Composable
internal fun AppearancePage(
    appearance: Appearance,
    update: ((Appearance) -> Appearance) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val look = appearance.look
    val change = { f: (Look) -> Look -> update { it.copy(look = f(it.look)) } }
    Column(modifier.padding(bottom = 24.dp)) {
        SectionHeader(stringResource(R.string.settings_themes))
        ThemePicker(appearance, { picked -> change { picked } })
        SectionHeader(stringResource(R.string.settings_brightness))
        Choice(R.string.settings_theme, ThemeMode.entries, appearance.mode, { it.label() }) { mode ->
            update { it.copy(mode = mode) }
        }
        SwitchRow(stringResource(R.string.settings_pure_black), appearance.pureBlack) { on ->
            update { it.copy(pureBlack = on) }
        }
        SwitchRow(stringResource(R.string.settings_high_contrast), look.highContrast) { on ->
            change { it.copy(highContrast = on) }
        }
        SectionHeader(stringResource(R.string.settings_palette))
        PalettePicker(appearance, { p -> change { it.copy(palette = p) } })
        SectionHeader(stringResource(R.string.settings_own_colors))
        OwnColors(appearance) { role, color -> update { it.withColor(role, color, context.seeds(it)) } }
        Text(
            stringResource(R.string.settings_own_colors_note),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
        )
        SectionHeader(stringResource(R.string.settings_shape_and_type))
        Choice(R.string.settings_corners, Corners.entries, look.corners, { it.label() }) { v ->
            change { it.copy(corners = v) }
        }
        Choice(R.string.settings_lettering, Lettering.entries, look.lettering, { it.label() }) { v ->
            change { it.copy(lettering = v) }
        }
        Choice(R.string.settings_surfaces, Surfaces.entries, look.surfaces, { it.label() }) { v ->
            change { it.copy(surfaces = v) }
        }
        Choice(R.string.settings_ui_size, UiSize.entries, look.size, {
            it.label()
        }) { v -> change { it.copy(size = v) } }
        SwitchRow(stringResource(R.string.settings_hide_bar_on_scroll), appearance.hideBarOnScroll) { on ->
            update { it.copy(hideBarOnScroll = on) }
        }
    }
}

/** A row with the current choice; tapping offers the others. */
@Composable
private fun <T> Choice(@StringRes title: Int, choices: List<T>, now: T, label: (T) -> Int, onSelect: (T) -> Unit) {
    var open by rememberSaveable { mutableStateOf(false) }
    ListItem(
        content = { Text(stringResource(title)) },
        supportingContent = { Text(stringResource(label(now))) },
        modifier = Modifier.clickable { open = true },
    )
    if (open) {
        ChoiceDialog(stringResource(title), choices, now, {
            stringResource(label(it))
        }, onSelect, { open = false })
    }
}
