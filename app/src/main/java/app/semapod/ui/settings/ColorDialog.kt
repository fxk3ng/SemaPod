/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.semapod.R
import app.semapod.ui.theme.Hue
import app.semapod.ui.theme.hex
import app.semapod.ui.theme.parseHex

/**
 * S5-32: one colour by hue and strength, or as #RRGGBB. Lightness isn't asked for: the theme sets it per role so
 * text stays readable, and the preview shows the colour as light and dark mode use it.
 */
@Composable
internal fun ColorDialog(title: String, initial: Color, onPick: (Color) -> Unit, onDismiss: () -> Unit) {
    val start = Hue.of(initial)
    var degrees by rememberSaveable { mutableDoubleStateOf(start.degrees) }
    var chroma by rememberSaveable { mutableDoubleStateOf(start.chroma.coerceAtMost(MAX_CHROMA)) }
    var text by rememberSaveable { mutableStateOf(initial.hex()) }
    val hue = Hue(degrees, chroma)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), Arrangement.spacedBy(12.dp)) {
                Sliders(hue) {
                    degrees = it.degrees
                    chroma = it.chroma
                    text = it.vivid().hex()
                }
                OutlinedTextField(
                    value = text,
                    onValueChange = { typed ->
                        text = typed.take(HEX_LENGTH)
                        parseHex(text)?.let(Hue::of)?.let {
                            degrees = it.degrees
                            chroma = it.chroma.coerceAtMost(MAX_CHROMA)
                        }
                    },
                    singleLine = true,
                    isError = parseHex(text) == null,
                    label = { Text(stringResource(R.string.color_hex)) },
                    modifier = Modifier.fillMaxWidth().testTag("color_hex"),
                )
                Text(stringResource(R.string.color_note), style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    onDismiss()
                    onPick(hue.vivid())
                },
            ) { Text(stringResource(R.string.color_use)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
}

/** The colour as light and dark mode use it, then its hue and its strength. */
@Composable
private fun Sliders(hue: Hue, onChange: (Hue) -> Unit) = Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
        Sample(hue.tone(LIGHT_KEY), hue.tone(WHITE), stringResource(R.string.settings_theme_light), Modifier.weight(1f))
        Sample(hue.tone(DARK_KEY), hue.tone(ON_DARK), stringResource(R.string.settings_theme_dark), Modifier.weight(1f))
    }
    Track(stringResource(R.string.color_hue), hue.degrees, TURN, { Hue(it, TRACK_CHROMA).tone(HUE_TONE) }) {
        onChange(hue.copy(degrees = it))
    }
    Track(stringResource(R.string.color_strength), hue.chroma, MAX_CHROMA, {
        hue.copy(chroma = it).tone(CHROMA_TONE)
    }) {
        onChange(hue.copy(chroma = it))
    }
}

@Composable
private fun Sample(color: Color, text: Color, label: String, modifier: Modifier = Modifier) {
    Box(modifier.background(color, MaterialTheme.shapes.medium).padding(16.dp)) {
        Text(label, color = text, style = MaterialTheme.typography.titleMedium)
    }
}

/** A slider under a strip of the colours it chooses from. */
@Composable
private fun Track(label: String, value: Double, max: Double, color: (Double) -> Color, onChange: (Double) -> Unit) {
    Column {
        Text(label, style = MaterialTheme.typography.labelLarge)
        val strip = Brush.horizontalGradient(List(STOPS + 1) { color(it * max / STOPS) })
        Box(
            Modifier.fillMaxWidth().padding(top = 6.dp).height(14.dp).background(strip, MaterialTheme.shapes.small),
        )
        Slider(
            value = (value / max).toFloat(),
            onValueChange = { onChange(it * max) },
            modifier = Modifier.semantics { contentDescription = label },
        )
    }
}

/** Beyond this, sRGB has only a few hues. */
private const val MAX_CHROMA = 0.25
private const val TRACK_CHROMA = 0.14
private const val STOPS = 24
private const val HEX_LENGTH = 7
private const val TURN = 360.0
private const val HUE_TONE = 65
private const val CHROMA_TONE = 55

// The tones of Material's primary and the text on it.
private const val LIGHT_KEY = 40
private const val WHITE = 100
private const val DARK_KEY = 80
private const val ON_DARK = 20
