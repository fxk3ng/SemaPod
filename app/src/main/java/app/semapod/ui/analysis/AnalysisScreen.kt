/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.ui.analysis

import android.text.format.DateUtils
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.semapod.R
import app.semapod.feature.transcript.stageLabel
import app.semapod.sema.analysis.AnalysisState
import app.semapod.sema.core.pipeline.AnalysisDuration
import app.semapod.ui.common.Artwork
import java.text.DateFormat
import java.util.Date

/** S1-19: per episode, where its transcript comes from, what ad detection found, and the running jobs. */
@Composable
fun AnalysisRoute(
    onBack: () -> Unit,
    onOpenEpisode: (Long) -> Unit,
    modifier: Modifier = Modifier,
    viewModel: AnalysisViewModel = hiltViewModel(),
) {
    val items by viewModel.items.collectAsStateWithLifecycle()
    AnalysisScreen(
        items = items,
        onBack = onBack,
        onOpenEpisode = onOpenEpisode,
        onAnalyse = viewModel::analyse,
        onCancel = viewModel::cancel,
        modifier = modifier,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AnalysisScreen(
    items: List<AnalysisItem>?,
    onBack: () -> Unit,
    onOpenEpisode: (Long) -> Unit,
    onAnalyse: (Long) -> Unit,
    onCancel: (Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    Scaffold(
        modifier = modifier,
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.analysis_title)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(painterResource(R.drawable.ic_arrow_back), stringResource(R.string.action_back))
                    }
                },
            )
        },
    ) { padding ->
        LazyColumn(Modifier.padding(padding).fillMaxSize()) {
            item(key = "summary") { Summary(items) }
            items(items.orEmpty(), key = { it.row.episodeId }) { item ->
                AnalysisEntry(item, onOpenEpisode, onAnalyse, onCancel)
            }
        }
    }
}

@Composable
private fun Summary(items: List<AnalysisItem>?) {
    val text = when {
        items == null -> return

        items.isEmpty() -> stringResource(R.string.analysis_empty)

        else -> stringResource(
            R.string.analysis_summary,
            items.count { it.row.lastAnalysedMs != null },
            items.count { it.active },
        )
    }
    Text(
        text,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
    )
}

@Composable
private fun AnalysisEntry(
    item: AnalysisItem,
    onOpenEpisode: (Long) -> Unit,
    onAnalyse: (Long) -> Unit,
    onCancel: (Long) -> Unit,
) {
    val id = item.row.episodeId
    ListItem(
        overlineContent = item.row.podcastTitle?.let { { Text(it, maxLines = 1, overflow = TextOverflow.Ellipsis) } },
        content = { Text(item.row.title.orEmpty(), maxLines = 2, overflow = TextOverflow.Ellipsis) },
        supportingContent = { Details(item) },
        leadingContent = { Artwork(item.row.imageUrl, ART) },
        trailingContent = {
            if (item.active) {
                Row {
                    // S5-12: a waiting analysis (paused, backing off) can be started at once instead of waiting.
                    if (item.state == AnalysisState.Waiting && item.row.downloaded) {
                        IconButton(onClick = { onAnalyse(id) }) {
                            Icon(painterResource(R.drawable.ic_play), stringResource(R.string.analysis_run))
                        }
                    }
                    IconButton(onClick = { onCancel(id) }) {
                        Icon(painterResource(R.drawable.ic_close), stringResource(R.string.analysis_cancel))
                    }
                }
            } else if (item.row.downloaded) {
                IconButton(onClick = { onAnalyse(id) }) {
                    Icon(painterResource(R.drawable.ic_replay), stringResource(R.string.analysis_run))
                }
            }
        },
        modifier = Modifier.clickable { onOpenEpisode(id) },
    )
}

@Composable
private fun Details(item: AnalysisItem) {
    val f = item.facts
    Column {
        Text(stateText(item), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
        (item.state as? AnalysisState.Running)?.let { r ->
            LinearProgressIndicator(progress = {
                r.overall
            }, modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp))
        }
        Line(R.string.analysis_transcript, transcriptText(f.transcript))
        Line(R.string.analysis_sync, stepText(f.sync))
        Line(R.string.analysis_ads, stepText(f.ads))
        item.duration?.let { Line(R.string.analysis_took, tookText(it)) }
    }
}

@Composable
private fun Line(label: Int, value: String) {
    Text(stringResource(label, value), style = MaterialTheme.typography.bodySmall)
}

@Composable
private fun stateText(item: AnalysisItem): String = when (val s = item.state) {
    is AnalysisState.Running -> stringResource(
        R.string.analysis_state_running,
        s.stage?.let { stringResource(stageLabel(it)) } ?: stringResource(R.string.analysis_state_starting),
        (s.overall * PERCENT).toInt(),
    )

    AnalysisState.Waiting -> stringResource(R.string.analysis_state_waiting)

    AnalysisState.Failed -> stringResource(R.string.analysis_state_failed)

    AnalysisState.Done, AnalysisState.Idle -> item.row.lastAnalysedMs?.let {
        stringResource(
            R.string.analysis_state_done,
            DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(it)),
        )
    } ?: stringResource(R.string.analysis_state_never)
}

@Composable
private fun transcriptText(fact: TranscriptFact): String = stringResource(
    when (fact) {
        TranscriptFact.NOT_YET -> R.string.analysis_not_yet
        TranscriptFact.PUBLISHER -> R.string.analysis_transcript_publisher
        TranscriptFact.ON_DEVICE -> R.string.analysis_transcript_on_device
        TranscriptFact.TRANSCRIBING -> R.string.analysis_transcript_pending
        TranscriptFact.NONE -> R.string.analysis_transcript_none
    },
)

@Composable
private fun stepText(fact: StepFact): String = when (fact) {
    StepFact.NotYet -> stringResource(R.string.analysis_not_yet)

    is StepFact.Done -> when {
        fact.early -> stringResource(R.string.analysis_found_early, fact.count, fact.model)

        fact.failedWindows > 0 ->
            stringResource(R.string.analysis_found_partly, fact.count, fact.model, fact.failedWindows)

        else -> stringResource(R.string.analysis_found, fact.count, fact.model)
    }

    is StepFact.Skipped -> stringResource(R.string.analysis_skipped, fact.why)

    is StepFact.CuesOnly -> stringResource(R.string.analysis_cues_only, fact.count, fact.why.ifEmpty { "–" })
}

/** "12:03 min: speech recognition 8:42 min, …": the total and the stages that took longest. */
@Composable
private fun tookText(d: AnalysisDuration): String {
    val clock = { ms: Long -> DateUtils.formatElapsedTime(ms / MS_PER_S) }
    val longest = d.stages.entries.filter { it.value >= MS_PER_S }.sortedByDescending { it.value }.take(LONGEST)
    val parts = longest.map { (stage, ms) ->
        stringResource(R.string.analysis_took_stage, stringResource(stageLabel(stage)), clock(ms))
    }
    return (listOf(clock(d.totalMs)) + parts).joinToString(" · ")
}

private const val LONGEST = 3
private const val MS_PER_S = 1_000L
private val ART = 48.dp
private const val PERCENT = 100
