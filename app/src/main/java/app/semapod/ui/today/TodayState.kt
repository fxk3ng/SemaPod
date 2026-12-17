/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.ui.today

import app.semapod.sema.core.listening.PlannedChapter
import app.semapod.sema.core.listening.Recap
import app.semapod.sema.core.listening.Rhythm
import app.semapod.sema.core.listening.Saved
import app.semapod.sema.core.people.PersonNames
import app.semapod.sema.core.topics.Topic
import app.semapod.sema.data.people.NamedTalk
import app.semapod.sema.data.playback.ClipRow
import app.semapod.sema.data.playback.PersonPlace
import app.semapod.ui.clips.ClipStart

/** A chapter of the Today strip with its episode. */
data class TodayChapter(val chapter: PlannedChapter, val podcastTitle: String?, val imageUrl: String?)

/** Somebody heard in episodes the listener played. [page]: an episode with their page (S5-20), if any. */
data class HeardPerson(val name: String, val nameKey: String, val episodes: Int, val talkMs: Long, val page: Long?)

/** Everything on the dashboard (S4-08). Each part may be empty; its card then says what will be there. */
data class TodayState(
    val chapters: List<TodayChapter> = emptyList(),
    /** The listener's usual sitting; null until enough of them are known. */
    val usualMs: Long? = null,
    val people: List<HeardPerson> = emptyList(),
    val saved: Saved = Saved(),
    val rhythm: Rhythm = Rhythm(emptyList()),
    val recap: Recap? = null,
    /** The show heard most in the recap's week. */
    val topShow: String? = null,
    val clips: List<ClipRow> = emptyList(),
    /** S4-08c: what the library talks about, and where the last subject comes up again. */
    val topics: List<Topic> = emptyList(),
    val thread: Thread? = null,
    /** Show names for the chapters above, by episode. */
    val shows: Map<Long, String> = emptyMap(),
    val loaded: Boolean = false,
)

/** Where the cards lead. */
class TodayActions(
    val onPlayFrom: (episodeId: Long, positionMs: Long) -> Unit = { _, _ -> },
    val onOpenPerson: (episodeId: Long, nameKey: String) -> Unit = { _, _ -> },
    val onOpenClip: (ClipStart) -> Unit = {},
)

/** Who speaks in what the listener played: in most episodes first, then by talk time. */
object HeardPeople {
    private const val MAX = 6

    fun of(talk: List<NamedTalk>, pages: List<PersonPlace>): List<HeardPerson> {
        val page = pages.groupBy { it.nameKey }.mapValues { (_, at) -> at.first().episodeId }
        return talk
            // "Speaker 1" from a publisher's transcript is nobody.
            .filter { it.label.isNotBlank() && !it.label.trim().last().isDigit() }
            .groupBy { PersonNames.key(it.label) }
            .map { (key, of) ->
                HeardPerson(
                    of.first().label.trim(),
                    key,
                    of.map { it.episodeId }.distinct().size,
                    of.sumOf { it.talkMs },
                    page[key],
                )
            }
            .sortedWith(compareByDescending<HeardPerson> { it.episodes }.thenByDescending { it.talkMs })
            .take(MAX)
    }
}
