/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.ui.preview

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.fromHtml
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.semapod.R
import app.semapod.player.feed.Feed
import app.semapod.player.feed.FeedEpisode
import app.semapod.player.library.supportLinks
import app.semapod.ui.library.PodcastHeader
import app.semapod.ui.library.SupportPodcast
import app.semapod.ui.library.formatDuration
import java.text.DateFormat
import java.util.Date

/** S5-52: a podcast that isn't in the library, read from its feed: what it is about and its episodes. */
@Composable
fun PodcastPreviewRoute(
    feedUrl: String,
    onOpenPodcast: (Long) -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: PodcastPreviewViewModel = hiltViewModel(),
) {
    LaunchedEffect(feedUrl) { viewModel.open(feedUrl) }
    val state by viewModel.state.collectAsStateWithLifecycle()
    val open by rememberUpdatedState(onOpenPodcast)
    LaunchedEffect(state) { (state as? PreviewState.InLibrary)?.let { open(it.podcastId) } }
    PodcastPreviewScreen(state, viewModel::subscribe, viewModel::load, onBack, modifier)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PodcastPreviewScreen(
    state: PreviewState,
    onSubscribe: () -> Unit,
    onRetry: () -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Scaffold(
        modifier = modifier,
        topBar = {
            TopAppBar(
                title = {
                    val title = (state as? PreviewState.Shown)?.feed?.title.orEmpty()
                    Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(painterResource(R.drawable.ic_arrow_back), stringResource(R.string.action_back))
                    }
                },
            )
        },
    ) { padding ->
        val inside = Modifier.padding(padding).fillMaxSize()
        when (state) {
            is PreviewState.Shown -> LazyColumn(inside, contentPadding = PaddingValues(bottom = 24.dp)) {
                podcast(state, onSubscribe)
            }

            is PreviewState.Failed -> Box(inside, contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(stringResource(if (state.offline) R.string.preview_offline else R.string.preview_failed))
                    TextButton(onClick = onRetry) { Text(stringResource(R.string.preview_retry)) }
                }
            }

            else -> Box(inside, contentAlignment = Alignment.Center) { CircularProgressIndicator() }
        }
    }
}

private fun LazyListScope.podcast(state: PreviewState.Shown, onSubscribe: () -> Unit) {
    val feed = state.feed
    item(key = "header") {
        PodcastHeader(feed.title.orEmpty(), feed.author ?: feed.ownerName, feed.imageUrl, feed.description)
    }
    item(key = "subscribe") {
        Column(Modifier.padding(horizontal = 16.dp).padding(bottom = 16.dp)) {
            Button(onClick = onSubscribe, enabled = !state.subscribing, modifier = Modifier.fillMaxWidth()) {
                if (state.subscribing) {
                    CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                } else {
                    Text(stringResource(R.string.search_subscribe))
                }
            }
            if (state.subscribeFailed) {
                Text(
                    stringResource(R.string.search_subscribe_failed),
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(top = 8.dp),
                )
            }
            SupportPodcast(remember(feed) { feed.supportLinks() }, Modifier.padding(top = 8.dp))
            val n = feed.episodes.size
            Text(
                pluralStringResource(R.plurals.library_episode_count, n, n),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.padding(top = 16.dp),
            )
        }
    }
    itemsIndexed(newestFirst(feed), key = { i, e -> "$i:${e.stableId}" }) { _, e -> PreviewEpisode(e) }
}

/** Feeds usually are in this order, but not all. */
internal fun newestFirst(feed: Feed): List<FeedEpisode> =
    feed.episodes.sortedByDescending { it.pubDateEpochMs ?: Long.MIN_VALUE }.take(MAX_EPISODES)

/** One episode; a tap unfolds its notes. */
@Composable
private fun PreviewEpisode(e: FeedEpisode) {
    var open by rememberSaveable { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().clickable { open = !open }.padding(horizontal = 16.dp).padding(top = 12.dp)) {
        val date = e.pubDateEpochMs?.let { DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(it)) }
        Text(
            listOfNotNull(date, e.durationSeconds?.let(::formatDuration)).joinToString(" · "),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(e.title.orEmpty(), style = MaterialTheme.typography.titleMedium)
        val notes = (if (open) e.contentHtml else null) ?: e.summary
        notes?.let {
            Text(
                remember(it) { AnnotatedString.fromHtml(it) },
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = if (open) Int.MAX_VALUE else FOLDED_LINES,
                overflow = TextOverflow.Ellipsis,
            )
        }
        HorizontalDivider(Modifier.padding(top = 12.dp))
    }
}

private const val FOLDED_LINES = 2

/** Enough to know the show; a feed can have thousands. */
private const val MAX_EPISODES = 100
