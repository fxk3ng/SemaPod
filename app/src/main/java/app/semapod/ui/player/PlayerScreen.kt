/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.ui.player

import android.os.SystemClock
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberSliderState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import app.semapod.R
import app.semapod.feature.clips.ClipEdit
import app.semapod.feature.clips.ClipRange
import app.semapod.player.playback.PlaybackPreferences
import app.semapod.player.playback.PlayerUiState
import app.semapod.player.playback.SleepTimer
import app.semapod.sema.core.publisher.Chapter
import app.semapod.sema.core.publisher.ChapterSource
import app.semapod.sema.data.playback.BookmarkEntity
import app.semapod.ui.common.NumberDialog
import app.semapod.ui.library.formatDuration
import app.semapod.ui.theme.SemaPodTheme
import kotlinx.coroutines.launch
import kotlin.math.roundToInt
import app.semapod.feature.clips.R as ClipR

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PlayerScreen(
    state: PlayerUiState,
    content: PlayerContent,
    actions: PlayerActions,
    onClose: () -> Unit,
    onOpenQueue: () -> Unit,
    modifier: Modifier = Modifier,
    onOpenTranscript: () -> Unit = {},
    look: PlayerLook = PlayerLook(),
    /** S5-14: the clip editor, on the last half minute (scissors) or a whole chapter (its share button). */
    onOpenClip: (ClipRange) -> Unit = {},
    /** S5-62: the playing episode's podcast page, from the podcast's name under the title. */
    onOpenPodcast: (Long) -> Unit = {},
) {
    var dialog by rememberSaveable { mutableStateOf(PlayerDialog.NONE) }
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val bookmarkAdded = stringResource(R.string.player_bookmark_added)
    val tabs = content.tabs()
    AdSkipNoticeEffect(state.lastAdSkip, snackbar, actions.undoAdSkip)
    var chosenTab by rememberSaveable { mutableStateOf<PlayerTab?>(null) }
    // The Transcript chip opens the full transcript screen; it is never the list shown here.
    val tab = chosenTab?.takeIf { it in tabs } ?: tabs.first { it != PlayerTab.TRANSCRIPT }

    Scaffold(
        // S5-24: pull down to close, from the top bar, the cover, or the list at its top.
        modifier = modifier.pullDownToClose(onClose),
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            PlayerTopBar(onClose, onOpenQueue, onOpenTranscript) {
                state.durationMs?.let { onOpenClip(ClipEdit.around(state.positionMs, it)) }
            }
        },
    ) { padding ->
        val controls: @Composable () -> Unit = {
            NowPlayingControls(
                state = state,
                actions = actions,
                content = content,
                onSpeed = { dialog = PlayerDialog.SPEED },
                onAudio = { dialog = PlayerDialog.AUDIO },
                onSleep = { dialog = PlayerDialog.SLEEP },
                onBookmark = {
                    actions.addBookmark()
                    scope.launch { snackbar.showSnackbar(bookmarkAdded) }
                },
                showRemaining = look.showRemaining,
            )
        }
        val lists: LazyListScope.() -> Unit = {
            item {
                PlayerTabRow(tabs, tab) { if (it == PlayerTab.TRANSCRIPT) onOpenTranscript() else chosenTab = it }
            }
            playerList(tab, content, state.positionMs, actions) { i ->
                state.durationMs?.let { onOpenClip(ClipEdit.ofChapter(content.chapters, i, it)) }
            }
        }
        val openPodcast = content.podcastId?.let { id -> { onOpenPodcast(id) } }
        PlayerPanes(look, state, actions, content.chapters, controls, lists, Modifier.padding(padding), openPodcast)
    }

    PlayerDialogs(dialog, state, content, actions) { dialog = it }
}

/** The one dialog or sheet open over the player, if any. */
private enum class PlayerDialog { NONE, SPEED, AUDIO, VOICES, SLEEP }

@Composable
private fun PlayerDialogs(
    dialog: PlayerDialog,
    state: PlayerUiState,
    content: PlayerContent,
    actions: PlayerActions,
    onChange: (PlayerDialog) -> Unit,
) {
    val onDismiss = { onChange(PlayerDialog.NONE) }
    when (dialog) {
        PlayerDialog.NONE -> Unit

        PlayerDialog.SPEED -> SpeedDialog(state.speed, actions.setSpeed, onDismiss = onDismiss)

        PlayerDialog.AUDIO ->
            AudioSheet(state, content.ready, actions, { onChange(PlayerDialog.VOICES) }, onDismiss = onDismiss)

        PlayerDialog.VOICES -> VoicesSheet(state, actions, onDismiss = onDismiss)

        PlayerDialog.SLEEP -> SleepDialog(
            current = state.sleepTimer,
            onSelect = { minutes, endOfEpisode ->
                actions.setSleepTimer(minutes, endOfEpisode)
                onDismiss()
            },
            onDismiss = onDismiss,
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PlayerTopBar(
    onClose: () -> Unit,
    onOpenQueue: () -> Unit,
    onOpenTranscript: () -> Unit,
    onOpenClip: () -> Unit,
) {
    TopAppBar(
        title = {},
        navigationIcon = {
            IconButton(onClick = onClose) {
                Icon(painterResource(R.drawable.ic_arrow_down), stringResource(R.string.player_close))
            }
        },
        actions = {
            IconButton(onClick = onOpenClip) {
                Icon(painterResource(ClipR.drawable.clip_ic_cut), stringResource(ClipR.string.clip_open))
            }
            IconButton(onClick = onOpenTranscript) {
                Icon(painterResource(R.drawable.ic_transcript), stringResource(R.string.player_transcript))
            }
            IconButton(onClick = onOpenQueue) {
                Icon(painterResource(R.drawable.ic_queue), stringResource(R.string.player_queue))
            }
        },
    )
}

/**
 * Cover and title, then [controls] and [lists]. S5-22: a phone on its side has no room for all of it in one column;
 * there the cover and title go to the left, and the controls and lists scroll on the right.
 */
@Composable
private fun PlayerPanes(
    look: PlayerLook,
    state: PlayerUiState,
    actions: PlayerActions,
    chapters: List<Chapter>,
    controls: @Composable () -> Unit,
    lists: LazyListScope.() -> Unit,
    modifier: Modifier = Modifier,
    onOpenPodcast: (() -> Unit)? = null,
) {
    BoxWithConstraints(modifier.fillMaxSize()) {
        val side = maxWidth > maxHeight && maxHeight < SIDE_BY_SIDE_BELOW
        val coverMax = maxHeight * COVER_OF_HEIGHT
        Row(Modifier.fillMaxSize()) {
            if (side) {
                Column(
                    Modifier.weight(COVER_SHARE).fillMaxHeight().verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    NowPlayingTitle(look, state, actions, chapters, coverMax = coverMax, onOpenPodcast = onOpenPodcast)
                }
            }
            LazyColumn(
                Modifier.weight(if (side) 1f - COVER_SHARE else 1f).fillMaxHeight(),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                item {
                    if (!side) NowPlayingTitle(look, state, actions, chapters, onOpenPodcast = onOpenPodcast)
                    controls()
                }
                lists()
            }
        }
    }
}

/** Chapter, seek bar, transport, the ad offer and the row of controls under the title. */
@Composable
private fun NowPlayingControls(
    state: PlayerUiState,
    actions: PlayerActions,
    content: PlayerContent,
    onSpeed: () -> Unit,
    onSleep: () -> Unit,
    onBookmark: () -> Unit,
    onAudio: () -> Unit,
    showRemaining: Boolean,
) {
    Column(Modifier.padding(horizontal = 24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Spacer(Modifier.height(12.dp))
        ChapterNavigator(content.chapters, state.positionMs, actions.seekTo)
        PlayerTimeline(
            positionMs = state.positionMs,
            durationMs = state.durationMs,
            chapterStartsMs = content.chapters.map { it.startMs },
            adMarks = content.adMarks,
            showRemaining = showRemaining,
            onSeek = actions.seekTo,
            modifier = Modifier.padding(top = 4.dp),
        )
        Transport(state, actions)
        state.adOffer?.let { ad ->
            FilledTonalButton(onClick = actions.skipCurrentAd, modifier = Modifier.padding(top = 8.dp)) {
                Text(
                    stringResource(
                        R.string.player_skip_this_ad,
                        formatDuration((ad.endMs - state.positionMs).coerceAtLeast(0) / MS_PER_S),
                    ),
                )
            }
        }
        state.speakerFilter?.let { SpeakerFilterChip(it, actions.clearSpeakerFilter) }
        PlayerControls(state, onSpeed, onSleep, onBookmark, onAudio, Modifier.padding(top = 12.dp, bottom = 8.dp))
    }
}

@Composable
private fun Transport(state: PlayerUiState, actions: PlayerActions) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(28.dp)) {
        IconButton(onClick = actions.seekBack, modifier = Modifier.size(64.dp)) {
            SeekIcon(R.drawable.ic_replay, R.plurals.player_seek_back, state.seekBackMs)
        }
        FilledIconButton(onClick = actions.togglePlayPause, modifier = Modifier.size(80.dp)) {
            val (icon, label) = if (state.showPause) {
                R.drawable.ic_pause to R.string.player_pause
            } else {
                R.drawable.ic_play to R.string.player_play
            }
            Icon(painterResource(icon), stringResource(label), Modifier.size(40.dp))
        }
        IconButton(onClick = actions.seekForward, modifier = Modifier.size(64.dp)) {
            SeekIcon(R.drawable.ic_forward, R.plurals.player_seek_forward, state.seekForwardMs)
        }
    }
}

@Composable
internal fun sleepLabel(timer: SleepTimer): String = when (timer) {
    SleepTimer.Off -> stringResource(R.string.player_sleep)

    SleepTimer.EndOfEpisode -> stringResource(R.string.player_sleep_end_of_episode)

    is SleepTimer.At -> {
        val remainingS = ((timer.endsAtMs - SystemClock.elapsedRealtime()) / MS_PER_S).coerceAtLeast(0)
        stringResource(R.string.player_sleep_remaining, formatDuration(remainingS))
    }
}

@Composable
private fun SpeedDialog(current: Float, onSpeed: (Float) -> Unit, onDismiss: () -> Unit) {
    var speed by remember { mutableFloatStateOf(current) }
    val slider = rememberSliderState(current, trackRange = PlaybackPreferences.MIN_SPEED..PlaybackPreferences.MAX_SPEED)
    val choose = { s: Float ->
        speed = s
        slider.value = s
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.player_speed)) },
        text = {
            Column {
                Text(
                    stringResource(R.string.player_speed_value, speed),
                    style = MaterialTheme.typography.headlineMedium,
                    modifier = Modifier.align(Alignment.CenterHorizontally),
                )
                Slider(
                    state = slider,
                    onValueChange = { choose((it / SPEED_STEP).roundToInt() * SPEED_STEP) },
                    onValueChangeFinished = { onSpeed(speed) },
                )
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    SPEED_PRESETS.forEach { p ->
                        FilterChip(
                            selected = speed == p,
                            onClick = {
                                choose(p)
                                onSpeed(p)
                            },
                            label = { Text("%.1f".format(p)) },
                        )
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_done)) } },
    )
}

@Composable
private fun SleepDialog(current: SleepTimer, onSelect: (Int?, Boolean) -> Unit, onDismiss: () -> Unit) {
    var custom by rememberSaveable { mutableStateOf(false) }
    if (custom) {
        // S1-25: any number of minutes, up to 12 h.
        NumberDialog(
            title = stringResource(R.string.player_sleep),
            unit = stringResource(R.string.unit_minutes),
            initial = SLEEP_CUSTOM_DEFAULT,
            range = SLEEP_RANGE_MIN,
            onConfirm = { m -> onSelect(m, false) },
            onDismiss = onDismiss,
        )
        return
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.player_sleep)) },
        text = {
            Column {
                SleepOption(stringResource(R.string.player_sleep_off), current == SleepTimer.Off) {
                    onSelect(null, false)
                }
                SLEEP_MINUTES.forEach { m ->
                    SleepOption(stringResource(R.string.player_sleep_minutes, m), false) { onSelect(m, false) }
                }
                SleepOption(
                    stringResource(R.string.player_sleep_end_of_episode),
                    current == SleepTimer.EndOfEpisode,
                ) { onSelect(null, true) }
                SleepOption(stringResource(R.string.settings_custom), false) { custom = true }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
}

@Composable
private fun SleepOption(label: String, selected: Boolean, onClick: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        RadioButton(selected = selected, onClick = onClick)
        TextButton(onClick = onClick) { Text(label) }
    }
}

private const val MS_PER_S = 1000L

/** Landscape lower than this puts the cover beside the controls (S5-22). */
private val SIDE_BY_SIDE_BELOW = 560.dp
private const val COVER_SHARE = 0.4f
private const val COVER_OF_HEIGHT = 0.55f
private const val SPEED_STEP = 0.05f
private val SPEED_PRESETS = listOf(1.0f, 1.2f, 1.5f, 2.0f)
private val SLEEP_MINUTES = listOf(5, 15, 30, 45, 60)
private val SLEEP_RANGE_MIN = 1..720
private const val SLEEP_CUSTOM_DEFAULT = 20

@Preview(showBackground = true)
@Composable
private fun PlayerScreenPreview() {
    SemaPodTheme {
        PlayerScreen(
            PlayerUiState(
                connected = true,
                episodeId = 1,
                title = "Ep. 12: Crossing the Col",
                podcastTitle = "Ridge Talk",
                positionMs = 1_200_000,
                durationMs = 3_600_000,
                speed = 1.2f,
                skipSilence = true,
            ),
            PlayerContent(
                bookmarks = listOf(BookmarkEntity(id = 1, episodeId = 1, positionMs = 754_000, createdMs = 0)),
                chapters = listOf(
                    Chapter(0, 600_000, "Cold open", ChapterSource.PUBLISHER),
                    Chapter(600_000, null, "Crossing the col", ChapterSource.PUBLISHER),
                ),
            ),
            PlayerActions(),
            onClose = {},
            onOpenQueue = {},
        )
    }
}
