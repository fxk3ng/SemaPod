/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.ui.library

import androidx.annotation.DrawableRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableFloatState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.semapod.R

// S5-15: the library has no title bar; the bottom bar already says where we are. List and grid get the actions and
// the category chips, the Journal its own masthead that shrinks into the top.

/**
 * Above list and grid (S5-34): the [actions] share the whole width, with the [categories] in a row of their own
 * below. Where there is room for both (a tablet, landscape), one row with the categories first.
 */
@Composable
internal fun LibraryBar(
    actions: List<@Composable (Modifier) -> Unit>,
    modifier: Modifier = Modifier,
    categories: (@Composable () -> Unit)? = null,
) {
    BoxWithConstraints(modifier.fillMaxWidth().windowInsetsPadding(TopAppBarDefaults.windowInsets)) {
        if (maxWidth >= ONE_ROW) {
            Row(Modifier.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) { categories?.invoke() }
                Row(Modifier.padding(horizontal = 16.dp), Arrangement.spacedBy(8.dp)) {
                    actions.forEach { it(Modifier.width(ACTION_WIDTH)) }
                }
            }
        } else {
            Column(Modifier.padding(vertical = 8.dp), Arrangement.spacedBy(8.dp)) {
                Row(Modifier.padding(horizontal = 16.dp), Arrangement.spacedBy(8.dp)) {
                    actions.forEach { it(Modifier.weight(1f)) }
                }
                categories?.invoke()
            }
        }
    }
}

/** Sort, view and "+" as labelled buttons for [LibraryBar]. */
internal fun libraryButtons(
    layout: LibraryLayout,
    onLayout: (LibraryLayout) -> Unit,
    onAddByUrl: () -> Unit,
    onOpenCatalog: () -> Unit,
): List<@Composable (Modifier) -> Unit> = listOf(
    { m ->
        SortMenu(layout, onLayout, m) { open ->
            val label = stringResource(R.string.library_sort)
            BarButton(R.drawable.ic_sort, label, label, open)
        }
    },
    { m ->
        ViewMenu(layout, onLayout, m) { open ->
            val now = stringResource(layout.view.label())
            BarButton(layout.view.icon(), now, stringResource(R.string.library_view) + ": " + now, open)
        }
    },
    { m ->
        AddMenu(onAddByUrl, onOpenCatalog, m) { open ->
            val label = stringResource(R.string.library_add_short)
            BarButton(R.drawable.ic_add, label, stringResource(R.string.library_add), open)
        }
    },
)

/** [description] is what TalkBack says instead of the short [label]. */
@Composable
private fun BarButton(@DrawableRes icon: Int, label: String, description: String, onClick: () -> Unit) {
    FilledTonalButton(
        onClick = onClick,
        contentPadding = PaddingValues(horizontal = 8.dp),
        // Not the tonal default: that is the colour of a selected category chip.
        colors = ButtonDefaults.filledTonalButtonColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            contentColor = MaterialTheme.colorScheme.onSurface,
        ),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Icon(painterResource(icon), contentDescription = null, Modifier.size(20.dp))
        Text(
            label,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(start = 8.dp).semantics { contentDescription = description },
        )
    }
}

/** "+": a feed by its address, or the catalog (the Search tab's directory and charts). */
@Composable
internal fun AddMenu(
    onAddByUrl: () -> Unit,
    onOpenCatalog: () -> Unit,
    modifier: Modifier = Modifier,
    button: @Composable (open: () -> Unit) -> Unit = { open ->
        IconButton(open) { Icon(painterResource(R.drawable.ic_add), stringResource(R.string.library_add)) }
    },
) {
    var open by remember { mutableStateOf(false) }
    Box(modifier) {
        button { open = true }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            DropdownMenuItem(
                text = { Text(stringResource(R.string.library_add_url)) },
                leadingIcon = { Icon(painterResource(R.drawable.ic_add), contentDescription = null) },
                onClick = {
                    open = false
                    onAddByUrl()
                },
            )
            DropdownMenuItem(
                text = { Text(stringResource(R.string.library_add_catalog)) },
                leadingIcon = { Icon(painterResource(R.drawable.ic_search), contentDescription = null) },
                onClick = {
                    open = false
                    onOpenCatalog()
                },
            )
        }
    }
}

/**
 * A header that shrinks by up to [rangePx] while the list under it scrolls down, and grows back only once the
 * list is at its top (like an exit-until-collapsed app bar). [offset] runs from 0 (open) to -[rangePx]; it is the
 * caller's so it can be saved.
 */
@Stable
internal class Collapse(private val offset: MutableFloatState, private val rangePx: Float) {
    /** 0 open … 1 shrunk. */
    val fraction: Float get() = if (rangePx > 0f) (-offset.floatValue / rangePx).coerceIn(0f, 1f) else 0f

    val connection = object : NestedScrollConnection {
        override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset =
            if (available.y < 0f) take(available.y) else Offset.Zero

        override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset =
            if (available.y > 0f) take(available.y) else Offset.Zero
    }

    private fun take(dy: Float): Offset {
        val before = offset.floatValue.coerceIn(-rangePx, 0f)
        val after = (before + dy).coerceIn(-rangePx, 0f)
        offset.floatValue = after
        return Offset(0f, after - before)
    }
}

/** From here categories and actions fit beside each other. */
private val ONE_ROW = 720.dp
private val ACTION_WIDTH = 128.dp
