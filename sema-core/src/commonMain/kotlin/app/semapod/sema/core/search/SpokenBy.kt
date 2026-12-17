/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.core.search

import app.semapod.sema.core.people.PersonNames

/** S3-04: "sourdough by Anna Berg" — what is searched, and whose words count ([person] null: everybody's). */
data class SpokenBy(val topic: String, val person: String?) {
    companion object {
        private val BY = Regex("""\s(?:by|from|von|bei|de|di|da|por|par|van|door)\s""", RegexOption.IGNORE_CASE)

        /**
         * Splits [query] only when what follows "by" or "von" names exactly one of [people], fully or by some of
         * their names ("von Berg"); else all of it is the topic: "die Rolle von Europa" stays as it is.
         */
        fun parse(query: String, people: List<String>): SpokenBy = BY.findAll(query).firstNotNullOfOrNull { by ->
            val topic = query.take(by.range.first).trim()
            person(query.substring(by.range.last + 1), people)?.takeIf {
                topic.isNotEmpty()
            }?.let { SpokenBy(topic, it) }
        } ?: SpokenBy(query, null)

        private fun person(name: String, people: List<String>): String? {
            val key = PersonNames.key(name)
            val full = people.filter { PersonNames.key(it) == key }
            val words = key.split(' ')
            return full.ifEmpty { people.filter { PersonNames.key(it).split(' ').containsAll(words) } }.singleOrNull()
        }
    }
}
