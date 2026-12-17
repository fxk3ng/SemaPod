/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.ui.search

import android.widget.Toast
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.semapod.R
import app.semapod.feature.transcript.LibrarySearchScreen
import java.util.Locale

/** One toggle chip per [SearchType]; scrolls sideways on narrow screens. */
@Composable
internal fun SearchTypeChips(types: Set<SearchType>, onToggle: (SearchType) -> Unit, more: @Composable () -> Unit) {
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        SearchType.entries.forEach { t ->
            FilterChip(
                selected = t in types,
                onClick = { onToggle(t) },
                label = { Text(stringResource(t.label)) },
            )
        }
        more()
    }
}

/**
 * The Search tab: your podcasts and episodes by title, transcripts, and the podcast directory.
 *
 * The field's text is local Compose state, not read back from the ViewModel: a text field fed through an
 * asynchronous flow drops or reorders characters when typing fast. Until the ViewModel's state catches up with
 * [text], the previous results stay visible as "searching". It starts from the ViewModel's query, so opening a
 * podcast from the results and coming back keeps the search.
 */
@Composable
fun SearchRoute(
    onPlay: (episodeId: Long, positionMs: Long) -> Unit,
    onPlayEpisode: (episodeId: Long) -> Unit,
    onOpenPodcast: (podcastId: Long) -> Unit,
    onOpenEpisode: (episodeId: Long) -> Unit,
    modifier: Modifier = Modifier,
    onPreview: (feedUrl: String) -> Unit = {},
    viewModel: SearchViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    var text by rememberSaveable { mutableStateOf(viewModel.currentQuery) }
    LaunchedEffect(viewModel) { viewModel.setQuery(text) } // a restored field after process death
    val transcripts = state.transcripts
    val shown = if (transcripts.query == text) {
        transcripts
    } else {
        transcripts.copy(query = text, searching = text.isNotBlank(), searched = false)
    }
    val context = LocalContext.current
    val failed = stringResource(R.string.search_subscribe_failed)
    val onSubscribe = DirectorySubscription(
        subscribe = { p ->
            viewModel.subscribe(p) { id ->
                if (id == null) Toast.makeText(context, failed, Toast.LENGTH_SHORT).show()
            }
        },
        unsubscribe = viewModel::unsubscribe,
        preview = { onPreview(it.feedUrl) },
    )
    LibrarySearchScreen(
        state = shown,
        onQueryChange = {
            text = it
            viewModel.setQuery(it)
        },
        onPlay = onPlay,
        modifier = modifier,
        hint = stringResource(R.string.search_field_hint),
        filters = {
            SearchTypeChips(state.types, viewModel::toggle) {
                if (SearchType.TRANSCRIPTS in state.types) {
                    SpokenByChip(state.people, state.spokenBy, viewModel::setSpokenBy)
                }
            }
        },
        transcriptsHeader = stringResource(R.string.search_section_transcripts),
        otherResults = !state.titles.isEmpty,
        before = {
            podcastHits(state.titles, onOpenPodcast)
            episodeHits(state.titles, onOpenEpisode, onPlayEpisode)
        },
        after = { directoryHits(state, onSubscribe, onOpenPodcast) },
        emptyContent = { Discover(state, onSubscribe, onOpenPodcast) },
    )
}

/** Top podcasts in the phone's country while the field is empty; a hint while the directory is off. */
@Composable
private fun Discover(state: SearchUiState, onSubscribe: DirectorySubscription, onOpenPodcast: (Long) -> Unit) {
    if (SearchType.DIRECTORY !in state.types) {
        Text(
            stringResource(R.string.search_discover_off),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(16.dp),
        )
        return
    }
    val country = state.country?.let {
        Locale.Builder().setRegion(it).build().displayCountry
    }?.takeIf { it.isNotBlank() }
    val header = if (country != null) {
        stringResource(R.string.search_top_in, country)
    } else {
        stringResource(R.string.search_top)
    }
    LazyColumn(Modifier.fillMaxSize()) {
        directoryHits(state, onSubscribe, onOpenPodcast, results = state.discover, header = header)
    }
}
