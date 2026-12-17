/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.data.library

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

/** A subscribed podcast. Rows exist only for subscriptions (no accounts, no server-side catalogue: ADR-001). */
@Entity(tableName = "podcast", indices = [Index(value = ["feedUrl"], unique = true)])
data class PodcastEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val feedUrl: String,
    /** From the feed; before the first successful fetch, the OPML title (or null). */
    val title: String?,
    val author: String? = null,
    val description: String? = null,
    val imageUrl: String? = null,
    val link: String? = null,
    val language: String? = null,
    val podcastGuid: String? = null,
    val explicit: Boolean? = null,
    /** Folder path from an OPML import, " / "-joined; kept for export. */
    val opmlGroup: String? = null,
    val subscribedAtMs: Long,
    // HTTP validators for conditional GET (ADR-006)
    val etag: String? = null,
    val lastModified: String? = null,
    val bodyHash: String? = null,
    // Refresh state
    val lastAttemptMs: Long? = null,
    val lastSuccessMs: Long? = null,
    val lastError: String? = null,
    val consecutiveFailures: Int = 0,
    /** HTTP 410: the publisher ended the feed. Not refreshed any more. */
    val gone: Boolean = false,
    /** Download new episodes automatically (S1-05 rules). */
    @ColumnInfo(defaultValue = "0")
    val autoDownload: Boolean = false,
    /** Notify about new episodes (S1-17). */
    @ColumnInfo(defaultValue = "0")
    val notifyNew: Boolean = false,
    /** "Support the creator" (S3-02): play this show's host reads and sponsor chapters; inserted ads still skip. */
    @ColumnInfo(defaultValue = "0")
    val playHostReads: Boolean = false,
    /** "Clean up speech" (S3-06a, ADR-020): DeepFilterNet on this show's episodes while they play. */
    @ColumnInfo(defaultValue = "0")
    val enhanceSpeech: Boolean = false,
    /** S2-13: a finished download, or a downloaded episode starting to play, starts the analysis by itself. */
    @ColumnInfo(defaultValue = "1")
    val autoAnalyse: Boolean = true,
    /** S5-55: new episodes are downloaded only to be analysed; the file goes, the analysis stays. */
    @ColumnInfo(defaultValue = "0")
    val analyseOnly: Boolean = false,
    /**
     * The feed's categories (S1-22), one per line: each `itunes:category` followed by its subcategories, then the
     * plain `<category>` elements.
     */
    val categories: String? = null,
    /** `podcast:person` of the channel, as `PeopleJson` (S4-06a); null when the feed names nobody. */
    val personsJson: String? = null,
    /** S5-56: pages to support the podcast, as `SupportLinks` encodes them; null when the feed names none. */
    val supportJson: String? = null,
    /** S5-57: podcasts this one recommends (`podcast:podroll`), as `PublisherExtras` encodes them. */
    val recommendedJson: String? = null,
    /** S5-57: `podcast:license`: its name, and where to read it. */
    val license: String? = null,
    val licenseUrl: String? = null,
    /** S5-08: this show's playback speed; null = the speed set for everything else. */
    val speed: Float? = null,
    /** S5-08: seconds skipped at the start of each episode (an intro), and at the end (an outro). */
    @ColumnInfo(defaultValue = "0")
    val skipFirstS: Int = 0,
    @ColumnInfo(defaultValue = "0")
    val skipLastS: Int = 0,
)

@Entity(
    tableName = "episode",
    foreignKeys = [
        ForeignKey(
            entity = PodcastEntity::class,
            parentColumns = ["id"],
            childColumns = ["podcastId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index(value = ["podcastId", "stableId"], unique = true), Index(value = ["podcastId", "pubDateMs"])],
)
data class EpisodeEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val podcastId: Long,
    /** guid, else enclosure URL, else link, else title@date (player-feed `FeedEpisode.stableId`). */
    val stableId: String,
    val guid: String?,
    val title: String?,
    val summary: String?,
    val contentHtml: String?,
    val link: String?,
    val pubDateMs: Long?,
    val enclosureUrl: String?,
    val enclosureType: String?,
    val enclosureBytes: Long?,
    val durationS: Long?,
    val season: Int?,
    val episodeNumber: Int?,
    val episodeType: String?,
    val explicit: Boolean?,
    val imageUrl: String?,
    val chaptersUrl: String?,
    val chaptersType: String?,
    /** Podlove Simple Chapters from the item, stored as P2.0 chapters JSON (S1-07); null when the item has none. */
    val inlineChaptersJson: String? = null,
    /** `podcast:person` of the item, as `PeopleJson` (S4-06a). */
    val personsJson: String? = null,
    /** S5-57: `podcast:soundbite`, as `PublisherExtras` encodes them. */
    val highlightsJson: String? = null,
    /** S5-57: where listeners discuss the episode (`podcast:socialInteract`). */
    val commentsUrl: String? = null,
    /** When this episode first appeared in a refresh; drives "new episode" UI and auto-download rules (S1-05). */
    val firstSeenMs: Long,
)

/** Publisher transcripts (`podcast:transcript`), imported into the SEM in S1-07. */
@Entity(
    tableName = "episode_transcript",
    primaryKeys = ["episodeId", "url"],
    foreignKeys = [
        ForeignKey(
            entity = EpisodeEntity::class,
            parentColumns = ["id"],
            childColumns = ["episodeId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
)
data class EpisodeTranscriptEntity(
    val episodeId: Long,
    val url: String,
    val type: String?,
    val language: String?,
    val rel: String?,
)

/** Subscription list row with its episode count. */
data class PodcastWithCount(
    val id: Long,
    val feedUrl: String,
    val title: String?,
    val author: String?,
    val imageUrl: String?,
    val lastSuccessMs: Long?,
    val lastError: String?,
    val gone: Boolean,
    val episodeCount: Int,
    val newestEpisodeMs: Long?,
    /** As in [PodcastEntity.categories]. */
    val categories: String? = null,
)
