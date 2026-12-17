/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.ui.search

import androidx.compose.foundation.clickable
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.ListItem
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import app.semapod.R

/**
 * S3-04: search only what one person says. [people] are the speakers recognised in analysed episodes; [person] is
 * in force now, picked here or typed ("sourdough by Anna Berg").
 */
@Composable
internal fun SpokenByChip(people: List<String>, person: String?, onPick: (String?) -> Unit) {
    if (people.isEmpty()) return
    var open by rememberSaveable { mutableStateOf(false) }
    FilterChip(
        selected = person != null,
        onClick = { open = true },
        label = {
            Text(
                person?.let { stringResource(R.string.search_spoken_by_person, it) }
                    ?: stringResource(R.string.search_spoken_by),
            )
        },
        modifier = Modifier.testTag("spoken_by"),
    )
    if (!open) return
    val pick = { name: String? ->
        open = false
        onPick(name)
    }
    AlertDialog(
        onDismissRequest = { open = false },
        title = { Text(stringResource(R.string.search_spoken_by)) },
        text = {
            LazyColumn {
                item { ListItem({ Text(stringResource(R.string.search_anyone)) }, Modifier.clickable { pick(null) }) }
                items(people) { ListItem({ Text(it) }, Modifier.clickable { pick(it) }) }
            }
        },
        confirmButton = { TextButton({ open = false }) { Text(stringResource(R.string.action_cancel)) } },
    )
}
