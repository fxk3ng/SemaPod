# ADR-008: Episode downloads and storage rules

- **Status:** Accepted (defaults marked *default* are Felix's to change)
- **Date:** 2026-12-06
- **Task:** S1-05

## Context
Listeners need offline episodes; S2's on-device transcription also needs the audio as a local file. Downloads have to survive process death and network changes, respect metered networks and battery, and keep storage bounded without deleting what the user is about to hear. Rule 1 applies: only the enclosure host is contacted; nothing about the user leaves the device.

## Options
1. **Android `DownloadManager` (system service).** Robust and resumable, but files go to shared/external storage. It also gives no control over headers or If-Range semantics, and progress has to be polled through a cursor.
2. **Media3 `DownloadService` + `CacheDataSource`.** Built for DRM/adaptive streams. Downloads live in an opaque cache rather than as plain files, and S2's transcription pipeline would need to read through the cache API.
3. **Own downloader in a WorkManager job.** Plain files, full control over resume, constraints and rules. More code.

## Decision
**Option 3.**

- **Module `player-download`:**
  - **`EpisodeDownloader`:** pure JVM, `HttpURLConnection`. `Accept-Encoding: identity` keeps byte offsets meaningful. Redirects are followed manually (≤ 5), because podcast enclosures typically chain several tracking hops and HttpURLConnection won't cross http↔https.
  - **Resume** sends `Range: bytes=<n>-` + `If-Range: <strong ETag | Last-Modified>`, and only when a validator exists. A 200 instead of 206 means the file changed, so it starts over. A wrong `Content-Range` start or a 416 drops the partial and retries.
  - **Failure classes:** network (retryable), HTTP 5xx/408/429 (retryable), other HTTP, **HTML instead of audio** (parked or expired CDN links), too many redirects, no space.
- **`DownloadRunner`** does one attempt into `<id>.<ext>.part` and renames on success. It writes progress to the DB once a second and keeps validators for the next attempt. Up to 5 attempts with exponential backoff from 30 s.
- **`DownloadWorker`:**
  - Unique work per episode (`download-<id>`, KEEP).
  - Constraints: **unmetered network** (*default*: Wi-Fi only) or any network, plus storage not low.
  - Runs as a **foreground `dataSync` job** with a progress notification, so long downloads aren't killed at WorkManager's 10 min limit. When the system refuses foreground (background start restrictions), the attempt still runs and resume covers a cut-off.
- **Storage:** `filesDir/downloads`. App-private: no storage permission, removed on uninstall, excluded from backup (`allowBackup=false`).
- **`download` table** (schema v3) is the source of truth.
  - `REMOVED` rows remember user deletions, so auto-download doesn't fetch them again.
  - An orphan sweep at app start and after unsubscribe deletes files no live row points to; unsubscribing cascades the rows, not the files.
- **Rules** (`DownloadPolicy`, pure). They run after every feed refresh (via a `LibraryHook`, so player-library doesn't know about downloads), when settings change, and when an episode is played to the end:
  - **Auto-download** is opt-in per show (overflow menu). The **newest N unplayed** episodes are the show's slots (*default* N = 3). A deleted episode keeps its slot, so deleting doesn't pull in an older one.
  - **Delete played** (*default* on).
  - Auto-downloads that fall out of their slots are deleted.
  - **Storage limit** (*default* 4 GB): evict played first, then auto-downloads by oldest publish date, then manual downloads by oldest completion.
  - Episodes in the **queue are never evicted**.
- **Playback** prefers the local file: the player's `LocalEpisodeFiles` is bound to `DownloadManager.localUri`. The switch happens when an item is (re)loaded, not mid-play.

## Consequences
- S2 transcription can read plain local files directly.
- Changing "Wi-Fi only" affects newly queued downloads, not ones already waiting with the old constraint.
- No parallelism cap beyond WorkManager's own executor. That's fine for podcasts; revisit if users bulk-download hundreds of episodes.
- Instrumented test on an emulator passes: the real worker against a local HTTP server, including resume after a dropped connection. **Not measured:** throughput, battery cost, and behaviour under Doze on a real phone (DT-004).
- Follow-ups: per-show "keep N" overrides; download-all for a show; a storage screen listing downloads by size; switching a playing stream to the finished file.
