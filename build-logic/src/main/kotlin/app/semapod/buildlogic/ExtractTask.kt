/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.buildlogic

import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.file.ArchiveOperations
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.file.FileSystemOperations
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.provider.MapProperty
import org.gradle.api.tasks.CacheableTask
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputFile
import org.gradle.api.tasks.OutputDirectory
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import javax.inject.Inject

/**
 * Takes named entries out of an archive ([archive]: .zip/.aar, or .tar with the compression its extension names) to
 * named paths under [outputDir]: [entries] maps the path inside the archive to the path to write. Fails when an
 * entry is missing, so a changed archive layout doesn't ship a build without it (S3-03a: sherpa-onnx, models).
 */
@CacheableTask
abstract class ExtractTask : DefaultTask() {
    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val archive: RegularFileProperty

    @get:Input
    abstract val entries: MapProperty<String, String>

    @get:OutputDirectory
    abstract val outputDir: DirectoryProperty

    @get:Inject
    abstract val archives: ArchiveOperations

    @get:Inject
    abstract val files: FileSystemOperations

    @TaskAction
    fun extract() {
        val file = archive.get().asFile
        val tree = if (file.name.contains(".tar")) archives.tarTree(file) else archives.zipTree(file)
        val wanted = entries.get()
        val found = mutableSetOf<String>()
        files.sync {
            into(outputDir)
            from(tree) {
                include(wanted.keys)
                includeEmptyDirs = false
                eachFile {
                    found += path
                    path = wanted.getValue(path)
                }
            }
        }
        val missing = wanted.keys - found
        if (missing.isNotEmpty()) throw GradleException("${file.name} lacks $missing")
    }
}
