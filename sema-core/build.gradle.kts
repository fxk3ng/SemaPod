/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
import app.semapod.buildlogic.GeneratePromptsTask

plugins {
    id("semapod.kmp.library")
}

// Prompt files (prompts/<id>.<lang>.prompt) are compiled to Kotlin; see GeneratePromptsTask.
val generatePrompts = tasks.register<GeneratePromptsTask>("generatePrompts") {
    promptDir.set(layout.projectDirectory.dir("prompts"))
    packageName.set("app.semapod.sema.core.prompts")
    outputDir.set(layout.buildDirectory.dir("generated/prompts/commonMain/kotlin"))
}

kotlin {
    sourceSets {
        commonMain {
            kotlin.srcDir(generatePrompts)
            dependencies {
                api(projects.aiApi)
                implementation(libs.kotlinx.serialization.json)
            }
        }
        commonTest.dependencies {
            implementation(projects.aiFake)
        }
    }
}

// S3-01m: the ad corpus report runs only on request:
// ./gradlew :sema-core:jvmTest -PadCorpus --tests '*AdCorpusReport*'   (or -PadCorpus=<dir>)
tasks.named<Test>("jvmTest") {
    providers.gradleProperty("adCorpus").orNull?.let { dir ->
        val path = if (dir.isBlank() || dir == "true") rootProject.file("testdata/ads-local") else file(dir)
        systemProperty("semapod.adCorpus", path.absolutePath)
        outputs.upToDateWhen { false }
    }
}
