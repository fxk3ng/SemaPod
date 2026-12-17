/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */

import java.util.Properties

plugins {
    id("semapod.android.application")
    id("semapod.android.compose")
    id("semapod.hilt")
}

/**
 * API keys (CLAUDE.md rule 4): secrets.properties (git-ignored) overrides the committed, empty
 * secrets.defaults.properties. Missing keys build fine; the features that need them stay hidden.
 * Values are never printed by the build.
 */
val secrets = Properties().apply {
    listOf("secrets.defaults.properties", "secrets.properties")
        .map(rootProject::file)
        .filter { it.isFile }
        .forEach { f -> f.reader().use(::load) }
}

/** A secret from secrets.properties, else from the environment (the release workflow's repository secrets). */
fun secretValue(name: String): String? = secrets.getProperty(name)?.trim()?.ifEmpty { null }
    ?: providers.environmentVariable(name).orNull?.trim()?.ifEmpty { null }

fun secret(name: String): String {
    val v = secretValue(name).orEmpty()
    return "\"" + v.replace("\\", "\\\\").replace("\"", "\\\"") + "\""
}

/** A public address from gradle.properties, empty when there is none (S5-39). */
fun address(name: String): String = "\"" + providers.gradleProperty(name).orNull?.trim().orEmpty() + "\""

/*
 * ADR-016: ML Kit needs Google's Clearcut classes to start, so `transport-backend-cct` ships, but its backend
 * registration is removed from the manifest (AndroidManifest.xml): transport-runtime then has no backend to send
 * ML Kit's usage events to and deletes them on the phone (CLAUDE.md rule 1).
 */

/** Libraries that upload usage or crash data. Any of them in an APK fails the build (CLAUDE.md rule 1). */
val uploaders = listOf(
    "com.google.firebase:firebase-analytics",
    "com.google.firebase:firebase-crashlytics",
    "com.google.android.gms:play-services-measurement",
    "io.sentry:",
)

androidComponents {
    // The showcase app is the debug app under another id: its tests would only repeat the debug ones.
    beforeVariants(selector().withBuildType("showcase")) { variant ->
        variant.hostTests.values.forEach { it.enable = false }
        variant.deviceTests.values.forEach { it.enable = false }
    }
    onVariants { variant ->
        val name = variant.name.replaceFirstChar { it.uppercase() }
        val modules = variant.runtimeConfiguration.incoming.resolutionResult.rootComponent.map { root ->
            val seen = mutableSetOf<String>()
            fun walk(c: org.gradle.api.artifacts.result.ResolvedComponentResult) {
                c.dependencies.filterIsInstance<org.gradle.api.artifacts.result.ResolvedDependencyResult>()
                    .map { it.selected }
                    .forEach { if (seen.add(it.id.displayName)) walk(it) }
            }
            walk(root)
            seen.toList()
        }
        val libraries = tasks.register("check${name}NoUploaders") {
            group = "verification"
            description = "Fails if the $name APK would contain a library that uploads usage or crash data."
            val found = modules.map { all -> all.filter { m -> uploaders.any { m.startsWith(it) } } }
            inputs.property("found", found)
            doLast {
                val hits = found.get()
                check(hits.isEmpty()) { "Upload libraries in ${variant.name} (CLAUDE.md rule 1, ADR-016): $hits" }
            }
        }
        // S5-37: whatever ships is named under Settings → About, with its licence.
        val notices = layout.projectDirectory.file("src/main/assets/licenses/LIBRARIES.txt")
        val noticed = tasks.register("check${name}Notices") {
            group = "verification"
            description = "Fails if the $name APK contains a library that LIBRARIES.txt doesn't name."
            val groups = modules.map { all ->
                all.filter { ":" in it && !it.startsWith("project ") }.map { it.substringBefore(':') }
            }
            inputs.property("groups", groups)
            inputs.file(notices)
            doLast {
                val named = Regex("""^\* (\S+)""", RegexOption.MULTILINE).findAll(notices.asFile.readText())
                    .map { it.groupValues[1] }.toList()
                val missing = groups.get().distinct().filter { g -> named.none { g == it || g.startsWith("$it.") } }
                check(missing.isEmpty()) { "Not in ${notices.asFile.name} and docs/THIRD_PARTY.md (rule 3): $missing" }
            }
        }
        tasks.named("preBuild") { dependsOn(libraries, noticed) }

        // Google's transport runtime sends only through backends registered as manifest meta-data.
        val manifest = variant.artifacts.get(com.android.build.api.artifact.SingleArtifact.MERGED_MANIFEST)
        val backends = tasks.register("check${name}NoTransportBackend") {
            group = "verification"
            description = "Fails if the $name manifest registers an upload backend for Google's transport runtime."
            inputs.file(manifest)
            doLast {
                val text = manifest.get().asFile.readText()
                val hits = Regex("""android:name="backend:([^"]+)"""").findAll(text).map { it.groupValues[1] }.toList()
                check(hits.isEmpty()) { "Transport backends in ${variant.name} (CLAUDE.md rule 1, ADR-016): $hits" }
            }
        }
        tasks.matching { it.name == "assemble$name" || it.name == "check" }.configureEach { dependsOn(backends) }
    }
}

android {
    // S5-05: the app's languages (values, values-de) listed for Android 13+'s per-app language setting.
    androidResources {
        generateLocaleConfig = true
    }
    namespace = "app.semapod"

    testOptions.unitTests.isIncludeAndroidResources = true

    buildFeatures {
        buildConfig = true
    }

    defaultConfig {
        applicationId = "app.semapod"
        versionCode = 2
        versionName = "0.1.1"
        buildConfigField("String", "PODCAST_INDEX_API_KEY", secret("PODCAST_INDEX_API_KEY"))
        buildConfigField("String", "PODCAST_INDEX_API_SECRET", secret("PODCAST_INDEX_API_SECRET"))
        buildConfigField("String", "SUPPORT_URL", address("semapod.supportUrl"))
        buildConfigField("String", "SOURCE_URL", address("semapod.sourceUrl"))
    }

    /*
     * S5-64: the release key (docs/RELEASING.md). Its file and passwords come from secrets.properties or the
     * environment, never from the repository; without them the release APK is built unsigned.
     */
    signingConfigs {
        val store = secretValue("SEMAPOD_KEYSTORE")
        if (store != null) {
            create("release") {
                storeFile = rootProject.file(store)
                storePassword = secretValue("SEMAPOD_KEYSTORE_PASSWORD")
                keyAlias = secretValue("SEMAPOD_KEY_ALIAS")
                keyPassword = secretValue("SEMAPOD_KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        release {
            signingConfig = signingConfigs.findByName("release")
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
        }
        // S5-72: a second app beside the debug one, for README pictures with Creative Commons shows only
        // (docs/showcase.md). Its own package id, data and label; the debug build's adb receivers.
        create("showcase") {
            initWith(getByName("debug"))
            applicationIdSuffix = ".showcase"
            versionNameSuffix = "-showcase"
            matchingFallbacks += "debug"
        }
    }
    sourceSets.getByName("showcase") {
        java.directories += "src/debug/java"
        kotlin.directories += "src/debug/java"
        manifest.srcFile("src/debug/AndroidManifest.xml")
    }
}

dependencies {
    implementation(projects.aiApi)
    implementation(projects.aiAndroidOs)
    implementation(projects.aiAndroidBundled)
    implementation(projects.semaCore)
    implementation(projects.semaData)
    implementation(projects.semaDsp)
    implementation(projects.featureTranscript)
    implementation(projects.featureClips)
    implementation(projects.featureSpeakers)
    implementation(projects.featurePeople)
    implementation(projects.featureDashboard)
    implementation(projects.playerFeed)
    implementation(projects.playerDiscovery)
    implementation(projects.playerLibrary)
    implementation(projects.playerPlayback)
    implementation(projects.playerDownload)
    implementation(projects.playerBackup)
    implementation(projects.semaAnalysis)
    debugImplementation(projects.aiFake)

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.coil.compose)
    implementation(libs.coil.network.okhttp)
    implementation(libs.okhttp)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.hilt.lifecycle.viewmodel.compose)
    implementation(libs.androidx.work.runtime)
    implementation(libs.androidx.hilt.work)

    testImplementation(libs.junit)
    // Screens rendered to PNG on the build machine (S1-21): ./gradlew :app:testDebugUnitTest -Pscreens --tests '*Screens*'
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.work.testing)
    testImplementation(platform(libs.androidx.compose.bom))
    testImplementation(libs.androidx.compose.ui.test.junit4)
    androidTestImplementation(libs.androidx.test.junit)
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
}

// S1-21: the screen renders run only on request and write to build/screens.
tasks.withType<Test>().configureEach {
    providers.gradleProperty("screens").orNull?.let {
        systemProperty("semapod.screens", layout.buildDirectory.dir("screens").get().asFile.absolutePath)
        outputs.upToDateWhen { false }
    }
    providers.gradleProperty("fontScale").orNull?.let { systemProperty("semapod.fontScale", it) }
}
