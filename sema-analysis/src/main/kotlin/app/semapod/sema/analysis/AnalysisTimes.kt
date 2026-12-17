/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.analysis

import android.util.Log
import app.semapod.sema.core.pipeline.AnalysisDuration
import app.semapod.sema.core.pipeline.StageId
import app.semapod.sema.core.pipeline.StageTime
import app.semapod.sema.core.pipeline.StageTimes
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONException
import org.json.JSONObject
import java.io.File

/**
 * How long each stage of each analysis took (S5-41): one JSON line per stage run in [file], for the analysis page and
 * for judging changes to the pipeline. It stays on the phone, outside the backup. The newest [KEEP] lines are kept.
 */
class AnalysisTimes(private val file: File) : StageTimes {
    private val lock = Mutex()
    private val version = MutableStateFlow(0)

    /** Changes with every line written. */
    val changes: StateFlow<Int> = version.asStateFlow()

    override suspend fun add(episodeId: Long, time: StageTime) {
        Log.i(TAG, "$episodeId ${time.stage.key} ${time.result} ${time.durationMs} ms ${time.parts}")
        lock.withLock {
            withContext(Dispatchers.IO) {
                file.parentFile?.mkdirs()
                file.appendText(encode(episodeId, time) + "\n")
                if (file.length() >
                    TRIM_BYTES
                ) {
                    file.writeText(file.readLines().takeLast(KEEP).joinToString("\n") + "\n")
                }
            }
        }
        version.value++
    }

    /** Every analysed episode's duration, by its id. */
    suspend fun durations(): Map<Long, AnalysisDuration> = lock.withLock {
        withContext(Dispatchers.IO) { if (file.isFile) file.readLines() else emptyList() }
    }.mapNotNull(::decode).groupBy({ it.first }, { it.second })
        .mapNotNull { (id, times) -> AnalysisDuration.of(times)?.let { id to it } }.toMap()

    internal companion object {
        const val TAG = "AnalysisTimes"
        const val KEEP = 2_000
        const val TRIM_BYTES = 600_000L

        fun encode(episodeId: Long, t: StageTime): String = JSONObject()
            .put("episode", episodeId).put("stage", t.stage.key)
            .put("from", t.startedMs).put("to", t.endedMs).put("result", t.result.name)
            .put("parts", JSONObject(t.parts)).toString()

        /** Null for a line cut by a kill, or of a stage that is gone. */
        @Suppress("SwallowedException")
        fun decode(line: String): Pair<Long, StageTime>? = try {
            val o = JSONObject(line)
            val parts = o.getJSONObject("parts")
            val stage = StageId.entries.firstOrNull { it.key == o.getString("stage") }
            val result = StageTime.Result.entries.firstOrNull { it.name == o.getString("result") }
            if (stage == null || result == null) {
                null
            } else {
                o.getLong("episode") to StageTime(
                    stage,
                    o.getLong("from"),
                    o.getLong("to"),
                    result,
                    parts.keys().asSequence().associateWith(parts::getLong),
                )
            }
        } catch (e: JSONException) {
            null
        }
    }
}
