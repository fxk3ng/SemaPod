/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.player.playback

import android.content.ComponentName
import android.content.Context
import android.os.Bundle
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.common.util.Util
import androidx.media3.session.MediaController
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionToken
import app.semapod.sema.data.SemaPodDatabase
import app.semapod.sema.data.playback.BookmarkEntity
import app.semapod.sema.data.playback.EpisodeStateEntity
import app.semapod.sema.data.playback.QueuedEpisode
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.guava.await
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import javax.inject.Inject
import javax.inject.Singleton

/** A jump over an ad: [id] changes with every jump. */
data class AdSkipNotice(val id: Int, val startMs: Long, val endMs: Long)

/** What the UI shows about the player. */
data class PlayerUiState(
    val connected: Boolean = false,
    val episodeId: Long? = null,
    val title: String? = null,
    val podcastTitle: String? = null,
    val artworkUri: String? = null,
    val isPlaying: Boolean = false,
    val isBuffering: Boolean = false,
    /** Media3's rule for the play/pause button: pause while it plays *or wants to* (buffering included). */
    val showPause: Boolean = false,
    val positionMs: Long = 0,
    val durationMs: Long? = null,
    val speed: Float = 1f,
    val skipSilence: Boolean = false,
    val adSkipMode: AdSkipMode = AdSkipMode.AUTO,
    /** An ad playing now that "Skip ad" would jump over ([AdSkipMode.BUTTON]). */
    val adOffer: SkipSegment? = null,
    /** The last jump over an ad, for the "skipped · undo" notice. */
    val lastAdSkip: AdSkipNotice? = null,
    /** S3-04: only this person is heard in the current episode. */
    val speakerFilter: SpeakerFilter? = null,
    val sleepTimer: SleepTimer = SleepTimer.Off,
    /** S3-05 speaker loudness alignment on (a preference; the service follows it directly). */
    val evenLoudness: Boolean = true,
    /** S3-06: the shape of every voice, and quieter music (preferences, like the loudness). */
    val voiceMode: VoiceMode = VoiceMode.NATURAL,
    val duckMusic: Boolean = false,
    /** S3-07: the original plays, to compare. */
    val original: Boolean = false,
    /** S3-06a: "clean up speech" for the current episode's podcast, and its strength (a preference). */
    val enhanceSpeech: Boolean = false,
    val enhanceStrong: Boolean = false,
    /** S1-12: the skip lengths from the settings, for the buttons' labels. */
    val seekBackMs: Long = PlaybackPreferences.DEFAULT_SEEK_BACK_MS,
    val seekForwardMs: Long = PlaybackPreferences.DEFAULT_SEEK_FORWARD_MS,
    /** Why playback stopped, if it failed (S5-02). */
    val problem: PlaybackProblem? = null,
)

/**
 * App-side handle on [PlaybackService]: connects a [MediaController] lazily and mirrors its state into a
 * [StateFlow]. All calls run on the main thread (MediaController requirement).
 */
@androidx.annotation.OptIn(UnstableApi::class) // Util's play/pause button rules
@Suppress("TooManyFunctions") // one thin method per player command; splitting would only scatter the facade
@Singleton
class PlaybackController @Inject constructor(
    @ApplicationContext private val context: Context,
    private val db: SemaPodDatabase,
    private val settings: PlaybackSettings,
    private val speakerFilter: SpeakerFilterStore,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val connectLock = Mutex()
    private var controller: MediaController? = null
    private val state = MutableStateFlow(PlayerUiState())

    @OptIn(ExperimentalCoroutinesApi::class)
    private val enhanceSpeech: Flow<Boolean> = state.map { it.episodeId }.distinctUntilChanged().flatMapLatest { id ->
        id?.let { db.newEpisodeDao().observeEnhanceSpeechOfEpisode(it).map { on -> on == true } } ?: flowOf(false)
    }
    val uiState: StateFlow<PlayerUiState> =
        combine(state, settings.preferences, enhanceSpeech, speakerFilter.filter, settings.original) { s, p, e, f, o ->
            s.copy(
                evenLoudness = p.evenLoudness,
                voiceMode = p.voiceMode,
                duckMusic = p.duckMusic,
                original = o,
                enhanceSpeech = e,
                enhanceStrong = p.enhanceStrong,
                speakerFilter = f?.takeIf { it.episodeId == s.episodeId },
                seekBackMs = p.seekBackMs,
                seekForwardMs = p.seekForwardMs,
            )
        }.stateIn(scope, SharingStarted.Eagerly, PlayerUiState())

    val queue: Flow<List<QueuedEpisode>> = db.playbackDao().observeQueue()

    fun episodeStates(podcastId: Long): Flow<List<EpisodeStateEntity>> =
        db.playbackDao().observeStatesForPodcast(podcastId)

    fun bookmarks(episodeId: Long): Flow<List<BookmarkEntity>> = db.playbackDao().observeBookmarks(episodeId)

    /** Connects to the session if not yet connected; safe to call repeatedly (e.g. from Activity.onStart). */
    fun connect() {
        scope.launch { ensureController() }
    }

    private suspend fun ensureController(): MediaController = connectLock.withLock {
        controller?.takeIf { it.isConnected }?.let { return it }
        val token = SessionToken(context, ComponentName(context, PlaybackService::class.java))
        val c = MediaController.Builder(context, token)
            .setListener(object : MediaController.Listener {
                override fun onExtrasChanged(controller: MediaController, extras: Bundle) = refresh()

                override fun onDisconnected(controller: MediaController) {
                    this@PlaybackController.controller = null
                    state.value = state.value.copy(connected = false, isPlaying = false, showPause = false)
                    tickWhilePlaying(false)
                }
            })
            .buildAsync()
            .await()
        c.addListener(
            object : Player.Listener {
                override fun onEvents(player: Player, events: Player.Events) = refresh()
            },
        )
        controller = c
        refresh()
        c
    }

    private var ticker: Job? = null

    /** The position moves only while playing: no wake-ups every half second for a paused app (S5-02). */
    private fun tickWhilePlaying(playing: Boolean) {
        if (!playing) {
            ticker?.cancel()
            ticker = null
            return
        }
        if (ticker?.isActive == true) return
        ticker = scope.launch {
            while (isActive) {
                delay(POSITION_TICK_MS)
                refresh()
            }
        }
    }

    private fun refresh() {
        val c = controller ?: return
        val item = c.currentMediaItem
        val md = item?.mediaMetadata
        val extras = c.sessionExtras
        tickWhilePlaying(c.isPlaying)
        state.value = PlayerUiState(
            connected = c.isConnected,
            episodeId = item?.mediaId?.toLongOrNull(),
            title = md?.title?.toString(),
            podcastTitle = md?.artist?.toString(),
            artworkUri = md?.artworkUri?.toString(),
            isPlaying = c.isPlaying,
            isBuffering = c.playbackState == Player.STATE_BUFFERING,
            showPause = !Util.shouldShowPlayButton(c),
            positionMs = c.currentPosition.coerceAtLeast(0),
            durationMs = c.duration.takeIf { it != C.TIME_UNSET && it > 0 } ?: md?.durationMs,
            speed = c.playbackParameters.speed,
            skipSilence = extras.getBoolean(SessionContract.EXTRA_SKIP_SILENCE),
            adSkipMode = AdSkipMode.from(extras.getString(SessionContract.EXTRA_AD_SKIP_MODE), legacySkipAds = true),
            adOffer = extras.takeIf { it.containsKey(SessionContract.EXTRA_AD_OFFER_END) }?.let {
                SkipSegment(
                    it.getLong(SessionContract.EXTRA_AD_OFFER_START),
                    it.getLong(SessionContract.EXTRA_AD_OFFER_END),
                )
            },
            lastAdSkip = extras.takeIf { it.containsKey(SessionContract.EXTRA_AD_SKIP_ID) }?.let {
                AdSkipNotice(
                    it.getInt(SessionContract.EXTRA_AD_SKIP_ID),
                    it.getLong(SessionContract.EXTRA_AD_SKIP_START),
                    it.getLong(SessionContract.EXTRA_AD_SKIP_END),
                )
            },
            sleepTimer = SessionContract.sleepTimerFromExtras(extras),
            problem = c.playerError?.let { PlaybackProblem.of(it.errorCode) },
        )
    }

    // --- Commands -------------------------------------------------------------------------------------------

    /** Plays [episodeId] now, resuming from its saved position; the rest of the queue stays behind it. */
    fun play(episodeId: Long) = command { c ->
        if (c.currentMediaItem?.mediaId == episodeId.toString()) {
            c.play()
            return@command
        }
        val ids = QueueOps.playNow(currentIds(c), episodeId)
        // C.TIME_UNSET → the service picks the saved resume position.
        c.setMediaItems(ids.map(::idItem), 0, C.TIME_UNSET)
        c.prepare()
        c.play()
    }

    fun enqueue(episodeId: Long) = command { c ->
        if (currentIds(c).contains(episodeId)) return@command
        c.addMediaItem(idItem(episodeId))
        if (c.mediaItemCount == 1) c.prepare()
    }

    /** S5-16: a playlist in front of the queue, from its first episode. */
    fun playAll(episodeIds: List<Long>) = command { c ->
        if (episodeIds.isEmpty()) return@command
        val ids = QueueOps.playAll(currentIds(c), episodeIds)
        c.setMediaItems(ids.map(::idItem), 0, C.TIME_UNSET)
        c.prepare()
        c.play()
    }

    /** S5-16: a playlist after the queue. */
    fun enqueueAll(episodeIds: List<Long>) = command { c ->
        val current = currentIds(c)
        val added = QueueOps.enqueueAll(current, episodeIds).drop(current.size)
        if (added.isEmpty()) return@command
        c.addMediaItems(added.map(::idItem))
        if (current.isEmpty()) c.prepare()
    }

    fun playNext(episodeId: Long) = command { c ->
        val ids = currentIds(c)
        val existing = ids.indexOf(episodeId)
        when {
            ids.isEmpty() -> {
                c.addMediaItem(idItem(episodeId))
                c.prepare()
            }

            existing >= 0 -> c.moveMediaItem(existing, (c.currentMediaItemIndex + 1).coerceAtMost(ids.size - 1))

            else -> c.addMediaItem(c.currentMediaItemIndex + 1, idItem(episodeId))
        }
    }

    fun removeFromQueue(episodeId: Long) = command { c ->
        val index = currentIds(c).indexOf(episodeId)
        if (index >= 0) c.removeMediaItem(index)
    }

    fun moveInQueue(from: Int, to: Int) = command { c -> c.moveMediaItem(from, to) }

    /** Pauses while playing or buffering; otherwise plays, preparing again after a failure or the end. */
    fun togglePlayPause() = command { c -> Util.handlePlayPauseButtonAction(c) }

    fun seekTo(positionMs: Long) = command { c -> c.seekWithin(positionMs) }

    fun seekBack() = command { c -> c.seekWithin(c.currentPosition - settings.preferences.value.seekBackMs) }

    fun seekForward() = command { c -> c.seekWithin(c.currentPosition + settings.preferences.value.seekForwardMs) }

    /**
     * Seeks in the current episode, also before it is prepared. A restored queue is unprepared (nothing fetched
     * until play), and its placeholder timeline isn't seekable, so Media3 drops a plain `seekTo(ms)` then;
     * `seekTo(index, ms)` only needs a current item. Found on the emulator for S1-07 chapter taps.
     */
    private fun MediaController.seekWithin(positionMs: Long) {
        val duration = contentDuration.takeIf { it != C.TIME_UNSET }
        val target = positionMs.coerceAtLeast(0).let { if (duration != null) it.coerceAtMost(duration) else it }
        when {
            isCommandAvailable(Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM) -> seekTo(target)
            currentMediaItemIndex in 0 until mediaItemCount -> seekTo(currentMediaItemIndex, target)
        }
    }

    fun setSpeed(speed: Float) = command { c ->
        c.playbackParameters = PlaybackParameters(
            speed.coerceIn(PlaybackPreferences.MIN_SPEED, PlaybackPreferences.MAX_SPEED),
        )
    }

    /** Same process as the service: the preference is the command (the service observes it). */
    fun setEvenLoudness(enabled: Boolean) = settings.update { it.copy(evenLoudness = enabled) }

    fun setVoiceMode(mode: VoiceMode) = settings.update { it.copy(voiceMode = mode) }

    fun setOriginal(on: Boolean) {
        settings.original.value = on
    }

    fun setDuckMusic(enabled: Boolean) = settings.update { it.copy(duckMusic = enabled) }

    /** S3-06a: for the podcast of the episode playing; the service applies it at once. */
    fun setEnhanceSpeech(enabled: Boolean) {
        val id = state.value.episodeId ?: return
        scope.launch { db.newEpisodeDao().setEnhanceSpeechOfEpisode(id, enabled) }
    }

    fun setEnhanceStrong(strong: Boolean) = settings.update { it.copy(enhanceStrong = strong) }

    fun setSkipSilence(enabled: Boolean) = command { c ->
        val args = Bundle().apply { putBoolean(SessionContract.EXTRA_SKIP_SILENCE, enabled) }
        c.sendCustomCommand(SessionCommand(SessionContract.ACTION_SKIP_SILENCE, Bundle.EMPTY), args)
    }

    fun setAdSkipMode(mode: AdSkipMode) = command { c ->
        val args = Bundle().apply { putString(SessionContract.EXTRA_AD_SKIP_MODE, mode.name) }
        c.sendCustomCommand(SessionCommand(SessionContract.ACTION_SKIP_ADS, Bundle.EMPTY), args)
    }

    /** S3-04: the whole episode again. The filter itself is set from the transcript. */
    fun clearSpeakerFilter() = speakerFilter.set(null)

    /** "Skip ad" in [AdSkipMode.BUTTON]. */
    fun skipCurrentAd() = command { c ->
        c.sendCustomCommand(SessionCommand(SessionContract.ACTION_SKIP_CURRENT_AD, Bundle.EMPTY), Bundle.EMPTY)
    }

    /** Plays the ad that was just skipped after all. */
    fun undoAdSkip() = command { c ->
        c.sendCustomCommand(SessionCommand(SessionContract.ACTION_UNDO_AD_SKIP, Bundle.EMPTY), Bundle.EMPTY)
    }

    /** [minutes] null and [endOfEpisode] false turns the timer off. */
    fun setSleepTimer(minutes: Int?, endOfEpisode: Boolean = false) = command { c ->
        c.sendCustomCommand(
            SessionCommand(SessionContract.ACTION_SLEEP_TIMER, Bundle.EMPTY),
            SessionContract.sleepTimerArgs(minutes, endOfEpisode),
        )
    }

    /** Bookmarks the current position of the current episode. */
    fun addBookmark() = command { c ->
        val id = c.currentMediaItem?.mediaId?.toLongOrNull() ?: return@command
        db.playbackDao().addBookmark(
            BookmarkEntity(episodeId = id, positionMs = c.currentPosition, createdMs = System.currentTimeMillis()),
        )
    }

    fun deleteBookmark(id: Long) {
        scope.launch { db.playbackDao().deleteBookmark(id) }
    }

    /** Jumps to a bookmark: same episode → seek; other episode → play it from there. */
    fun playFrom(episodeId: Long, positionMs: Long) = command { c ->
        if (c.currentMediaItem?.mediaId == episodeId.toString()) {
            c.seekTo(positionMs)
        } else {
            val ids = QueueOps.playNow(currentIds(c), episodeId)
            c.setMediaItems(ids.map(::idItem), 0, positionMs)
            c.prepare()
        }
        c.play()
    }

    private fun command(block: suspend (MediaController) -> Unit) {
        scope.launch { block(ensureController()) }
    }

    private fun currentIds(c: MediaController): List<Long> =
        (0 until c.mediaItemCount).mapNotNull { c.getMediaItemAt(it).mediaId.toLongOrNull() }

    /** Controllers send ids only; the service resolves them ([EpisodeMediaResolver]). */
    private fun idItem(id: Long) = MediaItem.Builder().setMediaId(id.toString()).build()

    private companion object {
        const val POSITION_TICK_MS = 500L
    }
}
