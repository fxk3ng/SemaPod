/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.core.prompts

import app.semapod.sema.core.pipeline.Hashing
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Prompt wording is part of the result-cache key and of stage input hashes only through its *version*. Editing a
 * prompt file without bumping `version:` would silently reuse answers to the old wording; this lock catches that.
 * After a deliberate change: bump the version in the .prompt file, then update the hash here.
 */
class PromptLockTest {
    @Test
    fun everyPromptTextIsLockedToItsVersion() {
        val actual = GeneratedPrompts.ALL.associate {
            "${it.id}.${it.lang}@${it.version}" to
                Hashing.fnv1a64Hex("${it.system}\u0000${it.user}")
        }
        assertEquals(LOCKED, actual, "a prompt changed without a version bump (or the lock wasn't updated): $actual")
    }

    private companion object {
        val LOCKED = mapOf(
            "episode-cast.en@2" to "e6ab50d1b419a745",
            "ad-detect.en@3" to "baba6273f835b78d",
            "chapter-from-notes.en@2" to "06e92f50ab3f6447",
            "chapter-notes.en@2" to "9bc84d65d0204c97",
            "chapter-summary.en@2" to "75f0d331e19d2614",
            "chapter-title.en@2" to "65b8e37f2e8b22a9",
            "chapters-verify.en@1" to "cf9f66bf833fba72",
            "episode-tldr.en@2" to "61bd337da5add273",
            "library-answer.en@1" to "6fdf0c5a46064a2b",
            "notes-condense.en@1" to "6e11d0be81e5a09e",
        )
    }
}
