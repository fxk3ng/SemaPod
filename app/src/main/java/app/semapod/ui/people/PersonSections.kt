/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.ui.people

import android.content.Intent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import app.semapod.R
import app.semapod.player.discovery.Album
import app.semapod.player.discovery.Book
import app.semapod.player.discovery.Research
import app.semapod.sema.data.people.PersonAppearance
import app.semapod.ui.common.Artwork
import app.semapod.ui.common.ArtworkCover
import app.semapod.ui.common.humanDuration
import app.semapod.ui.common.text
import app.semapod.ui.library.HEADLINE
import java.text.NumberFormat

private val flat = @Composable { ListItemDefaults.colors(containerColor = Color.Transparent) }

/** Several people have the name: the listener picks on the page. */
internal fun LazyListScope.namesakes(person: PersonView, onChoose: (String?) -> Unit) =
    section("namesakes", { stringResource(R.string.people_choose_title, person.name) }) {
        person.options.forEach { o ->
            ListItem(
                content = { Text(o.label) },
                supportingContent = o.description?.let { d -> { Text(d) } },
                colors = flat(),
                modifier = Modifier.clickable { onChoose(o.qid) },
            )
        }
        TextButton(onClick = { onChoose(null) }) { Text(stringResource(R.string.people_none_of_these)) }
    }

/** S5-19: the person's shows on Podcast Index, those they host first. */
internal fun LazyListScope.podcasts(
    state: PersonPageState,
    onOpenPodcast: (Long) -> Unit,
    onPreview: (feedUrl: String) -> Unit,
    onSubscribe: (String) -> Unit,
    busyFeed: String?,
) {
    if (state.shows.isEmpty()) return
    section("podcasts", { stringResource(R.string.person_podcasts) }) {
        state.shows.forEach { show ->
            val id = state.podcastId(show)
            val role = stringResource(if (show.hosts) R.string.person_hosts else R.string.people_guest)
            ListItem(
                leadingContent = { Artwork(show.imageUrl, SHOW_ART) },
                content = { Text(show.feedTitle, style = MaterialTheme.typography.titleMedium.merge(HEADLINE)) },
                supportingContent = {
                    Column {
                        Text("$role · " + pluralStringResource(R.plurals.person_episodes, show.episodes, show.episodes))
                        show.latestTitle?.let {
                            Text(it, fontStyle = FontStyle.Italic, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                },
                trailingContent = when {
                    id != null -> null

                    busyFeed != null && busyFeed == show.feedUrl -> {
                        { CircularProgressIndicator(Modifier.size(24.dp)) }
                    }

                    show.feedUrl != null -> {
                        {
                            TextButton(onClick = {
                                onSubscribe(show.feedUrl!!)
                            }) { Text(stringResource(R.string.search_subscribe)) }
                        }
                    }

                    else -> null
                },
                colors = flat(),
                modifier = when {
                    id != null -> Modifier.clickable { onOpenPodcast(id) }
                    show.feedUrl != null -> Modifier.clickable { onPreview(show.feedUrl!!) }
                    else -> Modifier
                },
            )
        }
    }
}

/** Other episodes in the library with the same person. */
internal fun LazyListScope.library(
    appearances: List<PersonAppearance>,
    talk: Map<Long, Long>,
    onOpenEpisode: (Long) -> Unit,
) {
    if (appearances.isEmpty()) return
    section("library", { stringResource(R.string.people_also_in) }) {
        appearances.forEach { a ->
            Column(Modifier.clickable { onOpenEpisode(a.episodeId) }.padding(vertical = 8.dp)) {
                a.podcastTitle?.let {
                    Text(it, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                }
                Text(
                    a.title.orEmpty(),
                    style = MaterialTheme.typography.titleSmall.merge(HEADLINE),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                talk[a.episodeId]?.let {
                    Text(
                        stringResource(R.string.person_speaks, humanDuration(it).text()),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

/** Open Library: covers in a row. */
internal fun LazyListScope.books(books: List<Book>) {
    if (books.isEmpty()) return
    section("books", { stringResource(R.string.person_books) }) {
        LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            items(books, key = { it.title }) { b ->
                Column(Modifier.width(BOOK)) {
                    ArtworkCover(b.coverUrl, BOOK_RATIO)
                    Text(
                        b.title,
                        style = MaterialTheme.typography.labelLarge.merge(HEADLINE),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                    b.year?.let { Text(it, style = MaterialTheme.typography.labelSmall) }
                }
            }
        }
    }
}

/** OpenAlex: where they work, how much and how often cited, their most cited papers. */
internal fun LazyListScope.research(r: Research?) {
    if (r == null || r.works == 0) return
    section("research", { stringResource(R.string.person_research) }) {
        val n = NumberFormat.getIntegerInstance()
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            if (r.institutions.isNotEmpty()) {
                Text(
                    r.institutions.joinToString(" · "),
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
            Text(
                listOfNotNull(
                    pluralStringResource(R.plurals.person_works, r.works, n.format(r.works)),
                    pluralStringResource(R.plurals.person_citations, r.citations, n.format(r.citations)),
                    r.hIndex?.let { stringResource(R.string.person_h_index, it) },
                ).joinToString(" · "),
                style = MaterialTheme.typography.bodyMedium,
            )
            if (r.topics.isNotEmpty()) {
                Text(
                    r.topics.joinToString(", "),
                    style = MaterialTheme.typography.bodySmall,
                    fontStyle = FontStyle.Italic,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            r.topWorks.forEach { w ->
                Column(Modifier.padding(top = 6.dp)) {
                    Text(w.title, style = MaterialTheme.typography.titleSmall.merge(HEADLINE))
                    Text(
                        listOfNotNull(
                            w.year?.toString(),
                            pluralStringResource(R.plurals.person_citations, w.citations, n.format(w.citations)),
                        ).joinToString(" · "),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

/** MusicBrainz: albums by year. */
internal fun LazyListScope.albums(albums: List<Album>) {
    if (albums.isEmpty()) return
    section("albums", { stringResource(R.string.person_albums) }) {
        albums.forEach { a ->
            Row(Modifier.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    a.year.orEmpty(),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.width(YEAR),
                )
                Text(a.title, style = MaterialTheme.typography.bodyLarge.merge(HEADLINE))
            }
        }
    }
}

/**
 * Where it all came from. Wikipedia's text is CC BY-SA 4.0 and has to be credited with the article, so the credit
 * opens it; nothing else on the page links out.
 */
@Composable
internal fun Sources(state: PersonPageState, onNotThisPerson: (() -> Unit)?, onSomeoneElse: (() -> Unit)? = null) {
    val context = LocalContext.current
    val profile = state.profile
    val names = listOfNotNull(
        "Wikidata (CC0)".takeIf { state.person?.qid != null },
        "Podcast Index".takeIf { state.shows.isNotEmpty() },
        "Open Library".takeIf { profile?.books?.isNotEmpty() == true },
        "OpenAlex (CC0)".takeIf { profile?.research != null },
        "MusicBrainz (CC0)".takeIf { profile?.albums?.isNotEmpty() == true },
    )
    Column(Modifier.padding(horizontal = PAGE).padding(bottom = 24.dp)) {
        HorizontalDivider(thickness = 2.dp, color = MaterialTheme.colorScheme.onSurface)
        val lang = profile?.introLang
        val title = profile?.introTitle
        val credit = if (lang != null && title != null) {
            stringResource(R.string.person_wikipedia_credit, title)
        } else if (state.person?.extract != null) {
            stringResource(R.string.people_source)
        } else {
            null
        }
        val article = if (lang != null && title != null) {
            "https://$lang.wikipedia.org/wiki/${title.replace(' ', '_')}"
        } else {
            state.person?.pageUrl
        }
        credit?.let {
            Text(
                it,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(top = 8.dp).clickable(enabled = article != null) {
                    article?.let { url ->
                        context.startActivity(
                            Intent(Intent.ACTION_VIEW, url.toUri()).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                        )
                    }
                },
            )
        }
        if (names.isNotEmpty()) {
            Text(
                stringResource(R.string.person_sources, names.joinToString(", ")),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 4.dp),
            )
        }
        Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            onNotThisPerson?.let {
                TextButton(onClick = it) { Text(stringResource(R.string.people_not_this_person)) }
            }
            onSomeoneElse?.let {
                TextButton(onClick = it) { Text(stringResource(R.string.person_someone_else_open)) }
            }
        }
    }
}

private val SHOW_ART = 56.dp
private val BOOK = 96.dp
private const val BOOK_RATIO = 2f / 3f
private val YEAR = 56.dp
