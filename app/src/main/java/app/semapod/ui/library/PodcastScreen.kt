/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.ui.library

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.fromHtml
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.semapod.R
import app.semapod.player.playback.PodcastPlayback
import app.semapod.sema.data.library.PodcastEntity
import app.semapod.ui.common.Artwork
import app.semapod.ui.episodes.EpisodeActions
import app.semapod.ui.episodes.EpisodesViewModel
import app.semapod.ui.episodes.SwipeableEpisodeRow
import app.semapod.ui.player.PlayerViewModel
import app.semapod.ui.theme.LocalInteraction

@Composable
fun PodcastRoute(
    podcastId: Long,
    actions: EpisodeActions,
    onBack: () -> Unit,
    onPreview: (String) -> Unit,
    modifier: Modifier = Modifier,
    viewModel: LibraryViewModel = hiltViewModel(),
    episodesViewModel: EpisodesViewModel = hiltViewModel(),
    playerViewModel: PlayerViewModel = hiltViewModel(),
    downloadsViewModel: DownloadsViewModel = hiltViewModel(),
) {
    val episodes by remember(podcastId) { episodesViewModel.podcast(podcastId) }
        .collectAsStateWithLifecycle(emptyList())
    val autoDownload by remember(podcastId) { downloadsViewModel.autoDownload(podcastId) }
        .collectAsStateWithLifecycle(false)
    val notifyNew by remember(podcastId) { viewModel.switch(podcastId, PodcastSwitch.NOTIFY_NEW) }
        .collectAsStateWithLifecycle(false)
    val playHostReads by remember(podcastId) { viewModel.switch(podcastId, PodcastSwitch.PLAY_HOST_READS) }
        .collectAsStateWithLifecycle(false)
    val enhanceSpeech by remember(podcastId) { viewModel.switch(podcastId, PodcastSwitch.ENHANCE_SPEECH) }
        .collectAsStateWithLifecycle(false)
    val autoAnalyse by remember(podcastId) { viewModel.switch(podcastId, PodcastSwitch.AUTO_ANALYSE) }
        .collectAsStateWithLifecycle(true)
    val analyseOnly by remember(podcastId) { downloadsViewModel.analyseOnly(podcastId) }
        .collectAsStateWithLifecycle(false)
    val view by remember(podcastId) { viewModel.view(podcastId) }.collectAsStateWithLifecycle(PodcastView())
    val playback by remember(podcastId) { viewModel.playback(podcastId) }.collectAsStateWithLifecycle(PodcastPlayback())
    val player by playerViewModel.state.collectAsStateWithLifecycle()
    val podcast by produceState<PodcastEntity?>(null, podcastId) { value = viewModel.podcast(podcastId) }
    val askNotifications = rememberNotificationPermission()
    PodcastScreen(
        page = remember(podcast) { podcastPage(podcast) }.copy(
            episodes = episodes,
            autoDownload = autoDownload,
            notifyNew = notifyNew,
            playHostReads = playHostReads,
            enhanceSpeech = enhanceSpeech,
            autoAnalyse = autoAnalyse,
            analyseOnly = analyseOnly,
            playback = playback,
            playingEpisodeId = player.episodeId.takeIf { player.isPlaying },
            view = view,
        ),
        actions = actions,
        podcastActions = PodcastActions(
            setAutoDownload = { downloadsViewModel.actions.setAutoDownload(podcastId, it) },
            setNotifyNew = { on ->
                if (on) askNotifications()
                viewModel.setSwitch(podcastId, PodcastSwitch.NOTIFY_NEW, on)
            },
            setView = { viewModel.setView(podcastId, it) },
            setPlayHostReads = { viewModel.setSwitch(podcastId, PodcastSwitch.PLAY_HOST_READS, it) },
            setEnhanceSpeech = { viewModel.setSwitch(podcastId, PodcastSwitch.ENHANCE_SPEECH, it) },
            setAutoAnalyse = { viewModel.setSwitch(podcastId, PodcastSwitch.AUTO_ANALYSE, it) },
            setAnalyseOnly = { downloadsViewModel.setAnalyseOnly(podcastId, it) },
            setPlayback = { viewModel.setPlayback(podcastId, it) },
            preview = onPreview,
            markAllPlayed = { episodesViewModel.markAllPlayed(podcastId) },
            unsubscribe = {
                viewModel.unsubscribe(podcastId)
                onBack()
            },
        ),
        onBack = onBack,
        modifier = modifier,
    )
}

/** What the podcast page's own controls do. */
data class PodcastActions(
    val setAutoDownload: (Boolean) -> Unit = {},
    val setNotifyNew: (Boolean) -> Unit = {},
    val setView: (PodcastView) -> Unit = {},
    val setPlayHostReads: (Boolean) -> Unit = {},
    val setEnhanceSpeech: (Boolean) -> Unit = {},
    val setAutoAnalyse: (Boolean) -> Unit = {},
    val setAnalyseOnly: (Boolean) -> Unit = {},
    val setPlayback: (PodcastPlayback) -> Unit = {},
    val markAllPlayed: () -> Unit = {},
    /** Opens a podcast by its feed's address, also one that isn't in the library. */
    val preview: (String) -> Unit = {},
    val unsubscribe: () -> Unit = {},
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PodcastScreen(
    page: PodcastPage,
    actions: EpisodeActions,
    podcastActions: PodcastActions,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Scaffold(
        modifier = modifier,
        topBar = {
            TopAppBar(
                title = { Text(page.title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            painterResource(R.drawable.ic_arrow_back),
                            contentDescription = stringResource(R.string.action_back),
                        )
                    }
                },
                actions = {
                    IconButton(onClick = { podcastActions.setNotifyNew(!page.notifyNew) }) {
                        Icon(
                            painterResource(
                                if (page.notifyNew) R.drawable.ic_notifications else R.drawable.ic_notifications_off,
                            ),
                            stringResource(
                                if (page.notifyNew) R.string.podcast_notify_on else R.string.podcast_notify_off,
                            ),
                        )
                    }
                    PodcastMenu(page, podcastActions)
                },
            )
        },
    ) { padding ->
        val shown = page.shown
        LazyColumn(Modifier.padding(padding).fillMaxSize(), contentPadding = PaddingValues(bottom = LIST_END)) {
            item(key = "header") { PodcastHeader(page.title, page.author, page.imageUrl, page.description) }
            item(key = "links") { PodcastLinks(page, podcastActions.preview, Modifier.padding(horizontal = 16.dp)) }
            item(key = "filters") { Filters(page.view, podcastActions.setView) }
            if (shown.isEmpty()) {
                item(key = "empty") {
                    Box(Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) {
                        val none = page.episodes.isEmpty()
                        Text(stringResource(if (none) R.string.podcast_no_episodes else R.string.podcast_none_shown))
                    }
                }
            }
            items(shown, key = { it.episode.id }) { row ->
                SwipeableEpisodeRow(
                    row,
                    playing = row.episode.id == page.playingEpisodeId,
                    actions = actions,
                    // S5-24: rows glide into place when the filter or sort changes.
                    modifier = if (LocalInteraction.current.animations) Modifier.animateItem() else Modifier,
                )
            }
            page.license?.let {
                item(key = "license") { PodcastLicense(it, page.licenseUrl, Modifier.padding(horizontal = 4.dp)) }
            }
        }
    }
}

/** Filter chips and the sort toggle above the episodes. */
@Composable
private fun Filters(view: PodcastView, onView: (PodcastView) -> Unit) {
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        EpisodeShow.entries.forEach { s ->
            FilterChip(
                selected = view.show == s,
                onClick = { onView(view.copy(show = s)) },
                label = { Text(stringResource(s.label)) },
            )
        }
        FilterChip(
            selected = view.oldestFirst,
            onClick = { onView(view.copy(oldestFirst = !view.oldestFirst)) },
            label = { Text(stringResource(R.string.podcast_oldest_first)) },
            leadingIcon = { Icon(painterResource(R.drawable.ic_sort), contentDescription = null) },
        )
    }
}

@Composable
private fun PodcastMenu(page: PodcastPage, actions: PodcastActions) {
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { open = true }) {
            Icon(painterResource(R.drawable.ic_more_vert), stringResource(R.string.podcast_more))
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            val close = { open = false }
            SwitchMenuItem(R.string.podcast_auto_download, page.autoDownload, actions.setAutoDownload, close)
            SwitchMenuItem(
                R.string.podcast_analyse_only,
                page.analyseOnly,
                actions.setAnalyseOnly,
                close,
                note = R.string.podcast_analyse_only_note,
            )
            SwitchMenuItem(R.string.podcast_auto_analyse, page.autoAnalyse, actions.setAutoAnalyse, close)
            SwitchMenuItem(R.string.podcast_play_host_reads, page.playHostReads, actions.setPlayHostReads, close)
            SwitchMenuItem(R.string.podcast_enhance_speech, page.enhanceSpeech, actions.setEnhanceSpeech, close)
            PlaybackMenuItem(page.playback, actions.setPlayback, close)
            DropdownMenuItem(
                text = { Text(stringResource(R.string.podcast_mark_all_played)) },
                onClick = {
                    open = false
                    actions.markAllPlayed()
                },
            )
            DropdownMenuItem(
                text = { Text(stringResource(R.string.podcast_unsubscribe)) },
                onClick = {
                    open = false
                    actions.unsubscribe()
                },
            )
        }
    }
}

/** One of the podcast's own switches; a tap flips it and closes the menu. */
@Composable
private fun SwitchMenuItem(
    @StringRes label: Int,
    on: Boolean,
    onSet: (Boolean) -> Unit,
    close: () -> Unit,
    @StringRes note: Int? = null,
) = DropdownMenuItem(
    text = {
        Column(Modifier.padding(vertical = if (note == null) 0.dp else 8.dp)) {
            Text(stringResource(label))
            note?.let {
                Text(
                    stringResource(it),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    },
    trailingIcon = { Checkbox(checked = on, onCheckedChange = null) },
    onClick = {
        onSet(!on)
        close()
    },
)

/** Artwork, title, author and the podcast's description above the episodes. */
@Composable
internal fun PodcastHeader(title: String, author: String?, imageUrl: String?, description: String?) {
    var expanded by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().padding(16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Artwork(imageUrl, 112.dp)
            Column(Modifier.padding(start = 16.dp)) {
                Text(
                    title,
                    style = MaterialTheme.typography.titleLarge,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
                author?.let {
                    Text(
                        it,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
        description?.takeIf { it.isNotBlank() }?.let { d ->
            Text(
                remember(d) { AnnotatedString.fromHtml(d) },
                style = MaterialTheme.typography.bodyMedium,
                maxLines = if (expanded) Int.MAX_VALUE else DESCRIPTION_LINES,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 12.dp).clickable { expanded = !expanded },
            )
        }
    }
}

private const val DESCRIPTION_LINES = 3

/** Turning the bell on asks for POST_NOTIFICATIONS (Android 13+) if it isn't granted; the bell stays on either way. */
@Composable
private fun rememberNotificationPermission(): () -> Unit {
    val context = LocalContext.current
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
    return {
        val needed = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        if (needed) launcher.launch(Manifest.permission.POST_NOTIFICATIONS)
    }
}

internal fun formatDuration(seconds: Long): String {
    val h = seconds / SECONDS_PER_HOUR
    val m = seconds % SECONDS_PER_HOUR / SECONDS_PER_MINUTE
    val s = seconds % SECONDS_PER_MINUTE
    return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
}

private const val SECONDS_PER_HOUR = 3600
private const val SECONDS_PER_MINUTE = 60

/** S5-08: the menu entry for the show's own speed and skips, and its dialog. */
@Composable
private fun PlaybackMenuItem(current: PodcastPlayback, onSave: (PodcastPlayback) -> Unit, closeMenu: () -> Unit) {
    var editing by remember { mutableStateOf(false) }
    DropdownMenuItem(
        text = { Text(stringResource(R.string.podcast_playback_menu)) },
        onClick = { editing = true },
    )
    if (editing) {
        PodcastPlaybackDialog(
            initial = current,
            onSave = {
                onSave(it)
                editing = false
                closeMenu()
            },
            onDismiss = {
                editing = false
                closeMenu()
            },
        )
    }
}
