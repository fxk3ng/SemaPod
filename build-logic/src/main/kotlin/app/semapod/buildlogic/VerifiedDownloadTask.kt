/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.buildlogic

import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.CacheableTask
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.OutputFile
import org.gradle.api.tasks.TaskAction
import java.net.URI
import java.security.MessageDigest

/**
 * Downloads a binary artifact that isn't published to a Maven repository (e.g. the sherpa-onnx AAR,
 * which ships only as a GitHub release asset) and fails unless its SHA-256 matches the pinned value.
 * Build-time only; the app itself never contacts these hosts.
 */
@CacheableTask
abstract class VerifiedDownloadTask : DefaultTask() {
    @get:Input
    abstract val url: Property<String>

    @get:Input
    abstract val sha256: Property<String>

    @get:OutputFile
    abstract val outputFile: RegularFileProperty

    @TaskAction
    fun download() {
        val out = outputFile.get().asFile
        out.parentFile.mkdirs()
        val tmp = out.resolveSibling(out.name + ".part")
        val digest = MessageDigest.getInstance("SHA-256")
        URI(url.get()).toURL().openStream().use { input ->
            tmp.outputStream().use { output ->
                val buffer = ByteArray(BUFFER_SIZE)
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    digest.update(buffer, 0, read)
                    output.write(buffer, 0, read)
                }
            }
        }
        val actual = digest.digest().joinToString("") { "%02x".format(it) }
        if (!actual.equals(sha256.get(), ignoreCase = true)) {
            tmp.delete()
            throw GradleException("SHA-256 mismatch for ${url.get()}: expected ${sha256.get()}, got $actual")
        }
        if (!tmp.renameTo(out)) throw GradleException("Could not move $tmp to $out")
    }

    private companion object {
        const val BUFFER_SIZE = 64 * 1024
    }
}
