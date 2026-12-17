/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.player.playback

import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.audio.AudioSink
import app.semapod.sema.dsp.AnchoringAudioSink
import app.semapod.sema.dsp.EpisodeSound
import app.semapod.sema.dsp.LoudnessProcessor
import app.semapod.sema.dsp.SoundChoice
import app.semapod.sema.dsp.VoiceProfile
import app.semapod.sema.dsp.choose
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap

/** An episode's sound (S3-05, S3-06), bound by the app: analysis results × the listener's choices. */
fun interface LoudnessSource {
    /** The sound of [episodeId] (media time), or null while it isn't analysed. */
    fun observe(episodeId: Long): Flow<EpisodeSound?>
}

/** What these preferences make of [episode]. */
fun PlaybackPreferences.sound(episode: EpisodeSound?) = SoundChoice(
    episode = episode,
    evenLoudness = evenLoudness,
    duckMusic = duckMusic,
    mode = voiceMode.profile,
)

/** S3-06: one shape for every voice, on top of what a speaker has of their own. */
enum class VoiceMode(internal val profile: VoiceProfile) {
    NATURAL(VoiceProfile.NONE),
    BOOST(VoiceProfile.BOOST),
    NIGHT(VoiceProfile.NIGHT),
}

/**
 * Glue between the player and [LoudnessProcessor]: keeps the schedules of the current and the next queue item
 * (so a gapless transition starts at the right gain), and follows the listener's [PlaybackPreferences]. The processor
 * picks a schedule up when its stream starts and asks again every second, so a change is heard without a seek;
 * what the listener has just changed themselves is heard at once ([applyNow]).
 */
@UnstableApi
class LoudnessAlignment(
    private val source: LoudnessSource,
    private val preferences: Flow<PlaybackPreferences>,
    private val original: Flow<Boolean>,
    private val scope: CoroutineScope,
) {
    private val schedules = ConcurrentHashMap<String, EpisodeSound>()
    val processor = LoudnessProcessor({ id -> id?.let { schedules[it] } })
    private val ids = MutableStateFlow<List<String>>(emptyList())

    /** The sink the processor's media time is anchored through ([AnchoringAudioSink]). */
    fun sink(sink: AudioSink): AudioSink = AnchoringAudioSink(sink, processor)

    @OptIn(ExperimentalCoroutinesApi::class)
    fun attach(player: Player) {
        val update = { ids.value = listOfNotNull(player.currentMediaItem, player.nextItem()).map { it.mediaId } }
        player.addListener(
            object : Player.Listener {
                override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) = update()

                override fun onTimelineChanged(timeline: androidx.media3.common.Timeline, reason: Int) = update()
            },
        )
        update()
        scope.launch {
            preferences.collect { p ->
                val choice = p.sound(null)
                val changed = choice.mode != processor.mode
                processor.choose(choice)
                if (changed) player.applyNow()
            }
        }
        scope.launch {
            original.collect {
                val changed = it != processor.original
                processor.original = it
                if (changed) player.applyNow()
            }
        }
        scope.launch {
            ids.flatMapLatest { wanted ->
                val flows = wanted.mapNotNull { id ->
                    id.toLongOrNull()?.let { source.observe(it).map { s -> id to s } }
                }
                if (flows.isEmpty()) flowOf(emptyList()) else combine(flows) { it.toList() }
            }.collect { pairs ->
                val current = player.currentMediaItem?.mediaId
                val before = current?.let { schedules[it] }
                schedules.keys.retainAll(pairs.map { it.first }.toSet())
                pairs.forEach { (id, s) -> if (s == null) schedules.remove(id) else schedules[id] = s }
                val after = current?.let { schedules[it] }
                // A speaker's profile was changed; an analysis that has just finished waits for the next second.
                if (before != null && after != null && before.voices?.profiles != after.voices?.profiles) {
                    player.applyNow()
                }
            }
        }
    }

    /** A seek in place empties the 2 s of audio that are already on their way out ([SeekFadeProcessor] fades in). */
    private fun Player.applyNow() {
        if (isPlaying && isCurrentMediaItemSeekable) seekTo(currentPosition)
    }

    private fun Player.nextItem(): MediaItem? = nextMediaItemIndex.takeIf { it >= 0 }?.let { getMediaItemAt(it) }
}
