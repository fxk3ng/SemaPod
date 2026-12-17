/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.ui.library

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.lerp
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.semapod.R
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import kotlin.math.roundToInt

// S5-15: the Journal's masthead, which shrinks into a bar while the stories scroll.

/** How far the masthead shrinks: the dateline block, and the title row's height from display to title size. */
@Composable
internal fun rememberMastheadCollapse(): Collapse {
    val offset = rememberSaveable { mutableFloatStateOf(0f) }
    val type = MaterialTheme.typography
    val density = LocalDensity.current
    val range = with(density) {
        val row = MIN_ROW.toPx()
        val titleRows = maxOf(row, type.displaySmall.lineHeight.toPx()) - maxOf(row, type.titleLarge.lineHeight.toPx())
        DATELINE_RULE.toPx() + type.labelLarge.lineHeight.toPx() + titleRows
    }
    return remember(offset, range) { Collapse(offset, range) }
}

/**
 * Title, rule, dateline and period. With [shrunk] at 1 only the title (at title size, beside [actions]) and the
 * period remain; between 0 and 1 the dateline folds away and the title shrinks in step with the scroll.
 */
@Composable
internal fun Masthead(
    count: Int,
    period: JournalPeriod,
    onPeriod: (JournalPeriod) -> Unit,
    shrunk: () -> Float,
    actions: @Composable () -> Unit,
) {
    val fraction = shrunk() // read here: only the masthead follows the scroll
    val locale = LocalConfiguration.current.locales[0]
    val today = remember(locale) {
        LocalDate.now().format(DateTimeFormatter.ofLocalizedDate(FormatStyle.FULL).withLocale(locale))
    }
    val type = MaterialTheme.typography
    Column(
        Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface)
            .padding(start = 16.dp, end = 4.dp, bottom = 8.dp),
    ) {
        Row(Modifier.heightIn(min = MIN_ROW), verticalAlignment = Alignment.CenterVertically) {
            Text(
                stringResource(R.string.journal_title),
                style = lerp(type.displaySmall.merge(HEADLINE), type.titleLarge.merge(HEADLINE), fraction),
                maxLines = 1,
                modifier = Modifier.weight(1f),
            )
            actions()
        }
        Column(Modifier.padding(end = 12.dp).folded(fraction)) {
            HorizontalDivider(
                Modifier.padding(vertical = 6.dp),
                thickness = 2.dp,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                pluralStringResource(R.plurals.journal_dateline, count, today, count),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(top = 8.dp, end = 12.dp)) {
            JournalPeriod.entries.forEachIndexed { i, p ->
                SegmentedButton(
                    selected = p == period,
                    onClick = { onPeriod(p) },
                    shape = SegmentedButtonDefaults.itemShape(i, JournalPeriod.entries.size),
                ) { Text(stringResource(PERIOD_LABELS.getValue(p))) }
            }
        }
    }
}

/** Takes (1 - [fraction]) of its height, fading and clipped, so a block folds away from the bottom up. */
private fun Modifier.folded(fraction: Float): Modifier = clipToBounds().alpha(1f - fraction).layout { m, c ->
    val p = m.measure(c)
    val h = (p.height * (1f - fraction)).roundToInt()
    layout(p.width, h) { p.place(0, 0) }
}

/** The title row: as tall as the action buttons at least. */
private val MIN_ROW = 48.dp

/** The rule under the title with its padding. */
private val DATELINE_RULE = 14.dp
