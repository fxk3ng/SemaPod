/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.ui.episodes

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.semapod.R
import app.semapod.feature.transcript.stageLabel
import app.semapod.sema.analysis.AnalysisState
import app.semapod.sema.data.sem.AnalysedEpisode
import app.semapod.ui.analysis.AnalysisActivity
import app.semapod.ui.analysis.analysisProgress
import app.semapod.ui.common.rememberSmoothProgress

// S5-23: the analysis in the episode lists: a badge with what it found, its progress while it runs, and a strip
// over the Episodes tab with what runs and waits.

/** "✦ 3 ads" (or "✦ Analysed") once the SEM holds something; "Analysis failed" after a failure. */
@Composable
internal fun RowScope.AnalysedBadge(analysis: AnalysisState?, analysed: AnalysedEpisode?) {
    val (text, color) = when {
        analysis == AnalysisState.Failed ->
            stringResource(R.string.analysis_row_failed) to MaterialTheme.colorScheme.error

        analysis is AnalysisState.Running || analysis == AnalysisState.Waiting || analysed == null -> return

        analysed.ads > 0 ->
            pluralStringResource(R.plurals.analysis_row_ads, analysed.ads, analysed.ads) to
                MaterialTheme.colorScheme.tertiary

        analysed.chapters > 0 ->
            pluralStringResource(R.plurals.analysis_row_chapters, analysed.chapters, analysed.chapters) to
                MaterialTheme.colorScheme.tertiary

        else -> stringResource(R.string.analysis_row_done) to MaterialTheme.colorScheme.tertiary
    }
    Icon(
        painterResource(R.drawable.ic_auto_awesome),
        contentDescription = null,
        tint = color,
        modifier = Modifier.padding(start = 8.dp).size(BADGE_ICON),
    )
    Text(
        text,
        style = MaterialTheme.typography.bodySmall,
        color = color,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.padding(start = 2.dp),
    )
}

/** While the analysis runs or waits: its stage and share as text, and a thin bar that moves smoothly. */
@Composable
internal fun ColumnScope.AnalysisRunning(analysis: AnalysisState?) {
    val text = analysisProgress(analysis) ?: return
    Text(
        text,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.tertiary,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
    if (analysis is AnalysisState.Running) {
        val shown by rememberSmoothProgress(analysis.overall)
        LinearProgressIndicator(
            progress = { shown },
            modifier = Modifier.padding(top = 4.dp).width(BAR_WIDTH).height(2.dp),
            color = MaterialTheme.colorScheme.tertiary,
            drawStopIndicator = {},
        )
    }
}

/**
 * The strip over the Episodes tab while an analysis runs or waits: the episode, its stage and share, and how many
 * wait behind it. A tap opens the analysis page. It folds in and out.
 */
@Composable
fun AnalysisStrip(activity: AnalysisActivity?, onOpen: () -> Unit, modifier: Modifier = Modifier) {
    // Keep the last content while folding away, so the text doesn't vanish before the strip does.
    val last = remember { LastValue<AnalysisActivity>() }
    activity?.let { last.value = it }
    AnimatedVisibility(
        visible = activity != null,
        modifier = modifier,
        enter = expandVertically() + fadeIn(),
        exit = shrinkVertically() + fadeOut(),
    ) {
        last.value?.let { StripContent(it, onOpen) }
    }
}

@Composable
private fun StripContent(a: AnalysisActivity, onOpen: () -> Unit) {
    Surface(
        color = MaterialTheme.colorScheme.tertiaryContainer,
        shape = MaterialTheme.shapes.medium,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp).padding(bottom = 8.dp).testTag(STRIP_TAG),
    ) {
        Column(Modifier.clickable(onClick = onOpen).padding(horizontal = 12.dp, vertical = 10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    painterResource(R.drawable.ic_auto_awesome),
                    contentDescription = null,
                    modifier = Modifier.padding(end = 8.dp).size(18.dp),
                )
                Text(
                    stripHeadline(a),
                    style = MaterialTheme.typography.labelLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Icon(painterResource(R.drawable.ic_chevron_right), stringResource(R.string.analysis_strip_open))
            }
            if (a.runningEpisodeId != null) {
                a.title?.let {
                    Text(
                        it,
                        style = MaterialTheme.typography.bodySmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(start = 26.dp, top = 2.dp),
                    )
                }
                val shown by rememberSmoothProgress(a.overall)
                LinearProgressIndicator(
                    progress = { shown },
                    modifier = Modifier.fillMaxWidth().padding(start = 26.dp, top = 8.dp),
                    color = MaterialTheme.colorScheme.tertiary,
                    drawStopIndicator = {},
                )
            }
        }
    }
}

/** "Ad breaks · 13 % · 4 waiting", or "4 analyses waiting" when none runs. */
@Composable
private fun stripHeadline(a: AnalysisActivity): String {
    val waiting = a.waiting.takeIf { it > 0 }?.let { pluralStringResource(R.plurals.analysis_strip_waiting, it, it) }
    if (a.runningEpisodeId == null) return waiting.orEmpty()
    val stage = a.stage?.let { stringResource(stageLabel(it)) } ?: stringResource(R.string.analysis_state_starting)
    val now = stringResource(R.string.analysis_strip_running, stage, (a.overall * PERCENT).toInt())
    return listOfNotNull(now, waiting).joinToString(" · ")
}

/** Holds a value across recompositions without causing any. */
private class LastValue<T> {
    var value: T? = null
}

internal const val STRIP_TAG = "analysis_strip"
private val BADGE_ICON = 14.dp
private val BAR_WIDTH = 120.dp
private const val PERCENT = 100
