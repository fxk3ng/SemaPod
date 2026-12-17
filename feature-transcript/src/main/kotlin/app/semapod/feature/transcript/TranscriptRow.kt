/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.feature.transcript

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.Card
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import app.semapod.sema.core.publisher.Chapter
import app.semapod.sema.core.publisher.ChapterSource

/** What the list shows, in order: chapter headers interleaved with lines. */
internal sealed interface TranscriptRow {
    data class Header(val chapter: Int) : TranscriptRow

    data class Line(val line: Int) : TranscriptRow
}

private fun rows(data: TranscriptData): List<TranscriptRow> = buildList {
    var next = 0
    data.lines.forEachIndexed { i, line ->
        while (next < data.chapters.size &&
            data.chapters[next].startMs <= line.startMs
        ) {
            add(TranscriptRow.Header(next++))
        }
        add(TranscriptRow.Line(i))
    }
}

/** The lines around [line] that its speaker says without a break (S4-01); the line alone when nobody is known. */
internal fun turn(lines: List<TranscriptLine>, line: Int): IntRange {
    val speaker = lines[line].speakerId ?: return line..line
    var first = line
    var last = line
    while (first > 0 && lines[first - 1].speakerId == speaker) first--
    while (last < lines.lastIndex && lines[last + 1].speakerId == speaker) last++
    return first..last
}

/** The list rows and, for each line, its row index. */
internal fun layout(data: TranscriptData): Pair<List<TranscriptRow>, Map<Int, Int>> {
    val rows = rows(data)
    return rows to
        rows.withIndex().filter { it.value is TranscriptRow.Line }.associate { (r, row) ->
            (row as TranscriptRow.Line).line to
                r
        }
}

@Composable
internal fun TranscriptList(
    data: TranscriptData,
    rows: List<TranscriptRow>,
    listState: androidx.compose.foundation.lazy.LazyListState,
    current: Int,
    hits: List<TranscriptSearch.Hit>,
    currentHit: TranscriptSearch.Hit?,
    onSeek: (Long) -> Unit,
    onRename: (Int) -> Unit,
    onChaptersChange: (List<Chapter>) -> Unit,
    onSpeaker: (String) -> Unit,
    onClip: ((startMs: Long, endMs: Long) -> Unit)? = null,
) {
    val colors = speakerColors(data)
    val hitsByLine = remember(hits) { hits.groupBy { it.line } }
    LazyColumn(state = listState, modifier = Modifier.fillMaxSize().testTag("transcript_list")) {
        if (data.tldr.isNotEmpty()) item(key = "tldr") { TldrCard(data.tldr) }
        if (!data.analysed) {
            item(key = "hint") {
                Text(
                    stringResource(if (data.preliminary) R.string.transcript_live else R.string.transcript_unanalysed),
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                )
            }
        }
        itemsIndexed(rows, key = { _, r ->
            if (r is TranscriptRow.Header) "c${r.chapter}" else "l${(r as TranscriptRow.Line).line}"
        }) { _, row ->
            when (row) {
                is TranscriptRow.Header -> ChapterHeader(data, row.chapter, onRename, onChaptersChange)

                is TranscriptRow.Line -> {
                    val line = data.lines[row.line]
                    val showSpeaker = row.line == 0 || data.lines[row.line - 1].speakerId != line.speakerId
                    LineRow(
                        data = data,
                        index = row.line,
                        speaker = if (showSpeaker) speakerText(data, line.speakerId) else null,
                        speakerColor = line.speakerId?.let(colors),
                        current = row.line == current,
                        text = highlighted(line.text, hitsByLine[row.line].orEmpty(), currentHit),
                        onSeek = onSeek,
                        onChaptersChange = onChaptersChange,
                        onSpeaker = line.speakerId?.takeIf { data.analysed }?.let { { onSpeaker(it) } },
                        onClip = onClip,
                    )
                }
            }
        }
    }
}

@Composable
private fun TldrCard(tldr: List<String>) {
    Card(Modifier.fillMaxWidth().padding(12.dp)) {
        Column(Modifier.padding(12.dp)) {
            Text(stringResource(R.string.transcript_tldr), style = MaterialTheme.typography.titleSmall)
            tldr.forEach {
                Text("• $it", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 4.dp))
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ChapterHeader(
    data: TranscriptData,
    index: Int,
    onRename: (Int) -> Unit,
    onChaptersChange: (List<Chapter>) -> Unit,
) {
    val c = data.chapters[index]
    var menu by remember { mutableStateOf(false) }
    Box {
        Column(
            Modifier.fillMaxWidth()
                .combinedClickable(onClick = { menu = true }, onLongClick = { menu = true })
                .padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 4.dp)
                .testTag("chapter_header_$index"),
        ) {
            Text(chapterTitle(c, index), style = MaterialTheme.typography.titleMedium)
            c.summary?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
            if (c.source == ChapterSource.USER && index == 0) {
                Text(
                    stringResource(R.string.transcript_user_chapters),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
        }
        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
            DropdownMenuItem(text = { Text(stringResource(R.string.transcript_chapter_rename)) }, onClick = {
                menu =
                    false
                onRename(index)
            })
            if (index > 0) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.transcript_chapter_merge)) },
                    onClick = {
                        menu = false
                        onChaptersChange(ChapterEditor.mergeIntoPrevious(data.chapters, index))
                    },
                )
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun LineRow(
    data: TranscriptData,
    index: Int,
    speaker: String?,
    speakerColor: androidx.compose.ui.graphics.Color?,
    current: Boolean,
    text: AnnotatedString,
    onSeek: (Long) -> Unit,
    onChaptersChange: (List<Chapter>) -> Unit,
    /** The listener taps the speaker's name (S3-03d); null before the analysis knows the speakers. */
    onSpeaker: (() -> Unit)?,
    onClip: ((startMs: Long, endMs: Long) -> Unit)?,
) {
    val line = data.lines[index]
    var menu by remember { mutableStateOf(false) }
    // S1-21: the line playing now gets a soft tint and an accent bar on the left, not a heavy block.
    val accent = MaterialTheme.colorScheme.primary
    val tint = MaterialTheme.colorScheme.primaryContainer.copy(alpha = CURRENT_TINT)
    Box {
        Column(
            Modifier.fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 1.dp)
                .clip(MaterialTheme.shapes.medium)
                .then(if (current) Modifier.background(tint) else Modifier)
                .drawBehind {
                    if (current) {
                        drawRoundRect(
                            accent,
                            Offset(0f, 0f),
                            Size(CURRENT_BAR.toPx(), size.height),
                            CornerRadius(CURRENT_BAR.toPx() / 2),
                        )
                    }
                }
                .combinedClickable(onClick = { onSeek(line.startMs) }, onLongClick = { menu = true })
                .padding(horizontal = 12.dp, vertical = 8.dp)
                .testTag("line_$index"),
        ) {
            if (speaker != null) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        speaker,
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Bold,
                        color =
                        speakerColor ?: MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.testTag("speaker_$index").then(
                            if (onSpeaker == null) {
                                Modifier
                            } else {
                                Modifier.clip(MaterialTheme.shapes.small).clickable(
                                    onClickLabel = stringResource(R.string.speaker_change),
                                    onClick = onSpeaker,
                                ).padding(vertical = 4.dp)
                            },
                        ),
                    )
                    Text(
                        "  " + timestamp(line.startMs),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Text(
                text,
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.run { if (current) onSurface else onSurfaceVariant },
            )
        }
        LineMenu(data, index, menu, { menu = false }, onChaptersChange, onSpeaker, onClip)
    }
}

/**
 * Long press on a line: cut it or the speaker's whole turn out (S4-01), start a chapter here, move the current
 * chapter's start here, or say who speaks.
 */
@Composable
private fun LineMenu(
    data: TranscriptData,
    index: Int,
    open: Boolean,
    onDismiss: () -> Unit,
    onChaptersChange: (List<Chapter>) -> Unit,
    onSpeaker: (() -> Unit)?,
    onClip: ((startMs: Long, endMs: Long) -> Unit)?,
) {
    val startMs = data.lines[index].startMs
    DropdownMenu(expanded = open, onDismissRequest = onDismiss) {
        if (onClip != null) {
            val turn = turn(data.lines, index)
            val choices = listOfNotNull(
                R.string.transcript_clip_line to index..index,
                (R.string.transcript_clip_turn to turn).takeIf { turn.first < turn.last },
            )
            choices.forEach { (label, lines) ->
                DropdownMenuItem(
                    text = { Text(stringResource(label)) },
                    onClick = {
                        onDismiss()
                        onClip(data.lines[lines.first].startMs, data.lines[lines.last].endMs)
                    },
                )
            }
        }
        if (onSpeaker != null) {
            DropdownMenuItem(
                text = { Text(stringResource(R.string.speaker_change)) },
                onClick = {
                    onDismiss()
                    onSpeaker()
                },
            )
        }
        DropdownMenuItem(
            text = { Text(stringResource(R.string.transcript_chapter_split)) },
            onClick = {
                onDismiss()
                onChaptersChange(ChapterEditor.split(data.chapters, startMs, ""))
            },
        )
        val chapter = data.chapterAt(startMs)
        if (chapter > 0) {
            DropdownMenuItem(
                text = { Text(stringResource(R.string.transcript_chapter_move)) },
                onClick = {
                    onDismiss()
                    onChaptersChange(ChapterEditor.move(data.chapters, chapter, startMs))
                },
            )
        }
    }
}

@Composable
private fun highlighted(
    text: String,
    hits: List<TranscriptSearch.Hit>,
    current: TranscriptSearch.Hit?,
): AnnotatedString {
    if (hits.isEmpty()) return AnnotatedString(text)
    val match = MaterialTheme.colorScheme.tertiaryContainer
    val strong = MaterialTheme.colorScheme.tertiary
    val onStrong = MaterialTheme.colorScheme.onTertiary
    return buildAnnotatedString {
        var pos = 0
        hits.sortedBy { it.range.first }.forEach { h ->
            if (h.range.first < pos) return@forEach
            append(text.substring(pos, h.range.first))
            val style = if (h ==
                current
            ) {
                SpanStyle(background = strong, color = onStrong)
            } else {
                SpanStyle(background = match)
            }
            withStyle(style) { append(text.substring(h.range.first, h.range.last + 1)) }
            pos = h.range.last + 1
        }
        append(text.substring(pos))
    }
}

private fun timestamp(ms: Long): String {
    val s = ms / MS_PER_S
    val h = s / SECONDS_PER_HOUR
    val m = (s % SECONDS_PER_HOUR) / SECONDS_PER_MINUTE
    val sec = s % SECONDS_PER_MINUTE
    return if (h > 0) "%d:%02d:%02d".format(h, m, sec) else "%d:%02d".format(m, sec)
}

private const val MS_PER_S = 1_000L
private const val SECONDS_PER_MINUTE = 60
private const val SECONDS_PER_HOUR = 3_600

private const val CURRENT_TINT = 0.32f
private val CURRENT_BAR = 3.dp

/**
 * Each speaker's colour, readable on the theme's surface. By name, so a person the diarizer split in two, and the
 * listener named twice, keeps one colour.
 */
@Composable
internal fun speakerColors(data: TranscriptData): (String) -> Color? {
    val dark = MaterialTheme.colorScheme.surface.luminance() < DARK_BELOW
    val slots = remember(data.lines, data.speakerLabels) {
        SpeakerColors.assign(data.lines.map { data.label(it.speakerId) ?: it.speakerId })
    }
    return { id -> slots[data.label(id) ?: id]?.let { SpeakerColors.color(it, dark) } }
}

private const val DARK_BELOW = 0.5f
