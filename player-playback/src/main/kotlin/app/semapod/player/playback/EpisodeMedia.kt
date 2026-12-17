/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.player.playback

import android.content.Context
import androidx.annotation.OptIn
import androidx.core.content.edit
import androidx.core.net.toUri
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.util.UnstableApi
import app.semapod.sema.data.SemaPodDatabase
import app.semapod.sema.data.playback.PlayableEpisode
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Turns episode ids into Media3 items. Controllers (the app UI, later Android Auto) send only ids; the service
 * resolves URIs itself, so no client can make the player fetch an arbitrary URL.
 */
class EpisodeMediaResolver @Inject constructor(
    private val db: SemaPodDatabase,
    private val localFiles: LocalEpisodeFiles,
    private val streams: StreamCache? = null,
) {
    /** Items in the order of [ids]; unknown ids and episodes without audio are dropped. */
    suspend fun resolve(ids: List<Long>): List<MediaItem> {
        val byId = db.playbackDao().playable(ids.distinct()).associateBy { it.episodeId }
        return ids.mapNotNull { id ->
            val local = localFiles.uriFor(id)
            // S5-27: a day-old partial stream may not fit what the host serves now; it starts over.
            if (local == null && streams != null) {
                withContext(Dispatchers.IO) { streams.forgetIfStale(id, System.currentTimeMillis()) }
            }
            byId[id]?.let { toMediaItem(it, local) }
        }
    }

    companion object {
        @OptIn(UnstableApi::class) // setCustomCacheKey (S5-26)
        fun toMediaItem(e: PlayableEpisode, localUri: String? = null): MediaItem? {
            val uri = localUri ?: e.enclosureUrl ?: return null
            val metadata = MediaMetadata.Builder()
                .setTitle(e.title)
                .setArtist(e.podcastTitle)
                .setAlbumTitle(e.podcastTitle)
                .setArtworkUri((e.episodeImageUrl ?: e.podcastImageUrl)?.toUri())
                .setDurationMs(e.durationS?.let { it * MS_PER_S })
                .setMediaType(MediaMetadata.MEDIA_TYPE_PODCAST_EPISODE)
                .setIsPlayable(true)
                .setIsBrowsable(false)
                .build()
            return MediaItem.Builder()
                .setMediaId(e.episodeId.toString())
                .setUri(uri)
                .setMimeType(e.enclosureType?.takeIf { localUri == null })
                // S5-26: names the episode to the data sources, which measure what was opened (PlayedAudio).
                .setCustomCacheKey(PlayedAudio.keyOf(e.episodeId))
                .setMediaMetadata(metadata)
                .build()
        }

        private const val MS_PER_S = 1000L
    }
}

/** Downloaded audio (S1-05), bound by the app to the download module. Local files win over streaming. */
fun interface LocalEpisodeFiles {
    suspend fun uriFor(episodeId: Long): String?
}

data class PlaybackPreferences(
    val speed: Float = 1f,
    val skipSilence: Boolean = false,
    /** What happens at detected ads (S3-02). */
    val adSkipMode: AdSkipMode = AdSkipMode.AUTO,
    val seekBackMs: Long = DEFAULT_SEEK_BACK_MS,
    val seekForwardMs: Long = DEFAULT_SEEK_FORWARD_MS,
    /** S3-05: speakers brought to one loudness. */
    val evenLoudness: Boolean = true,
    /** S3-06: every voice as it is, boosted or for the night. */
    val voiceMode: VoiceMode = VoiceMode.NATURAL,
    /** S3-06: music without speech (intros, jingles) plays quieter. */
    val duckMusic: Boolean = false,
    /** S3-06a: "clean up speech" removes all noise it finds instead of at most 12 dB. */
    val enhanceStrong: Boolean = false,
    /** Earbuds' double press, the notification's and a car's "next" (S1-12). */
    val remoteNext: RemoteNext = RemoteNext.SKIP_FORWARD,
    /** Earbuds' triple press, "previous" elsewhere. */
    val remotePrevious: RemotePrevious = RemotePrevious.SKIP_BACK,
    /** S1-23: undo a pause the system made as Bluetooth earbuds, a speaker or a car connected. */
    val resumeOnBluetooth: Boolean = false,
    /** S5-07: pause when an AirPod (or Beats) leaves the ear, resume when it's back (needs "Nearby devices"). */
    val pauseOnEarOut: Boolean = false,
    /** S5-09: a shake in the sleep timer's last two minutes starts it over. */
    val shakeToRestart: Boolean = true,
    /** S5-39: the Today tab and the listening log behind it. Off, nothing is written down about listening. */
    val todayTab: Boolean = false,
) {
    companion object {
        const val DEFAULT_SEEK_BACK_MS = 15_000L
        const val DEFAULT_SEEK_FORWARD_MS = 30_000L
        const val MIN_SPEED = 0.5f
        const val MAX_SPEED = 3f

        /** The lengths the settings offer (S1-12). */
        val SEEK_BACK_CHOICES_MS = listOf(5_000L, 10_000L, 15_000L, 30_000L, 60_000L)
        val SEEK_FORWARD_CHOICES_MS = listOf(10_000L, 15_000L, 30_000L, 45_000L, 60_000L, 90_000L)

        /** S1-25: a custom skip length, in seconds. */
        val SEEK_RANGE_S = 1..600
    }
}

/** Global playback preferences; a podcast's own speed and skips are [PodcastPlayback] (S5-08). */
@Singleton
class PlaybackSettings @Inject constructor(@ApplicationContext context: Context) {
    private val prefs = context.getSharedPreferences("playback", Context.MODE_PRIVATE)
    private val state = MutableStateFlow(
        PlaybackPreferences(
            speed = prefs.getFloat(KEY_SPEED, 1f),
            skipSilence = prefs.getBoolean(KEY_SKIP_SILENCE, false),
            adSkipMode = AdSkipMode.from(prefs.getString(KEY_AD_SKIP_MODE, null), prefs.getBoolean(KEY_SKIP_ADS, true)),
            evenLoudness = prefs.getBoolean(KEY_EVEN_LOUDNESS, true),
            voiceMode = VoiceMode.entries.find { it.name == prefs.getString(KEY_VOICE_MODE, null) }
                ?: VoiceMode.NATURAL,
            duckMusic = prefs.getBoolean(KEY_DUCK_MUSIC, false),
            enhanceStrong = prefs.getBoolean(KEY_ENHANCE_STRONG, false),
            seekBackMs = prefs.getLong(KEY_SEEK_BACK, PlaybackPreferences.DEFAULT_SEEK_BACK_MS),
            seekForwardMs = prefs.getLong(KEY_SEEK_FORWARD, PlaybackPreferences.DEFAULT_SEEK_FORWARD_MS),
            remoteNext = RemoteNext.from(prefs.getString(KEY_REMOTE_NEXT, null)),
            remotePrevious = RemotePrevious.from(prefs.getString(KEY_REMOTE_PREVIOUS, null)),
            resumeOnBluetooth = prefs.getBoolean(KEY_RESUME_ON_BLUETOOTH, false),
            pauseOnEarOut = prefs.getBoolean(KEY_PAUSE_ON_EAR_OUT, false),
            shakeToRestart = prefs.getBoolean(KEY_SHAKE_TO_RESTART, true),
            todayTab = prefs.getBoolean(KEY_TODAY_TAB, false),
        ),
    )
    val preferences: StateFlow<PlaybackPreferences> = state.asStateFlow()

    /** S3-07: the original is playing for comparison. Kept in memory only, so no start of the app begins with it. */
    val original = MutableStateFlow(false)

    fun update(transform: (PlaybackPreferences) -> PlaybackPreferences) {
        val next = transform(state.value).let {
            val seek = PlaybackPreferences.SEEK_RANGE_S.let { r -> r.first * MS_PER_S..r.last * MS_PER_S }
            it.copy(
                speed = it.speed.coerceIn(PlaybackPreferences.MIN_SPEED, PlaybackPreferences.MAX_SPEED),
                seekBackMs = it.seekBackMs.coerceIn(seek),
                seekForwardMs = it.seekForwardMs.coerceIn(seek),
            )
        }
        prefs.edit {
            putFloat(KEY_SPEED, next.speed)
            putBoolean(KEY_SKIP_SILENCE, next.skipSilence)
            putString(KEY_AD_SKIP_MODE, next.adSkipMode.name)
            putBoolean(KEY_EVEN_LOUDNESS, next.evenLoudness)
            putString(KEY_VOICE_MODE, next.voiceMode.name)
            putBoolean(KEY_DUCK_MUSIC, next.duckMusic)
            putBoolean(KEY_ENHANCE_STRONG, next.enhanceStrong)
            putLong(KEY_SEEK_BACK, next.seekBackMs)
            putLong(KEY_SEEK_FORWARD, next.seekForwardMs)
            putString(KEY_REMOTE_NEXT, next.remoteNext.name)
            putString(KEY_REMOTE_PREVIOUS, next.remotePrevious.name)
            putBoolean(KEY_RESUME_ON_BLUETOOTH, next.resumeOnBluetooth)
            putBoolean(KEY_PAUSE_ON_EAR_OUT, next.pauseOnEarOut)
            putBoolean(KEY_SHAKE_TO_RESTART, next.shakeToRestart)
            putBoolean(KEY_TODAY_TAB, next.todayTab)
        }
        state.value = next
    }

    private companion object {
        const val MS_PER_S = 1_000L
        const val KEY_SPEED = "speed"
        const val KEY_SKIP_SILENCE = "skip_silence"

        /** S3-02a's on/off switch, read once to choose the first mode. */
        const val KEY_SKIP_ADS = "skip_ads"
        const val KEY_AD_SKIP_MODE = "ad_skip_mode"
        const val KEY_EVEN_LOUDNESS = "even_loudness"
        const val KEY_VOICE_MODE = "voice_mode"
        const val KEY_DUCK_MUSIC = "duck_music"
        const val KEY_ENHANCE_STRONG = "enhance_strong"
        const val KEY_SEEK_BACK = "seek_back_ms"
        const val KEY_SEEK_FORWARD = "seek_forward_ms"
        const val KEY_REMOTE_NEXT = "remote_next"
        const val KEY_REMOTE_PREVIOUS = "remote_previous"
        const val KEY_RESUME_ON_BLUETOOTH = "resume_on_bluetooth"
        const val KEY_PAUSE_ON_EAR_OUT = "pause_on_ear_out"
        const val KEY_SHAKE_TO_RESTART = "shake_to_restart"
        const val KEY_TODAY_TAB = "today_tab"
    }
}
