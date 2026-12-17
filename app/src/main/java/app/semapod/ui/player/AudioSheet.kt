/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.ui.player

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import app.semapod.R
import app.semapod.player.playback.AdSkipMode
import app.semapod.player.playback.PlayerUiState
import app.semapod.player.playback.VoiceMode

/**
 * Skip silence, loudness, the voice's sound (S3-06) and what to do with ads, in one sheet (S1-21). What needs
 * this episode's analysis ([ready]) is greyed out until the analysis has made it; the setting itself is kept for the
 * next episodes.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AudioSheet(
    state: PlayerUiState,
    ready: AnalysisReady,
    actions: PlayerActions,
    onVoices: () -> Unit,
    onDismiss: () -> Unit,
) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        AudioSheetContent(state, ready, actions, onVoices)
    }
}

@Composable
internal fun AudioSheetContent(
    state: PlayerUiState,
    ready: AnalysisReady,
    actions: PlayerActions,
    onVoices: () -> Unit = {},
) {
    Column(Modifier.verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) {
        Text(
            stringResource(R.string.player_audio),
            style = MaterialTheme.typography.titleLarge,
            modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
        )
        SwitchItem(
            title = stringResource(R.string.player_skip_silence),
            summary = stringResource(R.string.player_skip_silence_summary),
            checked = state.skipSilence,
            onChange = actions.setSkipSilence,
        )
        SwitchItem(
            title = stringResource(R.string.player_even_loudness),
            summary = stringResource(
                if (ready.loudness) R.string.player_even_loudness_summary else R.string.player_needs_analysis,
            ),
            checked = state.evenLoudness,
            onChange = actions.setEvenLoudness,
            enabled = ready.loudness,
        )
        VoiceModes(state.voiceMode, actions.setVoiceMode)
        SwitchItem(
            title = stringResource(R.string.player_duck_music),
            summary = stringResource(
                if (ready.music) R.string.player_duck_music_summary else R.string.player_needs_analysis,
            ),
            checked = state.duckMusic,
            onChange = actions.setDuckMusic,
            enabled = ready.music,
        )
        VoicesItem(ready, onVoices)
        EnhanceItems(state, actions)
        AdModes(state.adSkipMode, ready, actions.setAdSkipMode)
    }
}

/** S3-07: on to the speakers' own sound. */
@Composable
private fun VoicesItem(ready: AnalysisReady, onClick: () -> Unit) {
    val enabled = ready.loudness
    ListItem(
        content = { Text(stringResource(R.string.voices_title)) },
        supportingContent = {
            Text(stringResource(if (enabled) R.string.voices_summary else R.string.player_needs_analysis))
        },
        trailingContent = { Icon(painterResource(R.drawable.ic_chevron_right), contentDescription = null) },
        modifier = Modifier.clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .alpha(if (enabled) 1f else DISABLED_ALPHA)
            .padding(horizontal = 8.dp),
    )
}

@Composable
private fun EnhanceItems(state: PlayerUiState, actions: PlayerActions) {
    Column {
        SwitchItem(
            title = stringResource(R.string.player_enhance_speech),
            summary = stringResource(R.string.player_enhance_speech_summary),
            checked = state.enhanceSpeech,
            onChange = actions.setEnhanceSpeech,
        )
        if (state.enhanceSpeech) {
            SwitchItem(
                title = stringResource(R.string.player_enhance_strong),
                summary = stringResource(R.string.player_enhance_strong_summary),
                checked = state.enhanceStrong,
                onChange = actions.setEnhanceStrong,
            )
        }
    }
}

/** S3-06: every voice as it is, boosted, or for the night. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun VoiceModes(mode: VoiceMode, onSelect: (VoiceMode) -> Unit) {
    Column {
        Text(
            stringResource(R.string.player_voice),
            style = MaterialTheme.typography.titleSmall,
            modifier = Modifier.padding(start = 24.dp, end = 24.dp, top = 16.dp, bottom = 8.dp),
        )
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(horizontal = 24.dp)) {
            VoiceMode.entries.forEachIndexed { i, m ->
                SegmentedButton(
                    selected = mode == m,
                    onClick = { onSelect(m) },
                    shape = SegmentedButtonDefaults.itemShape(i, VoiceMode.entries.size),
                ) { Text(stringResource(voiceLabel(m)), maxLines = 1) }
            }
        }
        Text(
            stringResource(voiceSummary(mode)),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
        )
    }
}

private fun voiceLabel(mode: VoiceMode) = when (mode) {
    VoiceMode.NATURAL -> R.string.player_voice_natural
    VoiceMode.BOOST -> R.string.player_voice_boost
    VoiceMode.NIGHT -> R.string.player_voice_night
}

private fun voiceSummary(mode: VoiceMode) = when (mode) {
    VoiceMode.NATURAL -> R.string.player_voice_natural_summary
    VoiceMode.BOOST -> R.string.player_voice_boost_summary
    VoiceMode.NIGHT -> R.string.player_voice_night_summary
}

/** What to do with ads; greyed out until this episode's ad search ran ([ready]). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AdModes(mode: AdSkipMode, ready: AnalysisReady, onSelect: (AdSkipMode) -> Unit) {
    Column {
        Text(
            stringResource(R.string.player_ads),
            style = MaterialTheme.typography.titleSmall,
            modifier = Modifier.padding(start = 24.dp, end = 24.dp, top = 16.dp, bottom = 8.dp),
        )
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(horizontal = 24.dp)) {
            AdSkipMode.entries.forEachIndexed { i, m ->
                SegmentedButton(
                    selected = mode == m,
                    onClick = { onSelect(m) },
                    enabled = ready.ads,
                    shape = SegmentedButtonDefaults.itemShape(i, AdSkipMode.entries.size),
                ) { Text(stringResource(adModeLabel(m)), maxLines = 1) }
            }
        }
        Text(
            stringResource(if (ready.ads) adModeSummary(mode) else R.string.player_needs_analysis),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
        )
    }
}

@Composable
private fun SwitchItem(
    title: String,
    summary: String,
    checked: Boolean,
    onChange: (Boolean) -> Unit,
    enabled: Boolean = true,
) {
    ListItem(
        content = { Text(title) },
        supportingContent = { Text(summary) },
        trailingContent = { Switch(checked = checked, onCheckedChange = null, enabled = enabled) },
        modifier = Modifier.clickable(enabled = enabled, role = Role.Switch) { onChange(!checked) }
            .alpha(if (enabled) 1f else DISABLED_ALPHA)
            .padding(horizontal = 8.dp),
    )
}

/** Material's "disabled" emphasis for a whole row. */
private const val DISABLED_ALPHA = 0.38f

internal fun adModeLabel(mode: AdSkipMode) = when (mode) {
    AdSkipMode.AUTO -> R.string.player_ads_skip
    AdSkipMode.BUTTON -> R.string.player_ads_ask
    AdSkipMode.MARK -> R.string.player_ads_mark
}

private fun adModeSummary(mode: AdSkipMode) = when (mode) {
    AdSkipMode.AUTO -> R.string.player_ads_skip_summary
    AdSkipMode.BUTTON -> R.string.player_ads_ask_summary
    AdSkipMode.MARK -> R.string.player_ads_mark_summary
}
