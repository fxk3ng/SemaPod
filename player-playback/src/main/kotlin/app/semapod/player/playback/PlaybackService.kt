/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.player.playback

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.os.Bundle
import android.os.SystemClock
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.util.ExperimentalApi
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.AudioTrackAudioOutputProvider
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.audio.DefaultAudioTrackBufferSizeProvider
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.util.EventLogger
import androidx.media3.session.LibraryResult
import androidx.media3.session.MediaLibraryService
import androidx.media3.session.MediaSession
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionError
import androidx.media3.session.SessionResult
import app.semapod.sema.data.SemaPodDatabase
import app.semapod.sema.dsp.SeekFadeProcessor
import com.google.common.collect.ImmutableList
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.guava.future
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import javax.inject.Inject

/**
 * Background playback (PLAN S1-06, ADR-007): one ExoPlayer in a MediaLibraryService, so the system notification,
 * lock screen, headset buttons, Bluetooth and (S1-08) Android Auto all drive the same session.
 *
 * The player's playlist *is* the queue: it's mirrored to `queue_item` on every change and restored on start.
 * Listening position is saved per episode (`episode_state`).
 */
@Suppress("TooManyFunctions") // service lifecycle + queue/progress/sleep glue around one player
// UnstableApi: skip-silence, pause-at-end-of-item, the audio sink/processor (S3-02d) and the session's
// set-items/resumption callbacks are marked
// unstable in Media3 1.11 (API may change between minor versions); re-check on every Media3 bump (ADR-007).
// ExperimentalApi: switching off dynamic scheduling (S1-12d).
@OptIn(UnstableApi::class, ExperimentalApi::class)
@AndroidEntryPoint
class PlaybackService : MediaLibraryService() {
    @Inject lateinit var db: SemaPodDatabase

    @Inject lateinit var resolver: EpisodeMediaResolver

    @Inject lateinit var browseTree: BrowseTree

    @Inject lateinit var nowPlayingSinks: Set<@JvmSuppressWildcards NowPlayingSink>

    private var lastNowPlaying: NowPlaying? = null

    @Inject lateinit var settings: PlaybackSettings

    @Inject lateinit var skipSources: Set<@JvmSuppressWildcards SkipSegments>

    @Inject lateinit var loudnessSource: LoudnessSource

    @Inject lateinit var enhanceSource: EnhanceSource

    @Inject lateinit var podcastPlayback: PodcastPlaybackSource

    @Inject lateinit var enhancerStreams: EnhancerStreams

    @Inject lateinit var playedAudio: PlayedAudio

    @Inject lateinit var streamCache: StreamCache

    @Inject lateinit var prefetchGate: StreamPrefetchGate

    @Inject lateinit var cacheListeners: Set<@JvmSuppressWildcards StreamCacheListener>

    private var prefetch: StreamPrefetch? = null

    @Inject lateinit var speakerFilter: SpeakerFilterStore

    private lateinit var adSkipper: AdSkipper
    private var adSkips = 0

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private lateinit var player: ExoPlayer
    private lateinit var persistence: PlaybackPersistence
    private lateinit var listening: ListeningLog
    private var session: MediaLibrarySession? = null

    private lateinit var bluetooth: ResumeOnBluetooth
    private lateinit var network: ResumeOnNetwork
    private lateinit var ears: PauseOnEarOut
    private lateinit var showRules: PodcastPlaybackRules
    private var progressTicker: Job? = null

    private var sleepTimer: SleepTimer = SleepTimer.Off
    private var sleepJob: Job? = null
    private val shake by lazy { ShakeToRestart(this) { restartSleepTimer() } }

    override fun onCreate() {
        super.onCreate()
        val prefs = settings.preferences.value
        val loudness = LoudnessAlignment(loudnessSource, settings.preferences, settings.original, scope)
        val enhance =
            SpeechEnhancement(enhanceSource, enhancerStreams, settings.preferences.map { it.enhanceStrong }, scope)
        // S3-06a: speech cleaned up first (enabled podcasts only; its own thread), S3-05: speaker loudness and the
        // true-peak limiter, then S3-02d: every flush (ad skip, seek,
        // start) fades in over 40 ms instead of starting on a sample step.
        val debuggable = applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0
        val renderers = object : DefaultRenderersFactory(this) {
            override fun buildAudioSink(
                context: Context,
                enableFloatOutput: Boolean,
                enableAudioTrackPlaybackParams: Boolean,
            ): AudioSink {
                val ours = arrayOf<AudioProcessor>(enhance.processor, loudness.processor, SeekFadeProcessor())
                // S1-12d: 2 s of PCM in the AudioTrack instead of Media3's 500 ms: headroom for a slow core
                // with the screen off and for Bluetooth's chunked reads (mixer latency 100–480 ms). Seeks, pause
                // and volume still act at once; a speed or loudness change reaches the ear up to 2 s later.
                val output = AudioTrackAudioOutputProvider.Builder(context)
                    .setAudioTrackBufferSizeProvider(
                        DefaultAudioTrackBufferSizeProvider.Builder()
                            .setTargetPcmBufferDurationUs(TRACK_BUFFER_US)
                            .build(),
                    )
                    .build()
                val sink = DefaultAudioSink.Builder(context)
                    .setAudioOutputProvider(output)
                    .setEnableFloatOutput(enableFloatOutput)
                    .setEnableAudioOutputPlaybackParameters(enableAudioTrackPlaybackParams)
                    .setAudioProcessors(ours)
                    .build()
                return loudness.sink(sink)
            }
        }
        player = ExoPlayer.Builder(this, renderers)
            // S1-12d: a fixed 10 ms work loop instead of Media3's dynamic scheduling, which sleeps up to half the
            // AudioTrack buffer, judged from the played-out position (on Bluetooth that lags what the mixer has
            // already pulled). Part of the configuration measured without underruns with the screen off.
            .experimentalSetDynamicSchedulingEnabled(false)
            .setAudioAttributes(
                AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_SPEECH).build(),
                /* handleAudioFocus = */
                true,
            )
            .setHandleAudioBecomingNoisy(true) // headphones unplugged → pause
            .setWakeMode(C.WAKE_MODE_NETWORK) // keep CPU + Wi-Fi while streaming with the screen off
            // S5-27: streams through the stream cache (files as before); S5-26: every open measured, so ad skips
            // know which copy is playing.
            .setMediaSourceFactory(DefaultMediaSourceFactory(playedAudio.dataSources(streamCache.playback())))
            .setSeekBackIncrementMs(prefs.seekBackMs)
            .setSeekForwardIncrementMs(prefs.seekForwardMs)
            .build()
            .apply {
                skipSilenceEnabled = prefs.skipSilence
                playbackParameters = PlaybackParameters(prefs.speed)
                addListener(PlayerListener())
            }
        loudness.attach(player)
        prefetch = StreamPrefetch(this, player, streamCache, prefetchGate, cacheListeners, scope).also { it.attach() }
        enhance.attach(player)
        // Debuggable builds only: Media3's event log (underruns, sink errors, skipped silences) in logcat.
        if (debuggable) player.addAnalyticsListener(EventLogger())
        persistence = PlaybackPersistence(player, db.playbackDao(), ioScope).also { it.attach() }
        listening = ListeningLog(
            player,
            db.listeningDao(),
            ioScope,
            skipsSilence = { player.skipSilenceEnabled },
            enabled = { settings.preferences.value.todayTab },
        ).also { it.attach() }
        ResumeOnAdvance(player, db.playbackDao(), scope).attach()
        showRules = PodcastPlaybackRules(player, podcastPlayback, { settings.preferences.value.speed }, scope)
            .also { it.attach() }
        bluetooth = ResumeOnBluetooth(this, player, { settings.preferences.value.resumeOnBluetooth }, scope)
            .also { it.attach() }
        network = ResumeOnNetwork(this, player).also { it.attach() }
        ears = PauseOnEarOut(this, player, { settings.preferences.value.pauseOnEarOut }).also { it.attach() }
        // Switched on in Settings while playing (the permission is granted there, too): start scanning now.
        scope.launch { settings.preferences.map { it.pauseOnEarOut }.distinctUntilChanged().collect { ears.refresh() } }
        adSkipper = adSkipper().also { it.attach() }
        // S1-12: earbuds' and the notification's next/previous and skip lengths follow the settings.
        val remote = RemoteButtonsPlayer(player) { settings.preferences.value }
        session = MediaLibrarySession.Builder(this, remote, SessionCallback())
            .apply { sessionActivity()?.let(::setSessionActivity) }
            .build()
        publishExtras()
        restoreQueue()
    }

    private fun adSkipper() = AdSkipper(
        player = player,
        scope = scope,
        sources = skipSources,
        mode = { settings.preferences.value.adSkipMode },
        onSkip = {
            adSkips++
            publishExtras()
        },
        onOffer = { publishExtras() },
        transition = SkipTransition(player).also { it.attach() }::around,
        filter = speakerFilter.filter,
        onSaved = { listening.adSkipped(it) },
    )

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaLibrarySession? = session

    /** Swiping the app away stops the service unless something is playing (then the notification stays). */
    override fun onTaskRemoved(rootIntent: Intent?) {
        if (!player.playWhenReady || player.mediaItemCount == 0) {
            persistence.saveNow()
            stopSelf()
        }
    }

    override fun onDestroy() {
        publishNowPlaying(stopped = true)
        persistence.saveNow()
        listening.saveNow()
        // Last chance to persist: a short blocking wait is acceptable here.
        runBlocking {
            withTimeoutOrNull(FLUSH_TIMEOUT_MS) {
                persistence.flush()
                listening.flush()
            }
        }
        bluetooth.detach()
        shake.listen(false)
        network.detach()
        ears.detach()
        session?.release()
        session = null
        prefetch?.release()
        player.release()
        scope.cancel()
        ioScope.cancel()
        super.onDestroy()
    }

    /** Pushes title/state to [NowPlayingSink]s (widget) when it changed; a stopped service shows "paused". */
    private fun publishNowPlaying(stopped: Boolean = false) {
        val item = player.currentMediaItem
        val state = NowPlaying(
            episodeId = item?.mediaId?.toLongOrNull(),
            title = item?.mediaMetadata?.title?.toString(),
            podcastTitle = item?.mediaMetadata?.artist?.toString(),
            isPlaying = !stopped && player.isPlaying,
        )
        if (state == lastNowPlaying) return
        lastNowPlaying = state
        nowPlayingSinks.forEach { it.update(state) }
    }

    private fun sessionActivity(): PendingIntent? = packageManager.getLaunchIntentForPackage(packageName)?.let {
        PendingIntent.getActivity(this, 0, it, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }

    // --- Queue ---------------------------------------------------------------------------------------------

    private fun restoreQueue() = scope.launch {
        if (player.mediaItemCount > 0) return@launch
        val ids = db.playbackDao().queueIds()
        if (ids.isEmpty()) return@launch
        val items = resolver.resolve(ids)
        if (items.isEmpty()) return@launch
        // Not prepared: nothing is fetched until the user presses play.
        player.setMediaItems(items, 0, startPositionFor(items.first()))
    }

    private fun playlistIds(): List<Long> =
        (0 until player.mediaItemCount).mapNotNull { player.getMediaItemAt(it).mediaId.toLongOrNull() }

    private suspend fun startPositionFor(item: MediaItem): Long {
        val state = item.mediaId.toLongOrNull()?.let { db.playbackDao().state(it) }
        return ProgressPolicy.resumePositionMs(state?.positionMs, state?.completed ?: false)
    }

    /** Saves progress while playing; a paused service wakes nobody up (S5-02). */
    private fun tickWhilePlaying(playing: Boolean) {
        progressTicker?.cancel()
        progressTicker = if (!playing) {
            null
        } else {
            scope.launch {
                while (isActive) {
                    delay(TICK_MS)
                    persistence.onTick(TICK_MS)
                    listening.onTick()
                }
            }
        }
    }

    /** Service-level reactions; progress and queue bookkeeping live in [PlaybackPersistence]. */
    private inner class PlayerListener : Player.Listener {
        override fun onEvents(player: Player, events: Player.Events) {
            if (events.containsAny(
                    Player.EVENT_MEDIA_METADATA_CHANGED,
                    Player.EVENT_MEDIA_ITEM_TRANSITION,
                    Player.EVENT_IS_PLAYING_CHANGED,
                )
            ) {
                publishNowPlaying()
            }
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) = tickWhilePlaying(isPlaying)

        override fun onPlaybackParametersChanged(playbackParameters: PlaybackParameters) {
            // S5-08: a show's own speed stays with the show; only the rest is the global speed.
            if (!showRules.listenerChangedSpeed(playbackParameters.speed)) {
                settings.update { it.copy(speed = playbackParameters.speed) }
            }
        }

        override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
            if (reason == Player.PLAY_WHEN_READY_CHANGE_REASON_END_OF_MEDIA_ITEM &&
                sleepTimer == SleepTimer.EndOfEpisode
            ) {
                setSleepTimer(SleepTimer.Off)
            }
        }
    }

    // --- Sleep timer and custom commands -------------------------------------------------------------------

    private fun setSleepTimer(timer: SleepTimer) {
        sleepJob?.cancel()
        shake.listen(false)
        player.volume = 1f
        player.pauseAtEndOfMediaItems = timer == SleepTimer.EndOfEpisode
        sleepTimer = timer
        if (timer is SleepTimer.At) {
            sleepJob = scope.launch {
                while (isActive) {
                    val remaining = timer.endsAtMs - SystemClock.elapsedRealtime()
                    player.volume = SleepFade.gain(remaining)
                    // S5-09: the accelerometer only in the last minutes, where a shake can start the timer over.
                    shake.listen(
                        settings.preferences.value.shakeToRestart && timer.lengthMs > 0 &&
                            remaining in 1..SHAKE_WINDOW_MS,
                    )
                    if (remaining <= 0) {
                        shake.listen(false)
                        player.pause()
                        player.volume = 1f
                        sleepTimer = SleepTimer.Off
                        publishExtras()
                        break
                    }
                    delay(FADE_STEP_MS)
                }
            }
        }
        publishExtras()
    }

    /** A shake in the sleep timer's last minutes: the same length again, from now, at full volume. */
    private fun restartSleepTimer() {
        val timer = sleepTimer as? SleepTimer.At ?: return
        setSleepTimer(SleepTimer.At(SystemClock.elapsedRealtime() + timer.lengthMs, timer.lengthMs))
    }

    private fun publishExtras() {
        session?.setSessionExtras(
            Bundle().apply {
                putBoolean(SessionContract.EXTRA_SKIP_SILENCE, player.skipSilenceEnabled)
                putString(SessionContract.EXTRA_AD_SKIP_MODE, settings.preferences.value.adSkipMode.name)
                adSkipper.offer?.let {
                    putLong(SessionContract.EXTRA_AD_OFFER_START, it.startMs)
                    putLong(SessionContract.EXTRA_AD_OFFER_END, it.endMs)
                }
                adSkipper.last?.let {
                    putInt(SessionContract.EXTRA_AD_SKIP_ID, adSkips)
                    putLong(SessionContract.EXTRA_AD_SKIP_START, it.startMs)
                    putLong(SessionContract.EXTRA_AD_SKIP_END, it.endMs)
                }
                when (val t = sleepTimer) {
                    SleepTimer.Off -> putString(SessionContract.EXTRA_SLEEP_MODE, SessionContract.SLEEP_OFF)

                    SleepTimer.EndOfEpisode -> putString(
                        SessionContract.EXTRA_SLEEP_MODE,
                        SessionContract.SLEEP_END_OF_EPISODE,
                    )

                    is SleepTimer.At -> {
                        putString(SessionContract.EXTRA_SLEEP_MODE, SessionContract.SLEEP_AT)
                        putLong(SessionContract.EXTRA_SLEEP_ENDS_AT, t.endsAtMs)
                    }
                }
            },
        )
    }

    /** Session + browse tree ([BrowseTree]: Android Auto, System UI's resume card, other media browsers). */
    private inner class SessionCallback : MediaLibrarySession.Callback {
        override fun onGetLibraryRoot(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            params: LibraryParams?,
        ): ListenableFuture<LibraryResult<MediaItem>> =
            Futures.immediateFuture(LibraryResult.ofItem(browseTree.root(recent = params?.isRecent == true), params))

        override fun onGetChildren(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            parentId: String,
            page: Int,
            pageSize: Int,
            params: LibraryParams?,
        ): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> = scope.future {
            val all = browseTree.children(parentId)
            if (all == null) {
                LibraryResult.ofError(SessionError.ERROR_BAD_VALUE)
            } else {
                LibraryResult.ofItemList(ImmutableList.copyOf(all.page(page, pageSize)), params)
            }
        }

        override fun onGetItem(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            mediaId: String,
        ): ListenableFuture<LibraryResult<MediaItem>> = scope.future {
            browseTree.item(mediaId)?.let { LibraryResult.ofItem(it, null) }
                ?: LibraryResult.ofError(SessionError.ERROR_BAD_VALUE)
        }

        override fun onConnect(
            session: MediaSession,
            controller: MediaSession.ControllerInfo,
        ): MediaSession.ConnectionResult {
            // Media3 picks the default commands by how far it trusts the controller (system, car, other app);
            // the custom ones (sleep timer, ad modes) are for SemaPod's own UI only.
            val builder = MediaSession.ConnectionResult.AcceptedResultBuilder(session, controller)
            if (controller.packageName != packageName) return builder.build()
            val commands = MediaSession.ConnectionResult.DEFAULT_SESSION_AND_LIBRARY_COMMANDS.buildUpon()
                .add(SessionCommand(SessionContract.ACTION_SLEEP_TIMER, Bundle.EMPTY))
                .add(SessionCommand(SessionContract.ACTION_SKIP_SILENCE, Bundle.EMPTY))
                .add(SessionCommand(SessionContract.ACTION_SKIP_ADS, Bundle.EMPTY))
                .add(SessionCommand(SessionContract.ACTION_UNDO_AD_SKIP, Bundle.EMPTY))
                .add(SessionCommand(SessionContract.ACTION_SKIP_CURRENT_AD, Bundle.EMPTY))
                .build()
            return builder.setAvailableSessionCommands(commands).build()
        }

        override fun onAddMediaItems(
            mediaSession: MediaSession,
            controller: MediaSession.ControllerInfo,
            mediaItems: MutableList<MediaItem>,
        ): ListenableFuture<MutableList<MediaItem>> = scope.future {
            resolver.resolve(mediaItems.mapNotNull { it.mediaId.toLongOrNull() }).toMutableList()
        }

        override fun onSetMediaItems(
            mediaSession: MediaSession,
            controller: MediaSession.ControllerInfo,
            mediaItems: MutableList<MediaItem>,
            startIndex: Int,
            startPositionMs: Long,
        ): ListenableFuture<MediaSession.MediaItemsWithStartPosition> = scope.future {
            val requested = mediaItems.mapNotNull { it.mediaId.toLongOrNull() }
            // A car or other app picking one episode means "play this now", not "throw away my queue".
            val external = controller.packageName != packageName && requested.size == 1
            val items = resolver.resolve(
                if (external) QueueOps.playNow(playlistIds(), requested.single()) else requested,
            )
            val index = if (external || startIndex ==
                C.INDEX_UNSET
            ) {
                0
            } else {
                startIndex.coerceIn(0, (items.size - 1).coerceAtLeast(0))
            }
            val position = when {
                items.isEmpty() -> 0L
                startIndex == C.INDEX_UNSET || startPositionMs == C.TIME_UNSET -> startPositionFor(items[index])
                else -> startPositionMs
            }
            MediaSession.MediaItemsWithStartPosition(items, index, position)
        }

        override fun onPlaybackResumption(
            mediaSession: MediaSession,
            controller: MediaSession.ControllerInfo,
            isForPlayback: Boolean,
        ): ListenableFuture<MediaSession.MediaItemsWithStartPosition> = scope.future {
            val items = resolver.resolve(db.playbackDao().queueIds())
            MediaSession.MediaItemsWithStartPosition(items, 0, items.firstOrNull()?.let { startPositionFor(it) } ?: 0L)
        }

        override fun onCustomCommand(
            session: MediaSession,
            controller: MediaSession.ControllerInfo,
            customCommand: SessionCommand,
            args: Bundle,
        ): ListenableFuture<SessionResult> = scope.future {
            when (customCommand.customAction) {
                SessionContract.ACTION_SLEEP_TIMER -> setSleepTimer(SessionContract.sleepTimerFrom(args))

                SessionContract.ACTION_SKIP_SILENCE -> {
                    val enabled = args.getBoolean(SessionContract.EXTRA_SKIP_SILENCE)
                    player.skipSilenceEnabled = enabled
                    settings.update { it.copy(skipSilence = enabled) }
                    publishExtras()
                }

                SessionContract.ACTION_SKIP_ADS -> {
                    val mode = AdSkipMode.from(args.getString(SessionContract.EXTRA_AD_SKIP_MODE), legacySkipAds = true)
                    settings.update { it.copy(adSkipMode = mode) }
                    adSkipper.modeChanged()
                    publishExtras()
                }

                SessionContract.ACTION_SKIP_CURRENT_AD -> {
                    adSkipper.skipOffered()
                    publishExtras()
                }

                SessionContract.ACTION_UNDO_AD_SKIP -> {
                    adSkipper.undo()
                    publishExtras()
                }

                else -> return@future SessionResult(SessionError.ERROR_NOT_SUPPORTED)
            }
            SessionResult(SessionResult.RESULT_SUCCESS)
        }
    }

    private companion object {
        const val TICK_MS = 1_000L
        const val FLUSH_TIMEOUT_MS = 2_000L
        const val FADE_STEP_MS = 100L

        /** The sleep timer's last minutes, when a shake starts it over (S5-09). */
        const val SHAKE_WINDOW_MS = 120_000L
        const val TRACK_BUFFER_US = 2_000_000
    }
}

/** Custom commands and extras shared by the service and [PlaybackController]. */
object SessionContract {
    const val ACTION_SLEEP_TIMER = "app.semapod.playback.SLEEP_TIMER"
    const val ACTION_SKIP_SILENCE = "app.semapod.playback.SKIP_SILENCE"
    const val EXTRA_SLEEP_MODE = "sleep_mode"
    const val EXTRA_SLEEP_ENDS_AT = "sleep_ends_at"
    const val EXTRA_SLEEP_MINUTES = "sleep_minutes"
    const val EXTRA_SKIP_SILENCE = "skip_silence"
    const val ACTION_SKIP_ADS = "app.semapod.playback.SKIP_ADS"
    const val ACTION_UNDO_AD_SKIP = "app.semapod.playback.UNDO_AD_SKIP"
    const val ACTION_SKIP_CURRENT_AD = "app.semapod.playback.SKIP_CURRENT_AD"

    /** [AdSkipMode] name. */
    const val EXTRA_AD_SKIP_MODE = "ad_skip_mode"

    /** The ad playing now that the listener may skip (mode BUTTON); absent when there is none. */
    const val EXTRA_AD_OFFER_START = "ad_offer_start"
    const val EXTRA_AD_OFFER_END = "ad_offer_end"

    /** The last jump over an ad: a counter (a new value = a new jump) and the stretch skipped. */
    const val EXTRA_AD_SKIP_ID = "ad_skip_id"
    const val EXTRA_AD_SKIP_START = "ad_skip_start"
    const val EXTRA_AD_SKIP_END = "ad_skip_end"
    const val SLEEP_OFF = "off"
    const val SLEEP_AT = "at"
    const val SLEEP_END_OF_EPISODE = "end_of_episode"

    private const val MS_PER_MINUTE = 60_000L

    fun sleepTimerArgs(minutes: Int?, endOfEpisode: Boolean): Bundle = Bundle().apply {
        putString(
            EXTRA_SLEEP_MODE,
            if (endOfEpisode) {
                SLEEP_END_OF_EPISODE
            } else if (minutes !=
                null
            ) {
                SLEEP_AT
            } else {
                SLEEP_OFF
            },
        )
        minutes?.let { putInt(EXTRA_SLEEP_MINUTES, it) }
    }

    fun sleepTimerFrom(args: Bundle, nowElapsedMs: Long = SystemClock.elapsedRealtime()): SleepTimer =
        when (args.getString(EXTRA_SLEEP_MODE)) {
            SLEEP_END_OF_EPISODE -> SleepTimer.EndOfEpisode
            SLEEP_AT -> (args.getInt(EXTRA_SLEEP_MINUTES) * MS_PER_MINUTE).let { SleepTimer.At(nowElapsedMs + it, it) }
            else -> SleepTimer.Off
        }

    /** The service's published timer, read back by controllers from session extras. */
    fun sleepTimerFromExtras(extras: Bundle): SleepTimer = when (extras.getString(EXTRA_SLEEP_MODE)) {
        SLEEP_END_OF_EPISODE -> SleepTimer.EndOfEpisode
        SLEEP_AT -> SleepTimer.At(extras.getLong(EXTRA_SLEEP_ENDS_AT))
        else -> SleepTimer.Off
    }
}

/** One page of a browse list; Media3 pages are 0-based, and pageSize ≤ 0 or Int.MAX_VALUE means "all". */
internal fun <T> List<T>.page(page: Int, pageSize: Int): List<T> {
    if (pageSize <= 0 || page < 0) return this
    val from = page.toLong() * pageSize
    return if (from >= size) emptyList() else subList(from.toInt(), minOf(size.toLong(), from + pageSize).toInt())
}
