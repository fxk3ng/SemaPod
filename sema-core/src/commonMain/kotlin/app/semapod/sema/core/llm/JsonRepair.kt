/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.core.llm

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement

/**
 * Recovers JSON from what small models actually return: markdown fences, chatter before or after, trailing
 * commas, and output cut off at the token limit (closed after the last complete element, so a truncated list
 * keeps its finished items). Returns null when nothing usable is left.
 */
object JsonRepair {
    private val json = Json { isLenient = false }

    fun parse(text: String): JsonElement? {
        tryParse(text)?.let { return it }
        val start = text.indexOfFirst { it == '{' || it == '[' }
        return if (start < 0) null else tryParse(Scan(text, start).repaired())
    }

    private fun tryParse(s: String): JsonElement? = runCatching { json.parseToJsonElement(s.trim()) }.getOrNull()

    /** One string-aware pass from the first bracket: drops trailing commas, stops at the matching close. */
    private const val BACKSLASH = '\\'

    private class Scan(private val text: String, private val start: Int) {
        private val out = StringBuilder()
        private val stack = ArrayDeque<Char>()
        private var inString = false
        private var escaped = false

        /** Output length and open brackets at the last comma between elements: where a truncated text is cut. */
        private var cutAt = -1
        private var cutStack: List<Char> = emptyList()

        fun repaired(): String {
            var i = start
            while (i < text.length && !step(text[i])) i++
            if (i == text.length) closeTruncated()
            return out.toString()
        }

        /**
         * Cut off by the token limit: close after the last complete element. With no element boundary seen,
         * close right here unless inside a string (the result then stays incomplete and fails to parse).
         */
        private fun closeTruncated() {
            if (cutAt >= 0) {
                out.setLength(cutAt)
                stack.clear()
                stack.addAll(cutStack)
            } else if (inString) {
                stack.clear()
            }
            while (stack.isNotEmpty()) out.append(stack.removeLast())
        }

        /** Consumes [c]; true when the top-level value is complete. */
        private fun step(c: Char): Boolean {
            if (inString) {
                stringChar(c)
                return false
            }
            var complete = false
            when (c) {
                '"' -> inString = true

                '{' -> stack.addLast('}')

                '[' -> stack.addLast(']')

                '}', ']' -> {
                    dropTrailingComma()
                    if (stack.isNotEmpty()) stack.removeLast()
                    complete = stack.isEmpty()
                }

                ',' -> {
                    cutAt = out.length
                    cutStack = stack.toList()
                }
            }
            out.append(c)
            return complete
        }

        private fun stringChar(c: Char) {
            out.append(c)
            when {
                escaped -> escaped = false
                c == BACKSLASH -> escaped = true
                c == '"' -> inString = false
            }
        }

        private fun dropTrailingComma() {
            var j = out.length - 1
            while (j >= 0 && out[j].isWhitespace()) j--
            if (j >= 0 && out[j] == ',') out.setLength(j)
        }
    }
}
