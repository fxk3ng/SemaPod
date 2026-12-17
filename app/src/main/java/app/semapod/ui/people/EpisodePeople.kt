/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.ui.people

import androidx.annotation.PluralsRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.semapod.R
import app.semapod.ui.common.Artwork

/**
 * The people on the episode page (S4-06a): the hosts under "Host", the guests under "Guest" (S5-31), with Wikidata's
 * description. Tapping opens the person page (S5-20), which also lets the listener pick among namesakes.
 */
@Composable
fun EpisodePeopleSection(
    episodeId: Long,
    onOpenPerson: (episodeId: Long, nameKey: String) -> Unit,
    modifier: Modifier = Modifier,
    viewModel: EpisodePeopleViewModel = hiltViewModel(),
) {
    val people by remember(episodeId) { viewModel.people(episodeId) }.collectAsStateWithLifecycle(emptyList())
    EpisodePeople(people, { onOpenPerson(episodeId, it) }, modifier)
}

@Composable
internal fun EpisodePeople(people: List<PersonView>, onOpen: (nameKey: String) -> Unit, modifier: Modifier = Modifier) {
    val (hosts, guests) = people.partition { it.host }
    Column(modifier) {
        PeopleGroup(R.plurals.people_hosts, hosts, onOpen)
        PeopleGroup(R.plurals.people_guests, guests, onOpen)
    }
}

/** One role with its headline; nothing at all when nobody has it. */
@Composable
private fun PeopleGroup(@PluralsRes title: Int, people: List<PersonView>, onOpen: (String) -> Unit) {
    if (people.isEmpty()) return
    Text(
        pluralStringResource(title, people.size),
        style = MaterialTheme.typography.titleMedium,
        modifier = Modifier.padding(top = 16.dp, bottom = 4.dp).semantics { heading() },
    )
    people.forEach { p -> PersonRow(p) { onOpen(p.nameKey) } }
}

@Composable
private fun PersonRow(p: PersonView, onClick: () -> Unit) {
    val detail = if (p.options.isNotEmpty()) stringResource(R.string.people_which_one) else p.description
    ListItem(
        leadingContent = { Artwork(p.imageUrl, AVATAR) },
        content = { Text(p.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        supportingContent = detail?.let { { Text(it, maxLines = 2, overflow = TextOverflow.Ellipsis) } },
        modifier = Modifier.clickable(onClick = onClick),
    )
}

private val AVATAR = 48.dp
