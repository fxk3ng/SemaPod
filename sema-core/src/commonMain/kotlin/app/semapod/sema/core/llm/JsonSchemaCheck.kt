/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.core.llm

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull

/**
 * The JSON Schema subset our prompts use: type, properties, required, items, enum, minItems/maxItems, maxLength.
 * Problems come back as short paths (`$.chapters[2]: missing "title"`) because they go back to the model in the
 * repair prompt, and a small model fixes a precise complaint far more often than a vague one.
 */
class JsonSchemaCheck(schema: String) {
    private val root = Json.parseToJsonElement(schema).jsonObject

    fun problems(value: JsonElement): List<String> = mutableListOf<String>().also { check(root, value, "$", it) }

    private fun check(s: JsonObject, v: JsonElement, path: String, out: MutableList<String>) {
        val type = s["type"]?.jsonPrimitive?.content
        if (type != null && !typeMatches(type, v)) {
            out += "$path: expected $type"
            return
        }
        s["enum"]?.jsonArray?.let { allowed -> if (v !in allowed) out += "$path: must be one of $allowed" }
        when (v) {
            is JsonObject -> checkObject(s, v, path, out)

            is JsonArray -> checkArray(s, v, path, out)

            is JsonPrimitive -> s["maxLength"]?.jsonPrimitive?.int?.let { max ->
                if (v.isString && v.content.length > max) out += "$path: longer than $max characters"
            }
        }
    }

    private fun checkObject(s: JsonObject, v: JsonObject, path: String, out: MutableList<String>) {
        s["required"]?.jsonArray?.map { it.jsonPrimitive.content }?.filter { it !in v }?.forEach {
            out += "$path: missing \"$it\""
        }
        val props = s["properties"]?.jsonObject ?: return
        v.forEach { (k, child) -> props[k]?.jsonObject?.let { check(it, child, "$path.$k", out) } }
    }

    private fun checkArray(s: JsonObject, v: JsonArray, path: String, out: MutableList<String>) {
        s["minItems"]?.jsonPrimitive?.int?.let { if (v.size < it) out += "$path: needs at least $it items" }
        s["maxItems"]?.jsonPrimitive?.int?.let { if (v.size > it) out += "$path: at most $it items" }
        val items = s["items"]?.jsonObject ?: return
        v.forEachIndexed { i, child -> check(items, child, "$path[$i]", out) }
    }

    private fun typeMatches(type: String, v: JsonElement): Boolean = when (type) {
        "object" -> v is JsonObject
        "array" -> v is JsonArray
        "null" -> v is JsonNull
        "string", "number", "integer", "boolean" -> v is JsonPrimitive && v !is JsonNull && primitiveMatches(type, v)
        else -> true
    }

    private fun primitiveMatches(type: String, v: JsonPrimitive): Boolean = when (type) {
        "string" -> v.isString
        "number" -> !v.isString && v.doubleOrNull != null
        "integer" -> !v.isString && v.longOrNull != null
        else -> !v.isString && v.booleanOrNull != null
    }
}
