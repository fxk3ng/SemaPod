# Third-party components

SemaPod's own code is under Apache-2.0 (`LICENSE`, ADR-026). Everything here keeps its own licence.

Every dependency, Gradle plugin and model goes here (CLAUDE.md rule 3). Ask Felix before adding anything GPL, AGPL or "non-commercial".
Where the app shows it (S5-37): Settings → About. `app/src/main/assets/licenses/LIBRARIES.txt` names every Maven group in the APK, and `check<Variant>Notices` fails the build if one is missing. Native parts have their own notices (`SPEAKERS-`, `CLEAN-SPEECH-`, `LAME-NOTICE.txt`, `LiteRT-licences.zip`).
"Ships" = ends up in the APK. "Attribution" = license/NOTICE must appear in the app's About/licenses screen (S5).

## Runtime (ships in the APK)
| Name | Version | License | Ships | Attribution |
|---|---|---|:---:|:---:|
| Kotlin stdlib | 2.4.21 | Apache-2.0 | y | y |
| AndroidX Core KTX | 1.19.1 | Apache-2.0 | y | y |
| AndroidX Activity Compose | 1.13.0 | Apache-2.0 | y | y |
| AndroidX Lifecycle Runtime Compose | 2.11.1 | Apache-2.0 | y | y |
| Jetpack Compose (BOM) — ui, material3, ui-tooling-preview | BOM 2026.12.00 | Apache-2.0 | y | y |
| Dagger Hilt (hilt-android) | 2.61 | Apache-2.0 | y | y |
| kotlinx-coroutines-core (KMP modules) | 1.11.0 | Apache-2.0 | y | y |
| kotlinx-serialization-json (`ai-fake`, `player-discovery`, `sema-core`, `player-library`, `player-backup`) | 1.13.0 | Apache-2.0 | y | y |
| AndroidX Room runtime (`sema-data`, S1-04) | 2.8.5 | Apache-2.0 | y | y |
| AndroidX Media3 ExoPlayer + Session (`player-playback`, S1-06; pulls media3-common, -datasource, -database, -extractor, -decoder, -container; S5-27 uses the datasource cache (`SimpleCache`) and -database for its index; `sema-dsp` uses media3-common directly for AudioProcessors, S3-02d) | 1.11.1 | Apache-2.0 | y | y |
| kotlinx-coroutines-guava (`ListenableFuture` ↔ coroutines for Media3 callbacks; pulls Guava, Apache-2.0, already a Media3 dependency) | 1.11.0 | Apache-2.0 | y | y |
| AndroidX WorkManager (`work-runtime-ktx`, S1-04 feed refresh) | 2.12.0 | Apache-2.0 | y | y |
| AndroidX Hilt: `hilt-work`, `hilt-lifecycle-viewmodel-compose` | 1.4.0 | Apache-2.0 | y | y |
| AndroidX Lifecycle ViewModel Compose | 2.11.1 | Apache-2.0 | y | y |
| Material Design icons: path data of `add`, `palette`, `arrow_back`, `list`, `settings`, `play_arrow`, `pause`, `replay`, `forward`, `bookmark_border`, `queue_music`, `more_vert`, `close`, `bedtime`, `keyboard_arrow_up/down`, `check`, `download`, `graphic_eq`, `skip_next/previous`, `speed`, `tune`, `drag_handle`, `schedule`, `download_done`, `playlist_add`, `check_circle`, `delete`, `chevron_right`, `person`, `refresh`, `settings_backup_restore`, `auto_awesome`, `file_upload`, `equalizer`, `stop`, `repeat`, `content_cut`, `my_location`, `first_page`, `last_page`, `folder`, `zoom_in`, `zoom_out`, `favorite_border` as vector drawables (`ic_*.xml` in app and module res) | — | Apache-2.0 | y | y |
| ML Kit GenAI Speech Recognition (`com.google.mlkit:genai-speech-recognition`) + `genai-common`, `mlkit:common` | 1.0.0-alpha2 / 1.0.0-beta5 / 18.11.0 | **Proprietary: ML Kit Terms of Service** (Google APIs ToS). Free, closed source; the recognizer runs in the OS (AICore), not bundled | y | n (ToS review owed, see ADR-016) |
| AndroidX AppCompat (transitive via `mlkit:common`; not used by our code) | 1.6.1 | Apache-2.0 | y | y |
| Google Play services base/basement/tasks (transitive, ML Kit) | 18.5.0 / 18.9.0 / 18.2.0 | Proprietary: Android SDK / Google APIs terms | y | n |
| Firebase components, annotations, encoders, encoders-json (transitive, ML Kit; dependency injection and serialization only, no Firebase services) | 16.1.0 / 16.0.0 / 16.1.0 / 17.1.0 | Apache-2.0 | y | y |
| Google datatransport `transport-api`, `transport-runtime`, `transport-backend-cct` (transitive, ML Kit). **The Clearcut backend's manifest registration is removed**, so queued events have no backend and are deleted on the phone. The build fails if any backend is registered (`check<Variant>NoTransportBackend`, ADR-016) | 2.2.1 / 2.2.6 / 2.3.3 | Apache-2.0 | y | y |
| Coil 3 (`coil-compose`, `coil-network-okhttp`): artwork loading and caching | 3.6.3 | Apache-2.0 | y | y |
| OkHttp (Coil's network fetcher; artwork requests only) | 4.12.0 | Apache-2.0 | y | y |
| Okio (transitive, Coil/OkHttp) | per Coil 3.6.3 | Apache-2.0 | y | y |
| LiteRT (`com.google.ai.edge.litert:litert`): CPU interpreter for bundled models (`ai-android-bundled`, S3-01f); also used by the bench. The AAR carries a THIRD_PARTY_NOTICE for its native code | 2.4.1 | Apache-2.0 | y | y |
| LAME (libmp3lame, built from the unmodified source in `sema-mp3/src/main/cpp/lame`) | 3.100 | LGPL-2.0-or-later (approved by Felix 2026-12-10) | y (`libmp3lame.so`, its own shared library so it can be replaced) | **y**: notice, link to https://lame.sourceforge.io and the LGPL text under Settings → About → Open-source licences; source location and archive SHA-256 in the notice; the source as built ships in the APK and can be saved from About (S5-30, LGPL §6(a)) (ADR-022) |
| Material Design icon "info" | — | Apache-2.0 | y | n |
| **Google Play Core**: `ai-delivery` 0.1.1-alpha01, `asset-delivery` 2.3.0, `core-common` 2.0.4 (transitive, LiteRT; found in the S5-37 review; SemaPod doesn't use it, and it adds a service and an activity to the manifest) | see left | **Proprietary: Play Core Software Development Kit Terms of Service** | y | n (**Felix to confirm**) |
| ML Kit `genai-schema` (transitive, `genai-prompt`) | 1.0.0-alpha2 | Proprietary: Android SDK licence | y | n |
| Accompanist Drawable Painter (transitive, Coil) | 0.37.3 | Apache-2.0 | y | y |
| Annotations and interfaces without behaviour (transitive): JSR 305, Error Prone, J2ObjC, JSpecify, JetBrains annotations, `javax.inject`, `jakarta.inject` | 3.0.2 / 2.41.0 / 3.1 / 1.0.0 / 23.0.0 / 1 / 2.0.1 | Apache-2.0 | y | y |
| Reactive Streams (transitive) | 1.0.3 | CC0-1.0 | y | n |

## Build-time only (does not ship)
| Name | Version | License | Ships | Attribution |
|---|---|---|:---:|:---:|
| Android NDK (ndk-build, clang) | 28.2.13676358 | Apache-2.0 and others (Android SDK terms) | n | n |
| Gradle (wrapper) | 9.9.3 | Apache-2.0 | n | n |
| Android Gradle Plugin | 9.5.3 | Apache-2.0 | n | n |
| Kotlin Gradle Plugin + Compose compiler plugin + serialization compiler plugin | 2.4.21 | Apache-2.0 | n | n |
| KSP | 2.3.15 | Apache-2.0 | n | n |
| Hilt compiler + Hilt Gradle plugin | 2.61 | Apache-2.0 | n | n |
| AndroidX Hilt compiler (`androidx.hilt:hilt-compiler`, for `@HiltWorker`) | 1.4.0 | Apache-2.0 | n | n |
| Room compiler + Room Gradle plugin (schema export) | 2.8.5 | Apache-2.0 | n | n |
| detekt (Gradle plugin + CLI) | 2.0.0-alpha.7 | Apache-2.0 | n | n |
| ktlint-gradle (org.jlleitschuh) | 14.2.0 | MIT | n | n |
| ktlint | 1.8.0 | MIT | n | n |
| Compose rules for ktlint (io.nlopez.compose.rules) | 0.6.10 | Apache-2.0 | n | n |
| Foojay toolchains resolver | 1.0.0 | Apache-2.0 | n | n |
| CI actions: actions/checkout v7, actions/setup-java v6, gradle/actions v6, actions/upload-artifact v3 (Gitea) and v7 (GitHub), android-actions/setup-android v4 | — | MIT | n | n |
| Compose ui-tooling, ui-test-manifest (debug only) | BOM 2026.12.00 | Apache-2.0 | debug only | n |

## Test only (does not ship)
| Name | Version | License | Ships | Attribution |
|---|---|---|:---:|:---:|
| JUnit 4 | 4.13.2 | **EPL-1.0** (weak copyleft; test-only, not distributed, so no obligation) | n | n |
| kotlin-test | 2.4.21 | Apache-2.0 | n | n |
| kotlinx-coroutines-test | 1.11.0 | Apache-2.0 | n | n |
| AndroidX Test ext JUnit | 1.3.0 | Apache-2.0 | n | n |
| Compose ui-test-junit4 | BOM 2026.12.00 | Apache-2.0 | n | n |
| `libsema_dfn.so` (arm64-v8a, `native/sema-dfn`, S3-06a): DeepFilterNet libDF (`deep_filter`, git rev 978576aa = v0.5.6) with the DFN3 weights embedded, tract 0.19.16, rubato 0.14.1, ndarray 0.15.6, jni 0.21.1 and 104 further crates; full list with licences in `native/sema-dfn/LICENSES.txt` | 0.1.0 (BUILD.txt has the SHA-256) | All permissive: MIT / Apache-2.0 (dual for most), BSD-2-Clause, Zlib, Unlicense, CC0-1.0, Unicode-3.0. No copyleft (checked with `cargo metadata`, 2026-12-08) | y | y |
| Robolectric (Room DAO and repository tests on the JVM) | 4.18.1 | MIT | n | n |
| AndroidX Test core | 1.7.0 | Apache-2.0 | n | n |
| AndroidX Room testing (`MigrationTestHelper`) | 2.8.5 | Apache-2.0 | n | n |
| Media3 test-utils + test-utils-robolectric (fake media sources, `TestExoPlayerBuilder`) | 1.11.1 | Apache-2.0 | n | n |
| AndroidX WorkManager testing (`TestListenableWorkerBuilder`, instrumented download test) | 2.12.0 | Apache-2.0 | n | n |
| AndroidX Test runner (`AndroidJUnitRunner` for instrumented tests) | 1.7.0 | Apache-2.0 | n | n |

## Developer tool `tools/dsp-spike` (S3-06s; host only, never shipped, nothing committed but the scripts)
| Name | Version | License | Ships | Attribution |
|---|---|---|:---:|:---:|
| DeepFilterNet (source, DFN3 ONNX weights; `deep-filter` built from libDF with tract for the Pixel timing) | 0.5.6 | MIT OR Apache-2.0 (code and weights) | n here; ships since S3-06a inside `libsema_dfn.so` (Runtime above) | y |
| tract (via libDF) | 0.19.16 | MIT OR Apache-2.0 | n | y if shipped |
| onnxruntime (Python) | latest at 2026-12-08 | MIT | n | n |
| numpy, scipy | latest | BSD-3-Clause | n | n |
| soundfile (Python; its wheel bundles libsndfile) | latest | BSD-3-Clause; **libsndfile LGPL-2.1** (host only, never linked into the app) | n | n |
| pesq (Python) | latest | MIT wrapper around the **ITU-T P.862 reference code (ITU terms)**; used for measurement on the host only, never shipped | n | n |
| ai-edge-litert (Python; runs the bundled YAMNet on the host) | latest | Apache-2.0 | n | n |

## Developer tool `tools/ai-bench` (S0-02; never shipped, never in the SemaPod APK)
These are listed now because the product will use most of them later (S2+). At that point each moves to "Runtime".
| Name | Version | License | Ships | Attribution |
|---|---|---|:---:|:---:|
| ML Kit GenAI Prompt API (`com.google.mlkit:genai-prompt`) | 1.0.0-beta5 | **Proprietary: ML Kit Terms of Service** (Google APIs ToS). Free, closed source; the Gemini Nano model is provided by AICore and not redistributed by us. Shipped in the app since S3-01 (`ai-android-os`); usage logging goes nowhere (ADR-016) | n | n (ToS review still owed) |
| ML Kit GenAI Speech Recognition (`com.google.mlkit:genai-speech-recognition`) | 1.0.0-alpha2 | **Proprietary: ML Kit Terms of Service** | n (bench) | n (ToS; review before S2) |
| LiteRT-LM Android (`com.google.ai.edge.litertlm:litertlm-android`) | 0.20.1 | Apache-2.0 | n (bench) | y |
| LiteRT NPU runtime for Google Tensor (`com.google.ai.edge.litert:litert-npu-runtime-google-tensor`) | 2.4.1 | Apache-2.0 (AAR bundles a THIRD_PARTY_NOTICE) | n (bench) | y |
| sherpa-onnx Android AAR (GitHub release, SHA-256 pinned in `tools/ai-bench` and `ai-android-bundled`) | 2.0.3 | Apache-2.0 | **y** (S3-03a: classes + arm64 `libsherpa-onnx-jni.so` in the app; notice in About) | y |
| ONNX Runtime (bundled inside the sherpa-onnx AAR) | as bundled | MIT | **y** (S3-03a: arm64 `libonnxruntime.so`; licence in About) | y |
| kotlinx-coroutines-android / -test | 1.11.0 | Apache-2.0 | n (bench) | y |

## Network services (no code shipped; called at runtime)
| Service | Used by | What is sent | Terms | Attribution |
|---|---|---|---|---|
| fyyd search API (api.fyyd.de/0.2) | `player-discovery` (S1-11b) | search terms only; generic User-Agent `SemaPod/<version>`; no key | free public API, no account; operator in Germany | name fyyd as a source in the about screen (courtesy) |
| Apple iTunes Search API (itunes.apple.com/search) | `player-discovery` (S1-11b) | search terms and the store country from the phone's region; generic User-Agent; no key | Apple's iTunes Search API terms (rate limit ~20/min); review before release | review Apple's attribution rules before release |
| Apple podcast charts (rss.marketingtools.apple.com) + iTunes lookup | `player-discovery` (S1-12, Discover) | the country only; generic User-Agent; no key; only while the Directory search type is on | Apple's terms for marketing tools; review before release | review before release |
| Podcast Index API (api.podcastindex.org) | `player-discovery` (S1-03) | search terms, person names, podcast GUIDs; signed with our API key; generic User-Agent `SemaPod/<version>` | free API key from podcastindex.org; review their terms before release | to confirm against their terms before release |

## Declared in the version catalog, not used yet
Media3 Transformer 1.11.1 (clips, S3), Turbine 1.2.1. All Apache-2.0. Each moves into a table above when a module starts using it.

## Models
**Shipped** (in the APK's assets):
| Model | Source | License | Notes |
|---|---|---|---|
| YAMNet, float32 TFLite build (`ai-android-bundled/src/main/assets/models/yamnet.tflite`, 4,126,810 bytes, sha256 `4d8b4a53…4584faf`) | MediaPipe model hosting (`storage.googleapis.com/mediapipe-models/audio_classifier/yamnet/float32/latest/yamnet.tflite`); original from the TensorFlow Models repo (`research/audioset/yamnet`) | Apache-2.0 | Acoustic ad pass (S3-01f, ADR-019): speech and music per 0.48 s. Attribution: y (owed to the licences screen, which does not exist yet) |
| pyannote segmentation-3.0 (ONNX export, fp32 `model.onnx`, SHA-256 pinned archive) | sherpa-onnx releases `speaker-segmentation-models` | MIT (© 2022 CNRS; LICENSE ships next to the model and in About) | **Shipped in the APK since S3-03a** (Felix confirmed the licence, 2026-12-11). Upstream HF repo is gated (click-through); the sherpa export is MIT |
| 3D-Speaker CAM++ VoxCeleb 16 kHz embedding (SHA-256 pinned) | sherpa-onnx releases `speaker-recongition-models` | Apache-2.0 | **Shipped in the APK since S3-03a**: speaker embedding for diarization and voiceprints; notice in About |

The models below are **benchmark-only**: `tools/ai-bench/scripts/prepare_bench_data.py` downloads them to the host and pushes them to test phones. Nothing is committed.
| Model | Source | License | Notes |
|---|---|---|---|
| Whisper tiny / base / small (int8 ONNX export by sherpa-onnx) | github.com/k2-fsa/sherpa-onnx releases `asr-models` | MIT (OpenAI Whisper weights) | Candidate for the bundled ASR fallback |
| Qwen3-0.6B (`.litertlm`) | huggingface.co/litert-community/Qwen3-0.6B | Apache-2.0 | Default bundled-LLM candidate for the bench |
| Qwen3.5-0.8B int8 | litert-community/Qwen3.5-0.8B | Apache-2.0 | LLM shootout |
| Qwen2.5-1.5B-Instruct q8 | litert-community/Qwen2.5-1.5B-Instruct | Apache-2.0 | LLM shootout |
| LFM3-1.7B int8 (Liquid AI) | litert-community/LFM3-1.7B-LiteRT | **LFM Open License v1.0**: §5 excludes commercial use by organisations with ≥ US$10M annual revenue. **Bench only. Ask Felix before any product use** | LLM shootout |
| Gemma 4 E2B-it (generic + Tensor G5 build) | litert-community/gemma-4-E2B-it-litert-lm | Apache-2.0 (Gemma 4 is Apache, unlike Gemma 1–3) | LLM shootout. The G5 file runs only on the `GOOGLE_TENSOR` backend |
| SmolLM3-3B q4 | litert-community/SmolLM3-3B | Apache-2.0 | LLM shootout |
| Phi-4-mini-instruct q8 | litert-community/Phi-4-mini-instruct | MIT | LLM shootout |
| Gemma 1–3 models (`.litertlm`) | huggingface.co/litert-community (gated) | **Gemma Terms of Use**: custom licence with a use policy, not OSI. **Ask Felix before bundling in the product.** The bench only accepts these if you supply them yourself (`--extra-llm`) | Not downloaded by the script |
| Gemini Nano | Provided on-device by AICore (Pixel / supported OEMs) | Google terms (not redistributed by us) | Accessed only through ML Kit GenAI |

## Online data sources (fetched at runtime, not shipped)
| Source | License | Attribution | Use |
|---|---|---|---|
| Wikidata (labels, descriptions, aliases, sitelinks) | CC0 1.0 | n (courtesy only) | S4-06a people lookup: human search and entity data |
| Wikipedia page summaries and intros (TextExtracts plain text, lead image URL) | Text CC BY-SA 4.0; images per file (mostly CC BY-SA / public domain on Wikimedia Commons) | **y**: the person page credits "Text from the Wikipedia article “…”, CC BY-SA 4.0" and the credit opens the article | S4-06a, S5-20 person page. Text is shown unmodified and cached for 30 days; images load from upload.wikimedia.org |
| Podcast Index `search/byperson` | Podcast Index API terms (free with key) | n | S5-19: the person's shows and host evidence; only the name is sent; cached 30 days |
| Open Library author works and covers | Data CC0; covers per publisher, served by the Internet Archive | n (courtesy credit on the page) | S5-20 books, only by the Open Library id from Wikidata (P648) |
| OpenAlex authors and works | CC0 1.0 | n (courtesy credit on the page) | S5-20 research, only by ORCID (P496) or OpenAlex id (P10283) from Wikidata |
| MusicBrainz release groups | Core data CC0 1.0 | n (courtesy credit on the page) | S5-20 albums, only by the MusicBrainz id from Wikidata (P434); one request per person (their 1 request/s limit) |
