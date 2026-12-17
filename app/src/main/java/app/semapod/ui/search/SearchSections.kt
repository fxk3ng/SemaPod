/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.ui.search

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.semapod.R
import app.semapod.feature.transcript.SectionHeader
import app.semapod.player.discovery.IndexPodcast
import app.semapod.player.discovery.PodcastIndexException
import app.semapod.player.feed.opml.OpmlParser
import app.semapod.sema.data.library.EpisodeTitleRow
import app.semapod.ui.common.Artwork
import java.text.DateFormat
import java.util.Date

private val ART = 48.dp

/** Subscriptions whose title or author matches; tap opens the podcast. */
fun LazyListScope.podcastHits(hits: TitleHits, onOpenPodcast: (Long) -> Unit) {
    if (hits.podcasts.isEmpty()) return
    item(key = "podcasts-header") { SectionHeader(stringResource(R.string.search_section_podcasts)) }
    items(hits.podcasts, key = { "podcast:${it.id}" }) { p ->
        ListItem(
            content = { Text(p.title ?: p.feedUrl, maxLines = 2, overflow = TextOverflow.Ellipsis) },
            overlineContent = p.author?.let { a -> { Text(a, maxLines = 1) } },
            supportingContent = {
                Text(pluralStringResource(R.plurals.library_episode_count, p.episodeCount, p.episodeCount))
            },
            leadingContent = { Artwork(p.imageUrl, ART) },
            modifier = Modifier.clickable { onOpenPodcast(p.id) },
        )
    }
}

/** Episodes whose title matches; tap opens the episode page, the play button plays the episode. */
fun LazyListScope.episodeHits(hits: TitleHits, onOpenEpisode: (Long) -> Unit, onPlayEpisode: (Long) -> Unit) {
    if (hits.episodes.isEmpty()) return
    item(key = "episodes-header") { SectionHeader(stringResource(R.string.search_section_episodes)) }
    items(hits.episodes, key = { "episode:${it.episodeId}" }) { e -> EpisodeHit(e, onOpenEpisode, onPlayEpisode) }
}

@Composable
private fun EpisodeHit(e: EpisodeTitleRow, onOpenEpisode: (Long) -> Unit, onPlayEpisode: (Long) -> Unit) {
    ListItem(
        content = { Text(e.title, maxLines = 2, overflow = TextOverflow.Ellipsis) },
        overlineContent = e.podcastTitle?.let { t -> { Text(t, maxLines = 1) } },
        supportingContent = e.pubDateMs?.let { ms ->
            { Text(DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(ms))) }
        },
        leadingContent = { Artwork(e.imageUrl, ART) },
        trailingContent = {
            IconButton(onClick = { onPlayEpisode(e.episodeId) }) {
                Icon(painterResource(R.drawable.ic_play), stringResource(R.string.player_play))
            }
        },
        modifier = Modifier.clickable { onOpenEpisode(e.episodeId) },
    )
}

/**
 * Directory results with Subscribe, or Unsubscribe for podcasts already in the library (S5-15); a tap on the row
 * opens the podcast, also before subscribing (S5-52). They are the search's directory part, or (with [results] and
 * [header]) the top-podcasts list while the field is empty.
 */
fun LazyListScope.directoryHits(
    state: SearchUiState,
    subscription: DirectorySubscription,
    onOpenPodcast: (Long) -> Unit,
    results: DirectoryResults = state.directory,
    header: String? = null,
) {
    val dir = results
    if (dir == DirectoryResults.Idle) return
    val prefix = if (header == null) "directory" else "top"
    item(key = "$prefix-header") { SectionHeader(header ?: stringResource(R.string.search_section_directory)) }
    when (dir) {
        is DirectoryResults.Found -> if (dir.podcasts.isEmpty()) {
            item(key = "$prefix-none") { Note(stringResource(R.string.search_directory_none)) }
        } else {
            items(dir.podcasts, key = { "$prefix:${it.feedUrl}" }) { p ->
                val subscribedId = state.subscribed[OpmlParser.normaliseFeedUrl(p.feedUrl) ?: p.feedUrl]
                DirectoryHit(p, subscribedId, p.feedUrl in state.subscribing, subscription, onOpenPodcast)
            }
        }

        DirectoryResults.Loading -> item(key = "$prefix-loading") {
            Box(Modifier.padding(16.dp)) { CircularProgressIndicator(Modifier.size(24.dp)) }
        }

        is DirectoryResults.Failed -> item(key = "$prefix-failed") { Note(stringResource(dir.message())) }

        DirectoryResults.Idle -> Unit
    }
}

/** Subscribing to a directory result, and ending a subscription by the podcast's id. */
class DirectorySubscription(
    val subscribe: (IndexPodcast) -> Unit,
    val unsubscribe: (Long) -> Unit,
    /** S5-52: the podcast's page before subscribing. */
    val preview: (IndexPodcast) -> Unit = {},
)

@Composable
private fun DirectoryHit(
    p: IndexPodcast,
    subscribedId: Long?,
    busy: Boolean,
    subscription: DirectorySubscription,
    onOpenPodcast: (Long) -> Unit,
) {
    var confirming by remember { mutableStateOf(false) }
    val open = { if (subscribedId != null) onOpenPodcast(subscribedId) else subscription.preview(p) }
    ListItem(
        content = { Text(p.title, maxLines = 2, overflow = TextOverflow.Ellipsis) },
        overlineContent = p.author?.let { a -> { Text(a, maxLines = 1) } },
        supportingContent = p.episodeCount?.let { n ->
            { Text(pluralStringResource(R.plurals.library_episode_count, n, n)) }
        },
        leadingContent = { Artwork(p.artworkUrl, ART) },
        trailingContent = {
            when {
                subscribedId != null -> OutlinedButton(onClick = { confirming = true }) {
                    Text(stringResource(R.string.library_item_unsubscribe))
                }

                busy -> CircularProgressIndicator(Modifier.size(24.dp))

                else -> FilledTonalButton(onClick = {
                    subscription.subscribe(p)
                }) { Text(stringResource(R.string.search_subscribe)) }
            }
        },
        modifier = Modifier.clickable(onClick = open),
    )
    if (confirming && subscribedId != null) {
        UnsubscribeDialog(p.title, { subscription.unsubscribe(subscribedId) }) { confirming = false }
    }
}

/** Ending a subscription deletes its downloads: asked first, as in the library. */
@Composable
private fun UnsubscribeDialog(title: String, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.library_item_unsubscribe)) },
        text = { Text(stringResource(R.string.library_item_unsubscribe_confirm, title)) },
        confirmButton = {
            TextButton(
                onClick = {
                    onDismiss()
                    onConfirm()
                },
            ) { Text(stringResource(R.string.library_item_unsubscribe)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
}

@Composable
private fun Note(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
    )
}

private fun DirectoryResults.Failed.message() = when (kind) {
    PodcastIndexException.Kind.NETWORK -> R.string.search_directory_offline
    PodcastIndexException.Kind.AUTH -> R.string.search_directory_auth
    PodcastIndexException.Kind.RATE_LIMITED -> R.string.search_directory_busy
    else -> R.string.search_directory_failed
}
