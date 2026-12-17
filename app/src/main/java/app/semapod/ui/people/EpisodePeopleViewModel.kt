/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.ui.people

import androidx.lifecycle.ViewModel
import app.semapod.people.PeopleRepository
import app.semapod.people.PeopleSettings
import app.semapod.sema.core.people.PeopleJson
import app.semapod.sema.core.people.PersonSource
import app.semapod.sema.core.people.WikiHuman
import app.semapod.sema.data.people.EpisodePersonEntity.Status
import app.semapod.sema.data.people.EpisodePersonRow
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import javax.inject.Inject

/** Someone in the episode, ready for the page (S4-06a). */
data class PersonView(
    val nameKey: String,
    val name: String,
    val host: Boolean,
    val qid: String?,
    val description: String?,
    val extract: String?,
    val imageUrl: String?,
    val pageUrl: String?,
    /** Several namesakes fit: the listener picks. */
    val options: List<WikiHuman>,
)

@HiltViewModel
class EpisodePeopleViewModel @Inject constructor(
    private val repository: PeopleRepository,
    private val settings: PeopleSettings,
) : ViewModel() {
    /**
     * The episode's people; looks them up once per page visit when the listener allows it. The page on screen comes
     * first (S5-53); the lookup goes on when the page is left (S5-58).
     */
    fun people(episodeId: Long): Flow<List<PersonView>> {
        if (settings.enabled.value) repository.lookUp(episodeId)
        return repository.observe(episodeId).map { rows -> rows.mapNotNull(::personView) }
    }
}

/** The row as the page shows it; null for a loose name Wikidata didn't confirm. */
internal fun personView(r: EpisodePersonRow): PersonView? {
    val status = Status.entries.firstOrNull { it.name == r.status }
    val known = status == Status.ACCEPTED || status == Status.CHOSEN
    // S4-06b: a name from a strong source (feed, author, notes, the title addressing the guest, an introduction)
    // is shown without a Wikipedia match; one from a loose title pattern only once Wikidata confirmed it.
    val strong = PersonSource.entries.firstOrNull { it.name == r.source }?.strong == true
    if (!known && !strong && status != Status.AMBIGUOUS) return null
    return PersonView(
        nameKey = r.nameKey,
        name = r.name,
        host = r.role == "HOST",
        qid = r.qid.takeIf { known },
        description = r.description.takeIf { known },
        extract = r.extract.takeIf { known },
        imageUrl = (if (known) r.wikiImageUrl else null) ?: r.imageUrl,
        pageUrl = (if (known) r.pageUrl else null) ?: r.href,
        options = if (status == Status.AMBIGUOUS) PeopleJson.decodeOptions(r.optionsJson) else emptyList(),
    )
}
