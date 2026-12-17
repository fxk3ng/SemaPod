/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.player.backup

import android.content.SharedPreferences
import androidx.core.content.edit
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.floatOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put

/**
 * SemaPod backup file (PLAN S1-09, ADR-010): a zip with
 * - `manifest.json`: format version, DB schema version, app version, creation time, counts (shown before restoring);
 * - `semapod.db`: a consistent copy of the app database (`VACUUM INTO`);
 * - `settings.json`: the allow-listed SharedPreferences files, typed;
 * - `subscriptions.opml`: the subscription list, readable by any podcast app.
 *
 * Downloaded audio is not included (size); after a restore, auto-download fetches again what its rules want.
 */
object BackupFormat {
    const val VERSION = 1
    const val MANIFEST = "manifest.json"
    const val DATABASE = "semapod.db"
    const val SETTINGS = "settings.json"
    const val OPML = "subscriptions.opml"
    val ENTRIES = setOf(MANIFEST, DATABASE, SETTINGS, OPML)

    /**
     * Settings that travel with a backup. Widget state and caches don't. S5-22: also the look (theme, player view)
     * and, S5-24, the gestures and motion, which the backup's description already promised as "settings".
     */
    val PREFERENCE_FILES =
        listOf("playback", "downloads", "library_refresh", "appearance", "player_look", "interaction")

    /** A backup bigger than this is not ours (the DB of a large library is tens of MB). */
    const val MAX_ENTRY_BYTES = 1L shl 30
}

data class BackupManifest(
    val format: Int,
    val schemaVersion: Int,
    val appVersion: String,
    val createdAtMs: Long,
    val podcasts: Int,
    val episodes: Int,
) {
    fun toJson(): String = buildJsonObject {
        put("format", format)
        put("schemaVersion", schemaVersion)
        put("appVersion", appVersion)
        put("createdAtMs", createdAtMs)
        put("podcasts", podcasts)
        put("episodes", episodes)
    }.toString()

    companion object {
        /** Null when the text isn't a manifest with at least format and schema version. */
        fun parse(text: String): BackupManifest? {
            val o = runCatching { Json.parseToJsonElement(text).jsonObject }.getOrNull() ?: return null
            fun int(k: String) = (o[k] as? JsonPrimitive)?.intOrNull
            val format = int("format")
            val schema = int("schemaVersion")
            return if (format == null || schema == null) {
                null
            } else {
                BackupManifest(
                    format = format,
                    schemaVersion = schema,
                    appVersion = (o["appVersion"] as? JsonPrimitive)?.contentOrNull.orEmpty(),
                    createdAtMs = (o["createdAtMs"] as? JsonPrimitive)?.longOrNull ?: 0,
                    podcasts = int("podcasts") ?: 0,
                    episodes = int("episodes") ?: 0,
                )
            }
        }
    }
}

/**
 * SharedPreferences ⇄ JSON with explicit types (`{"file": {"key": {"t": "float", "v": 1.2}}}`), so a Float stays a
 * Float and an Int an Int on restore.
 */
object SettingsCodec {
    fun encode(files: Map<String, Map<String, *>>): String = buildJsonObject {
        files.forEach { (file, values) ->
            put(
                file,
                buildJsonObject {
                    values.forEach { (key, value) -> typed(value)?.let { put(key, it) } }
                },
            )
        }
    }.toString()

    private fun typed(value: Any?): JsonObject? {
        val (type, json) = when (value) {
            is Boolean -> "bool" to JsonPrimitive(value)
            is Int -> "int" to JsonPrimitive(value)
            is Long -> "long" to JsonPrimitive(value)
            is Float -> "float" to JsonPrimitive(value)
            is String -> "string" to JsonPrimitive(value)
            is Set<*> -> "set" to JsonArray(value.filterIsInstance<String>().map(::JsonPrimitive))
            else -> return null
        }
        return JsonObject(mapOf("t" to JsonPrimitive(type), "v" to json))
    }

    /** Replaces the content of each preferences file named in [json]; unknown types are skipped. */
    fun apply(json: String, open: (String) -> SharedPreferences, allowed: Collection<String>) {
        val root = Json.parseToJsonElement(json).jsonObject
        root.filterKeys { it in allowed }.forEach { (file, values) ->
            open(file).edit(commit = true) {
                clear()
                (values as? JsonObject)?.forEach { (key, entry) -> put(key, entry as? JsonObject) }
            }
        }
    }

    private fun SharedPreferences.Editor.put(key: String, entry: JsonObject?) {
        val v = entry?.get("v")
        val p = v as? JsonPrimitive
        when ((entry?.get("t") as? JsonPrimitive)?.contentOrNull) {
            "bool" -> p?.booleanOrNull?.let { putBoolean(key, it) }

            "int" -> p?.intOrNull?.let { putInt(key, it) }

            "long" -> p?.longOrNull?.let { putLong(key, it) }

            "float" -> p?.floatOrNull?.let { putFloat(key, it) }

            "string" -> p?.contentOrNull?.let { putString(key, it) }

            "set" -> (v as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }?.let {
                putStringSet(key, it.toSet())
            }
        }
    }
}
