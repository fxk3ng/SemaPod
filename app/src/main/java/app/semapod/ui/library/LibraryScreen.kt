/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.ui.library

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.semapod.R
import app.semapod.sema.data.library.EpisodeListRow
import app.semapod.sema.data.library.PodcastWithCount
import app.semapod.ui.episodes.EpisodesViewModel
import app.semapod.ui.theme.SemaPodTheme

@Composable
fun LibraryRoute(
    onOpenPodcast: (Long) -> Unit,
    onOpenEpisode: (Long) -> Unit,
    modifier: Modifier = Modifier,
    playing: Long? = null,
    onResume: (Long) -> Unit = {},
    onOpenCatalog: () -> Unit = {},
    viewModel: LibraryViewModel = hiltViewModel(),
    episodes: EpisodesViewModel = hiltViewModel(),
    journalViewModel: JournalViewModel = hiltViewModel(),
) {
    val journal by journalViewModel.page.collectAsStateWithLifecycle()
    val subscriptions by viewModel.subscriptions.collectAsStateWithLifecycle()
    val layout by viewModel.layout.collectAsStateWithLifecycle()
    val refreshing by viewModel.refreshing.collectAsStateWithLifecycle()
    val busy by viewModel.busy.collectAsStateWithLifecycle()
    val inProgress by viewModel.inProgress.collectAsStateWithLifecycle()
    val resume = remember(inProgress, playing) { ContinueListening.pick(inProgress, playing) }
    val snackbar = remember { SnackbarHostState() }
    val resources = LocalResources.current
    LaunchedEffect(viewModel) {
        viewModel.messages.collect { snackbar.showSnackbar(it.text(resources)) }
    }
    LibraryScreen(
        subscriptions = subscriptions,
        layout = layout,
        onLayout = viewModel::setLayout,
        refreshing = refreshing,
        busy = busy,
        snackbar = snackbar,
        onRefresh = viewModel::refreshAll,
        onSubscribe = viewModel::subscribe,
        itemActions = PodcastItemActions(
            open = onOpenPodcast,
            markAllPlayed = episodes::markAllPlayed,
            unsubscribe = viewModel::unsubscribe,
        ),
        modifier = modifier,
        journal = journal,
        onOpenEpisode = onOpenEpisode,
        resume = resume,
        onResume = onResume,
        onOpenCatalog = onOpenCatalog,
    )
}

@Composable
fun LibraryScreen(
    subscriptions: List<PodcastWithCount>,
    layout: LibraryLayout,
    onLayout: (LibraryLayout) -> Unit,
    refreshing: Boolean,
    busy: Boolean,
    snackbar: SnackbarHostState,
    onRefresh: () -> Unit,
    onSubscribe: (url: String, onDone: (Boolean) -> Unit) -> Unit,
    itemActions: PodcastItemActions,
    modifier: Modifier = Modifier,
    journal: JournalPage = JournalPage(),
    onOpenEpisode: (Long) -> Unit = {},
    resume: List<EpisodeListRow> = emptyList(),
    onResume: (Long) -> Unit = {},
    onOpenCatalog: () -> Unit = {},
) {
    var adding by rememberSaveable { mutableStateOf(false) }
    // S5-15: no title (the bottom bar names the tab); the Journal brings its own masthead with the actions.
    val journalShown = layout.view == LibraryView.JOURNAL && subscriptions.isNotEmpty()
    val journalActions: @Composable () -> Unit = {
        Row {
            LibraryActions(layout, onLayout)
            AddMenu(onAddByUrl = { adding = true }, onOpenCatalog = onOpenCatalog)
        }
    }
    val categories = remember(subscriptions) { subscriptions.categories() }
    val category = layout.category?.takeIf { it in categories }
    Scaffold(
        modifier = modifier,
        topBar = {
            if (!journalShown) {
                LibraryBar(
                    actions = libraryButtons(layout, onLayout, { adding = true }, onOpenCatalog),
                    categories = if (categories.size > 1) {
                        { CategoryChips(categories, category, { onLayout(layout.copy(category = it)) }) }
                    } else {
                        null
                    },
                )
            }
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        PullToRefreshBox(
            isRefreshing = refreshing,
            onRefresh = onRefresh,
            modifier = Modifier.padding(padding).fillMaxSize(),
        ) {
            if (subscriptions.isEmpty()) {
                EmptyLibrary()
            } else {
                val continueRow: @Composable () -> Unit = { ContinueListeningRow(resume, onResume, onOpenEpisode) }
                val shown = remember(subscriptions, category) { subscriptions.inCategory(category) }
                Shows(shown, layout, onLayout, itemActions, journal, onOpenEpisode, continueRow, journalActions)
            }
        }
    }
    if (adding) {
        AddPodcastDialog(
            busy = busy,
            onDismiss = { adding = false },
            onSubscribe = { url -> onSubscribe(url) { ok -> if (ok) adding = false } },
        )
    }
}

/** The chosen view of the (category's) [shown] podcasts, or the Journal with [actions] in its masthead. */
@Composable
private fun Shows(
    shown: List<PodcastWithCount>,
    layout: LibraryLayout,
    onLayout: (LibraryLayout) -> Unit,
    itemActions: PodcastItemActions,
    journal: JournalPage,
    onOpenEpisode: (Long) -> Unit,
    continueRow: @Composable () -> Unit,
    actions: @Composable () -> Unit,
) {
    when (layout.view) {
        LibraryView.JOURNAL ->
            JournalView(journal, layout, onLayout, onOpenEpisode, header = continueRow, actions = actions)

        LibraryView.GRID -> SubscriptionGrid(
            shown,
            itemActions,
            layout.gridCellDp,
            { onLayout(layout.copy(gridCellDp = it)) },
            header = continueRow,
        )

        LibraryView.LIST -> SubscriptionList(
            shown,
            itemActions,
            byRecency = layout.sort == LibrarySort.NEWEST_EPISODE,
            header = continueRow,
        )
    }
}

@Composable
private fun EmptyLibrary(modifier: Modifier = Modifier) {
    // Scrollable so pull-to-refresh still works on an empty list.
    LazyColumn(modifier.fillMaxSize()) {
        item {
            Box(Modifier.fillParentMaxSize().padding(32.dp), contentAlignment = Alignment.Center) {
                Text(stringResource(R.string.library_empty), style = MaterialTheme.typography.bodyLarge)
            }
        }
    }
}

@Composable
private fun AddPodcastDialog(
    busy: Boolean,
    onDismiss: () -> Unit,
    onSubscribe: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    var url by rememberSaveable { mutableStateOf("") }
    AlertDialog(
        modifier = modifier,
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.library_add_title)) },
        text = {
            Column {
                OutlinedTextField(
                    value = url,
                    onValueChange = { url = it },
                    label = { Text(stringResource(R.string.library_add_hint)) },
                    singleLine = true,
                    enabled = !busy,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                    modifier = Modifier.fillMaxWidth(),
                )
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 12.dp))
            }
        },
        confirmButton = {
            TextButton(onClick = { onSubscribe(url) }, enabled = url.isNotBlank() && !busy) {
                Text(stringResource(R.string.library_add_confirm))
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
}

private fun LibraryMessage.text(res: android.content.res.Resources): String = when (this) {
    is LibraryMessage.Subscribed -> res.getString(
        R.string.msg_subscribed,
        title ?: res.getString(R.string.untitled_podcast),
    )

    LibraryMessage.AlreadySubscribed -> res.getString(R.string.msg_already_subscribed)

    LibraryMessage.InvalidUrl -> res.getString(R.string.msg_invalid_url)

    is LibraryMessage.SubscribeFailed -> res.getString(R.string.msg_subscribe_failed, reason)

    is LibraryMessage.Refreshed -> {
        val new = res.getQuantityString(R.plurals.msg_refreshed, newEpisodes, newEpisodes)
        if (failed == 0) new else res.getQuantityString(R.plurals.msg_refresh_failures, failed, new, failed)
    }
}

@Suppress("MagicNumber") // sample data
@Preview(showBackground = true)
@Composable
private fun LibraryScreenPreview() {
    SemaPodTheme {
        LibraryScreen(
            subscriptions = listOf(
                PodcastWithCount(1, "https://e.org/a", "Ridge Talk", "Anna Example", null, 1, null, false, 42, null),
                PodcastWithCount(2, "https://e.org/b", "Valley Voices", null, null, null, null, false, 0, null),
                PodcastWithCount(3, "https://e.org/c", "Old Show", null, null, 1, "HTTP 503", false, 7, null),
            ),
            layout = LibraryLayout(),
            onLayout = {},
            refreshing = false,
            busy = false,
            snackbar = remember { SnackbarHostState() },
            onRefresh = {},
            onSubscribe = { _, _ -> },
            itemActions = PodcastItemActions(),
        )
    }
}
