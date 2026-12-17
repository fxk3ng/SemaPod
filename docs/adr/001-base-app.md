# ADR-001: Base app — Pocket Casts fork vs. fresh Media3 build

- **Status:** Accepted — Felix, 2026-12-05 (option 2, fresh build)
- **Date:** 2026-12-05
- **Task:** S0-01

## Context

SemaPod needs a full podcast player (F1, F1a) as the base for the Sema features. PLAN.md gives two options:

- **A. Fork** `Automattic/pocket-casts-android` (MPL-2.0), strip its backend, rebrand it, and add the `sema-*` modules.
- **B. Fresh build** on Media3 (ExoPlayer + MediaLibraryService) + Compose + Room, implementing the S1 list ourselves.

Hard constraints from CLAUDE.md that decide this:

- Rule 1: the only network calls allowed are RSS, Podcast Index, Wikidata/Wikipedia, model downloads and audio downloads.
- Rule 3: MPL obligations.
- Rule 5: no Pocket Casts branding, package ids or endpoints.
- `sema-core`/`ai-api` stay KMP.

## Method

I made a shallow clone (500 commits) of `pocket-casts-android` at `0ee9651` (2026-12-05) in a scratch dir outside the repo. All analysis was static: grep plus reading the code paths. **No code was copied.** The GitHub numbers come from the public REST search API.

**Not done:** a debug build of the fork without secrets. Running a third-party Gradle build was blocked by this environment's permission policy. The build-health section below therefore comes from reading the build scripts. If Felix wants this data point, run `./gradlew :app:assembleDebug` in a clone (needs JDK 21).

## Findings

### Health
| Item | Finding |
|---|---|
| License | `LICENSE.md` = MPL-2.0. A prebuilt binary `com.automattic.pocketcasts:playback:0.4.5` is pulled from a separate repo (`pocket-casts-client-dependencies`); only `features:endofyear` uses it |
| Activity | Last commit 2026-12-05. ~150 commits/month (Sep–Nov 2026), 556 PRs merged since 2026-09-01, 18 distinct authors since September |
| Issues | 299 open. Since 2026-06-01: 21 opened, 22 closed (stable, low inflow) |
| Size | 2,539 Kotlin files. 4 app targets (phone, automotive, wear, tv), 21 feature modules, 22 service modules. Room schema at v99 |
| Stack | AGP 9.5.3, Gradle 9.9.2, Kotlin 2.4.21, KSP, Hilt 2.60.1, Compose BOM 2026.08, Media3 1.11.1. Still carries RxJava 2 interop and a `LegacyPlaybackService` (MediaSessionCompat era) |
| Build | Reads optional Automattic secrets from `~/.a8c-secrets/…/secrets.properties`; missing keys default to `""`. Applies the Sentry Gradle plugin and Develocity build scans, and needs the Automattic S3 Maven repo (`a8c-libs.s3.amazonaws.com`) for Tracks/EventHorizon/encryptedlogging artifacts |

### The deciding finding: the podcast data model is server-centric
The client **does not parse RSS for subscribed podcasts**:

- **Refresh:** `RefreshPodcastsThread` → `ServiceManager.refreshPodcastsSync` → `POST refresh.pocketcasts.com/user/update`. Per-podcast refresh goes through `PodcastRefresherImpl` → `PodcastCacheServiceManager.getPodcastResponse(podcastUuid)` → `GET cache.pocketcasts.com/mobile/podcast/full/{uuid}`.
- **Add by URL / search:** `POST refresh.pocketcasts.com/podcasts/search` (the server ingests the feed).
- **OPML import:** `POST /import/opml` (server side).
- **Show notes and chapters:** `shownotes.pocketcasts.com`.
- **Identity:** a podcast's key is a **server-assigned UUID**, used across the whole DB schema and every repository.

**Consequence:** the client cannot play an RSS feed added by URL without an account or Pocket Casts servers. Even anonymous use calls PC servers for every refresh, which violates rule 1. A fork must replace the identity model (server UUID → feed URL + item GUID) and add a full client-side feed engine, refresh scheduler, OPML import and search. That covers the core of the data layer, not just the edges.

### Removal list (fork option)
| Dependency / area | Where | Effort |
|---|---|---|
| PC podcast servers (refresh, cache, search, OPML, show notes, lists, discover, sharing `pca.st`, web player) | `services:servers`, `services:repositories`, `features:discover`, `features:search`; ~13 hosts in `build.gradle.kts` BuildConfig | **L**: replace with feed engine + Podcast Index; identity model change |
| Account / sync (`SyncManager`, login, Google Sign-In `play-services-auth`) | 130 files reference `SyncManager` | **L** |
| Analytics: Automattic EventHorizon + Tracks + experimentation | EventHorizon in 303 non-test files | **M–L**: mechanical, but touches almost every screen |
| Firebase Analytics + Remote Config | 27 files | M |
| Crash reporting: Sentry plugin + Automattic crashlogging + encryptedlogging | 22 files + build | M |
| Marketing SDK hooks (AppsFlyer docs refs, Meta app id secret) | build + misc | S |
| Plus/Patron subscription tiers (Play Billing, upsells, onboarding) | 66 files | M: replace with `billing/Entitlements` |
| Ads, referrals, chat (server LLM "episode chat"), end-of-year, engage, app review, What's New | 7 feature modules | M: delete modules + nav wiring |
| Server transcripts / bookmark enrich | `TranscriptService`, `PodcastCacheService` | S–M |
| Wear OS, TV targets | `:wear`, `:tv` | S: delete (keep automotive maybe) |
| Branding | 79 XML files with `shiftyjelly`/`pocketcasts`, 23 strings files with "Pocket Casts", icons, deep links; Kotlin package `au.com.shiftyjelly.pocketcasts.*` in all 2,539 files | **M–L** (see risk R2) |
| Build infra: a8c secrets, Develocity, measure-builds, a8c Maven repo, Dangerfile/fastlane | root build | S–M |

### What the fork would give us for free
A mature phone UI, a Media3 player with speed, silence trim, sleep timer, bookmarks, Up Next queue, downloads, notifications, Android Auto, widgets, Chromecast, a client-side transcript parser, and years of edge-case fixes (audio focus, Bluetooth, OEM quirks).

## Effort estimate (engineer-weeks, Claude-assisted, ±40 %)
| S1 task | A: Fork | B: Fresh |
|---|---:|---:|
| Backend removal (sync, analytics, Firebase, Sentry, billing tiers, 7 feature modules, wear/tv, build infra) | 5–7 | – |
| Identity-model swap (server UUID → feed URL/GUID) incl. DB migrations | 3–5 | – |
| S1-01 rebrand + grep-check CI | 2–3 | 0.5 |
| S1-02 feed engine (RSS/Atom/iTunes/P2.0) | 2.5 | 2.5 |
| S1-03 Podcast Index client + search/discover UI | 1.5 | 1.5 |
| S1-04 subscriptions, OPML, refresh scheduling | 1.5 | 1.5 |
| S1-05 downloads | 0.5 | 2 |
| S1-06 playback service, MediaSession, speed, silence trim, sleep timer, bookmarks, queue | 0.5 | 3–4 |
| S1-07 chapters (ID3 CHAP + P2.0) + publisher transcripts → SEM | 1 | 1.5 |
| S1-08 Android Auto, widget, Chromecast | 0.5 | 2–3 |
| S1-09 backup/restore | 1 | 1 |
| S1-10 Entitlements + billing stub | 1 | 0.5 |
| UI polish to a comparable level | – | 2–3 |
| **Total** | **~20–28** | **~18–23** |

The totals overlap, so raw effort doesn't decide this. The risk profile and long-term cost do.

## Risks

**A: Fork**
- **R1, hard fork from day 1.** After replacing the server layer and the identity model, upstream merges become impractical. We'd own 2,539 files of someone else's architecture: RxJava remnants, a legacy media session, and Automattic-specific abstractions.
- **R2, branding vs. package names.** Rule 5 forbids PC "package ids". Changing `applicationId` is easy. Renaming the Kotlin package `au.com.shiftyjelly.pocketcasts` touches every file and creates a whole-repo MPL diff, while keeping it leaves "pocketcasts" in stack traces and the APK. Either way this needs Felix's call.
- **R3, MPL bookkeeping.** Every modified PC file stays MPL, keeps its header, and its source must be made available. The boundary between MPL files and our proprietary `sema-*` code needs ongoing care. This is manageable but permanent.
- **R4, hidden coupling.** It's hard to prove that no PC endpoint survives (rule 1). We would need a network-audit test from S1 on.
- **R5, KMP fit.** The PC data layer is Android-only. SEM persistence and the pipeline would sit beside it, not inside it.

**B: Fresh**
- **R6, player maturity.** Edge cases PC solved over years (audio focus, BT headsets, OEM background kills, Auto quirks) must be rediscovered. Mitigation: Media3 `MediaLibraryService` covers much of it, plus the DEVICE_TESTS checklist. We can read PC (MPL, read-only reference is allowed) for how it solves specific problems.
- **R7, UI polish.** A first-pass UI will look plainer than PC. Mitigation: Material 3 defaults, and a design pass in S5.
- **R8, schedule.** Feature parity with PC is not a goal. S1 targets the F1 list only.

## Options considered
1. **Fork Pocket Casts** (strip, rebrand, hard fork).
2. **Fresh Media3 build**, using PC and other permissively licensed apps as read-only references.
3. **Hybrid:** fresh build, plus selective reuse of individual PC files under MPL where one clearly saves time (e.g. a self-contained parser). Each reused file keeps its MPL header and stays MPL, recorded in THIRD_PARTY.md. CLAUDE.md rule 3 allows this.

## Decision
**Option 2 (fresh Media3 build). Option 3's selective MPL reuse is allowed case by case, each instance approved by Felix and logged in THIRD_PARTY.md.**

Rationale:
- PC's value is its client-plus-server product. Rule 1 removes the server half, and the server assumption runs through the data layer (identity, refresh, search, OPML, show notes).
- Effort is roughly equal, but the fresh path produces an architecture designed around the SEM, KMP-ready, without a permanent MPL boundary and without the R2 package-name problem.
- The things PC does better (playback edge cases, polish) are exactly what Media3 now provides much of, and PC remains a legal reference for reading.

## Consequences
- S1 follows the "fresh build" branch: all S1-01…S1-10 tasks are implemented in new modules (`player-*` naming defined at S1 start).
- No `au.com.shiftyjelly` / `pocketcasts` identifiers, hosts or assets ever enter the repo. The S1-01 grep check enforces this.
- DEVICE_TESTS gains a playback edge-case checklist (audio focus, BT, Doze, Auto) in S1-06/S1-08.
- Any PC file reused later needs an entry in THIRD_PARTY.md and keeps its MPL-2.0 header (option 3).

## Approval notes (Felix, 2026-12-05)
- **No accounts, ever.** A podcast app is not a platform: no sign-in, no server-side user state, no sync service. All state is local.
- **All AI on device** (restates CLAUDE.md rules 1–2).
- **Follow the interchange standards instead of a backend.** Users must be able to bring subscriptions from other apps and take them out again:
  - **OPML 2.0 import/export in Settings** is a required S1 deliverable (S1-04). It is the format every major podcast app exports. Import must accept real-world exports from other apps: tolerate a missing `type="rss"`, nested category outlines, `xmlUrl`/`url` variants, duplicates, and non-UTF-8 encodings declared in the XML prolog.
  - Android OS cloud backup and device-to-device transfer stay **off** (rule 1). A user moves to a new phone through SemaPod's own export: OPML for subscriptions, plus the full local backup (DB + settings) from S1-09. Both live in Settings and are written via the Storage Access Framework, so the user decides where the file goes.
