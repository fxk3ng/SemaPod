/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.core.llm

import app.semapod.ai.api.LanguageTag

/**
 * A versioned prompt in one language. Placeholders are `{{name}}`; values are inserted in one pass, so a value
 * containing `{{x}}` (transcript text can contain anything) is never expanded again. Bump [version] whenever the
 * wording changes: it is part of the result-cache key.
 */
class PromptTemplate(val id: String, val version: Int, val lang: String, val system: String?, val user: String) {
    val variables: Set<String> = (PLACEHOLDER.findAll(user) + PLACEHOLDER.findAll(system.orEmpty()))
        .map { it.groupValues[1] }.toSet()

    fun render(vars: Map<String, String>): RenderedPrompt {
        val missing = variables - vars.keys
        require(missing.isEmpty()) { "prompt $id: missing $missing" }
        fun fill(t: String) = PLACEHOLDER.replace(t) { vars.getValue(it.groupValues[1]) }
        return RenderedPrompt(id, version, lang, system?.let(::fill), fill(user))
    }

    private companion object {
        val PLACEHOLDER = Regex("""\{\{([a-zA-Z0-9_]+)\}\}""")
    }
}

data class RenderedPrompt(
    val templateId: String,
    val version: Int,
    val lang: String,
    val system: String?,
    val user: String,
)

/**
 * Templates per language. Lookup falls back from the full tag (`pt-BR`) to the language (`pt`) to [fallback];
 * templates in the fallback language must then ask for output in the content's language themselves.
 */
class PromptLibrary(templates: List<PromptTemplate>, private val fallback: String = "en") {
    private val byKey = templates.associateBy { it.id to it.lang }

    init {
        require(byKey.size == templates.size) { "duplicate (id, lang) in prompt library" }
    }

    fun get(id: String, lang: LanguageTag?): PromptTemplate =
        listOfNotNull(lang?.value, lang?.language, fallback).firstNotNullOfOrNull { byKey[id to it] }
            ?: throw IllegalArgumentException("no prompt $id for $lang or $fallback")
}
