/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.ui.today

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import app.semapod.R
import app.semapod.sema.core.ask.LibraryAnswer
import app.semapod.sema.core.ask.Passage
import app.semapod.sema.core.topics.ChapterRef

/** S4-08d: a question, the answer from the listener's own episodes, and the passages it comes from. */
@Composable
internal fun AskCard(state: AskState, onAsk: (String) -> Unit, actions: TodayActions) {
    TodayCard(stringResource(R.string.today_ask)) {
        var text by rememberSaveable { mutableStateOf(state.question) }
        OutlinedTextField(
            text,
            { text = it },
            placeholder = { Text(stringResource(R.string.today_ask_hint)) },
            trailingIcon = {
                IconButton(onClick = { onAsk(text) }, enabled = text.isNotBlank() && !state.running) {
                    Icon(painterResource(R.drawable.ic_search), stringResource(R.string.today_ask_send))
                }
            },
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { onAsk(text) }),
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        if (state.running) LinearProgressIndicator(Modifier.fillMaxWidth())
        state.answer?.let { Answer(it, state.shows, actions) }
    }
}

@Composable
private fun Answer(answer: LibraryAnswer, shows: Map<Long, String>, actions: TodayActions) {
    val text = answer.text
    when {
        !text.isNullOrEmpty() -> {
            Text(
                text,
                style = MaterialTheme.typography.bodyLarge,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            )
            Muted(stringResource(R.string.today_ask_made))
            Passages(answer.sources, shows, actions)
            if (answer.others.isNotEmpty()) Muted(stringResource(R.string.today_ask_others))
        }

        answer.others.isEmpty() -> Muted(stringResource(R.string.today_ask_nothing))

        text == null -> Muted(stringResource(R.string.today_ask_no_model))

        else -> Muted(stringResource(R.string.today_ask_no_answer))
    }
    Passages(answer.others, shows, actions)
}

@Composable
private fun Passages(passages: List<Passage>, shows: Map<Long, String>, actions: TodayActions) = passages.forEach {
    val title = it.chapterTitle ?: it.text.take(TITLE_CHARS) + "…"
    ChapterLine(ChapterRef(it.episodeId, title, it.startMs), shows[it.episodeId], actions)
}

private const val TITLE_CHARS = 60
