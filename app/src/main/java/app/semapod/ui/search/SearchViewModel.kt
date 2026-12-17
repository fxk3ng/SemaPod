/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.ui.search

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.semapod.di.Discovery
import app.semapod.feature.transcript.LibrarySearchState
import app.semapod.feature.transcript.SearchResultItem
import app.semapod.player.discovery.IndexPodcast
import app.semapod.player.feed.opml.OpmlParser
import app.semapod.player.library.LibraryRepository
import app.semapod.player.library.SubscribeResult
import app.semapod.sema.core.publisher.SpeakerLabel
import app.semapod.sema.core.search.LibrarySearch
import app.semapod.sema.core.search.SearchResults
import app.semapod.sema.core.search.SpokenBy
import app.semapod.sema.data.SemaPodDatabase
import app.semapod.sema.data.search.RoomSearchIndex
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

/** Everything the Search tab shows for one query. */
data class SearchUiState(
    val transcripts: LibrarySearchState = LibrarySearchState(),
    val titles: TitleHits = TitleHits(),
    val directory: DirectoryResults = DirectoryResults.Idle,
    /** Subscribed podcasts by normalised feed URL, to show "Unsubscribe" instead of "Subscribe". */
    val subscribed: Map<String, Long> = emptyMap(),
    /** Feed URLs being subscribed to right now. */
    val subscribing: Set<String> = emptySet(),
    val types: Set<SearchType> = SearchType.entries.toSet(),
    /** Top podcasts shown while the field is empty (Idle while the directory is off). */
    val discover: DirectoryResults = DirectoryResults.Idle,
    /** The chart's country, for its heading. */
    val country: String? = null,
    /** S3-04: whose words can be searched, and whose are searched now (null: everybody's). */
    val people: List<String> = emptyList(),
    val spokenBy: String? = null,
)

/**
 * Debounced as-you-type search over the library (podcast and episode titles, transcripts) and the podcast
 * directory; a newer query cancels the running one.
 */
@HiltViewModel
class SearchViewModel @Inject constructor(
    private val search: LibrarySearch,
    private val db: SemaPodDatabase,
    private val repository: LibraryRepository,
    discovery: Discovery,
    private val typesStore: SearchTypesStore,
) : ViewModel() {
    private val types = typesStore.types
    private val query = MutableStateFlow("")
    private val subscribing = MutableStateFlow(emptySet<String>())
    private val person = MutableStateFlow<String?>(null)
    private val people = RoomSearchIndex(db).people
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), emptyList())

    /** The query the screen restores its field from after leaving the tab. */
    val currentQuery: String get() = query.value

    @OptIn(FlowPreview::class)
    private val settled = query.debounce(DEBOUNCE_MS).distinctUntilChanged()

    @OptIn(ExperimentalCoroutinesApi::class)
    private val transcripts = combine(settled, types, person, people) { q, t, picked, known ->
        val said = if (picked != null) SpokenBy(q, picked) else SpokenBy.parse(q, known)
        Triple(q, said, SearchType.TRANSCRIPTS in t)
    }
        .distinctUntilChanged().flatMapLatest { (q, said, on) ->
            flow {
                if (q.isBlank() || !on) {
                    emit(Outcome(q, null, person = said.person))
                } else {
                    emit(Outcome(q, null, searching = true, person = said.person))
                    emit(Outcome(q, items(search.search(said.topic, person = said.person)), person = said.person))
                }
            }
        }

    private val titles = combine(
        settled,
        repository.subscriptions(),
        db.titleDao().observeTitles(),
        types,
    ) { q, shows, eps, t ->
        val hits = TitleHits.find(q, shows, eps)
        hits.copy(
            podcasts = hits.podcasts.takeIf { SearchType.PODCASTS in t }.orEmpty(),
            episodes = hits.episodes.takeIf { SearchType.EPISODES in t }.orEmpty(),
        )
    }.flowOn(Dispatchers.Default)

    @OptIn(FlowPreview::class, ExperimentalCoroutinesApi::class)
    private val directory = combine(
        query.debounce(DIRECTORY_DEBOUNCE_MS),
        types.map { SearchType.DIRECTORY in it },
    ) { q, on -> q.takeIf { on }.orEmpty() }
        .distinctUntilChanged()
        .flatMapLatest { DirectoryResults.search(discovery.directory, it) } // "" → Idle: nothing is sent

    private val subscribed = repository.subscriptions()

    /** Loaded once per ViewModel, and only while the directory is on (nothing is sent otherwise). */
    @OptIn(ExperimentalCoroutinesApi::class)
    private val discover = types.map { SearchType.DIRECTORY in it }.distinctUntilChanged().flatMapLatest { on ->
        if (on) DirectoryResults.top(discovery.charts, discovery.country) else flowOf(DirectoryResults.Idle)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), DirectoryResults.Idle)

    private val country = discovery.country

    private val transcriptState = combine(query, transcripts) { q, r ->
        val current = r.query == q
        r.person to LibrarySearchState(
            query = q,
            items = r.items?.first.orEmpty(),
            searching = q.isNotBlank() && (!current || r.searching),
            searched = current && r.items != null,
            semanticUsed = r.items?.second ?: false,
        )
    }

    val state: StateFlow<SearchUiState> =
        combine(transcriptState, titles, directory, combine(subscribed, subscribing, ::Pair), types) {
                t,
                hits,
                dir,
                sub,
                on,
            ->
            SearchUiState(
                transcripts = t.second,
                spokenBy = t.first,
                titles = hits,
                directory = dir,
                subscribed = sub.first.associate { (OpmlParser.normaliseFeedUrl(it.feedUrl) ?: it.feedUrl) to it.id },
                subscribing = sub.second,
                types = on,
                country = country,
            )
        }.combine(discover) { s, top ->
            s.copy(discover = top)
        }.combine(people) { s, known ->
            s.copy(people = known)
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), SearchUiState())

    fun setQuery(text: String) {
        query.value = text
    }

    /** S3-04: only what [name] says; null: everybody. */
    fun setSpokenBy(name: String?) {
        person.value = name
    }

    fun toggle(type: SearchType) = typesStore.toggle(type)

    /** Subscribes to a directory result; [onDone] gets the podcast's id, or null when it failed. */
    fun subscribe(podcast: IndexPodcast, onDone: (Long?) -> Unit) {
        val url = podcast.feedUrl
        if (url in subscribing.value) return
        viewModelScope.launch {
            subscribing.update { it + url }
            val id = when (val r = repository.subscribe(url)) {
                is SubscribeResult.Subscribed -> r.podcastId
                is SubscribeResult.AlreadySubscribed -> r.podcastId
                else -> null
            }
            subscribing.update { it - url }
            onDone(id)
        }
    }

    /** S5-15: ends a subscription from the directory results (the screen asked first). */
    fun unsubscribe(podcastId: Long) {
        viewModelScope.launch { repository.unsubscribe(podcastId) }
    }

    private suspend fun items(results: SearchResults): Pair<List<SearchResultItem>, Boolean> {
        val headers = db.episodeDao().headers(
            results.cards.map {
                it.episodeId
            }.distinct(),
        ).associateBy { it.episodeId }
        val items = results.cards.mapNotNull { c ->
            // Rows imported before SpeakerLabel existed still start with "Speaker 1: " in the index.
            val card = c.copy(snippet = SpeakerLabel.split(c.snippet, null).first)
            headers[c.episodeId]?.let { SearchResultItem(card, it.episodeTitle, it.podcastTitle) }
        }
        return items to results.semanticUsed
    }

    /** One search's outcome; [items] null while it runs or for a blank query. */
    private data class Outcome(
        val query: String,
        val items: Pair<List<SearchResultItem>, Boolean>?,
        val searching: Boolean = false,
        val person: String? = null,
    )

    private companion object {
        const val DEBOUNCE_MS = 250L
        const val DIRECTORY_DEBOUNCE_MS = 600L
        const val STOP_TIMEOUT_MS = 5_000L
    }
}
