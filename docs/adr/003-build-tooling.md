# ADR-003: Build tooling and module conventions

- **Status:** Accepted (reversible; revisit on the next toolchain bump)
- **Date:** 2026-12-05
- **Task:** S0-03

## Context
S0-03 sets up the multi-module skeleton. CLAUDE.md asks for the latest stable versions, a version catalog, Hilt, detekt + ktlint, KMP for `sema-core`/`ai-api`, and CI. Several 2026 toolchain facts shaped the choices below.

## Decisions

### Toolchain
| Item | Choice | Note |
|---|---|---|
| AGP | 9.5.3 (latest stable) | Built-in Kotlin, no `kotlin-android` plugin. **Felix agreed (2026-12-05) to update Android Studio**: the template came from Studio 2025.3.1 with AGP 9.0.1, and the newest Compose BOM needs AGP ≥ 9.1 |
| Gradle | 9.9.3 | Wrapper with a pinned SHA-256 |
| Gradle daemon JDK | 21 (`gradle/gradle-daemon-jvm.properties`, auto-provisioned via foojay) | CI uses Temurin 21 |
| Bytecode target | Java/Kotlin 17 | Fine for minSdk 31. No reason to go higher yet |
| SDK | compileSdk 37.2 (`release(37) { minorApiLevel = 2 }`), targetSdk 37, minSdk 31 | Compose 1.13 requires compileSdk ≥ 37.1 |
| Kotlin | 2.4.21 | 2.5.0 is out, but detekt 2.0.0-alpha.7 is built on the 2.4 compiler. Move to 2.5 when detekt catches up |
| KSP / Hilt | 2.3.15 / 2.61 | kapt is unusable with built-in Kotlin, so Hilt runs via KSP |

### detekt 2.0.0-alpha.7, not 1.23.8
1.23.x is built on the K1 compiler and Kotlin 2.0.x, and doesn't reliably analyze Kotlin 2.4 sources. 2.0 is still alpha but tracks current Kotlin through the Analysis API. Risks: config keys may change between alphas, so `config/detekt/detekt.yml` holds only overrides. Fallback: 1.23.8 with `detekt.toolVersion` pinned and K2-incompatible rules disabled.

### ktlint
Uses `org.jlleitschuh.gradle.ktlint` 14.2.0, ktlint 1.8.0 and code style `intellij_idea`, which matches Android Studio's formatter and `kotlin.code.style=official`, so the IDE's formatting doesn't churn against ktlint. It includes the Compose rules (`io.nlopez.compose.rules`). `@Composable` functions are exempt from function-naming rules in both ktlint and detekt.

### Android lint
`abortOnError = true`. `GradleDependency`, `NewerVersionAvailable` and `AndroidGradlePluginVersion` are ignored (`config/lint/lint.xml`) because versions are pinned deliberately and bumped by hand.

### Convention plugins (`build-logic/`, included build)
- `semapod.root`, `semapod.android.application`, `semapod.android.library`, `semapod.android.compose`, `semapod.kmp.library`, `semapod.hilt`, `semapod.quality`.
- Plugin artifacts (AGP, KGP, Compose compiler, KSP, Hilt, detekt, ktlint) are `implementation` dependencies of build-logic, so all plugins load in one classloader and our KGP version overrides the one AGP would pick.
- Android library namespace = `app.semapod.` + module name with `-` → `.` (e.g. `feature-clips` → `app.semapod.feature.clips`).

### KMP modules: `ai-api`, `sema-core`, **and `ai-fake`**
- Targets: Android (`com.android.kotlin.multiplatform.library`) + `jvm()`. `commonTest` runs on the JVM target. A `test` task per KMP module depends on `jvmTest`, so `./gradlew test` covers them.
- `ai-fake` is KMP although CLAUDE.md doesn't mark it so: `sema-core` pipeline tests (`commonTest`) must run against the fakes (CLAUDE.md "Tests"), and an Android-only `ai-fake` can't be a `commonTest` dependency. `app` uses it as `debugImplementation` (emulator).
- iOS targets are added in S6. `commonMain` must not import `android.*` (to be enforced by a detekt `ForbiddenImport` rule once S0-04 adds real code).

### License header check
`checkLicenseHeaders` (`build-logic/.../LicenseHeaders.kt`) runs in every module and in the root (root scripts + build-logic). Every `*.kt`/`*.kts` must start with the exact header (proprietary at first, Apache-2.0 since S5-40, ADR-026). A per-task `allowMpl` flag (default `false`) will accept MPL-2.0-noticed files in a module that holds MPL code (ADR-001 option 3); `sema-*`/`ai-*` keep it `false`. It's wired into `check`.

### Backup
`allowBackup=false`, and `data_extraction_rules.xml` excludes all domains from both cloud backup **and device-to-device transfer** (rule 1, strict reading). Felix confirmed on 2026-12-05 that both stay off. Migration happens through in-app OPML import/export (S1-04) and the local backup (S1-09) instead.

## Consequences
- Felix needs an Android Studio version that supports AGP 9.5 to sync the project. The CLI build doesn't depend on Studio.
- The toolchain is at the leading edge: detekt alpha and Kotlin 2.4/2.5 skew need checking on each bump.
- `player-*` modules are not created until ADR-001 is approved.
