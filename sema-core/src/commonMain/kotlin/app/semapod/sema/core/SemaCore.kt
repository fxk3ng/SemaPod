/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.core

/** Semantic Episode Model, pipeline orchestration, chaptering, ad logic. Pure Kotlin (no Android imports). */
object SemaCore {
    /** Stored with every SEM so stages can be re-run when the pipeline changes. */
    const val PIPELINE_VERSION: Int = 0
}
