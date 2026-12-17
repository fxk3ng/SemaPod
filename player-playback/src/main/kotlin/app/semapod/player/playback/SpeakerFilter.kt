/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.player.playback

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Hear only one person of an episode (S3-04): [skips] are the stretches without them. [speakerIds] and [name] are
 * for the screens; [name] null: a speaker without a name.
 */
data class SpeakerFilter(
    val episodeId: Long,
    val speakerIds: Set<String>,
    val name: String?,
    val skips: List<SkipSegment>,
)

/**
 * The filter in force, until it is cleared or the app ends: a preference would surprise days later. It belongs to
 * one episode; others play in full. The service runs in the same process and follows it directly.
 */
@Singleton
class SpeakerFilterStore @Inject constructor() {
    private val state = MutableStateFlow<SpeakerFilter?>(null)
    val filter: StateFlow<SpeakerFilter?> = state.asStateFlow()

    fun set(filter: SpeakerFilter?) {
        state.value = filter
    }
}
