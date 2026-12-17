/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.ui.today

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.semapod.ai.api.CapabilityRouter
import app.semapod.ai.api.LanguageTag
import app.semapod.sema.core.ask.LibraryAnswer
import app.semapod.sema.core.ask.LibraryQuestions
import app.semapod.sema.core.llm.LlmRunner
import app.semapod.sema.data.SemaPodDatabase
import app.semapod.sema.data.llm.RoomLlmCache
import app.semapod.sema.data.search.RoomSearchIndex
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.util.Locale
import javax.inject.Inject

/** The question asked last and what came of it. */
data class AskState(
    val question: String = "",
    val running: Boolean = false,
    val answer: LibraryAnswer? = null,
    /** Show names of the passages, by episode. */
    val shows: Map<Long, String> = emptyMap(),
)

/** "Ask your library" (S4-08d). The question stays on the phone, like the transcripts it is asked of. */
@HiltViewModel
class AskViewModel @Inject constructor(private val db: SemaPodDatabase, router: CapabilityRouter) : ViewModel() {
    private val questions = LibraryQuestions(
        RoomSearchIndex(db),
        { id, from, to -> db.dashboardDao().spoken(id, from, to).joinToString(" ") },
        LlmRunner(router, RoomLlmCache(db.llmCacheDao(), System::currentTimeMillis)),
    )
    private val current = MutableStateFlow(AskState())
    val state: StateFlow<AskState> = current.asStateFlow()
    private var job: Job? = null

    /** A new question replaces one still being answered; an empty one clears the card. */
    fun ask(question: String) {
        job?.cancel()
        if (question.isBlank()) {
            current.value = AskState()
            return
        }
        current.value = AskState(question, running = true)
        job = viewModelScope.launch(Dispatchers.Default) {
            val answer = questions.ask(question, LanguageTag.of(Locale.getDefault().toLanguageTag()))
            val ids = (answer.sources + answer.others).map { it.episodeId }.distinct()
            val shows = db.dashboardDao().shows(ids).mapNotNull { s -> s.podcastTitle?.let { s.episodeId to it } }
            current.value = AskState(question, answer = answer, shows = shows.toMap())
        }
    }
}
