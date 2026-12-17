/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.core.pipeline

import app.semapod.sema.core.pipeline.StageId.ACOUSTIC
import app.semapod.sema.core.pipeline.StageId.ADS
import app.semapod.sema.core.pipeline.StageId.ALIGN
import app.semapod.sema.core.pipeline.StageId.ASR
import app.semapod.sema.core.pipeline.StageId.CAST
import app.semapod.sema.core.pipeline.StageId.CHAPTERS
import app.semapod.sema.core.pipeline.StageId.DECODE
import app.semapod.sema.core.pipeline.StageId.DIARIZE
import app.semapod.sema.core.pipeline.StageId.EMBED
import app.semapod.sema.core.pipeline.StageId.HEAD
import app.semapod.sema.core.pipeline.StageId.LANGID
import app.semapod.sema.core.pipeline.StageId.LOUDNESS
import app.semapod.sema.core.pipeline.StageId.MERGE
import app.semapod.sema.core.pipeline.StageId.NAMES
import app.semapod.sema.core.pipeline.StageId.PRINTS
import app.semapod.sema.core.pipeline.StageId.SOURCE
import app.semapod.sema.core.pipeline.StageId.SPOTS
import app.semapod.sema.core.pipeline.StageId.SUMMARIES
import app.semapod.sema.core.pipeline.StageId.SYNC
import app.semapod.sema.core.pipeline.StageId.VAD

/**
 * What every stage waits for (S5-42, ADR-027). Stages that don't wait for each other run side by side. Two kinds of
 * reasons stand behind an entry:
 * - the stage reads the other's output (then it is also in its input hash; [StageContext.upstreamHash] checks that);
 * - order of importance or of load, named here: HEAD before everything (pre-rolls play first), CAST after HEAD (both
 *   ask the language model) and the transcript (its opening names the presenters), the diarizer after the sound
 *   analysis (both want the big cores), NAMES before SUMMARIES (the model reads the speakers' names).
 */
internal object StageOrder {
    private val after: Map<StageId, Set<StageId>> = mapOf(
        SOURCE to emptySet(),
        DECODE to setOf(SOURCE),
        HEAD to setOf(SOURCE, DECODE),
        ACOUSTIC to setOf(SOURCE, DECODE),
        SPOTS to setOf(SOURCE, ACOUSTIC),
        VAD to setOf(DECODE),
        LANGID to setOf(VAD),
        SYNC to setOf(SOURCE, LANGID, HEAD),
        // ACOUSTIC and SPOTS only say where to listen first: it works on the head until they are done (S5-44).
        ASR to setOf(SOURCE, DECODE, VAD, LANGID, HEAD),
        ADS to setOf(SOURCE, HEAD, ACOUSTIC, SPOTS, SYNC, ASR),
        PRINTS to setOf(ADS),
        // S5-60: the opening's words say who presents the episode.
        CAST to setOf(HEAD, SOURCE, SYNC, ASR),
        ALIGN to setOf(SOURCE, LANGID, SYNC, ASR),
        DIARIZE to setOf(DECODE, VAD, HEAD, ACOUSTIC, SPOTS),
        MERGE to setOf(SOURCE, SYNC, ASR, ALIGN, DIARIZE),
        NAMES to setOf(CAST, DIARIZE, MERGE),
        LOUDNESS to setOf(SOURCE, SYNC, ASR, MERGE),
        EMBED to setOf(MERGE),
        CHAPTERS to setOf(MERGE, EMBED, ADS),
        SUMMARIES to setOf(MERGE, NAMES, CHAPTERS, ADS),
    )

    /** The stages that only wait until HEAD says it no longer needs the audio to itself ([StageContext.ready]). */
    private val afterReady: Map<StageId, Set<StageId>> = mapOf(ACOUSTIC to setOf(HEAD))

    private val all: Map<StageId, Set<StageId>> = buildMap {
        fun upstream(id: StageId): Set<StageId> = getOrPut(id) {
            val direct = checkNotNull(after[id]) { "$id has no place in StageOrder" }
            direct + direct.flatMap(::upstream)
        }
        StageId.entries.forEach(::upstream)
    }

    /**
     * S5-55: the stages that listen to the episode. Once they are done the audio can go: what is left asks the
     * language model about text. PRINTS would listen too, but only for other episodes' sake.
     */
    val LISTENING: Set<StageId> = setOf(DECODE, HEAD, ACOUSTIC, SPOTS, VAD, LANGID, SYNC, ASR, ALIGN, DIARIZE, LOUDNESS)

    /** Every stage that must have its output stored before [id] starts, also through stages that aren't wired. */
    fun upstream(id: StageId): Set<StageId> = all.getValue(id)

    fun ready(id: StageId): Set<StageId> = afterReady[id].orEmpty()
}
