/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.ui.player

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.semapod.ads.AdMarksSource
import app.semapod.player.library.PublisherImporter
import app.semapod.player.playback.AdSkipMode
import app.semapod.player.playback.PlaybackController
import app.semapod.player.playback.PlayerUiState
import app.semapod.player.playback.VoiceMode
import app.semapod.sema.core.pipeline.StageId
import app.semapod.sema.core.publisher.Chapter
import app.semapod.sema.core.publisher.ChapterPrecedence
import app.semapod.sema.core.publisher.ChapterSource
import app.semapod.sema.data.SemaPodDatabase
import app.semapod.sema.data.playback.EpisodeStateEntity
import app.semapod.sema.data.playback.QueuedEpisode
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * Thin UI adapter over [PlaybackController]; the controller outlives screens, this does not. Whenever another
 * episode becomes current, its publisher chapters/transcript are imported (S1-07) so they show up in the player.
 */
@HiltViewModel
class PlayerViewModel @Inject constructor(
    private val controller: PlaybackController,
    private val db: SemaPodDatabase,
    private val importer: PublisherImporter,
    private val adMarks: AdMarksSource,
    looks: PlayerLookStore,
) : ViewModel() {
    val state: StateFlow<PlayerUiState> = controller.uiState

    /** S1-20: Settings → Player. */
    val look: StateFlow<PlayerLook> = looks.look
    val queue: Flow<List<QueuedEpisode>> = controller.queue

    init {
        viewModelScope.launch {
            state.map { it.episodeId }.filterNotNull().distinctUntilChanged().collect { id ->
                launch { importer.ensureImported(id) }
            }
        }
    }

    fun connect() = controller.connect()

    fun content(episodeId: Long?): Flow<PlayerContent> {
        if (episodeId == null) return flowOf(PlayerContent())
        val dao = db.publisherDao()
        val content = combine(
            controller.bookmarks(episodeId),
            chapters(episodeId),
            dao.observeSegments(episodeId),
            adMarks.observe(episodeId),
            db.semDao().observeHasTranscript(episodeId, StageId.ASR.key),
        ) { bookmarks, chapters, segments, ads, own ->
            PlayerContent(bookmarks, chapters, segments, ownTranscript = own, adMarks = ads)
        }
        val podcast = flow { emit(db.episodeDao().get(episodeId)?.podcastId) }
        return combine(content, db.semDao().observeStages(episodeId), podcast) { c, stages, podcastId ->
            c.copy(ready = AnalysisReady.of(stages, c.adMarks), podcastId = podcastId)
        }
    }

    /** Same precedence as the transcript screen, live: AI chapters show once the analysis saved them. */
    private fun chapters(episodeId: Long): Flow<List<Chapter>> = combine(
        db.publisherDao().observeChapters(episodeId),
        db.semDao().observeChapters(episodeId),
    ) { publisher, sem ->
        val own = sem.map { Chapter(it.startMs, it.endMs, it.title, it.source, it.summary) }
        ChapterPrecedence.effective(
            user = own.filter { it.source == ChapterSource.USER },
            publisher = publisher.map {
                Chapter(it.startMs, it.endMs, it.title, ChapterSource.PUBLISHER, toc = it.toc)
            },
            ai = own.filter { it.source == ChapterSource.AI },
        )
    }

    fun episodeStates(podcastId: Long): Flow<List<EpisodeStateEntity>> = controller.episodeStates(podcastId)

    val actions = PlayerActions(
        play = controller::play,
        playNext = controller::playNext,
        enqueue = controller::enqueue,
        playAll = controller::playAll,
        enqueueAll = controller::enqueueAll,
        togglePlayPause = controller::togglePlayPause,
        seekTo = controller::seekTo,
        seekBack = controller::seekBack,
        seekForward = controller::seekForward,
        setSpeed = controller::setSpeed,
        setSkipSilence = controller::setSkipSilence,
        setEvenLoudness = controller::setEvenLoudness,
        setVoiceMode = controller::setVoiceMode,
        setDuckMusic = controller::setDuckMusic,
        setOriginal = controller::setOriginal,
        setEnhanceSpeech = controller::setEnhanceSpeech,
        setEnhanceStrong = controller::setEnhanceStrong,
        setAdSkipMode = controller::setAdSkipMode,
        skipCurrentAd = controller::skipCurrentAd,
        undoAdSkip = controller::undoAdSkip,
        clearSpeakerFilter = controller::clearSpeakerFilter,
        setSleepTimer = { minutes, endOfEpisode -> controller.setSleepTimer(minutes, endOfEpisode) },
        addBookmark = controller::addBookmark,
        deleteBookmark = controller::deleteBookmark,
        playFrom = controller::playFrom,
        removeFromQueue = controller::removeFromQueue,
        moveInQueue = controller::moveInQueue,
    )
}

/** Callbacks the player screens need; a plain holder keeps composables previewable without a controller. */
data class PlayerActions(
    val play: (Long) -> Unit = {},
    val playNext: (Long) -> Unit = {},
    val enqueue: (Long) -> Unit = {},
    /** S5-16: a playlist in front of the queue, or after it. */
    val playAll: (List<Long>) -> Unit = {},
    val enqueueAll: (List<Long>) -> Unit = {},
    val togglePlayPause: () -> Unit = {},
    val seekTo: (Long) -> Unit = {},
    val seekBack: () -> Unit = {},
    val seekForward: () -> Unit = {},
    val setSpeed: (Float) -> Unit = {},
    val setSkipSilence: (Boolean) -> Unit = {},
    val setEvenLoudness: (Boolean) -> Unit = {},
    val setVoiceMode: (VoiceMode) -> Unit = {},
    val setDuckMusic: (Boolean) -> Unit = {},
    val setOriginal: (Boolean) -> Unit = {},
    val setEnhanceSpeech: (Boolean) -> Unit = {},
    val setEnhanceStrong: (Boolean) -> Unit = {},
    val setAdSkipMode: (AdSkipMode) -> Unit = {},
    val skipCurrentAd: () -> Unit = {},
    val undoAdSkip: () -> Unit = {},
    /** S3-04: everybody again. */
    val clearSpeakerFilter: () -> Unit = {},
    val setSleepTimer: (minutes: Int?, endOfEpisode: Boolean) -> Unit = { _, _ -> },
    val addBookmark: () -> Unit = {},
    val deleteBookmark: (Long) -> Unit = {},
    val playFrom: (episodeId: Long, positionMs: Long) -> Unit = { _, _ -> },
    val removeFromQueue: (Long) -> Unit = {},
    val moveInQueue: (from: Int, to: Int) -> Unit = { _, _ -> },
)
