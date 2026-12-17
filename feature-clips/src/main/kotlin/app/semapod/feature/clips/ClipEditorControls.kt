/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.feature.clips

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import java.util.Locale

/* The clip editor's upper half (S5-14, laid out like the player in S5-14c). */

/** Cover, chapter (or episode) title, and where it's from. */
@Composable
internal fun Heading(data: ClipData, range: ClipRange, artwork: (@Composable (Modifier) -> Unit)?) {
    val source = data.source ?: return
    val chapter = ClipEdit.chapterOf(data.chapters, range, source.durationMs)?.first?.title?.takeIf { it.isNotBlank() }
    Row(verticalAlignment = Alignment.CenterVertically) {
        artwork?.invoke(Modifier.padding(end = 14.dp).size(ART.dp).clip(MaterialTheme.shapes.medium))
        Column(Modifier.weight(1f)) {
            Text(
                chapter ?: source.title,
                style = MaterialTheme.typography.titleMedium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                listOfNotNull(source.title.takeIf { chapter != null }, source.podcast).joinToString(" · "),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** The clip's length, large, and its edges below; follows a drag live. */
@Composable
internal fun TimeReadout(state: ClipEditorState, lengthMs: Long = state.range.lengthMs) {
    val r = state.range
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            ClipText.preciseClock(lengthMs),
            style = MaterialTheme.typography.displaySmall.copy(fontFeatureSettings = TNUM),
        )
        Text(
            "${ClipText.preciseClock(r.startMs)} – ${ClipText.preciseClock(r.endMs)}",
            style = MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = TNUM),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** The times at the waveform's left and right ends. */
@Composable
internal fun WindowRuler(window: ClipRange) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp)) {
        val style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = TNUM)
        val color = MaterialTheme.colorScheme.onSurfaceVariant
        Text(ClipText.preciseClock(window.startMs), style = style, color = color, modifier = Modifier.weight(1f))
        Text(ClipText.preciseClock(window.endMs), style = style, color = color)
    }
}

/** Hear the start, play or stop the whole clip, hear the end: the player's transport, for the clip. */
@Composable
internal fun Transport(state: ClipEditorState, cut: ClipCut, preview: ClipPreview, uri: String?) {
    if (uri == null) return
    fun play(view: ClipView) = preview.play(uri, view, cut, state.loop)
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(28.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onClick = { play(ClipView.START) }, modifier = Modifier.size(SIDE.dp)) {
            Icon(painterResource(R.drawable.clip_ic_first_page), stringResource(R.string.clip_preview_start))
        }
        FilledIconButton(
            onClick = { if (preview.playing) preview.stop() else play(ClipView.WHOLE) },
            modifier = Modifier.size(PLAY.dp),
        ) {
            val (icon, label) = if (preview.playing) {
                R.drawable.clip_ic_stop to R.string.clip_preview_stop
            } else {
                R.drawable.clip_ic_play to R.string.clip_preview
            }
            Icon(painterResource(icon), stringResource(label), Modifier.size(PLAY_ICON.dp))
        }
        IconButton(onClick = { play(ClipView.END) }, modifier = Modifier.size(SIDE.dp)) {
            Icon(painterResource(R.drawable.clip_ic_last_page), stringResource(R.string.clip_preview_end))
        }
    }
}

/** Loop, snap and the two fades, as the player's row of round buttons. */
@Composable
internal fun Options(state: ClipEditorState, preview: ClipPreview, snapAvailable: Boolean) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
        RoundToggle(R.drawable.clip_ic_repeat, stringResource(R.string.clip_loop), state.loop) {
            state.loop = !state.loop
            preview.setLoop(state.loop)
        }
        RoundToggle(
            R.drawable.clip_ic_snap,
            stringResource(R.string.clip_snap_short),
            state.snap && snapAvailable,
            enabled = snapAvailable,
            description = stringResource(R.string.clip_snap),
        ) { state.snap = !state.snap }
        FadeToggle(R.drawable.clip_ic_fade_in, R.string.clip_fade_in, state.fadeInMs) {
            state.fadeInMs = it
        }
        FadeToggle(R.drawable.clip_ic_fade_out, R.string.clip_fade_out, state.fadeOutMs) {
            state.fadeOutMs = it
        }
    }
}

/** S4-02/03: the player's sound on the clip, and its ads left out; each only where it would change something. */
@Composable
internal fun SoundOptions(state: ClipEditorState, data: ClipData) {
    val ads = data.ads.any { it.startMs < state.range.endMs && it.endMs > state.range.startMs }
    if (data.sound == null && !ads) return
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (data.sound != null) {
            FilterChip(
                selected = state.processed,
                onClick = { state.processed = !state.processed },
                label = { Text(stringResource(R.string.clip_player_sound)) },
            )
        }
        if (ads) {
            FilterChip(
                selected = state.skipAds,
                onClick = { state.skipAds = !state.skipAds },
                label = { Text(stringResource(R.string.clip_without_ads)) },
            )
        }
    }
}

/** A fade's button: its name when off, its length when on; a tap opens [FadeDialog]. */
@Composable
private fun FadeToggle(icon: Int, name: Int, ms: Long, onChoose: (Long) -> Unit) {
    var open by remember { mutableStateOf(false) }
    RoundToggle(
        icon,
        if (ms > 0) stringResource(R.string.clip_fade_seconds, seconds(ms)) else stringResource(name),
        active = ms > 0,
        description = stringResource(name),
    ) { open = true }
    if (open) {
        FadeDialog(stringResource(name), ms, onDismiss = { open = false }) {
            open = false
            onChoose(it)
        }
    }
}

/** "0,5" / "1" / "2": seconds as the phone's language writes them. */
internal fun seconds(ms: Long): String = if (ms % MS_PER_S ==
    0L
) {
    (ms / MS_PER_S).toString()
} else {
    String.format(Locale.getDefault(), "%.1f", ms.toDouble() / MS_PER_S)
}

/** A round tonal button with its label below, as in the player (a tinted circle marks what is on). */
@Composable
private fun RoundToggle(
    icon: Int,
    label: String,
    active: Boolean,
    enabled: Boolean = true,
    description: String = label,
    onClick: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .clip(MaterialTheme.shapes.large)
            .clickable(enabled = enabled, role = Role.Switch, onClickLabel = description, onClick = onClick)
            .widthIn(min = 72.dp)
            .padding(horizontal = 8.dp, vertical = 6.dp),
    ) {
        Surface(
            shape = CircleShape,
            color = if (active) scheme.secondaryContainer else scheme.surfaceContainerHigh,
            contentColor = if (active) scheme.onSecondaryContainer else scheme.onSurfaceVariant,
            modifier = Modifier.size(44.dp),
        ) {
            Box(contentAlignment = Alignment.Center) { Icon(painterResource(icon), description, Modifier.size(22.dp)) }
        }
        Text(
            label,
            style = MaterialTheme.typography.labelMedium,
            color = scheme.onSurfaceVariant.copy(alpha = if (enabled) 1f else DISABLED_ALPHA),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(top = 6.dp),
        )
    }
}

internal const val TNUM = "tnum"
private const val ART = 56
private const val SIDE = 64
private const val PLAY = 80
private const val PLAY_ICON = 40
private const val MS_PER_S = 1_000L
private const val DISABLED_ALPHA = 0.38f
