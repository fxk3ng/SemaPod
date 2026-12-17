/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.ui.preview

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.semapod.player.feed.Feed
import app.semapod.player.library.FeedPreview
import app.semapod.player.library.LibraryRepository
import app.semapod.player.library.PreviewResult
import app.semapod.player.library.SubscribeResult
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

/** The page of a podcast that isn't in the library (S5-52). */
sealed interface PreviewState {
    data object Loading : PreviewState

    data class Failed(val offline: Boolean) : PreviewState

    data class Shown(val feed: Feed, val subscribing: Boolean = false, val subscribeFailed: Boolean = false) :
        PreviewState

    /** It is in the library, or just came there: its own page takes over. */
    data class InLibrary(val podcastId: Long) : PreviewState
}

@HiltViewModel
class PodcastPreviewViewModel @Inject constructor(
    private val preview: FeedPreview,
    private val library: LibraryRepository,
) : ViewModel() {
    private val current = MutableStateFlow<PreviewState>(PreviewState.Loading)
    val state: StateFlow<PreviewState> = current.asStateFlow()

    /** The feed on the page; opening another one starts over. */
    private var url: String? = null

    /** Reads [feedUrl], unless the page has it already (a turned phone). */
    fun open(feedUrl: String) {
        if (feedUrl == url && current.value !is PreviewState.InLibrary) return
        url = feedUrl
        load()
    }

    fun load() {
        val feedUrl = url ?: return
        current.value = PreviewState.Loading
        viewModelScope.launch {
            val state = when (val r = preview.load(feedUrl)) {
                is PreviewResult.Subscribed -> PreviewState.InLibrary(r.podcastId)
                is PreviewResult.Found -> PreviewState.Shown(r.feed)
                is PreviewResult.Failed -> PreviewState.Failed(r.offline)
            }
            if (feedUrl == url) current.value = state
        }
    }

    fun subscribe() {
        val feedUrl = url
        val shown = current.value as? PreviewState.Shown
        if (feedUrl == null || shown == null || shown.subscribing) return
        current.value = shown.copy(subscribing = true, subscribeFailed = false)
        viewModelScope.launch {
            val state = when (val r = library.subscribe(feedUrl)) {
                is SubscribeResult.Subscribed -> PreviewState.InLibrary(r.podcastId)
                is SubscribeResult.AlreadySubscribed -> PreviewState.InLibrary(r.podcastId)
                else -> shown.copy(subscribing = false, subscribeFailed = true)
            }
            if (feedUrl == url) current.value = state
        }
    }
}
