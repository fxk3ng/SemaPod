/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.ui.clips

import android.content.Context
import android.content.Intent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.semapod.R
import app.semapod.feature.clips.KeptClip
import app.semapod.notify.DeepLink
import app.semapod.sema.data.SemaPodDatabase
import app.semapod.sema.data.playback.ClipRow
import app.semapod.ui.common.Artwork
import app.semapod.ui.library.LIST_END
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

/** S4-05: the clips the listener kept. */
@HiltViewModel
class ClipsViewModel @Inject constructor(db: SemaPodDatabase) : ViewModel() {
    private val dao = db.clipDao()

    val clips: StateFlow<List<ClipRow>?> =
        dao.observeAll().stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_MS), null)

    fun delete(id: Long) {
        viewModelScope.launch { dao.delete(id) }
    }

    private companion object {
        const val STOP_MS = 5_000L
    }
}

/** What a kept clip's row can do. */
data class ClipsActions(
    val open: (ClipRow) -> Unit = {},
    val listen: (ClipRow) -> Unit = {},
    val shareText: (ClipRow) -> Unit = {},
    val shareLink: (ClipRow) -> Unit = {},
    val delete: (ClipRow) -> Unit = {},
)

@Composable
fun ClipsRoute(
    onOpen: (ClipStart) -> Unit,
    onListen: (episodeId: Long, positionMs: Long) -> Unit,
    modifier: Modifier = Modifier,
    viewModel: ClipsViewModel = hiltViewModel(),
) {
    val clips by viewModel.clips.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val actions = ClipsActions(
        open = { onOpen(ClipStart(it.clip.episodeId, it.clip.startMs, it.clip.endMs, keptId = it.clip.id)) },
        listen = { onListen(it.clip.episodeId, it.clip.startMs) },
        shareText = { context.shareText(it.caption()) },
        shareLink = { row -> row.guid?.let { context.shareText(DeepLink.uri(it, row.clip.startMs).toString()) } },
        delete = { viewModel.delete(it.clip.id) },
    )
    ClipsScreen(clips ?: return, actions, modifier)
}

@Composable
fun ClipsScreen(clips: List<ClipRow>, actions: ClipsActions, modifier: Modifier = Modifier) {
    var query by rememberSaveable { mutableStateOf("") }
    var deleting by remember { mutableStateOf<ClipRow?>(null) }
    val shown = remember(clips, query) { clips.matching(query) }
    Column(modifier.fillMaxSize()) {
        if (clips.isNotEmpty()) {
            OutlinedTextField(
                query,
                { query = it },
                placeholder = { Text(stringResource(R.string.clips_search)) },
                leadingIcon = { Icon(painterResource(R.drawable.ic_search), contentDescription = null) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
            )
        }
        if (shown.isEmpty()) {
            Text(
                stringResource(if (clips.isEmpty()) R.string.clips_empty else R.string.clips_none_found),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(16.dp),
            )
        }
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = LIST_END)) {
            items(shown, key = { it.clip.id }) { row -> ClipItem(row, actions, onDelete = { deleting = row }) }
        }
    }
    deleting?.let { row ->
        DeleteDialog(row.clip.title, onDismiss = { deleting = null }) {
            actions.delete(row)
            deleting = null
        }
    }
}

@Composable
private fun ClipItem(row: ClipRow, actions: ClipsActions, onDelete: () -> Unit) {
    val tags = KeptClip.tags(row.clip.tags)
    ListItem(
        content = { Text(row.clip.title, maxLines = 2, overflow = TextOverflow.Ellipsis) },
        supportingContent = {
            Column {
                Text(
                    listOfNotNull(row.episodeTitle, row.podcastTitle).joinToString(" · "),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(row.times())
                if (tags.isNotEmpty()) {
                    Text(tags.joinToString(" ") { "#$it" }, color = MaterialTheme.colorScheme.primary)
                }
                if (row.clip.note.isNotBlank()) {
                    Text(row.clip.note, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
        },
        leadingContent = { Artwork(row.imageUrl, ART) },
        trailingContent = { ClipMenu(row, actions, onDelete) },
        modifier = Modifier.clickable(
            onClickLabel = stringResource(R.string.clips_edit),
            onClick = { actions.open(row) },
        ),
    )
}

@Composable
private fun ClipMenu(row: ClipRow, actions: ClipsActions, onDelete: () -> Unit) {
    var open by remember { mutableStateOf(false) }
    val items = listOfNotNull(
        R.string.clips_edit to { actions.open(row) },
        R.string.clips_listen to { actions.listen(row) },
        R.string.clips_share_text to { actions.shareText(row) },
        (R.string.clips_share_link to { actions.shareLink(row) }).takeIf { row.guid != null },
        R.string.clips_delete to onDelete,
    )
    Box {
        IconButton(onClick = { open = true }) {
            Icon(painterResource(R.drawable.ic_more_vert), stringResource(R.string.episode_more))
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            items.forEach { (label, act) ->
                DropdownMenuItem(
                    text = { Text(stringResource(label)) },
                    onClick = {
                        open = false
                        act()
                    },
                )
            }
        }
    }
}

@Composable
private fun DeleteDialog(title: String, onDismiss: () -> Unit, onDelete: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.clips_delete)) },
        text = { Text(stringResource(R.string.clips_delete_confirm, title)) },
        confirmButton = { TextButton(onClick = onDelete) { Text(stringResource(R.string.clips_delete)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
}

/** Hands [text] to Android's share sheet; it goes only where the listener sends it (rule 1). */
private fun Context.shareText(text: String) {
    val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
    startActivity(Intent.createChooser(send, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
}

private val ART = 56.dp
