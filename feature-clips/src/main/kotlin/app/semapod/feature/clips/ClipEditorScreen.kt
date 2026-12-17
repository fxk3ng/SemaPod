/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.feature.clips

import android.graphics.Bitmap
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

/**
 * Cut and share (S5-14): pick a stretch of the episode on its waveform or to the tenth of a second, hear it, and
 * share it as MP3, Opus, WAV or text, or save it to a folder (S5-14c). Opened from the player (the last half
 * minute) or from a chapter (all of it). [artwork] draws the episode's cover in the heading.
 */
@Composable
fun ClipEditorScreen(
    data: ClipData,
    initial: ClipRange,
    playerPositionMs: Long?,
    onDownload: () -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    artwork: (@Composable (Modifier) -> Unit)? = null,
    /** S4-05: the kept clip that is open again, else null. */
    kept: KeptClip? = null,
    onKeep: ((KeptClip) -> Unit)? = null,
    /** S4-04: the episode's cover for a video. */
    cover: suspend () -> Bitmap? = { null },
    /** S5-67: where the waveform's sound comes from; the README's picture gives an invented voice. */
    pcm: PcmSource = decodedPcm,
) {
    val source = data.source ?: return
    val context = LocalContext.current
    val state = rememberSaveable(source.episodeId, saver = ClipEditorState.saver(source.durationMs)) {
        ClipEditorState(initial, source.durationMs).also { s -> kept?.let(s::take) }
    }
    val local = source.localUri
    val exporter = remember { ClipExporter(context) }
    val mp3 by produceState(false, local) { value = local != null && exporter.canCopyMp3(local) }
    val lengthMs = state.cut(data).lengthMs
    val format = state.format?.takeIf { it.possible(local != null, lengthMs) } ?: defaultFormat(local)
    val art = ClipArt(audiogramLook(), cover)
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val texts =
        OutcomeTexts(stringResource(R.string.clip_failed, "%1\$s"), stringResource(R.string.clip_saved, "%1\$s"))
    val folders = remember { ClipFolder(context) }
    var folder by remember { mutableStateOf(folders.current()) }
    var saveAfterPick by remember { mutableStateOf(false) }
    var keeping by rememberSaveable { mutableStateOf(false) }
    fun run(target: ClipTarget) = scope.launch {
        texts.of(deliver(context, exporter, data, state, format, target, art))?.let { snackbar.showSnackbar(it) }
    }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { tree ->
        tree?.let { folder = folders.choose(it) }
        val chosen = folder
        if (saveAfterPick && chosen != null) run(ClipTarget.Save(chosen))
        saveAfterPick = false
    }

    if (keeping && onKeep != null) {
        val keptText = stringResource(R.string.clip_kept)
        KeepDialog(keptClip(data, state, kept), onDismiss = { keeping = false }) {
            keeping = false
            onKeep(it)
            scope.launch { snackbar.showSnackbar(keptText) }
        }
    }
    Scaffold(
        modifier = modifier,
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = { EditorTopBar(onBack, onKeep = onKeep?.let { { keeping = true } }) },
        bottomBar = {
            ExportBar(
                progress = state.progress,
                folder = folder,
                onSave = {
                    val chosen = folder
                    if (chosen != null) {
                        run(ClipTarget.Save(chosen))
                    } else {
                        saveAfterPick = true
                        pick.launch(null)
                    }
                },
                onChangeFolder = { pick.launch(folder?.tree) },
                onShare = { run(ClipTarget.Share) },
            )
        },
    ) { padding ->
        EditorBody(data, state, format, mp3, playerPositionMs, onDownload, artwork, pcm, Modifier.padding(padding))
    }
}

@Composable
private fun EditorBody(
    data: ClipData,
    state: ClipEditorState,
    format: ClipFormat,
    mp3: Boolean,
    playerPositionMs: Long?,
    onDownload: () -> Unit,
    artwork: (@Composable (Modifier) -> Unit)?,
    pcm: PcmSource,
    modifier: Modifier = Modifier,
) {
    val source = data.source ?: return
    val local = source.localUri
    val preview = rememberClipPreview()
    val window = state.window
    // The close-ups of both edges are loaded next: the edges are where fine work happens.
    val ahead = remember(state.committed) {
        listOf(ClipView.START, ClipView.END).map { ClipEdit.window(it, state.committed, source.durationMs) }
    }
    val levels = rememberWaveLevels(local, window, ahead, pcm)
    val fileFormat by (levels?.format ?: NO_FORMAT).collectAsState()
    // A playing preview follows every change of the clip and its fades (S5-14c).
    val cut = state.cut(data)
    LaunchedEffect(cut) { preview.retarget(cut) }
    Column(
        modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Heading(data, state.committed, artwork)
        TimeReadout(state, state.cut(data, state.range).lengthMs)
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            ZoomBar(state)
            Wave(levels, window, state, preview, data.edges)
            WindowRuler(window)
            Overview(state, source.durationMs, data.chapters)
        }
        Transport(state, cut, preview, uri = local ?: source.audioUrl)
        Options(state, preview, snapAvailable = data.edges.isNotEmpty())
        SoundOptions(state, data)
        val (first, last) = ClipEdit.edgeWords(data.edges, state.committed)
        EdgeCard(state, ClipEdge.START, first, playerPositionMs)
        EdgeCard(state, ClipEdge.END, last, playerPositionMs)
        val facts = fileFormat?.let { f -> local?.let { facts(it, source.durationMs, f) } }
        FormatChoice(cut, state, format, mp3, local != null, facts, captioned = data.lines.isNotEmpty(), onDownload)
        Spacer(Modifier.height(8.dp))
    }
}

/** The waveform; the only part that recomposes while levels arrive. */
@Composable
private fun Wave(
    levels: WaveLevels?,
    window: ClipRange,
    state: ClipEditorState,
    preview: ClipPreview,
    edges: List<ClipLine>,
) {
    val version by (levels?.version ?: NO_VERSION).collectAsState()
    val bars = remember(levels, version, window) {
        levels?.bars(window, WAVE_BUCKETS) ?: FloatArray(WAVE_BUCKETS) { Float.NaN }
    }
    ClipWaveform(
        levels = bars,
        window = window,
        range = { state.range },
        playheadMs = { preview.positionMs },
        description = stringResource(R.string.clip_waveform),
        gestures = WaveGestures(
            onMove = state::move,
            onShift = state::shift,
            onRelease = { edge -> state.release(edge, edges) },
            onPan = state::pan,
            onZoom = state::zoom,
        ),
    )
}

/** The snackbar's words for an outcome; nothing for a share (the share sheet speaks for itself). */
private class OutcomeTexts(private val failed: String, private val saved: String) {
    fun of(outcome: ClipOutcome?): String? = when (outcome) {
        is ClipOutcome.Failed -> failed.format(outcome.why)
        is ClipOutcome.Saved -> saved.format(outcome.folder)
        ClipOutcome.Shared, null -> null
    }
}

private val NO_VERSION = MutableStateFlow(0)
private val NO_FORMAT = MutableStateFlow<Pair<Int, Int>?>(null)
