/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.feature.transcript

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

/** Everyone with their share of the talking; tapping one plays only their turns, tapping again plays everything. */
@Composable
internal fun SpeakerRail(data: TranscriptData, focus: SpeakerFocusControl, color: (String) -> Color?) {
    val shares = data.talkShares
    if (shares.size < 2) return
    LazyRow(
        contentPadding = PaddingValues(horizontal = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface).testTag("speaker_rail"),
    ) {
        item { Text(stringResource(R.string.speaker_only_hear), style = MaterialTheme.typography.labelLarge) }
        items(shares) { s ->
            val selected = focus.ids.isNotEmpty() && focus.ids == s.ids
            FilterChip(
                selected = selected,
                onClick = { focus.change(s.takeUnless { selected }) },
                leadingIcon = color(s.ids.first())?.let { { Box(Modifier.size(10.dp).background(it, CircleShape)) } },
                label = {
                    val name = speakerText(data, s.ids.first()).orEmpty()
                    Text(stringResource(R.string.speaker_share, name, (s.share * PERCENT).roundToInt()))
                },
                modifier = Modifier.testTag("speaker_chip_${s.ids.first()}"),
            )
        }
    }
}

private const val PERCENT = 100
