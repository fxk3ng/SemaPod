/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.ui.library

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.semapod.R
import app.semapod.player.library.PodcastHead
import app.semapod.sema.core.publisher.RecommendedPodcast
import app.semapod.ui.common.Artwork
import app.semapod.ui.rememberBrowser

/** What the publisher offers besides episodes: support (S5-56) and recommended podcasts (S5-57). */
@Composable
internal fun PodcastLinks(page: PodcastPage, onPreview: (String) -> Unit, modifier: Modifier = Modifier) {
    var showing by remember { mutableStateOf(false) }
    FlowRow(modifier, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        SupportPodcast(page.support)
        if (page.recommended.isNotEmpty()) {
            OutlinedButton(onClick = { showing = true }) {
                Text(stringResource(R.string.podcast_recommends_count, page.recommended.size))
            }
        }
    }
    if (showing) {
        RecommendedSheet(
            page.recommended,
            onPreview = {
                showing = false
                onPreview(it)
            },
            onDismiss = { showing = false },
        )
    }
}

/** The podcast's licence (`podcast:license`), below its episodes; a tap opens the text in the browser. */
@Composable
internal fun PodcastLicense(name: String, url: String?, modifier: Modifier = Modifier) {
    val open = rememberBrowser()
    TextButton(
        onClick = { url?.let(open) },
        enabled = url?.startsWith("http") == true,
        modifier = modifier,
        // Without a link it is a line to read, not a button that is off.
        colors = ButtonDefaults.textButtonColors(disabledContentColor = MaterialTheme.colorScheme.onSurfaceVariant),
    ) {
        Text(
            stringResource(R.string.podcast_license, name),
            style = MaterialTheme.typography.bodySmall,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** Titles and covers come from the feeds themselves, and only once the list is opened. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun RecommendedSheet(
    podcasts: List<RecommendedPodcast>,
    onPreview: (String) -> Unit,
    onDismiss: () -> Unit,
    viewModel: RecommendedViewModel = hiltViewModel(),
) {
    LaunchedEffect(podcasts) { viewModel.load(podcasts) }
    val heads by viewModel.heads.collectAsStateWithLifecycle()
    ModalBottomSheet(onDismissRequest = onDismiss) {
        RecommendedList(podcasts, heads, onPreview)
    }
}

@Composable
internal fun RecommendedList(
    podcasts: List<RecommendedPodcast>,
    heads: Map<String, PodcastHead>,
    onPreview: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    LazyColumn(modifier) {
        item {
            Text(
                stringResource(R.string.podcast_recommends),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            )
        }
        items(podcasts, key = { it.feedUrl }) { p ->
            val head = heads[p.feedUrl]
            ListItem(
                content = { Text(head?.title ?: p.title ?: p.feedUrl.substringAfter("://").substringBefore('/')) },
                supportingContent = head?.author?.let { a ->
                    { Text(a, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                },
                leadingContent = { Artwork(head?.imageUrl, 56.dp) },
                colors = ListItemDefaults.colors(containerColor = Color.Transparent), // the sheet's own
                modifier = Modifier.clickable { onPreview(p.feedUrl) },
            )
        }
    }
}
