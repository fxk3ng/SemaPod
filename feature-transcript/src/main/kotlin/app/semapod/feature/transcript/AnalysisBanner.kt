/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.feature.transcript

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.semapod.sema.core.pipeline.StageId

/** What the analysis is doing right now; results appear in the transcript as each stage finishes (S2-11). */
@Composable
internal fun AnalysisBanner(status: AnalysisStatus, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp).testTag("analysis_banner")) {
        val stage = status.stage
        Text(
            if (stage == null) {
                stringResource(if (status.progress == null) R.string.analysis_waiting else R.string.analysis_starting)
            } else {
                stringResource(R.string.analysis_running, stringResource(stageLabel(stage)))
            },
            style = MaterialTheme.typography.labelMedium,
        )
        val progress = status.progress
        if (progress == null) {
            LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 4.dp))
        } else {
            LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth().padding(top = 4.dp))
        }
    }
}

@StringRes
fun stageLabel(stage: StageId): Int = STAGE_LABELS.getValue(stage)

private val STAGE_LABELS = mapOf(
    StageId.SOURCE to R.string.stage_source,
    StageId.DECODE to R.string.stage_decode,
    StageId.HEAD to R.string.stage_head,
    StageId.VAD to R.string.stage_vad,
    StageId.LANGID to R.string.stage_langid,
    StageId.SYNC to R.string.stage_sync,
    StageId.ASR to R.string.stage_asr,
    StageId.ALIGN to R.string.stage_align,
    StageId.DIARIZE to R.string.stage_diarize,
    StageId.MERGE to R.string.stage_merge,
    StageId.NAMES to R.string.stage_names,
    StageId.EMBED to R.string.stage_embed,
    StageId.CHAPTERS to R.string.stage_chapters,
    StageId.SUMMARIES to R.string.stage_summaries,
    StageId.ADS to R.string.stage_ads,
    StageId.LOUDNESS to R.string.stage_loudness,
    StageId.ACOUSTIC to R.string.stage_acoustic,
    StageId.SPOTS to R.string.stage_spots,
    StageId.PRINTS to R.string.stage_prints,
    StageId.CAST to R.string.stage_cast,
)

/** Following and the current line on screen (or scrolling there): no need for "Jump to now". */
@Composable
internal fun currentShown(listState: LazyListState, row: Int?, follow: Boolean): Boolean {
    val visible by remember(listState, row) {
        derivedStateOf { row != null && listState.layoutInfo.visibleItemsInfo.any { it.index == row } }
    }
    return follow && (visible || listState.isScrollInProgress)
}

@Composable
internal fun InsertedAudioNotice(insertedMs: Long) {
    val s = insertedMs / MS_PER_SECOND
    Text(
        stringResource(R.string.transcript_inserted_audio, s / SECONDS_PER_MIN, s % SECONDS_PER_MIN),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.error,
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp).testTag("inserted_notice"),
    )
}

private const val MS_PER_SECOND = 1_000L
private const val SECONDS_PER_MIN = 60
