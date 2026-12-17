/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.ui.people

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.semapod.R
import app.semapod.player.discovery.PersonFacts
import app.semapod.ui.common.ArtworkCover
import app.semapod.ui.library.HEADLINE
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException
import java.time.format.FormatStyle

/**
 * S5-20: someone from an episode as a Journal story: kicker, serif headline, photo beside a fact box, Wikipedia's
 * intro as the body, then their podcasts, books, research and albums. Everything is read from the sources and shown
 * here; the only link out is the licence credit Wikipedia's text needs.
 */
@Composable
fun PersonRoute(
    episodeId: Long,
    nameKey: String,
    actions: PersonPageActions,
    modifier: Modifier = Modifier,
    viewModel: PersonPageViewModel = hiltViewModel(),
) {
    val state by remember(episodeId, nameKey) { viewModel.page(episodeId, nameKey) }
        .collectAsStateWithLifecycle(PersonPageState())
    val busy by viewModel.busy.collectAsStateWithLifecycle()
    val search by viewModel.search.collectAsStateWithLifecycle()
    var searching by rememberSaveable { mutableStateOf(false) }
    PersonPage(
        state = state,
        actions = actions,
        busyFeed = busy,
        onChoose = { qid -> viewModel.choose(episodeId, nameKey, qid) },
        onSubscribe = { url -> viewModel.subscribe(url) { id -> id?.let(actions.onOpenPodcast) } },
        modifier = modifier,
        onSomeoneElse = { searching = true },
    )
    if (searching) {
        val close = {
            searching = false
            viewModel.endSearch()
        }
        PersonSearchDialog(state.person?.name.orEmpty(), search, viewModel::find, onPick = { qid ->
            viewModel.choose(episodeId, nameKey, qid)
            close()
        }, onDismiss = close)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PersonPage(
    state: PersonPageState,
    actions: PersonPageActions,
    onChoose: (String?) -> Unit,
    onSubscribe: (String) -> Unit,
    modifier: Modifier = Modifier,
    busyFeed: String? = null,
    onSomeoneElse: () -> Unit = {},
) {
    Scaffold(
        modifier = modifier,
        topBar = {
            TopAppBar(
                title = {},
                navigationIcon = {
                    IconButton(onClick = actions.onBack) {
                        Icon(painterResource(R.drawable.ic_arrow_back), stringResource(R.string.action_back))
                    }
                },
            )
        },
    ) { padding ->
        val person = state.person
        if (person == null) {
            Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) {
                if (!state.loaded) CircularProgressIndicator()
            }
            return@Scaffold
        }
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding).testTag(PERSON_PAGE),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item(key = "head") { Head(person) }
            item(key = "lead") { PhotoAndFacts(person.imageUrl, state.profile?.facts ?: PersonFacts()) }
            item(key = "body") { Body(state.profile?.intro ?: person.extract) }
            if (person.options.isNotEmpty()) namesakes(person, onChoose)
            spoken(state, actions.onPlayFrom)
            podcasts(state, actions.onOpenPodcast, actions.onPreview, onSubscribe, busyFeed)
            library(state.appearances, state.talk, actions.onOpenEpisode)
            state.profile?.let { p ->
                books(p.books)
                research(p.research)
                albums(p.albums)
            }
            item(key = "sources") {
                Sources(
                    state,
                    onNotThisPerson = { onChoose(null) }.takeIf { person.qid != null },
                    onSomeoneElse = onSomeoneElse.takeIf { state.lookup },
                )
            }
        }
    }
}

/** The Journal's heading: a rule, the role as kicker, the name as headline, the description as standfirst. */
@Composable
private fun Head(person: PersonView) {
    Column(Modifier.padding(horizontal = PAGE)) {
        HorizontalDivider(thickness = 2.dp, color = MaterialTheme.colorScheme.onSurface)
        Kicker(stringResource(if (person.host) R.string.people_host else R.string.people_guest))
        Text(person.name, style = MaterialTheme.typography.displaySmall.merge(HEADLINE))
        person.description?.let {
            Text(
                it.replaceFirstChar(Char::uppercaseChar),
                style = MaterialTheme.typography.titleMedium,
                fontStyle = FontStyle.Italic,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 4.dp),
            )
        }
    }
}

/** Small caps line over a headline or section, as in the Journal. */
@Composable
internal fun Kicker(text: String, modifier: Modifier = Modifier) {
    Text(
        text.uppercase(),
        style = MaterialTheme.typography.labelMedium,
        fontWeight = FontWeight.Bold,
        letterSpacing = 2.sp,
        color = MaterialTheme.colorScheme.primary,
        modifier = modifier.padding(top = 8.dp, bottom = 4.dp),
    )
}

/** The photo, and beside it the Wikidata facts as a profile box. */
@Composable
private fun PhotoAndFacts(imageUrl: String?, facts: PersonFacts) {
    val rows = factRows(facts)
    if (imageUrl == null && rows.isEmpty()) return
    Row(Modifier.padding(horizontal = PAGE), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        if (imageUrl != null) {
            ArtworkCover(imageUrl, PORTRAIT, Modifier.weight(if (rows.isEmpty()) 1f else PHOTO_SHARE))
        }
        if (rows.isNotEmpty()) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Kicker(stringResource(R.string.person_facts), Modifier)
                rows.forEach { (label, value) ->
                    Column {
                        Text(
                            label,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Text(value, style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
        }
    }
}

@Composable
private fun factRows(f: PersonFacts): List<Pair<String, String>> = buildList {
    val born = f.born?.let(::readableDate)
    val place = f.birthPlace
    when {
        born != null && place != null ->
            add(stringResource(R.string.person_born) to stringResource(R.string.person_date_in, born, place))

        born != null -> add(stringResource(R.string.person_born) to born)
    }
    f.died?.let { add(stringResource(R.string.person_died) to readableDate(it)) }
    listOf(
        R.string.person_occupation to f.occupations,
        R.string.person_employer to f.employers,
        R.string.person_education to f.education,
        R.string.person_awards to f.awards,
    ).forEach { (label, values) -> if (values.isNotEmpty()) add(stringResource(label) to values.joinToString(", ")) }
    f.website?.let {
        add(stringResource(R.string.person_website) to it.removePrefix("https://").removePrefix("http://"))
    }
}

/** "1972-06-12" in the phone's long date format; a bare year stays as it is. */
internal fun readableDate(iso: String): String = try {
    LocalDate.parse(iso).format(DateTimeFormatter.ofLocalizedDate(FormatStyle.LONG))
} catch (@Suppress("SwallowedException") e: DateTimeParseException) {
    iso
}

/** Wikipedia's intro as the story: the first paragraph as the lead with a drop initial, the rest as body text. */
@Composable
private fun Body(text: String?) {
    val paragraphs = text?.split('\n')?.map(String::trim)?.filter(String::isNotEmpty).orEmpty()
    if (paragraphs.isEmpty()) {
        Text(
            stringResource(R.string.people_no_article),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = PAGE),
        )
        return
    }
    Column(Modifier.padding(horizontal = PAGE), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        paragraphs.forEachIndexed { i, p ->
            val style = MaterialTheme.typography.bodyLarge.copy(fontFamily = FontFamily.Serif, lineHeight = 1.5.em)
            if (i == 0) {
                Text(
                    buildAnnotatedString {
                        withStyle(SpanStyle(fontSize = 2.em, fontWeight = FontWeight.Bold)) { append(p.take(1)) }
                        append(p.drop(1))
                    },
                    style = style,
                    modifier = Modifier.fillMaxWidth(),
                )
            } else {
                Text(p, style = style)
            }
        }
    }
}

internal val PAGE = 16.dp
internal const val PERSON_PAGE = "person_page"
private const val PORTRAIT = 3f / 4f
private const val PHOTO_SHARE = 0.8f

/** A section of the page: a thin rule, its kicker, then [content]. */
internal fun LazyListScope.section(key: String, title: @Composable () -> String, content: @Composable () -> Unit) {
    item(key = key) {
        Column(Modifier.padding(horizontal = PAGE)) {
            HorizontalDivider()
            Kicker(title())
            content()
        }
    }
}
