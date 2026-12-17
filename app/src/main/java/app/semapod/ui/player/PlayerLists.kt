/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.ui.player

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SecondaryScrollableTabRow
import androidx.compose.material3.SecondaryTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.semapod.R
import app.semapod.ads.AdMark
import app.semapod.sema.core.pipeline.StageId
import app.semapod.sema.core.publisher.Chapter
import app.semapod.sema.data.playback.BookmarkEntity
import app.semapod.sema.data.publisher.PublisherSegmentEntity
import app.semapod.sema.data.sem.SemStageEntity
import app.semapod.ui.library.formatDuration
import app.semapod.feature.clips.R as ClipR

/** What the player lists under the controls (PLAN S1-07: publisher chapters and transcript; S1-06 bookmarks). */
data class PlayerContent(
    val bookmarks: List<BookmarkEntity> = emptyList(),
    /** The chapters the episode shows (yours > listed publisher > AI, S2-11), sorted by start. */
    val chapters: List<Chapter> = emptyList(),
    val segments: List<PublisherSegmentEntity> = emptyList(),
    /** S2-12: the phone's own transcript exists (finished, or ASR's windows so far): the tab shows for it too. */
    val ownTranscript: Boolean = false,
    /** Ads on the seek bar (S3-02): skipped ones and marked-only ones in different colours. */
    val adMarks: List<AdMark> = emptyList(),
    /** What the analysis has made ready for this episode: the audio sheet greys out what can't act yet. */
    val ready: AnalysisReady = AnalysisReady(),
    /** S5-62: the episode's podcast, for its page from the player. */
    val podcastId: Long? = null,
)

/**
 * Which audio settings can act on an episode yet. Even loudness needs the measured loudness (stage LOUDNESS), the
 * ad modes need the ad search (stage ADS) or ad marks from elsewhere (feed chapters). Skip silence and "clean up
 * speech" work live, streaming too, and need nothing.
 */
data class AnalysisReady(
    val loudness: Boolean = false,
    val ads: Boolean = false,
    /** S3-06: the tagger has listened, so music is known apart from speech. */
    val music: Boolean = false,
) {
    companion object {
        /** From the episode's recorded stages; a stage recorded as skipped ("skip:…") made nothing. */
        fun of(stages: List<SemStageEntity>, adMarks: List<AdMark>): AnalysisReady {
            val done = stages.filterNot { it.modelId.startsWith(SKIPPED) }.map { it.stage }.toSet()
            return AnalysisReady(
                loudness = StageId.LOUDNESS.key in done,
                music = StageId.ACOUSTIC.key in done && StageId.LOUDNESS.key in done,
                ads = StageId.ADS.key in done || adMarks.isNotEmpty(),
            )
        }

        private const val SKIPPED = "skip:"
    }
}

enum class PlayerTab { CHAPTERS, TRANSCRIPT, BOOKMARKS }

/** Tabs that have something to show; bookmarks always (it hosts the "add" hint). */
fun PlayerContent.tabs(): List<PlayerTab> = buildList {
    if (chapters.isNotEmpty()) add(PlayerTab.CHAPTERS)
    if (segments.isNotEmpty() || ownTranscript) add(PlayerTab.TRANSCRIPT)
    add(PlayerTab.BOOKMARKS)
}

/** Index of the item playing at [positionMs]: the last one starting at or before it, -1 before the first. */
fun <T> List<T>.indexAt(positionMs: Long, start: (T) -> Long): Int {
    var lo = 0
    var hi = size - 1
    var found = -1
    while (lo <= hi) {
        val mid = (lo + hi) ushr 1
        if (start(this[mid]) <= positionMs) {
            found = mid
            lo = mid + 1
        } else {
            hi = mid - 1
        }
    }
    return found
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PlayerTabRow(tabs: List<PlayerTab>, selected: PlayerTab, onSelect: (PlayerTab) -> Unit) {
    val index = tabs.indexOf(selected).coerceAtLeast(0)
    val color = MaterialTheme.colorScheme.surface
    val modifier = Modifier.padding(top = 8.dp)
    val content = @Composable {
        tabs.forEach { tab ->
            Tab(
                selected = tab == selected,
                onClick = { onSelect(tab) },
                text = {
                    Text(
                        stringResource(
                            when (tab) {
                                PlayerTab.CHAPTERS -> R.string.player_chapters
                                PlayerTab.TRANSCRIPT -> R.string.player_transcript
                                PlayerTab.BOOKMARKS -> R.string.player_bookmarks
                            },
                        ),
                        maxLines = 1,
                    )
                },
            )
        }
    }
    // Equal thirds break the words at large font sizes; then the row scrolls instead.
    if (LocalDensity.current.fontScale > LARGE_FONT) {
        SecondaryScrollableTabRow(index, modifier, containerColor = color, edgePadding = 0.dp, tabs = content)
    } else {
        SecondaryTabRow(index, modifier, containerColor = color, tabs = content)
    }
}

private const val LARGE_FONT = 1.3f

@Composable
internal fun ChapterRow(
    chapter: Chapter,
    number: Int,
    current: Boolean,
    onSeek: (Long) -> Unit,
    nextStartMs: Long? = null,
    onShare: (() -> Unit)? = null,
) {
    // Chapters the phone placed have no title until SUMMARIES runs (S2-12).
    val title = chapter.title.ifBlank { stringResource(R.string.player_chapter_untitled, number) }
    val lengthMs = (chapter.endMs ?: nextStartMs)?.minus(chapter.startMs)?.takeIf { it > 0 }
    ListItem(
        content = {
            Text(
                title,
                fontWeight = if (current) FontWeight.SemiBold else FontWeight.Normal,
                color = if (current) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        },
        leadingContent = {
            Text(
                formatDuration(chapter.startMs / MS_PER_S),
                style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        },
        trailingContent = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                lengthMs?.let {
                    Text(
                        stringResource(R.string.duration_minutes, (it / MS_PER_MIN).coerceAtLeast(1)),
                        style = MaterialTheme.typography.labelSmall,
                    )
                }
                // S5-14: share the chapter as audio or text, after a look at its edges.
                onShare?.let {
                    IconButton(onClick = it) {
                        Icon(painterResource(R.drawable.ic_share), stringResource(ClipR.string.clip_share_chapter))
                    }
                }
            }
        },
        colors = highlight(current),
        modifier = Modifier.clickable { onSeek(chapter.startMs) }.padding(horizontal = 8.dp),
    )
}

@Composable
private fun highlight(current: Boolean) = if (current) {
    ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh)
} else {
    ListItemDefaults.colors()
}

/** The list under the tabs; current chapter highlighted, tap to seek. */
internal fun LazyListScope.playerList(
    tab: PlayerTab,
    content: PlayerContent,
    positionMs: Long,
    actions: PlayerActions,
    onShareChapter: (Int) -> Unit = {},
) {
    when (tab) {
        PlayerTab.CHAPTERS -> {
            val current = content.chapters.indexAt(positionMs) { it.startMs }
            itemsIndexed(content.chapters, key = { _, c -> "c${c.startMs}" }) { i, c ->
                ChapterRow(c, i + 1, i == current, actions.seekTo, content.chapters.getOrNull(i + 1)?.startMs) {
                    onShareChapter(i)
                }
            }
        }

        PlayerTab.TRANSCRIPT -> Unit

        // opens TranscriptScreen instead (S2-09)

        PlayerTab.BOOKMARKS -> items(content.bookmarks, key = { it.id }) { b -> BookmarkRow(b, actions) }
    }
}

@Composable
private fun BookmarkRow(b: BookmarkEntity, actions: PlayerActions) {
    ListItem(
        content = { Text(formatDuration(b.positionMs / MS_PER_S)) },
        supportingContent = b.label?.let { { Text(it) } },
        leadingContent = {
            IconButton(onClick = { actions.playFrom(b.episodeId, b.positionMs) }) {
                Icon(painterResource(R.drawable.ic_play), stringResource(R.string.player_play))
            }
        },
        trailingContent = {
            IconButton(onClick = { actions.deleteBookmark(b.id) }) {
                Icon(painterResource(R.drawable.ic_close), stringResource(R.string.player_bookmark_delete))
            }
        },
        modifier = Modifier.padding(horizontal = 8.dp),
    )
}

private const val MS_PER_S = 1000L
private const val MS_PER_MIN = 60_000L
