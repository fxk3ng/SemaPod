/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.ui.library

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.semapod.player.library.FeedPreview
import app.semapod.player.library.PodcastHead
import app.semapod.sema.core.publisher.RecommendedPodcast
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import javax.inject.Inject

/** S5-57: titles and covers of the podcasts another one recommends, by feed address, as they come in. */
@HiltViewModel
class RecommendedViewModel @Inject constructor(private val preview: FeedPreview) : ViewModel() {
    private val found = MutableStateFlow<Map<String, PodcastHead>>(emptyMap())
    val heads: StateFlow<Map<String, PodcastHead>> = found.asStateFlow()
    private val slots = Semaphore(AT_ONCE)

    fun load(podcasts: List<RecommendedPodcast>) {
        podcasts.filter { it.feedUrl !in found.value }.forEach { p ->
            viewModelScope.launch {
                slots.withPermit { preview.head(p.feedUrl) }?.let { head -> found.update { it + (p.feedUrl to head) } }
            }
        }
    }

    private companion object {
        const val AT_ONCE = 4
    }
}
