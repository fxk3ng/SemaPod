/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.ui.settings

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import app.semapod.R
import app.semapod.ai.api.AsrQuality
import app.semapod.analysis.TuningChoice
import app.semapod.sema.core.tuning.AdSearch
import app.semapod.sema.core.tuning.AnalysisTuning
import app.semapod.sema.core.tuning.SpeechPace
import kotlin.math.roundToInt

/**
 * S5-45 (Felix, 2026-12-14): one slider between best quality and fastest that sets all values, or each value on its
 * own under Advanced. What every level and value means is said next to it, with what was measured.
 */
@Composable
fun TuningSection(
    choice: TuningChoice,
    onLevel: (Int) -> Unit,
    onAdvancedChange: (Boolean) -> Unit,
    onTuning: (AnalysisTuning) -> Unit,
    modifier: Modifier = Modifier,
) {
    val advanced = choice.custom != null
    Column(modifier) {
        SectionHeader(stringResource(R.string.tuning_title))
        Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                listOf(R.string.tuning_basic to false, R.string.tuning_advanced to true).forEachIndexed {
                        i,
                        (label, on),
                    ->
                    SegmentedButton(
                        selected = advanced == on,
                        onClick = { if (advanced != on) onAdvancedChange(on) },
                        shape = SegmentedButtonDefaults.itemShape(i, 2),
                    ) { Text(stringResource(label)) }
                }
            }
            if (advanced) {
                Knobs(choice.tuning, onTuning)
            } else {
                LevelSlider(choice.level, onLevel)
            }
            Text(
                stringResource(R.string.tuning_applies),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun LevelSlider(level: Int, onLevel: (Int) -> Unit) {
    val (name, summary) = LEVEL_TEXTS[level]
    val title = stringResource(R.string.tuning_title)
    val shown = stringResource(name)
    Column {
        Text(shown, style = MaterialTheme.typography.titleMedium)
        Slider(
            value = level.toFloat(),
            onValueChange = { if (it.roundToInt() != level) onLevel(it.roundToInt()) },
            valueRange = 0f..AnalysisTuning.LEVELS.lastIndex.toFloat(),
            steps = AnalysisTuning.LEVELS.size - 2,
            modifier = Modifier.semantics {
                contentDescription = title
                stateDescription = shown
            },
        )
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            listOf(R.string.tuning_end_quality, R.string.tuning_end_speed).forEach {
                Text(stringResource(it), style = MaterialTheme.typography.labelMedium)
            }
        }
        Text(
            stringResource(summary),
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.padding(top = 8.dp),
        )
    }
}

@Composable
private fun Knobs(t: AnalysisTuning, onTuning: (AnalysisTuning) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Knob(R.string.tuning_speech, R.string.tuning_speech_detail, SPEECH, t.speech) { onTuning(t.copy(speech = it)) }
        Knob(R.string.tuning_breaks, R.string.tuning_breaks_detail, QUALITY, t.adBreaks) {
            onTuning(t.copy(adBreaks = it))
        }
        Knob(R.string.tuning_matching, R.string.tuning_matching_detail, QUALITY, t.matching) {
            onTuning(t.copy(matching = it))
        }
        Knob(R.string.tuning_ads, R.string.tuning_ads_detail, SEARCH, t.adSearch) { onTuning(t.copy(adSearch = it)) }
        Knob(R.string.tuning_step, R.string.tuning_step_detail, STEPS, t.speakerStepMs) {
            onTuning(t.copy(speakerStepMs = it))
        }
        Knob(R.string.tuning_cores, R.string.tuning_cores_detail, CORES, t.speakerThreads) {
            onTuning(t.copy(speakerThreads = it))
        }
        Knob(R.string.tuning_names, R.string.tuning_names_detail, NAMES, t.trustNames) {
            onTuning(t.copy(trustNames = it))
        }
        Knob(R.string.tuning_chapters, R.string.tuning_chapters_detail, CHAPTERS, t.checkChapters) {
            onTuning(t.copy(checkChapters = it))
        }
    }
}

/** One value with its choices, from the best to the fastest. */
@Composable
private fun <T> Knob(
    @StringRes title: Int,
    @StringRes detail: Int,
    choices: List<Pair<T, Int>>,
    value: T,
    onValue: (T) -> Unit,
) {
    Column {
        Text(
            stringResource(title),
            style = MaterialTheme.typography.titleSmall,
            modifier = Modifier.semantics { heading() },
        )
        Text(
            stringResource(detail),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            choices.forEach { (choice, label) ->
                FilterChip(
                    selected = choice == value,
                    onClick = { onValue(choice) },
                    label = { Text(stringResource(label)) },
                )
            }
        }
    }
}

private val LEVEL_TEXTS = listOf(
    R.string.tuning_level_best to R.string.tuning_level_best_detail,
    R.string.tuning_level_good to R.string.tuning_level_good_detail,
    R.string.tuning_level_balanced to R.string.tuning_level_balanced_detail,
    R.string.tuning_level_fast to R.string.tuning_level_fast_detail,
    R.string.tuning_level_fastest to R.string.tuning_level_fastest_detail,
)
private val QUALITY = listOf(
    AsrQuality.BEST to R.string.tuning_best,
    AsrQuality.FAST to R.string.tuning_fast,
    AsrQuality.FASTEST to R.string.tuning_fastest,
)
private val SPEECH = listOf(
    SpeechPace.BEST to R.string.tuning_best,
    SpeechPace.AUTOMATIC to R.string.tuning_automatic,
    SpeechPace.FAST to R.string.tuning_fast,
    SpeechPace.FASTEST to R.string.tuning_fastest,
)
private val SEARCH = listOf(
    AdSearch.EVERYWHERE to R.string.tuning_ads_everywhere,
    AdSearch.LIKELY to R.string.tuning_ads_likely,
)
private val STEPS = AnalysisTuning.SPEAKER_STEPS_MS.zip(
    listOf(R.string.tuning_step_1, R.string.tuning_step_2_5, R.string.tuning_step_5),
)
private val CORES = AnalysisTuning.SPEAKER_THREADS.zip(
    listOf(R.string.tuning_cores_1, R.string.tuning_cores_2, R.string.tuning_cores_4),
)
private val NAMES = listOf(false to R.string.tuning_names_listen, true to R.string.tuning_names_trust)
private val CHAPTERS = listOf(true to R.string.tuning_chapters_check, false to R.string.tuning_chapters_skip)
