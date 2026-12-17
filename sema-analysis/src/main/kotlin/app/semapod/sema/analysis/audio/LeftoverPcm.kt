/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.analysis.audio

import java.io.File

/**
 * S5-55: decoded audio (115 MB an hour) of analyses that were never finished. It is made again from the download when
 * an analysis needs it, so after [MAX_AGE_MS] without one it goes.
 */
object LeftoverPcm {
    const val MAX_AGE_MS = 7L * 24 * 60 * 60 * 1000

    /** [dir] as [MediaCodecPcmStore] fills it: every file starts with its episode's id. Returns the bytes freed. */
    fun sweep(dir: File, nowMs: Long): Long = dir.listFiles().orEmpty()
        .filter { it.isFile }
        .groupBy { it.name.substringBefore('.') }.values
        .filter { files -> files.maxOf { it.lastModified() } < nowMs - MAX_AGE_MS }
        .flatten()
        .sumOf { file -> file.length().takeIf { file.delete() } ?: 0 }
}
