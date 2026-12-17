/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.ui.settings

import android.text.format.Formatter
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.semapod.R
import app.semapod.ai.api.LanguageTag
import app.semapod.ai.api.ModelState
import java.util.Locale

@Composable
fun ModelsRoute(modifier: Modifier = Modifier, viewModel: ModelsViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { viewModel.refresh() }
    ModelsSection(state, viewModel::fetch, viewModel::clearStreams, modifier, viewModel::lookForOthers)
}

/** S4-10: the models on this phone with their state, and what takes up space. */
@Composable
internal fun ModelsSection(
    state: ModelsState,
    onFetch: (LanguageTag?) -> Unit,
    onClearStreams: () -> Unit,
    modifier: Modifier = Modifier,
    onLookForOthers: () -> Unit = {},
) {
    Column(modifier) {
        SectionHeader(stringResource(R.string.models_system))
        Note(stringResource(R.string.models_system_note))
        state.models.forEach { Model(it, onFetch) }
        // Without the permission the phone tells nothing about its languages.
        if (state.models.none {
                it.state == ModelState.NEEDS_PERMISSION
            }
        ) {
            OtherLanguages(state, onFetch, onLookForOthers)
        }
        SectionHeader(stringResource(R.string.models_app))
        Note(stringResource(R.string.models_app_note))
        state.storage?.let { Storage(it, onClearStreams) }
    }
}

/** S5-46: every other language this phone's recogniser knows, asked for only on request. */
@Composable
private fun OtherLanguages(state: ModelsState, onFetch: (LanguageTag?) -> Unit, onLook: () -> Unit) {
    val others = state.others
    Column {
        if (others == null) {
            ListItem(
                content = { Text(stringResource(R.string.models_more)) },
                supportingContent = { Text(stringResource(R.string.models_more_note)) },
                modifier = Modifier.clickable(onClick = onLook),
            )
        } else {
            SectionHeader(stringResource(R.string.models_more))
            if (state.looking) {
                Note(stringResource(R.string.models_more_looking))
                LinearProgressIndicator(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp))
            } else if (others.isEmpty()) {
                Note(stringResource(R.string.models_more_none))
            }
            others.map { it to it.language?.displayName().orEmpty() }.sortedBy { (_, name) -> name }
                .forEach { (row, _) -> Model(row, onFetch) }
        }
    }
}

@Composable
internal fun Model(row: ModelRow, onFetch: (LanguageTag?) -> Unit) {
    val context = LocalContext.current
    val progress = row.progress
    ListItem(
        content = {
            Text(
                row.language?.let { stringResource(R.string.models_speech, it.displayName()) }
                    ?: stringResource(R.string.models_text),
            )
        },
        supportingContent = {
            Column {
                Text(
                    when {
                        progress != null -> progress.totalBytes?.let {
                            stringResource(
                                R.string.models_loading_of,
                                Formatter.formatShortFileSize(context, progress.doneBytes),
                                Formatter.formatShortFileSize(context, it),
                            )
                        } ?: stringResource(R.string.models_loading)

                        row.failed -> stringResource(R.string.models_failed)

                        else -> stringResource(row.state.label())
                    },
                )
                if (progress != null) {
                    val total = progress.totalBytes
                    val bar = Modifier.fillMaxWidth().padding(top = 6.dp)
                    if (total == null) {
                        LinearProgressIndicator(bar)
                    } else {
                        LinearProgressIndicator({ progress.doneBytes.toFloat() / total }, bar)
                    }
                }
            }
        },
        trailingContent = {
            if (row.state == ModelState.DOWNLOADABLE && progress == null) {
                TextButton(onClick = { onFetch(row.language) }) { Text(stringResource(R.string.models_download)) }
            }
        },
    )
}

@Composable
private fun Storage(use: StorageUse, onClearStreams: () -> Unit) {
    val context = LocalContext.current
    val size = { bytes: Long -> Formatter.formatShortFileSize(context, bytes) }
    SectionHeader(stringResource(R.string.models_storage, size(use.total)))
    Amount(R.string.models_storage_audio, size(use.audio))
    ListItem(
        content = { Text(stringResource(R.string.models_storage_streams)) },
        supportingContent = { Text(stringResource(R.string.models_storage_streams_note, size(use.streams))) },
        trailingContent = {
            if (use.streams > 0) {
                TextButton(onClick = onClearStreams) { Text(stringResource(R.string.models_storage_clear)) }
            }
        },
    )
    Amount(R.string.models_storage_library, size(use.library))
    Amount(R.string.models_storage_app, size(use.app))
}

@Composable
private fun Amount(title: Int, size: String) =
    ListItem(content = { Text(stringResource(title)) }, supportingContent = { Text(size) })

@Composable
private fun Note(text: String) = Text(
    text,
    style = MaterialTheme.typography.bodyMedium,
    color = MaterialTheme.colorScheme.onSurfaceVariant,
    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
)

@Composable
private fun LanguageTag.displayName(): String {
    val locale = LocalConfiguration.current.locales[0]
    return Locale.forLanguageTag(value).getDisplayLanguage(locale).replaceFirstChar { it.titlecase(locale) }
}

private fun ModelState.label() = when (this) {
    ModelState.READY -> R.string.models_ready
    ModelState.DOWNLOADABLE -> R.string.models_downloadable
    ModelState.DOWNLOADING -> R.string.models_loading
    ModelState.UNAVAILABLE -> R.string.models_unavailable
    ModelState.NEEDS_PERMISSION -> R.string.models_permission
}
