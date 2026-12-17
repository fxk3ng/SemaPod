/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.ui.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.semapod.BuildConfig
import app.semapod.R
import app.semapod.ui.rememberBrowser

// S5-39: SemaPod is free. Its support page and its source open in the browser, only when tapped. Both addresses
// come from gradle.properties (semapod.supportUrl, semapod.sourceUrl); without one, nothing is shown for it.

/** At the end of the settings: the app is free, and how to support it. Never a dialog, never in the way. */
@Composable
internal fun SupportCard(modifier: Modifier = Modifier, url: String = BuildConfig.SUPPORT_URL) {
    if (url.isEmpty()) return
    val open = rememberBrowser()
    Card(modifier.fillMaxWidth().padding(16.dp)) {
        Column(Modifier.padding(16.dp)) {
            Text(stringResource(R.string.support_title), style = MaterialTheme.typography.titleMedium)
            Text(
                stringResource(R.string.support_text),
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(vertical = 8.dp),
            )
            Button(onClick = { open(url) }) { Text(stringResource(R.string.support_action)) }
        }
    }
}

/** On the About page: the support page and the source code. */
@Composable
internal fun ProjectLinks(
    modifier: Modifier = Modifier,
    support: String = BuildConfig.SUPPORT_URL,
    source: String = BuildConfig.SOURCE_URL,
) {
    val open = rememberBrowser()
    Column(modifier) {
        listOf(R.string.support_action to support, R.string.about_source to source)
            .filter { (_, url) -> url.isNotEmpty() }
            .forEach { (title, url) ->
                ListItem(
                    content = { Text(stringResource(title)) },
                    supportingContent = { Text(url.substringAfter("://")) },
                    modifier = Modifier.clickable { open(url) },
                )
            }
    }
}
