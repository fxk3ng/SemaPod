/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.ui.player

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import app.semapod.R

/**
 * S5-68: no speakers told apart in this episode. Speaker recognition is opt-in (S3-03a), so without it the sheet
 * would be only the A/B switch; it says why and offers the switch here.
 */
@Composable
internal fun NoVoices(recognising: Boolean, onRecognise: (Boolean) -> Unit) {
    Column(Modifier.padding(horizontal = 24.dp, vertical = 8.dp)) {
        Text(
            stringResource(if (recognising) R.string.voices_none_yet else R.string.voices_need_recognition),
            style = MaterialTheme.typography.bodyMedium,
        )
        if (!recognising) {
            Row(
                Modifier.fillMaxWidth().clickable(role = Role.Switch) { onRecognise(true) }.padding(vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(stringResource(R.string.settings_speakers), Modifier.weight(1f))
                Switch(checked = false, onCheckedChange = null)
            }
            Text(
                stringResource(R.string.settings_speakers_detail),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
