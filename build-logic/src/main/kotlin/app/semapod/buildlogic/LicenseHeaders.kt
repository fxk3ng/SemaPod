/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.buildlogic

import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.CacheableTask
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputFiles
import org.gradle.api.tasks.OutputFile
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.SkipWhenEmpty
import org.gradle.api.tasks.TaskAction

/** The header (Apache-2.0, ADR-026) every SemaPod-authored Kotlin source and build script must start with. */
const val SOURCE_HEADER: String =
    "/*\n" +
        " * Copyright 2026 Felix Knauff\n" +
        " * SPDX-License-Identifier: Apache-2.0\n" +
        " */\n"

/** First line of the standard MPL-2.0 Exhibit A notice. */
internal const val MPL_NOTICE: String = "This Source Code Form is subject to the terms of the Mozilla Public"

/**
 * Fails if a file does not start with [SOURCE_HEADER].
 *
 * If [allowMpl] is true, files carrying the MPL-2.0 notice are accepted too. That is only for
 * modules holding MPL-licensed files (CLAUDE.md rule 3); sema-* and ai-* modules keep it false.
 */
@CacheableTask
abstract class CheckLicenseHeadersTask : DefaultTask() {
    @get:InputFiles
    @get:SkipWhenEmpty
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val sources: ConfigurableFileCollection

    @get:Input
    abstract val allowMpl: Property<Boolean>

    @get:OutputFile
    abstract val report: RegularFileProperty

    @TaskAction
    fun check() {
        val violations = sources.files
            .filter { it.isFile }
            .sortedBy { it.path }
            .filterNot { file ->
                val text = file.readText().replace("\r\n", "\n")
                text.startsWith(SOURCE_HEADER) || (allowMpl.get() && text.take(400).contains(MPL_NOTICE))
            }
        val out = report.get().asFile
        out.parentFile.mkdirs()
        out.writeText(violations.joinToString("\n") { it.path })
        if (violations.isNotEmpty()) {
            throw GradleException(
                "Missing license header in ${violations.size} file(s):\n" +
                    violations.joinToString("\n") { "  $it" } +
                    "\n\nExpected the file to start with:\n$SOURCE_HEADER",
            )
        }
    }
}
