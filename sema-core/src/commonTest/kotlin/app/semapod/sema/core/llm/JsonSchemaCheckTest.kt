/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.core.llm

import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals

class JsonSchemaCheckTest {
    private val check = JsonSchemaCheck(SCHEMA)

    @Test
    fun reportsPreciseProblemsWithPaths() {
        assertEquals(
            emptyList(),
            check.problems(Json.parseToJsonElement("""{"chapters":[{"title":"Intro","start":0,"kind":"topic"}]}""")),
        )
        assertEquals(
            listOf(
                """$.chapters[0]: missing "start"""",
                "$.chapters[1].start: expected integer",
                """$.chapters[1].kind: must be one of ["topic","ad"]""",
                "$.chapters[2].title: longer than 20 characters",
            ),
            check.problems(
                Json.parseToJsonElement(
                    """{"chapters":[{"title":"A"},{"title":"B","start":"12","kind":"music"},""" +
                        """{"title":"A very long title indeed","start":3}]}""",
                ),
            ),
        )
        assertEquals(listOf("$: missing \"chapters\""), check.problems(Json.parseToJsonElement("{}")))
        assertEquals(listOf("$: expected object"), check.problems(Json.parseToJsonElement("[]")))
        assertEquals(
            listOf("$.chapters: at most 3 items"),
            check.problems(
                Json.parseToJsonElement(
                    """{"chapters":[${List(4) {
                        """{"title":"x","start":1}"""
                    }.joinToString(",")}]}""",
                ),
            ),
        )
    }

    companion object {
        const val SCHEMA = """{"type":"object","required":["chapters"],"properties":{"chapters":{"type":"array","maxItems":3,
            "items":{"type":"object","required":["title","start"],"properties":{"title":{"type":"string","maxLength":20},
            "start":{"type":"integer"},"kind":{"type":"string","enum":["topic","ad"]}}}}}}"""
    }
}
