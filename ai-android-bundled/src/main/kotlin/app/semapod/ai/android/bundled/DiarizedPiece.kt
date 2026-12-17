/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.ai.android.bundled

import app.semapod.ai.api.TimeRange
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException

/** One piece of an episode, diarized on its own (S5-42): its speakers and their turns at their place in the episode. */
class DiarizedPiece(val speakers: List<Speaker>) {
    class Speaker(val label: Int, val speechMs: Long, val voice: FloatArray, val turns: List<TimeRange>)

    fun encode(): ByteArray = ByteArrayOutputStream().also { bytes ->
        DataOutputStream(bytes).use { out ->
            out.writeInt(speakers.size)
            speakers.forEach { s ->
                out.writeInt(s.label)
                out.writeLong(s.speechMs)
                out.writeInt(s.voice.size)
                s.voice.forEach(out::writeFloat)
                out.writeInt(s.turns.size)
                s.turns.forEach {
                    out.writeLong(it.startMs)
                    out.writeLong(it.endMs)
                }
            }
        }
    }.toByteArray()

    companion object {
        /** Null when [bytes] are cut or damaged: the piece is diarized again. */
        fun decode(bytes: ByteArray): DiarizedPiece? = try {
            DataInputStream(ByteArrayInputStream(bytes)).use { i ->
                DiarizedPiece(
                    List(i.readInt()) {
                        Speaker(
                            label = i.readInt(),
                            speechMs = i.readLong(),
                            voice = FloatArray(i.readInt()) { i.readFloat() },
                            turns = List(i.readInt()) { TimeRange(i.readLong(), i.readLong()) },
                        )
                    },
                )
            }
        } catch (_: IOException) {
            null
        }
    }
}
