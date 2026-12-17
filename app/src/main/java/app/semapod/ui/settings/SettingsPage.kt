/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.ui.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.semapod.R

/** The pages of settings (S1-21): a short list of topics instead of one long page. */
enum class SettingsPage(val icon: Int, val title: Int, val summary: Int) {
    PLAYBACK(R.drawable.ic_headphones, R.string.settings_page_playback, R.string.settings_page_playback_summary),
    APPEARANCE(R.drawable.ic_palette, R.string.settings_appearance, R.string.settings_page_appearance_summary),
    SUBSCRIPTIONS(
        R.drawable.ic_refresh,
        R.string.settings_page_subscriptions,
        R.string.settings_page_subscriptions_summary,
    ),
    DOWNLOADS(R.drawable.ic_download, R.string.settings_downloads, R.string.settings_page_downloads_summary),
    AI(R.drawable.ic_auto_awesome, R.string.settings_page_ai, R.string.settings_page_ai_summary),
    MODELS(R.drawable.ic_download_done, R.string.settings_page_models, R.string.settings_page_models_summary),
    GESTURES(R.drawable.ic_tune, R.string.settings_page_gestures, R.string.settings_page_gestures_summary),
    BACKUP(R.drawable.ic_backup, R.string.settings_backup, R.string.settings_page_backup_summary),
    ABOUT(R.drawable.ic_info, R.string.settings_about, R.string.settings_page_about_summary),
}

/** One row per page: an icon in a tinted circle, the topic, and what's in it. */
@Composable
internal fun SettingsHome(onOpen: (SettingsPage) -> Unit, modifier: Modifier = Modifier) {
    Column(modifier.padding(vertical = 8.dp)) {
        SettingsPage.entries.forEach { page ->
            ListItem(
                leadingContent = {
                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.secondaryContainer,
                        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                        modifier = Modifier.size(40.dp),
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(painterResource(page.icon), null, Modifier.size(22.dp))
                        }
                    }
                },
                content = { Text(stringResource(page.title), style = MaterialTheme.typography.titleMedium) },
                supportingContent = { Text(stringResource(page.summary)) },
                trailingContent = {
                    Icon(
                        painterResource(R.drawable.ic_chevron_right),
                        null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                },
                modifier = Modifier.clickable { onOpen(page) }.padding(horizontal = 4.dp, vertical = 2.dp),
            )
        }
        SupportCard()
    }
}
