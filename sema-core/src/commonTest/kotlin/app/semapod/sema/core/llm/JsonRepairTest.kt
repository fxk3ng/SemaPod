/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.core.llm

import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class JsonRepairTest {
    private fun j(s: String) = Json.parseToJsonElement(s)

    @Test
    fun fencesChatterAndTrailingCommasAreRemoved() {
        assertEquals(j("""{"a":1}"""), JsonRepair.parse(""" {"a":1} """))
        assertEquals(
            j("""{"a":[1,2]}"""),
            JsonRepair.parse(
                """
                Sure! Here it is:
                ```json
                {"a": [1, 2, ],}
                ```
                Hope that helps.
                """.trimIndent(),
            ),
        )
        assertEquals(j("""[{"t":"x"}]"""), JsonRepair.parse("""[{"t":"x"},]"""))
    }

    @Test
    fun bracketsAndQuotesInsideStringsDoNotConfuseTheScan() {
        val s = """note: {"t": "a } ] \" , [ {", "u": "ok"} trailing {"x":1}"""
        assertEquals(j("""{"t": "a } ] \" , [ {", "u": "ok"}"""), JsonRepair.parse(s))
    }

    @Test
    fun truncatedOutputKeepsTheFinishedElements() {
        assertEquals(
            j("""{"chapters":[{"t":"Intro","s":0},{"t":"Sourdough","s":120}]}"""),
            JsonRepair.parse("""{"chapters":[{"t":"Intro","s":0},{"t":"Sourdough","s":120},{"t":"Hydra"""),
        )
        assertEquals(j("""{"a":"x"}"""), JsonRepair.parse("""{"a":"x","b":"unfinish"""))
        assertEquals(j("""[1,2]"""), JsonRepair.parse("""[1,2,3"""))
        assertEquals(j("""{"a":{"b":[1]}}"""), JsonRepair.parse("""{"a":{"b":[1]"""))
    }

    @Test
    fun nothingUsableGivesNull() {
        assertNull(JsonRepair.parse("I cannot help with that."))
        assertNull(JsonRepair.parse("""{"a":"""))
        assertNull(JsonRepair.parse(""))
    }
}
