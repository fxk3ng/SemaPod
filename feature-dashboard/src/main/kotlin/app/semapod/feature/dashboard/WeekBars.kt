/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.feature.dashboard

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.dp

/** A bar per day, from a common baseline. A tap picks a day; [description] says it in words. */
@Composable
fun WeekBars(
    values: List<Long>,
    labels: List<String>,
    description: String,
    picked: Int?,
    onPick: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val max = values.maxOrNull()?.coerceAtLeast(1) ?: 1
    Column(modifier.clearAndSetSemantics { contentDescription = description }) {
        Row(Modifier.fillMaxWidth().height(HEIGHT)) {
            values.forEachIndexed { i, ms ->
                Box(
                    Modifier.weight(1f).fillMaxHeight().clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                    ) { onPick(i) },
                    contentAlignment = Alignment.BottomCenter,
                ) {
                    val strong = picked == null || picked == i
                    val colour = MaterialTheme.colorScheme.primary.copy(alpha = if (strong) 1f else FADED)
                    if (ms > 0) {
                        Box(
                            Modifier.width(BAR).fillMaxHeight((ms.toFloat() / max).coerceAtLeast(LEAST)).clip(TOP)
                                .background(colour),
                        )
                    }
                }
            }
        }
        HorizontalDivider()
        Row(Modifier.fillMaxWidth().padding(top = 4.dp), Arrangement.SpaceEvenly) {
            labels.forEach {
                Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                    Text(
                        it,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

private const val FADED = 0.4f
private const val LEAST = 0.02f
private val HEIGHT = 96.dp
private val BAR = 22.dp
private val TOP = RoundedCornerShape(topStart = 4.dp, topEnd = 4.dp)
