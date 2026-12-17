/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.ui.player

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.rememberSliderState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.semapod.R
import app.semapod.feature.transcript.SpeakerColors
import app.semapod.player.playback.PlayerUiState
import app.semapod.sema.data.playback.SpeakerSoundEntity
import app.semapod.feature.transcript.R as TranscriptR

/**
 * S3-07: the episode's speakers as lanes over its length, their loudness before and after, a sound of their own for
 * each, and A/B against the original. Closing the sheet always goes back to the processed sound.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun VoicesSheet(
    state: PlayerUiState,
    actions: PlayerActions,
    onDismiss: () -> Unit,
    viewModel: VoicesViewModel = hiltViewModel(),
) {
    val lanes by remember(state.episodeId) {
        viewModel.lanes(state.episodeId ?: 0)
    }.collectAsStateWithLifecycle<List<VoiceLane>?>(null)
    val recognising by viewModel.recognising.collectAsStateWithLifecycle()
    DisposableEffect(Unit) { onDispose { actions.setOriginal(false) } }
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState()) {
        // Null while the lanes load: no hint flashes up before the speakers.
        lanes?.let {
            VoicesContent(
                state,
                it,
                actions,
                viewModel::save,
                recognising = recognising,
                onRecognise = viewModel::setRecognising,
            )
        }
    }
}

@Composable
internal fun VoicesContent(
    state: PlayerUiState,
    lanes: List<VoiceLane>,
    actions: PlayerActions,
    onSave: (SpeakerSoundEntity) -> Unit,
    opened: String? = null,
    recognising: Boolean = true,
    onRecognise: (Boolean) -> Unit = {},
) {
    val dark = MaterialTheme.colorScheme.surface.luminance() < DARK_BELOW
    // As in the transcript: colours by who speaks first.
    val slots = remember(lanes) { SpeakerColors.assign(lanes.sortedBy { it.stretches.start() }.map { it.id }) }
    Column(Modifier.verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) {
        Text(
            stringResource(R.string.voices_title),
            style = MaterialTheme.typography.titleLarge,
            modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
        )
        Compare(state.original, actions.setOriginal)
        if (lanes.isEmpty()) NoVoices(recognising, onRecognise)
        lanes.forEach { lane ->
            VoiceItem(
                lane = lane,
                color = SpeakerColors.color(slots.getValue(lane.id), dark),
                positionMs = state.positionMs,
                durationMs = state.durationMs ?: lanes.maxOf { it.stretches.end() },
                onSeek = actions.seekTo,
                onSave = onSave,
                initiallyOpen = lane.id == opened,
            )
        }
    }
}

/** A/B: both sides equally loud over the episode, so what differs is the sound. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Compare(original: Boolean, onOriginal: (Boolean) -> Unit) {
    Column(Modifier.padding(horizontal = 24.dp)) {
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
            listOf(true to R.string.voices_original, false to R.string.voices_processed).forEachIndexed {
                    i,
                    (o, text),
                ->
                SegmentedButton(
                    selected = original == o,
                    onClick = { onOriginal(o) },
                    shape = SegmentedButtonDefaults.itemShape(i, 2),
                ) { Text(stringResource(text), maxLines = 1) }
            }
        }
        Text(
            stringResource(R.string.voices_compare_summary),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(vertical = 8.dp),
        )
    }
}

@Composable
private fun VoiceItem(
    lane: VoiceLane,
    color: Color,
    positionMs: Long,
    durationMs: Long,
    onSeek: (Long) -> Unit,
    onSave: (SpeakerSoundEntity) -> Unit,
    initiallyOpen: Boolean,
) {
    var open by rememberSaveable(lane.id) { mutableStateOf(initiallyOpen) }
    val name = voiceName(lane)
    Column(Modifier.padding(top = 8.dp)) {
        Row(
            Modifier.fillMaxWidth().clickable(role = Role.Button) { open = !open }.heightIn(min = 56.dp)
                .padding(horizontal = 24.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(Modifier.size(12.dp).background(color, CircleShape))
            Column(Modifier.weight(1f)) {
                Text(name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    stringResource(R.string.voices_loudness, lufs(lane.beforeLufs), lufs(lane.afterLufs)),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Icon(
                painterResource(R.drawable.ic_arrow_down),
                stringResource(if (open) R.string.voices_close else R.string.voices_adjust, name),
                Modifier.rotate(if (open) HALF_TURN else 0f),
            )
        }
        Lane(name, lane.stretches, color, positionMs, durationMs, onSeek)
        AnimatedVisibility(open) { VoiceSettings(lane.sound, onSave) }
    }
}

/** When this speaker talks, with the playhead; a tap goes there. */
@Composable
private fun Lane(
    name: String,
    stretches: List<LongRange>,
    color: Color,
    positionMs: Long,
    durationMs: Long,
    onSeek: (Long) -> Unit,
) {
    val track = MaterialTheme.colorScheme.surfaceContainerHighest
    val head = MaterialTheme.colorScheme.onSurface
    val label = stringResource(R.string.voices_lane, name)
    Canvas(
        Modifier.fillMaxWidth().padding(horizontal = 24.dp).height(LANE_HEIGHT).testTag("lane")
            .semantics { contentDescription = label }
            .pointerInput(durationMs) {
                detectTapGestures { o -> onSeek(((o.x / size.width).coerceIn(0f, 1f) * durationMs).toLong()) }
            },
    ) {
        val bar = size.height / 2
        val top = (size.height - bar) / 2
        val round = CornerRadius(2.dp.toPx())
        drawRoundRect(track, Offset(0f, top), Size(size.width, bar), round)
        stretches.forEach { s ->
            val x = size.width * s.first / durationMs
            val w = (size.width * (s.last - s.first) / durationMs).coerceAtLeast(1.dp.toPx())
            drawRoundRect(color, Offset(x, top), Size(w, bar), round)
        }
        val x = size.width * (positionMs.toFloat() / durationMs).coerceIn(0f, 1f)
        drawLine(head, Offset(x, 0f), Offset(x, size.height), strokeWidth = 2.dp.toPx())
    }
}

/** A preset, or every part by itself. Saved when the finger lifts. */
@Composable
private fun VoiceSettings(sound: SpeakerSoundEntity, onSave: (SpeakerSoundEntity) -> Unit) {
    Column(Modifier.padding(start = 24.dp, end = 24.dp, top = 8.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            VoicePreset.entries.forEach { p ->
                FilterChip(
                    selected = p.matches(sound),
                    onClick = { onSave(p.on(sound)) },
                    label = { Text(stringResource(p.label)) },
                )
            }
        }
        VoiceKnob.entries.forEach { knob ->
            KnobSlider(knob, knob.get(sound)) { onSave(knob.set(sound, it)) }
        }
        Text(
            stringResource(if (sound.voice.startsWith("#")) R.string.voices_for_episode else R.string.voices_for_show),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(vertical = 8.dp),
        )
    }
}

@Composable
private fun KnobSlider(knob: VoiceKnob, value: Float, onChange: (Float) -> Unit) {
    var shown by remember(knob) { mutableFloatStateOf(value) }
    val slider = rememberSliderState(value, trackRange = knob.range)
    LaunchedEffect(value) {
        shown = value
        slider.value = value
    }
    val name = stringResource(knob.label)
    val text = knob.text(shown) ?: stringResource(R.string.voices_off)
    Column(Modifier.padding(top = 8.dp)) {
        Row(Modifier.fillMaxWidth()) {
            Text(name, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
            Text(text, style = MaterialTheme.typography.labelLarge)
        }
        Slider(
            state = slider,
            onValueChange = {
                shown = knob.snap(it)
                slider.value = shown
            },
            onValueChangeFinished = { onChange(shown) },
            modifier = Modifier.semantics {
                contentDescription = name
                stateDescription = text
            },
        )
    }
}

@Composable
private fun voiceName(lane: VoiceLane): String = lane.name
    ?: lane.id.removePrefix("S").toIntOrNull()?.let { stringResource(TranscriptR.string.speaker_number, it) }
    ?: lane.id

private fun lufs(v: Double) = "%.1f".of(v.toFloat()).replace('-', '−')

private fun List<LongRange>.start() = firstOrNull()?.first ?: Long.MAX_VALUE

private fun List<LongRange>.end() = lastOrNull()?.last ?: 1L

private const val DARK_BELOW = 0.5f
private const val HALF_TURN = 180f
private val LANE_HEIGHT = 28.dp
