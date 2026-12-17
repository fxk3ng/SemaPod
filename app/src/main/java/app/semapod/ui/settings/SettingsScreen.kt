/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.ui.settings

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.semapod.R
import app.semapod.player.library.RefreshInterval
import app.semapod.player.library.RefreshPreferences
import app.semapod.ui.theme.SemaPodTheme
import java.time.LocalDate

@Composable
fun SettingsRoute(
    onOpenAnalysis: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: SettingsViewModel = hiltViewModel(),
) {
    val prefs by viewModel.preferences.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    val resources = LocalResources.current
    LaunchedEffect(viewModel) {
        viewModel.messages.collect { snackbar.showSnackbar(it.text(resources)) }
    }
    // OPML files come with many MIME types (text/x-opml, text/xml, application/octet-stream…), so allow any file;
    // the parser rejects non-OPML with a message.
    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let(viewModel::importOpml)
    }
    val exportLauncher =
        rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/x-opml")) { uri ->
            uri?.let(viewModel::exportOpml)
        }
    var page by rememberSaveable { mutableStateOf<SettingsPage?>(null) }
    SettingsScreen(
        preferences = prefs,
        snackbar = snackbar,
        page = page,
        onPage = { page = it },
        onImport = { importLauncher.launch(arrayOf("*/*")) },
        onExport = { exportLauncher.launch("semapod-subscriptions-${LocalDate.now()}.opml") },
        onInterval = viewModel::setInterval,
        onUnmeteredOnly = viewModel::setUnmeteredOnly,
        onRefreshNow = viewModel::refreshNow,
        modifier = modifier,
        playback = {
            PlaybackSettingsSection(showHeader = false)
            PlayerLookSection()
        },
        downloads = { DownloadSettingsSection(showHeader = false) },
        analysis = {
            AnalysisSettingsSection(onOpenStatus = onOpenAnalysis, showHeader = false)
            SectionHeader(stringResource(R.string.settings_people))
            PeopleSettingsSection()
        },
        backup = { BackupSettingsSection(snackbar, showHeader = false) },
    )
}

/**
 * Settings (S1-21): a home list of topics; each opens its own page with a back arrow. [page] is null on the home
 * list. The page contents are slots, so the screen renders without view models in tests.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    preferences: RefreshPreferences,
    snackbar: SnackbarHostState,
    onImport: () -> Unit,
    onExport: () -> Unit,
    onInterval: (RefreshInterval) -> Unit,
    onUnmeteredOnly: (Boolean) -> Unit,
    onRefreshNow: () -> Unit,
    modifier: Modifier = Modifier,
    page: SettingsPage? = null,
    onPage: (SettingsPage?) -> Unit = {},
    playback: @Composable () -> Unit = {},
    downloads: @Composable () -> Unit = {},
    analysis: @Composable () -> Unit = {},
    backup: @Composable () -> Unit = {},
    about: @Composable () -> Unit = { AboutSection() },
    gestures: @Composable () -> Unit = { GesturesRoute() },
    models: @Composable () -> Unit = { ModelsRoute() },
    appearance: @Composable () -> Unit = { AppearanceRoute() },
) {
    BackHandler(enabled = page != null) { onPage(null) }
    Scaffold(
        modifier = modifier,
        topBar = {
            TopAppBar(
                title = { Text(stringResource(page?.title ?: R.string.nav_settings)) },
                navigationIcon = {
                    if (page != null) {
                        IconButton(onClick = { onPage(null) }) {
                            Icon(painterResource(R.drawable.ic_arrow_back), stringResource(R.string.action_back))
                        }
                    }
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize().verticalScroll(rememberScrollState())) {
            when (page) {
                null -> SettingsHome(onOpen = onPage)

                SettingsPage.PLAYBACK -> playback()

                SettingsPage.APPEARANCE -> appearance()

                SettingsPage.SUBSCRIPTIONS -> SubscriptionSettings(
                    preferences,
                    onImport,
                    onExport,
                    onInterval,
                    onUnmeteredOnly,
                    onRefreshNow,
                )

                SettingsPage.DOWNLOADS -> downloads()

                SettingsPage.AI -> analysis()

                SettingsPage.MODELS -> models()

                SettingsPage.GESTURES -> gestures()

                SettingsPage.BACKUP -> backup()

                SettingsPage.ABOUT -> about()
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}

/** Import and export of the subscription list, and how often feeds refresh. */
@Composable
private fun SubscriptionSettings(
    preferences: RefreshPreferences,
    onImport: () -> Unit,
    onExport: () -> Unit,
    onInterval: (RefreshInterval) -> Unit,
    onUnmeteredOnly: (Boolean) -> Unit,
    onRefreshNow: () -> Unit,
) {
    var choosingInterval by rememberSaveable { mutableStateOf(false) }
    Column {
        SectionHeader(stringResource(R.string.settings_refresh))
        ListItem(
            content = { Text(stringResource(R.string.settings_refresh_interval)) },
            supportingContent = { Text(stringResource(preferences.interval.label())) },
            modifier = Modifier.clickable { choosingInterval = true },
        )
        ListItem(
            content = { Text(stringResource(R.string.settings_unmetered_only)) },
            trailingContent = { Switch(checked = preferences.unmeteredOnly, onCheckedChange = null) },
            modifier = Modifier.clickable(role = Role.Switch) { onUnmeteredOnly(!preferences.unmeteredOnly) },
        )
        ListItem(
            content = { Text(stringResource(R.string.settings_refresh_now)) },
            modifier = Modifier.clickable(onClick = onRefreshNow),
        )
        SectionHeader(stringResource(R.string.settings_subscriptions))
        ListItem(
            content = { Text(stringResource(R.string.settings_import_opml)) },
            supportingContent = { Text(stringResource(R.string.settings_import_opml_summary)) },
            modifier = Modifier.clickable(onClick = onImport),
        )
        ListItem(
            content = { Text(stringResource(R.string.settings_export_opml)) },
            supportingContent = { Text(stringResource(R.string.settings_export_opml_summary)) },
            modifier = Modifier.clickable(onClick = onExport),
        )
    }
    if (choosingInterval) {
        IntervalDialog(
            selected = preferences.interval,
            onSelect = {
                onInterval(it)
                choosingInterval = false
            },
            onDismiss = { choosingInterval = false },
        )
    }
}

@Composable
internal fun SectionHeader(text: String, modifier: Modifier = Modifier) {
    Text(
        text,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = modifier.padding(start = 16.dp, top = 24.dp, bottom = 8.dp),
    )
}

@Composable
private fun IntervalDialog(
    selected: RefreshInterval,
    onSelect: (RefreshInterval) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    AlertDialog(
        modifier = modifier,
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.settings_refresh_interval)) },
        text = {
            Column {
                RefreshInterval.entries.forEach { interval ->
                    ListItem(
                        content = { Text(stringResource(interval.label())) },
                        leadingContent = { RadioButton(selected = interval == selected, onClick = null) },
                        modifier = Modifier.selectable(selected = interval == selected, role = Role.RadioButton) {
                            onSelect(interval)
                        },
                    )
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
}

private fun RefreshInterval.label(): Int = when (this) {
    RefreshInterval.MANUAL -> R.string.interval_manual
    RefreshInterval.HOURLY -> R.string.interval_hourly
    RefreshInterval.EVERY_2_HOURS -> R.string.interval_2h
    RefreshInterval.EVERY_4_HOURS -> R.string.interval_4h
    RefreshInterval.EVERY_8_HOURS -> R.string.interval_8h
    RefreshInterval.EVERY_12_HOURS -> R.string.interval_12h
    RefreshInterval.DAILY -> R.string.interval_daily
}

private fun SettingsMessage.text(res: android.content.res.Resources): String = when (this) {
    is SettingsMessage.Imported -> res.getQuantityString(R.plurals.msg_import_done, added, added, alreadySubscribed)
    is SettingsMessage.ImportFailed -> res.getString(R.string.msg_import_failed, reason)
    is SettingsMessage.Exported -> res.getQuantityString(R.plurals.msg_export_done, count, count)
    is SettingsMessage.ExportFailed -> res.getString(R.string.msg_export_failed, reason)
    SettingsMessage.RefreshQueued -> res.getString(R.string.msg_refresh_queued)
}

@Preview(showBackground = true)
@Composable
private fun SettingsScreenPreview() {
    SemaPodTheme {
        SettingsScreen(RefreshPreferences(), remember { SnackbarHostState() }, {}, {}, {}, {}, {})
    }
}
