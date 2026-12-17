/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.data.people

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import app.semapod.sema.data.library.EpisodeEntity
import kotlinx.coroutines.flow.Flow

/** A Wikidata human with its Wikipedia lead, cached for [PeopleDao.FRESH_MS] (S4-06a). */
@Entity(tableName = "wiki_person")
data class WikiPersonEntity(
    @PrimaryKey val qid: String,
    val label: String,
    val description: String?,
    /** Wikipedia's lead paragraph in [lang]; null without an article in the listener's language or English. */
    val extract: String?,
    val imageUrl: String?,
    val pageUrl: String?,
    val lang: String?,
    val fetchedAtMs: Long,
)

/** S5-20: what the sources say about a Wikidata human (`PersonProfile` JSON), cached like [WikiPersonEntity]. */
@Entity(tableName = "person_profile")
data class PersonProfileEntity(@PrimaryKey val qid: String, val json: String, val fetchedAtMs: Long)

/** S5-19: a name's shows on Podcast Index (`ShowAppearances` JSON), by `PersonNames.key`. */
@Entity(tableName = "person_podcasts")
data class PersonPodcastsEntity(@PrimaryKey val nameKey: String, val json: String, val fetchedAtMs: Long)

/** Someone in an episode, and which Wikidata human they are, if any (S4-06a). */
@Entity(
    tableName = "episode_person",
    primaryKeys = ["episodeId", "nameKey"],
    foreignKeys = [
        ForeignKey(
            entity = EpisodeEntity::class,
            parentColumns = ["id"],
            childColumns = ["episodeId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index("qid")],
)
data class EpisodePersonEntity(
    val episodeId: Long,
    /** `PersonNames.key(name)`: accents and case folded. */
    val nameKey: String,
    val name: String,
    /** `PersonRole` name: HOST or GUEST. */
    val role: String,
    /** `PersonSource` name. */
    val source: String,
    /** Feed image and link (`podcast:person img/href`), shown without a Wikidata match. */
    val imageUrl: String?,
    val href: String?,
    val qid: String?,
    /** [Status] name. */
    val status: String,
    /** Ambiguous: the choices, JSON `[{"qid","label","description"}]`. */
    val optionsJson: String?,
    val resolvedAtMs: Long,
) {
    enum class Status {
        /** Matched by the rules. */
        ACCEPTED,

        /** Several fit, or one without evidence: the listener picks. */
        AMBIGUOUS,

        /** No human of that name on Wikidata. */
        NOT_FOUND,

        /** The listener picked [qid]. */
        CHOSEN,

        /** The listener said: none of these. */
        REJECTED,

        /** Not looked up yet, or the lookup failed (offline); tried again next time. */
        FAILED,
    }
}

/** An episode's person with the cached wiki facts, for the episode page. */
data class EpisodePersonRow(
    val episodeId: Long,
    val nameKey: String,
    val name: String,
    val role: String,
    val source: String,
    val imageUrl: String?,
    val href: String?,
    val qid: String?,
    val status: String,
    val optionsJson: String?,
    val resolvedAtMs: Long,
    val label: String?,
    val description: String?,
    val extract: String?,
    val wikiImageUrl: String?,
    val pageUrl: String?,
)

/** Another episode in the library with the same person. */
data class PersonAppearance(val episodeId: Long, val title: String?, val podcastTitle: String?, val pubDateMs: Long?)

/** S4-07: a named speaker's talk time in an episode. */
data class NamedTalk(val episodeId: Long, val label: String, val talkMs: Long)

@Suppress("TooManyFunctions") // one query each: the episode's people, their wiki facts, profiles and shows
@Dao
interface PeopleDao {
    @Query(
        """
        SELECT ep.*, w.label, w.description, w.extract, w.imageUrl AS wikiImageUrl, w.pageUrl
        FROM episode_person ep LEFT JOIN wiki_person w ON w.qid = ep.qid
        WHERE ep.episodeId = :episodeId
        ORDER BY CASE ep.role WHEN 'HOST' THEN 0 ELSE 1 END, ep.rowid
        """,
    )
    fun observe(episodeId: Long): Flow<List<EpisodePersonRow>>

    @Query("SELECT * FROM episode_person WHERE episodeId = :episodeId")
    suspend fun people(episodeId: Long): List<EpisodePersonEntity>

    /** S5-58: episodes whose page was opened and left before everybody was looked up, the latest first. */
    @Query(
        """
        SELECT episodeId FROM episode_person WHERE status = 'FAILED'
        GROUP BY episodeId ORDER BY MAX(resolvedAtMs) DESC LIMIT :limit
        """,
    )
    suspend fun unfinished(limit: Int): List<Long>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(person: EpisodePersonEntity)

    /** S5-53: people shown before anything about them is looked up; those already there stay as they are. */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertNew(people: List<EpisodePersonEntity>)

    /** S3-03b: someone the episode's cast check says isn't in it. */
    @Query("DELETE FROM episode_person WHERE episodeId = :episodeId AND nameKey = :nameKey")
    suspend fun delete(episodeId: Long, nameKey: String)

    @Query("SELECT * FROM wiki_person WHERE qid = :qid")
    suspend fun wiki(qid: String): WikiPersonEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertWiki(person: WikiPersonEntity)

    /** A known name's earlier decision, from another episode: a listener's pick holds across episodes. */
    @Query(
        """
        SELECT * FROM episode_person WHERE nameKey = :nameKey AND status IN ('CHOSEN', 'REJECTED')
        ORDER BY resolvedAtMs DESC LIMIT 1
        """,
    )
    suspend fun decided(nameKey: String): EpisodePersonEntity?

    /** S5-53: a name the rules matched in another episode of the same show: there it is the same person. */
    @Query(
        """
        SELECT ep.qid FROM episode_person ep JOIN episode e ON e.id = ep.episodeId
        WHERE ep.nameKey = :nameKey AND ep.status = 'ACCEPTED' AND ep.qid IS NOT NULL
            AND e.podcastId = (SELECT podcastId FROM episode WHERE id = :episodeId)
        ORDER BY ep.resolvedAtMs DESC LIMIT 1
        """,
    )
    suspend fun matchedInShow(nameKey: String, episodeId: Long): String?

    /** Other episodes with the Wikidata human [qid], or with the same name where nobody says it is someone else. */
    @Query(
        """
        SELECT DISTINCT e.id AS episodeId, e.title, p.title AS podcastTitle, e.pubDateMs
        FROM episode_person ep JOIN episode e ON e.id = ep.episodeId JOIN podcast p ON p.id = e.podcastId
        WHERE ep.episodeId != :exceptEpisodeId AND (
            (ep.qid = :qid AND ep.status IN ('ACCEPTED', 'CHOSEN'))
            OR (ep.nameKey = :nameKey AND (ep.qid IS NULL OR ep.qid = :qid))
        )
        ORDER BY e.pubDateMs DESC LIMIT :limit
        """,
    )
    fun observeAppearances(
        qid: String?,
        nameKey: String,
        exceptEpisodeId: Long,
        limit: Int = 20,
    ): Flow<List<PersonAppearance>>

    /** S4-07: how long each named speaker talks in each episode; names are compared by `PersonNames.key`. */
    @Query("SELECT episodeId, label, talkTimeMs AS talkMs FROM sem_speaker WHERE label IS NOT NULL AND talkTimeMs > 0")
    fun observeTalk(): Flow<List<NamedTalk>>

    /** S5-20: one person of an episode, for the person page. */
    @Query(
        """
        SELECT ep.*, w.label, w.description, w.extract, w.imageUrl AS wikiImageUrl, w.pageUrl
        FROM episode_person ep LEFT JOIN wiki_person w ON w.qid = ep.qid
        WHERE ep.episodeId = :episodeId AND ep.nameKey = :nameKey
        """,
    )
    fun observePerson(episodeId: Long, nameKey: String): Flow<EpisodePersonRow?>

    @Query("SELECT * FROM person_profile WHERE qid = :qid")
    suspend fun profile(qid: String): PersonProfileEntity?

    @Query("SELECT * FROM person_profile WHERE qid = :qid")
    fun observeProfile(qid: String): Flow<PersonProfileEntity?>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertProfile(profile: PersonProfileEntity)

    @Query("SELECT * FROM person_podcasts WHERE nameKey = :nameKey")
    suspend fun podcasts(nameKey: String): PersonPodcastsEntity?

    @Query("SELECT * FROM person_podcasts WHERE nameKey = :nameKey")
    fun observePodcasts(nameKey: String): Flow<PersonPodcastsEntity?>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertPodcasts(podcasts: PersonPodcastsEntity)

    companion object {
        /** Wiki facts change slowly; a month keeps requests rare. */
        const val FRESH_MS = 30L * 24 * 60 * 60 * 1000
    }
}
