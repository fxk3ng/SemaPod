/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.ui.people

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import app.semapod.R
import app.semapod.sema.core.people.WikiHuman

/** S4-07: says who someone really is: a name to look up, or a Wikidata id or address. */
@Composable
internal fun PersonSearchDialog(
    name: String,
    search: PersonSearch,
    onFind: (String) -> Unit,
    onPick: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var text by rememberSaveable { mutableStateOf(name) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.person_someone_else)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    text,
                    { text = it },
                    label = { Text(stringResource(R.string.person_search_label)) },
                    supportingText = { Text(stringResource(R.string.person_search_hint)) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { onFind(text) }),
                    modifier = Modifier.fillMaxWidth(),
                )
                Results(search, onPick)
            }
        },
        confirmButton = {
            TextButton(onClick = { onFind(text) }, enabled = text.isNotBlank() && search != PersonSearch.Running) {
                Text(stringResource(R.string.nav_search))
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
}

@Composable
private fun Results(search: PersonSearch, onPick: (String) -> Unit) = when (search) {
    PersonSearch.Idle -> Unit

    PersonSearch.Running -> LinearProgressIndicator(Modifier.fillMaxWidth())

    PersonSearch.Failed -> Text(stringResource(R.string.person_search_failed))

    is PersonSearch.Found -> if (search.people.isEmpty()) {
        Text(stringResource(R.string.person_search_none))
    } else {
        Column(Modifier.heightIn(max = RESULTS).verticalScroll(rememberScrollState())) {
            search.people.forEach { Found(it, onPick) }
        }
    }
}

@Composable
private fun Found(person: WikiHuman, onPick: (String) -> Unit) {
    Column(Modifier.fillMaxWidth().clickable { onPick(person.qid) }.padding(vertical = 8.dp)) {
        Text(person.label, style = MaterialTheme.typography.bodyLarge)
        person.description?.let {
            Text(
                it,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

private val RESULTS = 280.dp
