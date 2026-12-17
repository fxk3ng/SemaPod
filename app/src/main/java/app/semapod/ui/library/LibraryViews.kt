/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.ui.library

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.semapod.R
import app.semapod.sema.data.library.PodcastWithCount
import app.semapod.ui.common.Artwork
import app.semapod.ui.common.ArtworkFill
import app.semapod.ui.common.relativeDay
import java.time.ZoneId

/** Sort menu (not for the Journal, which is by date) and the list / grid / journal choice, as icons. */
@Composable
fun LibraryActions(layout: LibraryLayout, onLayout: (LibraryLayout) -> Unit, modifier: Modifier = Modifier) {
    Row(modifier) {
        if (layout.view != LibraryView.JOURNAL) {
            SortMenu(layout, onLayout) { open ->
                IconButton(open) { Icon(painterResource(R.drawable.ic_sort), stringResource(R.string.library_sort)) }
            }
        }
        ViewMenu(layout, onLayout) { open ->
            IconButton(open) { Icon(painterResource(layout.view.icon()), stringResource(R.string.library_view)) }
        }
    }
}

/** The sort orders under [button], which gets the action that opens them. */
@Composable
internal fun SortMenu(
    layout: LibraryLayout,
    onLayout: (LibraryLayout) -> Unit,
    modifier: Modifier = Modifier,
    button: @Composable (open: () -> Unit) -> Unit,
) {
    var sorting by remember { mutableStateOf(false) }
    Box(modifier) {
        button { sorting = true }
        DropdownMenu(expanded = sorting, onDismissRequest = { sorting = false }) {
            LibrarySort.entries.forEach { sort ->
                DropdownMenuItem(
                    text = { Text(stringResource(sort.label())) },
                    leadingIcon = { RadioButton(selected = sort == layout.sort, onClick = null) },
                    onClick = {
                        sorting = false
                        onLayout(layout.copy(sort = sort))
                    },
                )
            }
        }
    }
}

/** List, grid or journal under [button], which gets the action that opens the choice. */
@Composable
internal fun ViewMenu(
    layout: LibraryLayout,
    onLayout: (LibraryLayout) -> Unit,
    modifier: Modifier = Modifier,
    button: @Composable (open: () -> Unit) -> Unit,
) {
    var viewing by remember { mutableStateOf(false) }
    Box(modifier) {
        button { viewing = true }
        DropdownMenu(expanded = viewing, onDismissRequest = { viewing = false }) {
            LibraryView.entries.forEach { view ->
                DropdownMenuItem(
                    text = { Text(stringResource(view.label())) },
                    leadingIcon = { Icon(painterResource(view.icon()), contentDescription = null) },
                    trailingIcon = { RadioButton(selected = view == layout.view, onClick = null) },
                    onClick = {
                        viewing = false
                        onLayout(layout.copy(view = view))
                    },
                )
            }
        }
    }
}

internal fun LibraryView.icon() = VIEW_ICONS.getValue(this)

internal fun LibraryView.label() = VIEW_LABELS.getValue(this)

private val VIEW_ICONS = mapOf(
    LibraryView.LIST to R.drawable.ic_list,
    LibraryView.GRID to R.drawable.ic_grid,
    LibraryView.JOURNAL to R.drawable.ic_journal,
)
private val VIEW_LABELS = mapOf(
    LibraryView.LIST to R.string.library_view_list,
    LibraryView.GRID to R.string.library_view_grid,
    LibraryView.JOURNAL to R.string.library_view_journal,
)

private fun LibrarySort.label() = when (this) {
    LibrarySort.NEWEST_EPISODE -> R.string.library_sort_newest
    LibrarySort.NAME -> R.string.library_sort_name
}

/** With [byRecency] (sorted by newest episode), headed by when the shows last released: Today, Yesterday, … */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun SubscriptionList(
    subscriptions: List<PodcastWithCount>,
    actions: PodcastItemActions,
    modifier: Modifier = Modifier,
    byRecency: Boolean = false,
    header: (@Composable () -> Unit)? = null,
) {
    val sections = remember(subscriptions, byRecency) {
        if (byRecency) {
            Recencies.sections(subscriptions, System.currentTimeMillis(), ZoneId.systemDefault())
        } else {
            listOf(null to subscriptions)
        }
    }
    LazyColumn(modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = LIST_END)) {
        header?.let { item(key = "header") { it() } }
        sections.forEach { (recency, podcasts) ->
            recency?.let { r ->
                stickyHeader(key = "r$r") {
                    Text(
                        stringResource(RECENCY_LABELS.getValue(r)),
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface)
                            .padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 4.dp),
                    )
                }
            }
            items(podcasts, key = { it.id }) { podcast ->
                var menu by remember { mutableStateOf(false) }
                SubscriptionRow(podcast, onClick = { actions.open(podcast.id) }, onLongClick = { menu = true })
                PodcastItemMenu(podcast, actions, menu) { menu = false }
            }
        }
    }
}

private val RECENCY_LABELS = mapOf(
    Recency.TODAY to R.string.date_today,
    Recency.YESTERDAY to R.string.date_yesterday,
    Recency.THIS_WEEK to R.string.recency_this_week,
    Recency.THIS_MONTH to R.string.recency_this_month,
    Recency.EARLIER to R.string.recency_earlier,
    Recency.NONE to R.string.recency_none,
)

@Composable
fun SubscriptionGrid(
    subscriptions: List<PodcastWithCount>,
    actions: PodcastItemActions,
    cellDp: Int,
    onCellDp: (Int) -> Unit,
    modifier: Modifier = Modifier,
    header: (@Composable () -> Unit)? = null,
) {
    // S1-20: pinch to choose the tile size; stored when the fingers lift.
    var cell by remember(cellDp) { mutableFloatStateOf(cellDp.toFloat()) }
    LazyVerticalGrid(
        columns = GridCells.Adaptive(cell.dp),
        contentPadding = PaddingValues(start = 12.dp, top = 12.dp, end = 12.dp, bottom = LIST_END),
        modifier = modifier.fillMaxSize().pinchToZoom(
            onZoom = { cell = LibraryLayout.zoomCell(cell, it) },
            onEnd = { onCellDp(cell.toInt()) },
        ),
    ) {
        header?.let { item(key = "header", span = { GridItemSpan(maxLineSpan) }) { it() } }
        items(subscriptions, key = { it.id }) { podcast ->
            var menu by remember { mutableStateOf(false) }
            PodcastItemMenu(podcast, actions, menu) { menu = false }
            Column(
                Modifier.combinedClickable(onLongClick = { menu = true }) { actions.open(podcast.id) }.padding(4.dp),
            ) {
                ArtworkFill(podcast.imageUrl)
                Text(
                    podcast.title ?: podcast.feedUrl,
                    style = MaterialTheme.typography.labelLarge,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 6.dp),
                )
                val (status, color) = status(podcast)
                Text(
                    status,
                    style = MaterialTheme.typography.labelSmall,
                    color = color,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun SubscriptionRow(
    podcast: PodcastWithCount,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val (status, color) = status(podcast)
    ListItem(
        content = {
            Text(
                podcast.title ?: podcast.feedUrl,
                style = MaterialTheme.typography.titleMedium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        },
        leadingContent = { Artwork(podcast.imageUrl, 56.dp) },
        overlineContent = podcast.author?.let { author ->
            { Text(author, maxLines = 1, overflow = TextOverflow.Ellipsis) }
        },
        supportingContent = { Text(status, color = color, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        modifier = modifier.combinedClickable(onLongClick = onLongClick, onClick = onClick),
    )
}

/** When the latest episode came out (S1-21), or why the feed has none; error colour when the last refresh failed. */
@Composable
private fun status(podcast: PodcastWithCount): Pair<String, Color> {
    val text = when {
        podcast.gone -> stringResource(R.string.library_gone)

        podcast.lastError != null -> stringResource(R.string.library_error, podcast.lastError.orEmpty())

        podcast.lastSuccessMs == null -> stringResource(R.string.library_not_fetched)

        podcast.newestEpisodeMs != null ->
            stringResource(R.string.library_latest, relativeDay(podcast.newestEpisodeMs ?: 0))

        else -> pluralStringResource(R.plurals.library_episode_count, podcast.episodeCount, podcast.episodeCount)
    }
    val failed = podcast.lastError != null || podcast.gone
    return text to if (failed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant
}

/** Room under the last row (the bars below are outside the list already). */
internal val LIST_END = 16.dp
