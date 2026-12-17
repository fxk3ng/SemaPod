/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.feature.clips

import android.content.Context
import android.os.Looper
import android.util.Log
import androidx.annotation.OptIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.platform.LocalContext
import androidx.core.net.toUri
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.PlayerMessage
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.extractor.DefaultExtractorsFactory
import androidx.media3.extractor.mp3.Mp3Extractor
import app.semapod.feature.clips.audio.EdgeFades
import app.semapod.feature.clips.audio.PcmDecoder
import app.semapod.sema.dsp.AnchoringAudioSink
import app.semapod.sema.dsp.LoudnessProcessor
import app.semapod.sema.dsp.SeekFadeProcessor
import app.semapod.sema.dsp.SoundChoice
import app.semapod.sema.dsp.choose
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.withContext
import java.io.IOException
import kotlin.math.abs
import kotlin.math.roundToLong

/**
 * Plays a stretch of the episode for the clip editor (S5-14), with a player of its own: the listener's place in
 * the episode doesn't move. It takes audio focus like any player, so the episode pauses while it plays.
 *
 * MP3s are seeked by an index of their frames (exact; the file is read up to the point once), so the preview
 * starts where the MP3 cut will, VBR files without a seek table included.
 *
 * S5-14c: the whole episode stays prepared (the index too, so later starts are quick), and the end of the
 * stretch is a player message at its position: looping is a seek back, and [retarget] moves the edges while it
 * plays, without stopping.
 */
@OptIn(UnstableApi::class)
class ClipPreview(context: Context) {
    private val extractors = DefaultExtractorsFactory().setMp3ExtractorFlags(Mp3Extractor.FLAG_ENABLE_INDEX_SEEKING)

    /** S4-02: the sound heard, read by the processor on the playback thread. */
    @Volatile private var sound: SoundChoice? = null
    private val processor = LoudnessProcessor({ sound?.episode })
    private val player = ExoPlayer.Builder(
        context,
        soundRenderers(context, processor),
        DefaultMediaSourceFactory(context, extractors),
    )
        .setAudioAttributes(
            AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_SPEECH).build(),
            true,
        )
        .build()
    private var uri: String? = null
    private var view = ClipView.WHOLE
    private var clip = ClipRange(0, 0)
    private var segment = ClipRange(0, 0)
    private var cut = ClipCut(clip)
    private var loop = false
    private val cues = Cues(player)
    private val clock = SmoothClock()

    /** Playing or about to (buffering with play requested). */
    var playing by mutableStateOf(false)
        private set

    /** Where in the episode the preview is, while it plays; moves every frame. */
    var positionMs by mutableStateOf<Long?>(null)
        private set

    init {
        player.addListener(
            object : Player.Listener {
                override fun onEvents(player: Player, events: Player.Events) = refresh()
            },
        )
    }

    /**
     * Plays [view] of [cut] (all of it, or its first or last seconds) in the file at [uri]. Its fades are heard as
     * the export applies them: the volume follows the same curve, measured from the clip's edges. Ads left out are
     * jumped over.
     */
    fun play(uri: String, view: ClipView, cut: ClipCut, loop: Boolean) {
        if (uri != this.uri) {
            player.setMediaItem(MediaItem.fromUri(uri))
            player.prepare()
            this.uri = uri
        }
        this.view = view
        this.loop = loop
        take(cut)
        segment = ClipEdit.preview(view, clip)
        player.seekTo(segment.startMs)
        player.volume = gain(segment.startMs)
        scheduleEnd()
        player.play()
        refresh()
    }

    /** The clip, its fades or its sound changed: a playing preview goes on with them (S5-14c). */
    fun retarget(cut: ClipCut) {
        val before = this.cut
        if (cut == before) return
        take(cut)
        if (!playing) return
        val next = ClipEdit.preview(view, clip)
        val at = player.currentPosition
        val outside = at < next.startMs || at >= next.endMs - RESTART_MARGIN_MS
        if (next != segment || cut.without != before.without) {
            segment = next
            if (outside) player.seekTo(next.startMs)
            scheduleEnd()
        }
        // A seek in place empties the buffer, so A/B is heard at once.
        if (cut.sound != before.sound && !outside) player.seekTo(at)
    }

    private fun take(cut: ClipCut) {
        this.cut = cut
        clip = cut.range
        sound = cut.sound
        processor.choose(cut.sound)
    }

    fun setLoop(loop: Boolean) {
        this.loop = loop
    }

    fun stop() {
        player.pause()
        cues.clear()
        player.volume = 1f
        refresh()
    }

    /** Called every frame while playing: the playhead and the fades. */
    fun onFrame(frameMs: Long) {
        refresh()
        val at = if (playing) clock.at(player.currentPosition, frameMs) else null
        positionMs = at
        val g = at?.let(::gain) ?: 1f
        if (abs(g - player.volume) > VOLUME_STEP) player.volume = g
    }

    fun release() = player.release()

    private fun refresh() {
        playing = player.playWhenReady && player.playbackState in setOf(Player.STATE_READY, Player.STATE_BUFFERING)
        if (!playing) {
            clock.reset()
            positionMs = null
        }
    }

    /** At the stretch's end: back to its start when looping, else stop. At an ad left out: on to its end. */
    private fun scheduleEnd() {
        cues.clear()
        val kept = cut.kept
        kept.zipWithNext { a, b -> if (a.endMs in segment) cues.at(a.endMs) { player.seekTo(b.startMs) } }
        if (kept.first().startMs > segment.startMs && kept.first().startMs in segment) {
            cues.at(segment.startMs) { player.seekTo(kept.first().startMs) }
        }
        val end = minOf(segment.endMs, kept.last().endMs.takeIf { it > segment.startMs } ?: segment.endMs)
        cues.at(end) { if (loop) player.seekTo(segment.startMs) else stop() }
    }

    private fun gain(atMs: Long): Float {
        val fades = cut.fades
        val fadeIn = if (fades.inMs > 0) EdgeFades.curve((atMs - clip.startMs).toDouble() / fades.inMs) else 1f
        val fadeOut = if (fades.outMs > 0) EdgeFades.curve((clip.endMs - atMs).toDouble() / fades.outMs) else 1f
        return minOf(fadeIn, fadeOut)
    }

    private companion object {
        /** A new end this close after the playhead: start again rather than end at once. */
        const val RESTART_MARGIN_MS = 300L
        const val VOLUME_STEP = 0.002f
    }
}

/** What happens at given positions of the episode while it plays; on the main thread. */
@OptIn(UnstableApi::class)
private class Cues(private val player: ExoPlayer) {
    private val messages = mutableListOf<PlayerMessage>()

    fun at(ms: Long, action: () -> Unit) {
        messages += player.createMessage { _, _ -> action() }
            .setLooper(Looper.getMainLooper())
            .setPosition(ms)
            .setDeleteAfterDelivery(false)
            .send()
    }

    fun clear() {
        messages.forEach { it.cancel() }
        messages.clear()
    }
}

/** The player's own chain for the loudness and the voices, with its limiter; a fade-in after each seek. */
@OptIn(UnstableApi::class)
private fun soundRenderers(context: Context, processor: LoudnessProcessor) = object : DefaultRenderersFactory(context) {
    override fun buildAudioSink(
        context: Context,
        enableFloatOutput: Boolean,
        enableAudioTrackPlaybackParams: Boolean,
    ): AudioSink = AnchoringAudioSink(
        DefaultAudioSink.Builder(context)
            .setEnableFloatOutput(enableFloatOutput)
            .setEnableAudioOutputPlaybackParameters(enableAudioTrackPlaybackParams)
            .setAudioProcessors(arrayOf<AudioProcessor>(processor, SeekFadeProcessor(JOIN_FADE_MS)))
            .build(),
        processor,
    )
}

/**
 * A playhead that moves every frame (S5-14c). The player's position comes in steps, so drawing it as it is makes
 * the playhead stop and jump. This runs at real time from the last value and is pulled a little toward each new
 * report, and jumps when the two are far apart (a seek, a loop).
 */
internal class SmoothClock {
    private var base = 0.0
    private var baseFrame = -1L

    fun reset() {
        baseFrame = -1
    }

    fun at(reportedMs: Long, frameMs: Long): Long {
        if (baseFrame < 0) {
            base = reportedMs.toDouble()
        } else {
            val predicted = base + (frameMs - baseFrame)
            val error = reportedMs - predicted
            base = if (abs(error) > JUMP_MS) reportedMs.toDouble() else predicted + error * PULL
        }
        baseFrame = frameMs
        return base.roundToLong()
    }

    private companion object {
        const val JUMP_MS = 250
        const val PULL = 0.1
    }
}

/** A [ClipPreview] for this composition: released when it leaves, updated every frame while it plays. */
@Composable
fun rememberClipPreview(): ClipPreview {
    val context = LocalContext.current
    val preview = remember { ClipPreview(context) }
    DisposableEffect(preview) { onDispose { preview.release() } }
    LaunchedEffect(preview.playing) {
        while (preview.playing) {
            withFrameMillis { preview.onFrame(it) }
        }
    }
    return preview
}

/** Where the waveform's PCM comes from: the decoded file; the README's pictures give their own (S5-67). */
typealias PcmSource = (Context, String) -> PcmReader

val decodedPcm: PcmSource = { context, uri -> PcmDecoder(context, uri.toUri()) }

/**
 * The waveform's levels for the file at [localUri] (S5-14b): [window] is loaded first, then [ahead]. While the view
 * is panned or zoomed, loading waits until it rests for [SETTLE_MS], so decoders aren't started for every frame.
 * Null without a file.
 */
@Composable
fun rememberWaveLevels(
    localUri: String?,
    window: ClipRange,
    ahead: List<ClipRange>,
    source: PcmSource = decodedPcm,
): WaveLevels? {
    val context = LocalContext.current.applicationContext
    val levels = remember(localUri) { localUri?.let { uri -> WaveLevels({ source(context, uri) }) } }
    val current by rememberUpdatedState(window to ahead)
    LaunchedEffect(levels) {
        val l = levels ?: return@LaunchedEffect
        var first = true
        snapshotFlow { current }.collectLatest { (w, more) ->
            if (!first) delay(SETTLE_MS)
            first = false
            withContext(Dispatchers.IO) { load(l, listOf(w) + more) }
        }
    }
    return levels
}

private suspend fun load(levels: WaveLevels, windows: List<ClipRange>) {
    try {
        windows.forEach { levels.load(it, WAVE_BUCKETS) }
    } catch (e: IOException) {
        Log.w(TAG, "no waveform: ${e.message}")
    } catch (e: IllegalStateException) {
        // MediaCodec reports most of its failures this way.
        Log.w(TAG, "no waveform: ${e.message}")
    }
}

private const val TAG = "Clips"
private const val SETTLE_MS = 120L
private const val JOIN_FADE_MS = 10
