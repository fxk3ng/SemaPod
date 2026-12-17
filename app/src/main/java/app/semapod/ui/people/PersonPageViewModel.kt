/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.ui.people

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.semapod.people.PeopleRepository
import app.semapod.people.PeopleSettings
import app.semapod.people.PersonPageData
import app.semapod.player.discovery.PersonProfile
import app.semapod.player.discovery.ShowAppearance
import app.semapod.player.discovery.ShowAppearances
import app.semapod.player.feed.opml.OpmlParser
import app.semapod.player.library.LibraryRepository
import app.semapod.player.library.SubscribeResult
import app.semapod.sema.core.people.SpokenPart
import app.semapod.sema.core.people.WikiHuman
import app.semapod.sema.data.people.PersonAppearance
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import javax.inject.Inject

/** Where the person page leads. */
class PersonPageActions(
    val onOpenEpisode: (Long) -> Unit,
    val onOpenPodcast: (Long) -> Unit,
    val onBack: () -> Unit,
    /** S4-07: plays this episode from a topic or quote. */
    val onPlayFrom: (positionMs: Long) -> Unit = {},
    /** S5-52: the page of a show that isn't in the library. */
    val onPreview: (feedUrl: String) -> Unit = {},
)

/** S4-07: looking for who someone really is. */
sealed interface PersonSearch {
    data object Idle : PersonSearch

    data object Running : PersonSearch

    data object Failed : PersonSearch

    data class Found(val people: List<WikiHuman>) : PersonSearch
}

/** Everything the person page shows (S5-20). */
data class PersonPageState(
    val person: PersonView? = null,
    val profile: PersonProfile? = null,
    /** Podcast Index: the person's shows, and for those in the library their podcast id. */
    val shows: List<ShowAppearance> = emptyList(),
    val subscribed: Map<String, Long> = emptyMap(),
    /** Other episodes in the library with the same person. */
    val appearances: List<PersonAppearance> = emptyList(),
    /** S4-07: what they say in this episode, and their talk time by episode of the library. */
    val spoken: SpokenPart? = null,
    val talk: Map<Long, Long> = emptyMap(),
    /** Whether the listener lets names be looked up; without it there is no search for someone else. */
    val lookup: Boolean = true,
    val loaded: Boolean = false,
) {
    fun podcastId(show: ShowAppearance): Long? = show.feedUrl?.let { subscribed[OpmlParser.normaliseFeedUrl(it) ?: it] }
}

@HiltViewModel
class PersonPageViewModel @Inject constructor(
    private val repository: PeopleRepository,
    private val data: PersonPageData,
    private val library: LibraryRepository,
    private val settings: PeopleSettings,
) : ViewModel() {
    private val searchState = MutableStateFlow<PersonSearch>(PersonSearch.Idle)

    /** S4-07: the search for someone else of the name. */
    val search: StateFlow<PersonSearch> = searchState.asStateFlow()

    fun find(text: String) {
        if (text.isBlank() || searchState.value == PersonSearch.Running) return
        searchState.value = PersonSearch.Running
        viewModelScope.launch {
            searchState.value = repository.find(text)?.let(PersonSearch::Found) ?: PersonSearch.Failed
        }
    }

    fun endSearch() {
        searchState.value = PersonSearch.Idle
    }

    private val busyState = MutableStateFlow<String?>(null)

    /** The feed being subscribed to from the page, if any. */
    val busy: StateFlow<String?> = busyState.asStateFlow()

    /** The namesake the listener picked (or none: [qid] null). */
    fun choose(episodeId: Long, nameKey: String, qid: String?) {
        viewModelScope.launch { repository.choose(episodeId, nameKey, qid) }
    }

    /** Subscribes to a show from Podcast Index; [onDone] gets its podcast id, null when it failed. */
    fun subscribe(feedUrl: String, onDone: (Long?) -> Unit) {
        if (busyState.value != null) return
        viewModelScope.launch {
            busyState.value = feedUrl
            val id = when (val r = library.subscribe(feedUrl)) {
                is SubscribeResult.Subscribed -> r.podcastId
                is SubscribeResult.AlreadySubscribed -> r.podcastId
                else -> null
            }
            busyState.value = null
            onDone(id)
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    fun page(episodeId: Long, nameKey: String): Flow<PersonPageState> =
        data.person(episodeId, nameKey).flatMapLatest { row ->
            val person = row?.let(::personView)
            val qid = person?.qid
            combine(
                qid?.let { q -> data.profile(q).map { PersonProfile.decode(it?.json) } } ?: flowOf(null),
                data.podcasts(nameKey).map { ShowAppearances.decode(it?.json)?.shows.orEmpty() },
                data.appearances(qid, nameKey, episodeId),
                flow { emit(data.subscribedFeeds()) },
                combine(data.spoken(episodeId, nameKey), data.talk(nameKey), ::Pair),
            ) { profile, shows, appearances, subscribed, (spoken, talk) ->
                PersonPageState(
                    person,
                    profile,
                    shows,
                    subscribed,
                    appearances,
                    spoken,
                    talk,
                    lookup = settings.enabled.value,
                    loaded = true,
                )
            }
        }
}
