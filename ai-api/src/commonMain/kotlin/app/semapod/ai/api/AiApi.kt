/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.ai.api

/** AI provider contracts (S0-04, ADR-004). Feature code depends on these, never on a model SDK (CLAUDE.md rule 2). */
object AiApi {
    /** Bumped whenever an interface in this module changes incompatibly. */
    const val CONTRACT_VERSION: Int = 3 // 2: AudioTagger (S3-01f); 3: SpeechEnhancer (S3-06a)
}
