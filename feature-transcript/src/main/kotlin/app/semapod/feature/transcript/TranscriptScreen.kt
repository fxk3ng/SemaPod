/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.feature.transcript

import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import app.semapod.sema.core.publisher.Chapter
import app.semapod.sema.core.publisher.ChapterSource

/**
 * The transcript of the playing episode (PLAN S2-09): follows playback until the user scrolls, tap a line to seek,
 * speaker colours, search with every match highlighted, a chapter rail, and chapter edits (rename, merge, split,
 * move) that become the user's chapters via [onChaptersChange]. Tapping a speaker's name confirms or changes it
 * ([onSpeakerEdit], S3-03d).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TranscriptScreen(
    data: TranscriptData,
    positionMs: Long,
    onSeek: (Long) -> Unit,
    onChaptersChange: (List<Chapter>) -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    durationMs: Long? = null,
    onSpeakerEdit: (speakerId: String, SpeakerEdit) -> Unit = { _, _ -> },
    focus: SpeakerFocusControl = SpeakerFocusControl(),
    /** S4-01: cut a clip from here to there. Not offered with inserted audio: the times miss the file's then. */
    onClip: ((startMs: Long, endMs: Long) -> Unit)? = null,
) {
    val (rows, rowOfLine) = remember(data.lines, data.chapters) { layout(data) }
    val listState = rememberLazyListState()
    var follow by rememberSaveable { mutableStateOf(true) }
    var searching by rememberSaveable { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    var hit by rememberSaveable { mutableIntStateOf(0) }
    var renaming by remember { mutableStateOf<Int?>(null) }
    var naming by rememberSaveable { mutableStateOf<String?>(null) }
    val hits = remember(data.lines, query) { TranscriptSearch.find(data.lines, query) }
    // With inserted audio the publisher's times are off: no current line at all.
    val current = if (data.insertedAudioMs(durationMs) != null) -1 else data.lineAt(positionMs)

    ScrollEffects(listState, rowOfLine, data.headerItems, current, follow, hits, hit) { follow = it }

    Scaffold(
        modifier = modifier,
        topBar = {
            TranscriptTopBar(
                searching = searching,
                query = query,
                hitCount = hits.size,
                hit = hit,
                onBack = onBack,
                onToggleSearch = {
                    searching = !searching
                    if (!searching) query = ""
                },
                onQueryChange = {
                    query = it
                    hit = 0
                },
                onHitChange = { hit = it },
            )
        },
        floatingActionButton = {
            JumpToNow(current, listState, rowOfLine[current]?.plus(data.headerItems), follow) { follow = true }
        },
    ) { padding ->
        TranscriptBody(
            data = data,
            rows = rows,
            listState = listState,
            positionMs = positionMs,
            current = current,
            hits = hits,
            currentHit = hits.getOrNull(hit),
            onSeek = {
                follow = true
                onSeek(it)
            },
            onRename = { renaming = it },
            onChaptersChange = onChaptersChange,
            modifier = Modifier.padding(padding),
            insertedMs = data.insertedAudioMs(durationMs),
            onSpeaker = { naming = it },
            focus = focus,
            onClip = onClip,
        )
    }

    renaming?.let { index -> RenameChapter(data.chapters, index, onChaptersChange) { renaming = null } }
    naming?.let { id -> SpeakerDialog(data, id, { onSpeakerEdit(id, it) }) { naming = null } }
}

/** "Jump to now" whenever the playing line is off screen or the user stopped following (S2-09 feedback). */
@Composable
private fun JumpToNow(current: Int, listState: LazyListState, row: Int?, follow: Boolean, onClick: () -> Unit) {
    if (current >= 0 && !currentShown(listState, row, follow)) FollowButton(onClick)
}

@Composable
private fun FollowButton(onClick: () -> Unit) {
    val label = stringResource(R.string.transcript_follow)
    // Material3 1.5 takes the extended FAB's accessibility label from the icon, not from the text (S5-06).
    ExtendedFloatingActionButton(
        onClick = onClick,
        icon = { Icon(painterResource(R.drawable.tr_ic_follow), label) },
        text = { Text(label) },
        modifier = Modifier.testTag("follow_button"),
    )
}

@Composable
private fun TranscriptBody(
    data: TranscriptData,
    rows: List<TranscriptRow>,
    listState: androidx.compose.foundation.lazy.LazyListState,
    positionMs: Long,
    current: Int,
    hits: List<TranscriptSearch.Hit>,
    currentHit: TranscriptSearch.Hit?,
    onSeek: (Long) -> Unit,
    onRename: (Int) -> Unit,
    onChaptersChange: (List<Chapter>) -> Unit,
    onSpeaker: (String) -> Unit,
    focus: SpeakerFocusControl,
    modifier: Modifier = Modifier,
    insertedMs: Long? = null,
    onClip: ((startMs: Long, endMs: Long) -> Unit)? = null,
) {
    Column(modifier.fillMaxSize()) {
        if (data.chapters.isNotEmpty()) ChapterRail(data, data.chapterAt(positionMs), onSeek = onSeek)
        SpeakerRail(data, focus, speakerColors(data))
        data.analysis?.let { AnalysisBanner(it) }
        insertedMs?.let { InsertedAudioNotice(it) }
        if (data.lines.isEmpty()) {
            Text(
                stringResource(R.string.transcript_empty),
                Modifier.padding(24.dp),
                style = MaterialTheme.typography.bodyLarge,
            )
        } else {
            TranscriptList(
                data, rows, listState, current, hits, currentHit, onSeek, onRename, onChaptersChange, onSpeaker,
                onClip.takeIf { insertedMs == null },
            )
        }
    }
}

/** Follow playback (unless the user scrolled by hand) and jump to the selected search match. */
@Composable
private fun ScrollEffects(
    listState: androidx.compose.foundation.lazy.LazyListState,
    rowOfLine: Map<Int, Int>,
    headerRows: Int,
    current: Int,
    follow: Boolean,
    hits: List<TranscriptSearch.Hit>,
    hit: Int,
    onFollowChange: (Boolean) -> Unit,
) {
    val setFollow by rememberUpdatedState(onFollowChange)
    LaunchedEffect(listState) {
        listState.interactionSource.interactions.collect { if (it is DragInteraction.Start) setFollow(false) }
    }
    LaunchedEffect(current, follow, rowOfLine) {
        val row = rowOfLine[current] ?: return@LaunchedEffect
        if (follow) listState.animateScrollToItem((headerRows + row - CONTEXT_ROWS).coerceAtLeast(0))
    }
    LaunchedEffect(hits, hit) {
        val h = hits.getOrNull(hit) ?: return@LaunchedEffect
        setFollow(false)
        listState.animateScrollToItem((headerRows + rowOfLine.getValue(h.line) - CONTEXT_ROWS).coerceAtLeast(0))
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TranscriptTopBar(
    searching: Boolean,
    query: String,
    hitCount: Int,
    hit: Int,
    onBack: () -> Unit,
    onToggleSearch: () -> Unit,
    onQueryChange: (String) -> Unit,
    onHitChange: (Int) -> Unit,
) {
    TopAppBar(
        navigationIcon = {
            IconButton(onClick = onBack) {
                Icon(painterResource(R.drawable.tr_ic_back), stringResource(R.string.transcript_back))
            }
        },
        title = {
            if (searching) {
                SearchField(query, hitCount, hit, onQuery = onQueryChange, onMove = onHitChange)
            } else {
                Text(stringResource(R.string.transcript_title))
            }
        },
        actions = {
            IconButton(onClick = onToggleSearch) {
                Icon(
                    painterResource(if (searching) R.drawable.tr_ic_close else R.drawable.tr_ic_search),
                    stringResource(if (searching) R.string.transcript_search_close else R.string.transcript_search),
                )
            }
        },
    )
}

@Composable
private fun SearchField(query: String, count: Int, hit: Int, onQuery: (String) -> Unit, onMove: (Int) -> Unit) {
    Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
        TextField(
            value = query,
            onValueChange = onQuery,
            singleLine = true,
            placeholder = { Text(stringResource(R.string.transcript_search)) },
            modifier = Modifier.weight(1f).testTag("search_field"),
        )
        if (query.isNotBlank()) {
            Text(
                if (count ==
                    0
                ) {
                    stringResource(R.string.transcript_search_none)
                } else {
                    stringResource(
                        R.string.transcript_search_count,
                        hit + 1,
                        count,
                    )
                },
                style = MaterialTheme.typography.labelMedium,
                modifier = Modifier.padding(horizontal = 4.dp).testTag("search_count"),
            )
            IconButton(onClick = { onMove((hit - 1 + count) % count) }, enabled = count > 0) {
                Icon(painterResource(R.drawable.tr_ic_up), stringResource(R.string.transcript_search_prev))
            }
            IconButton(onClick = { onMove((hit + 1) % count) }, enabled = count > 0) {
                Icon(painterResource(R.drawable.tr_ic_down), stringResource(R.string.transcript_search_next))
            }
        }
    }
}

@Composable
private fun ChapterRail(data: TranscriptData, current: Int, onSeek: (Long) -> Unit) {
    val state = rememberLazyListState()
    LaunchedEffect(current) { if (current >= 0) state.animateScrollToItem(current) }
    LazyRow(
        state = state,
        contentPadding = PaddingValues(horizontal = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        // Opaque, so lines scrolling under the rail don't show through (S1-21).
        modifier = Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface)
            .padding(vertical = 4.dp).testTag("chapter_rail"),
    ) {
        itemsIndexed(data.chapters) { i, c ->
            FilterChip(
                selected = i == current,
                onClick = { onSeek(c.startMs) },
                label = { Text(chapterTitle(c, i), maxLines = 1) },
                modifier = Modifier.testTag("chapter_chip_$i"),
            )
        }
    }
}

@Composable
internal fun chapterTitle(c: Chapter, index: Int) = c.title.ifBlank {
    stringResource(
        R.string.transcript_chapter_untitled,
        index + 1,
    )
}

private const val CONTEXT_ROWS = 2

@Preview
@Composable
private fun TranscriptScreenPreview() {
    MaterialTheme {
        TranscriptScreen(
            data = TranscriptData(
                lines = listOf(
                    TranscriptLine(0, 0, 4_000, "S0", "Welcome back to the show."),
                    TranscriptLine(1, 4_500, 9_000, "S1", "Thanks, glad to be here."),
                    TranscriptLine(2, 70_000, 75_000, "S0", "Let's talk about sourdough."),
                ),
                speakerLabels = mapOf("S0" to "Anna"),
                chapters = listOf(
                    Chapter(0, null, "Intro", ChapterSource.AI),
                    Chapter(70_000, null, "Sourdough", ChapterSource.AI),
                ),
                tldr = listOf("Anna explains rye.", "Hydration matters.", "Next week: baguettes."),
                analysed = true,
            ),
            positionMs = 5_000,
            onSeek = {},
            onChaptersChange = {},
            onBack = {},
        )
    }
}
