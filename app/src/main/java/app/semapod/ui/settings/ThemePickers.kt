/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.ui.settings

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.semapod.ui.theme.AppTheme
import app.semapod.ui.theme.Appearance
import app.semapod.ui.theme.Look
import app.semapod.ui.theme.Palette
import app.semapod.ui.theme.SeedRole
import app.semapod.ui.theme.Seeds
import app.semapod.ui.theme.SemaPodTheme
import app.semapod.ui.theme.UiSize
import app.semapod.ui.theme.seeds

/** S5-32: complete themes, each drawn in its own colours, shapes and letters. */
@Composable
internal fun ThemePicker(appearance: Appearance, onPick: (Look) -> Unit, modifier: Modifier = Modifier) {
    val dark = MaterialTheme.colorScheme.background.luminance() < DARK_BELOW
    val chosen = AppTheme.of(appearance.look)
    val list = rememberLazyListState(initialFirstVisibleItemIndex = chosen?.ordinal ?: 0)
    LazyRow(
        state = list,
        contentPadding = PaddingValues(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        modifier = modifier.testTag("themes"),
    ) {
        items(AppTheme.entries) { theme ->
            // At normal size: the theme's own size would add to the one in force.
            SemaPodTheme(dark, appearance.copy(look = theme.look.copy(size = UiSize.NORMAL))) {
                ThemeCard(stringResource(theme.label()), theme == chosen) { onPick(theme.look) }
            }
        }
    }
}

@Composable
private fun ThemeCard(name: String, selected: Boolean, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Surface(
        color = colors.surface,
        shape = MaterialTheme.shapes.large,
        border = if (selected) BorderStroke(3.dp, colors.primary) else BorderStroke(1.dp, colors.outlineVariant),
        modifier = Modifier.width(148.dp).clip(MaterialTheme.shapes.large)
            .selectable(selected, role = Role.RadioButton, onClick = onClick),
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Surface(color = colors.surfaceContainerHigh, shape = MaterialTheme.shapes.medium) {
                Row(Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(32.dp).background(colors.tertiary, MaterialTheme.shapes.small))
                    Column(Modifier.padding(start = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Box(Modifier.size(56.dp, 6.dp).background(colors.onSurface, MaterialTheme.shapes.small))
                        Box(Modifier.size(38.dp, 6.dp).background(colors.onSurfaceVariant, MaterialTheme.shapes.small))
                    }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Box(Modifier.size(52.dp, 24.dp).background(colors.primary, CircleShape))
                Box(Modifier.size(40.dp, 24.dp).background(colors.secondaryContainer, MaterialTheme.shapes.small))
            }
        }
    }
}

/** The palettes as discs: the main colour on the left, the second and the accent on the right. */
@Composable
internal fun PalettePicker(appearance: Appearance, onPick: (Palette) -> Unit, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    FlowRow(modifier.fillMaxWidth().padding(horizontal = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Palette.entries.forEach { p ->
            val selected = p == appearance.look.palette
            val seeds = context.seeds(appearance.copy(look = Look(p)))
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier.width(76.dp).clip(MaterialTheme.shapes.medium)
                    .selectable(selected, role = Role.RadioButton) { onPick(p) }.padding(vertical = 6.dp),
            ) {
                Disc(seeds, selected)
                Text(
                    stringResource(p.label()),
                    style = MaterialTheme.typography.labelMedium,
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
        }
    }
}

@Composable
private fun Disc(seeds: Seeds, selected: Boolean) {
    val ring = if (selected) MaterialTheme.colorScheme.primary else Color.Transparent
    Canvas(Modifier.size(52.dp).border(3.dp, ring, CircleShape).padding(6.dp)) {
        drawArc(seeds.main, startAngle = 90f, sweepAngle = 180f, useCenter = true)
        drawArc(seeds.second, startAngle = 270f, sweepAngle = 90f, useCenter = true)
        drawArc(seeds.accent, startAngle = 0f, sweepAngle = 90f, useCenter = true)
    }
}

/** Each colour by itself; changing one makes the palette in use the listener's own. */
@Composable
internal fun OwnColors(appearance: Appearance, onChange: (SeedRole, Color) -> Unit) {
    val seeds = LocalContext.current.seeds(appearance)
    var editing by rememberSaveable { mutableStateOf<SeedRole?>(null) }
    SeedRole.entries.forEach { role ->
        ListItem(
            content = { Text(stringResource(role.label())) },
            supportingContent = { Text(stringResource(role.detail())) },
            trailingContent = {
                Box(
                    Modifier.size(36.dp).background(seeds[role], CircleShape)
                        .border(1.dp, MaterialTheme.colorScheme.outline, CircleShape),
                )
            },
            modifier = Modifier.clickable { editing = role }.testTag("color_$role"),
        )
    }
    editing?.let { role ->
        ColorDialog(stringResource(role.label()), seeds[role], { onChange(role, it) }) { editing = null }
    }
}

private const val DARK_BELOW = 0.5f
