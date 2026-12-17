/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.ui.library

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.semapod.di.toPlayback
import app.semapod.player.library.LibraryRepository
import app.semapod.player.library.SubscribeResult
import app.semapod.player.playback.PodcastPlayback
import app.semapod.sema.data.SemaPodDatabase
import app.semapod.sema.data.library.EpisodeListRow
import app.semapod.sema.data.library.PodcastEntity
import app.semapod.sema.data.library.PodcastWithCount
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

sealed interface LibraryMessage {
    data class Subscribed(val title: String?) : LibraryMessage

    data object AlreadySubscribed : LibraryMessage

    data object InvalidUrl : LibraryMessage

    data class SubscribeFailed(val reason: String) : LibraryMessage

    data class Refreshed(val newEpisodes: Int, val failed: Int) : LibraryMessage
}

@HiltViewModel
class LibraryViewModel @Inject constructor(
    private val repository: LibraryRepository,
    private val layoutStore: LibraryLayoutStore,
    private val viewStore: PodcastViewStore,
    private val db: SemaPodDatabase,
) : ViewModel() {
    val layout: StateFlow<LibraryLayout> = layoutStore.layout

    val subscriptions: StateFlow<List<PodcastWithCount>> =
        combine(repository.subscriptions(), layoutStore.layout) { list, layout -> list.sortedFor(layout.sort) }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), emptyList())

    /** S1-26: started, unfinished episodes, most recently played first. */
    val inProgress: StateFlow<List<EpisodeListRow>> = db.episodeListDao().observeInProgress()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), emptyList())

    fun setLayout(layout: LibraryLayout) = layoutStore.update(layout)

    private val refreshingState = MutableStateFlow(false)
    val refreshing: StateFlow<Boolean> = refreshingState.asStateFlow()

    private val busyState = MutableStateFlow(false)

    /** True while a subscribe request is running (the add dialog shows progress). */
    val busy: StateFlow<Boolean> = busyState.asStateFlow()

    private val messageChannel = Channel<LibraryMessage>(Channel.BUFFERED)
    val messages: Flow<LibraryMessage> = messageChannel.receiveAsFlow()

    fun subscribe(url: String, onDone: (success: Boolean) -> Unit) {
        viewModelScope.launch {
            busyState.value = true
            val message = when (val r = repository.subscribe(url)) {
                is SubscribeResult.Subscribed -> LibraryMessage.Subscribed(r.title)
                is SubscribeResult.AlreadySubscribed -> LibraryMessage.AlreadySubscribed
                SubscribeResult.InvalidUrl -> LibraryMessage.InvalidUrl
                is SubscribeResult.Failed -> LibraryMessage.SubscribeFailed(r.message)
            }
            busyState.value = false
            messageChannel.send(message)
            onDone(message is LibraryMessage.Subscribed || message == LibraryMessage.AlreadySubscribed)
        }
    }

    /** Pull-to-refresh runs here so the spinner tracks it; background refresh is WorkManager. */
    fun refreshAll() {
        if (refreshingState.value) return
        viewModelScope.launch {
            refreshingState.value = true
            val summary = repository.refreshAll()
            refreshingState.value = false
            messageChannel.send(LibraryMessage.Refreshed(summary.newEpisodes, summary.failed))
        }
    }

    suspend fun podcast(podcastId: Long): PodcastEntity? = repository.podcast(podcastId)

    fun view(podcastId: Long): Flow<PodcastView> = viewStore.view(podcastId)

    fun setView(podcastId: Long, view: PodcastView) = viewStore.set(podcastId, view)

    fun switch(podcastId: Long, which: PodcastSwitch): Flow<Boolean> {
        val dao = db.newEpisodeDao()
        val stored = when (which) {
            PodcastSwitch.NOTIFY_NEW -> dao.observeNotifyNew(podcastId)
            PodcastSwitch.PLAY_HOST_READS -> dao.observePlayHostReads(podcastId)
            PodcastSwitch.ENHANCE_SPEECH -> dao.observeEnhanceSpeech(podcastId)
            PodcastSwitch.AUTO_ANALYSE -> db.autoAnalysisDao().observeAutoAnalyse(podcastId)
        }
        return stored.map { it == true }
    }

    fun setSwitch(podcastId: Long, which: PodcastSwitch, enabled: Boolean) {
        val dao = db.newEpisodeDao()
        viewModelScope.launch {
            when (which) {
                PodcastSwitch.NOTIFY_NEW -> dao.setNotifyNew(podcastId, enabled)
                PodcastSwitch.PLAY_HOST_READS -> dao.setPlayHostReads(podcastId, enabled)
                PodcastSwitch.ENHANCE_SPEECH -> dao.setEnhanceSpeech(podcastId, enabled)
                PodcastSwitch.AUTO_ANALYSE -> db.autoAnalysisDao().setAutoAnalyse(podcastId, enabled)
            }
        }
    }

    /** S5-08: the show's own speed and skips. */
    fun playback(podcastId: Long): Flow<PodcastPlayback> =
        db.podcastPlaybackDao().observe(podcastId).map { it.toPlayback() }

    fun setPlayback(podcastId: Long, playback: PodcastPlayback) {
        viewModelScope.launch {
            db.podcastPlaybackDao().set(
                podcastId,
                playback.speed,
                (playback.skipFirstMs / MS_PER_S).toInt(),
                (playback.skipLastMs / MS_PER_S).toInt(),
            )
        }
    }

    fun unsubscribe(podcastId: Long) {
        viewModelScope.launch { repository.unsubscribe(podcastId) }
    }

    private companion object {
        const val MS_PER_S = 1_000L
        const val STOP_TIMEOUT_MS = 5_000L
    }
}

/**
 * The podcast page's per-podcast switches: the bell (S1-17), "support the show" (S3-02c),
 * "clean up speech" (S3-06a) and "analyse automatically" (S2-13).
 */
enum class PodcastSwitch { NOTIFY_NEW, PLAY_HOST_READS, ENHANCE_SPEECH, AUTO_ANALYSE }
