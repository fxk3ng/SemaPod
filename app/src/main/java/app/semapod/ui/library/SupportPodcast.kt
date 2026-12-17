/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.ui.library

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.semapod.R
import app.semapod.sema.core.publisher.SupportLink
import app.semapod.ui.rememberBrowser

/**
 * S5-56: "Support this podcast". Opens the publisher's page in the browser, only when tapped; with several pages, a
 * menu asks which one. Nothing for a podcast that names none.
 */
@Composable
internal fun SupportPodcast(links: List<SupportLink>, modifier: Modifier = Modifier) {
    if (links.isEmpty()) return
    val open = rememberBrowser()
    var choosing by remember { mutableStateOf(false) }
    Box(modifier) {
        OutlinedButton(onClick = { links.singleOrNull()?.let { open(it.url) } ?: run { choosing = true } }) {
            Icon(painterResource(R.drawable.ic_favorite), contentDescription = null, Modifier.size(18.dp))
            Text(stringResource(R.string.podcast_support), Modifier.padding(start = 8.dp))
        }
        DropdownMenu(expanded = choosing, onDismissRequest = { choosing = false }) {
            links.forEach { link ->
                DropdownMenuItem(
                    text = { SupportChoice(link) },
                    onClick = {
                        choosing = false
                        open(link.url)
                    },
                )
            }
        }
    }
}

/** The service's name, and the publisher's wording below. */
@Composable
private fun SupportChoice(link: SupportLink) = Column {
    Text(link.service)
    link.title?.let {
        Text(
            it,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
