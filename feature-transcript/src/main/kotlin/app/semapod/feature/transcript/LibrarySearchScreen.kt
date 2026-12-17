/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.feature.transcript

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Card
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import app.semapod.sema.core.search.ChapterCard
import app.semapod.sema.core.search.MatchKind
import app.semapod.sema.core.search.Snippet

/** One search result as shown: the fused card plus what the library knows about its episode. */
data class SearchResultItem(val card: ChapterCard, val episodeTitle: String, val podcastTitle: String)

data class LibrarySearchState(
    val query: String = "",
    val items: List<SearchResultItem> = emptyList(),
    val searching: Boolean = false,
    /** A search for [query] has finished (distinguishes "nothing found" from "not searched yet"). */
    val searched: Boolean = false,
    val semanticUsed: Boolean = false,
)

/**
 * Library-wide search (PLAN S2-10): one card per chapter with matches; tap plays from the match (with a short
 * lead-in), "Play chapter" from the chapter start.
 *
 * The app adds its own sections around the transcript cards: [before] (e.g. matching podcasts and episode titles)
 * and [after] (e.g. the podcast directory). [otherResults] says whether they found anything, so "nothing found"
 * shows only when nothing did; [transcriptsHeader] then titles the transcript cards.
 */
@Composable
fun LibrarySearchScreen(
    state: LibrarySearchState,
    onQueryChange: (String) -> Unit,
    onPlay: (episodeId: Long, positionMs: Long) -> Unit,
    modifier: Modifier = Modifier,
    hint: String = stringResource(R.string.search_hint),
    intro: String = stringResource(R.string.search_intro),
    transcriptsHeader: String? = null,
    otherResults: Boolean = false,
    before: LazyListScope.() -> Unit = {},
    after: LazyListScope.() -> Unit = {},
    filters: @Composable () -> Unit = {},
    /** Shown instead of [intro] while the field is empty (e.g. suggestions). */
    emptyContent: (@Composable () -> Unit)? = null,
) {
    val focus = LocalFocusManager.current
    Column(modifier.fillMaxSize()) {
        OutlinedTextField(
            value = state.query,
            onValueChange = onQueryChange,
            singleLine = true,
            leadingIcon = { Icon(painterResource(R.drawable.tr_ic_search), null) },
            placeholder = { Text(hint) },
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { focus.clearFocus() }), // results are already live
            modifier = Modifier.fillMaxWidth().padding(12.dp).testTag("library_search_field"),
        )
        filters()
        if (state.searching) LinearProgressIndicator(Modifier.fillMaxWidth())
        when {
            state.query.isBlank() -> emptyContent?.invoke() ?: Hint(intro)

            state.searched && state.items.isEmpty() && !otherResults ->
                Column {
                    Hint(stringResource(R.string.search_none, state.query.trim()))
                    LazyColumn(Modifier.fillMaxSize()) { after() }
                }

            else -> Results(state, onPlay, transcriptsHeader, otherResults, before, after)
        }
    }
}

@Composable
private fun Hint(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.bodyMedium,
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
    )
}

@Composable
private fun Results(
    state: LibrarySearchState,
    onPlay: (Long, Long) -> Unit,
    transcriptsHeader: String?,
    otherResults: Boolean,
    before: LazyListScope.() -> Unit,
    after: LazyListScope.() -> Unit,
) {
    // Sections arrive one by one (titles before transcripts, the directory last); without this the list keeps its
    // first item in view and new sections land above the screen. Scrolling by the user changes none of the keys.
    val list = rememberLazyListState()
    LaunchedEffect(state.query, state.searched, state.items.isEmpty(), otherResults) { list.scrollToItem(0) }
    LazyColumn(
        state = list,
        contentPadding = PaddingValues(vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.fillMaxSize().testTag("library_search_results"),
    ) {
        before()
        if (transcriptsHeader != null && state.items.isNotEmpty()) {
            item(key = "transcripts-header") { SectionHeader(transcriptsHeader) }
        }
        if (state.searched && !state.semanticUsed && state.items.isNotEmpty()) {
            item(key = "words-only") {
                Text(
                    stringResource(R.string.search_words_only),
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(horizontal = 12.dp),
                )
            }
        }
        items(state.items, key = { "${it.card.episodeId}:${it.card.chapterIndex}" }) {
            ResultCard(it, onPlay, Modifier.padding(horizontal = 12.dp))
        }
        after()
    }
}

/** Title above one group of search results. */
@Composable
fun SectionHeader(text: String, modifier: Modifier = Modifier) {
    Text(
        text,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp),
    )
}

@Composable
private fun ResultCard(item: SearchResultItem, onPlay: (Long, Long) -> Unit, modifier: Modifier = Modifier) {
    val card = item.card
    Card(
        modifier.fillMaxWidth()
            .clickable { onPlay(card.episodeId, (card.hitMs - LEAD_IN_MS).coerceAtLeast(card.chapterStartMs)) }
            .testTag("result_${card.episodeId}_${card.chapterIndex}"),
    ) {
        Column(Modifier.padding(start = 12.dp, end = 12.dp, top = 10.dp)) {
            Text(
                item.podcastTitle,
                style = MaterialTheme.typography.labelMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                item.episodeTitle,
                style = MaterialTheme.typography.titleSmall,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                (card.chapterTitle?.ifBlank { null } ?: stringResource(R.string.search_whole_episode)) + "  ·  " +
                    clock(card.hitMs),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(top = 4.dp),
            )
            Text(
                snippet(card.snippet),
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(top = 4.dp),
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(matchLabel(card), style = MaterialTheme.typography.labelSmall, modifier = Modifier.weight(1f))
                if (card.chapterIndex >= 0) {
                    TextButton(onClick = { onPlay(card.episodeId, card.chapterStartMs) }) {
                        Text(stringResource(R.string.search_play_chapter))
                    }
                }
            }
        }
    }
}

@Composable
private fun matchLabel(card: ChapterCard): String = listOfNotNull(
    card.textHits.takeIf { it > 0 }?.let { pluralStringResource(R.plurals.search_text_hits, it, it) },
    stringResource(R.string.search_meaning).takeIf { MatchKind.MEANING in card.matches },
).joinToString("  ·  ")

@Composable
private fun snippet(marked: String): AnnotatedString {
    val (text, ranges) = Snippet.parse(marked)
    val style = SpanStyle(background = MaterialTheme.colorScheme.tertiaryContainer, fontWeight = FontWeight.SemiBold)
    return buildAnnotatedString {
        var pos = 0
        ranges.forEach { r ->
            append(text.substring(pos, r.first))
            withStyle(style) { append(text.substring(r)) }
            pos = r.last + 1
        }
        append(text.substring(pos))
    }
}

private fun clock(ms: Long): String {
    val s = ms / MS_PER_S
    val h = s / S_PER_H
    return if (h >
        0
    ) {
        "%d:%02d:%02d".format(h, s % S_PER_H / S_PER_MIN, s % S_PER_MIN)
    } else {
        "%d:%02d".format(
            s / S_PER_MIN,
            s % S_PER_MIN,
        )
    }
}

/** Start this much before the match so the sentence is heard from its beginning. */
const val LEAD_IN_MS = 2_000L
private const val MS_PER_S = 1_000L
private const val S_PER_MIN = 60
private const val S_PER_H = 3_600
