/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.buildlogic

import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.CacheableTask
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputDirectory
import org.gradle.api.tasks.OutputDirectory
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction

/**
 * Compiles `prompts/<id>.<lang>.prompt` files into a Kotlin object, so prompts are reviewed and versioned as plain
 * text (PLAN S2-08) but need no resource loading on any platform. File format:
 * ```
 * # comment
 * id: chapter-summary
 * version: 1
 * lang: en
 * === system
 * ...
 * === user
 * ...
 * ```
 */
@CacheableTask
abstract class GeneratePromptsTask : DefaultTask() {
    @get:InputDirectory
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val promptDir: DirectoryProperty

    @get:Input
    abstract val packageName: Property<String>

    @get:OutputDirectory
    abstract val outputDir: DirectoryProperty

    @TaskAction
    fun generate() {
        val files = promptDir.get().asFile.listFiles { f -> f.name.endsWith(".prompt") }.orEmpty().sortedBy { it.name }
        val entries = files.map { parse(it.name, it.readText()) }
        val out = outputDir.get().asFile
        out.deleteRecursively()
        val dir = out.resolve(packageName.get().replace('.', '/')).apply { mkdirs() }
        dir.resolve("GeneratedPrompts.kt").writeText(
            buildString {
                appendLine("// Generated from sema-core/prompts by :sema-core:generatePrompts. Do not edit.")
                appendLine("package ${packageName.get()}")
                appendLine()
                appendLine("import app.semapod.sema.core.llm.PromptTemplate")
                appendLine()
                appendLine("object GeneratedPrompts {")
                appendLine("    val ALL: List<PromptTemplate> = listOf(")
                entries.forEach { p ->
                    appendLine("        PromptTemplate(")
                    appendLine("            id = \"${p.id}\",")
                    appendLine("            version = ${p.version},")
                    appendLine("            lang = \"${p.lang}\",")
                    appendLine("            system = ${p.system?.let(::raw) ?: "null"},")
                    appendLine("            user = ${raw(p.user)},")
                    appendLine("        ),")
                }
                appendLine("    )")
                appendLine("}")
            },
        )
    }

    private data class Prompt(val id: String, val version: Int, val lang: String, val system: String?, val user: String)

    private fun parse(name: String, text: String): Prompt {
        val header = mutableMapOf<String, String>()
        val sections = mutableMapOf<String, StringBuilder>()
        var current: StringBuilder? = null
        text.lines().forEach { line ->
            when {
                line.startsWith("=== ") -> current = StringBuilder().also { sections[line.removePrefix("=== ").trim()] = it }
                current != null -> current?.appendLine(line)
                line.isBlank() || line.startsWith("#") -> Unit
                ':' in line -> header[line.substringBefore(':').trim()] = line.substringAfter(':').trim()
                else -> throw GradleException("$name: unexpected header line '$line'")
            }
        }
        val id = header["id"] ?: throw GradleException("$name: no id")
        val lang = header["lang"] ?: throw GradleException("$name: no lang")
        val version = header["version"]?.toIntOrNull() ?: throw GradleException("$name: no numeric version")
        if (name != "$id.$lang.prompt") throw GradleException("$name: file must be named $id.$lang.prompt")
        val user = sections["user"]?.toString()?.trim() ?: throw GradleException("$name: no '=== user' section")
        val unknown = sections.keys - setOf("system", "user")
        if (unknown.isNotEmpty()) throw GradleException("$name: unknown sections $unknown")
        return Prompt(id, version, lang, sections["system"]?.toString()?.trim(), user)
    }

    /** A Kotlin raw string literal of [s]; `$` is escaped, and `"""` can't be represented, so it's refused. */
    private fun raw(s: String): String {
        if ("\"\"\"" in s) throw GradleException("prompt text must not contain three double quotes")
        return "\"\"\"" + s.replace("$", "\${'$'}") + "\"\"\""
    }
}
