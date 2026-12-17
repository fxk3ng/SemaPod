/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.buildlogic

import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.tasks.CacheableTask
import org.gradle.api.tasks.Internal
import org.gradle.api.tasks.InputFiles
import org.gradle.api.tasks.OutputFile
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import java.io.File

/**
 * Names and identifiers of other podcast apps that must not appear in SemaPod (CLAUDE.md rule 5, PLAN S1-01):
 * product names, package ids and server hosts. Matched case-insensitively against file contents and paths.
 */
internal val FORBIDDEN_BRANDING: List<Regex> = listOf(
    Regex("""pocket[\s_.-]?casts""", RegexOption.IGNORE_CASE),
    Regex("""shiftyjelly""", RegexOption.IGNORE_CASE),
    Regex("""antenna[\s_.-]?pod""", RegexOption.IGNORE_CASE),
    Regex("""de\.danoeh""", RegexOption.IGNORE_CASE),
)

/**
 * Planning and decision records discuss those apps by name; nothing shipped or built may. This file holds the
 * patterns themselves.
 */
internal val BRANDING_EXEMPT_PATHS: List<String> = listOf(
    "docs/",
    "CLAUDE.md",
    "build-logic/src/main/kotlin/app/semapod/buildlogic/BrandingCheck.kt",
)

/** Paths never scanned: VCS, build outputs, IDE and machine-local files. */
internal val BRANDING_IGNORED: List<String> = listOf(
    ".git/**", ".gradle/**", ".kotlin/**", ".idea/**", "**/build/**", "**/.cxx/**", "local.properties",
    "secrets.properties", "*.iml", "captures/**",
    // Git-ignored local copies of third-party feeds (their show notes say "listen on ..."); never committed.
    "testdata/feeds/real/**",
)

/**
 * Fails when a file outside [BRANDING_EXEMPT_PATHS] names another podcast app (see [FORBIDDEN_BRANDING]), in its
 * path or its bytes. Bytes are read as Latin-1, so text inside images (XMP, PNG text chunks) and binaries is found too.
 */
@CacheableTask
abstract class CheckBrandingTask : DefaultTask() {
    @get:InputFiles
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val sources: ConfigurableFileCollection

    @get:Internal
    abstract val root: DirectoryProperty

    @get:OutputFile
    abstract val report: RegularFileProperty

    @TaskAction
    fun check() {
        val base = root.get().asFile
        val findings = sources.files
            .filter { it.isFile }
            .map { it to it.relativeTo(base).invariantSeparatorsPath }
            .filterNot { (_, rel) -> BRANDING_EXEMPT_PATHS.any { rel == it || rel.startsWith(it) } }
            .sortedBy { it.second }
            .mapNotNull { (file, rel) -> findIn(file, rel)?.let { "$rel: $it" } }
        val out = report.get().asFile
        out.parentFile.mkdirs()
        out.writeText(findings.joinToString("\n"))
        if (findings.isNotEmpty()) {
            throw GradleException(
                "Other podcast apps' branding found in ${findings.size} file(s) (CLAUDE.md rule 5):\n" +
                    findings.joinToString("\n") { "  $it" },
            )
        }
    }

    private fun findIn(file: File, relativePath: String): String? {
        FORBIDDEN_BRANDING.firstNotNullOfOrNull { it.find(relativePath) }?.let { return "path contains '${it.value}'" }
        val text = file.readBytes().toString(Charsets.ISO_8859_1)
        return FORBIDDEN_BRANDING.firstNotNullOfOrNull { regex ->
            regex.find(text)?.let { match ->
                val line = text.substring(0, match.range.first).count { it == '\n' } + 1
                "line $line contains '${match.value}'"
            }
        }
    }
}
