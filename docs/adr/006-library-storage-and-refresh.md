# ADR-006: Library storage, feed fetching and refresh

- **Status:** Accepted (one item for Felix to confirm: cleartext HTTP, see Consequences)
- **Date:** 2026-12-05
- **Task:** S1-04

## Context
With no accounts (ADR-001), the subscription list exists only on the phone. It moves between apps and phones as OPML (Settings, via SAF) and, from S1-09, as a local backup. Feeds have to be refreshed by the phone itself, ideally without downloading a 20 MB feed every few hours. Later features (downloads S1-05, playback state S1-06, SEM S2) attach data to episodes, so episode rows need stable identities across refreshes.

## Decisions
1. **One Room database, `semapod.db`, in `sema-data`.**
   - Tables now: `podcast`, `episode`, `episode_transcript`. SEM tables, FTS5 and the vector index join in S2-01.
   - One file means S1-09 can back up one consistent snapshot, and SEM tables can use foreign keys to episodes.
   - Schemas are exported to `sema-data/schemas/` and committed (`semapod.room` convention plugin). Every version bump ships a migration and a migration test. Destructive fallback is never allowed.
2. **Episode identity:**
   - Rows are unique per `(podcastId, stableId)`. `stableId` comes from player-feed: guid, else enclosure URL, else link, else title@date.
   - A refresh upserts in one transaction. Existing rows keep their `id` and `firstSeenMs`.
   - Episodes that disappear from the feed are **kept**: many feeds list only the newest N items, and the user may have downloaded them.
3. **Fetching (`player-feed/fetch`, KMP):**
   - `FeedFetcher` sends `If-None-Match` / `If-Modified-Since` from stored validators. 304 means not modified.
   - For hosts without validators, an FNV-1a 64 hash of the body detects "unchanged", so the database isn't rewritten.
   - Redirects are followed in common code (max 5), so a chain made only of 301/308 hops moves the subscription. A single 302/307 hop keeps the original URL.
   - `itunes:new-feed-url` moves the subscription and drops its validators.
   - 410 marks the feed `gone`: it is never fetched again, but its episodes stay.
   - 401/403/404/other 4xx and 429/5xx/network errors are recorded per feed (`lastError`, `consecutiveFailures`).
   - Bodies are capped at 50 MiB.
   - The Android transport is `HttpURLConnection`: no OkHttp dependency, gzip handled transparently, and `user:pass@` URLs become Basic auth for private feeds.
4. **Refresh scheduling:**
   - One unique WorkManager periodic job. Default every 4 h; the user can choose manual, 1, 2, 4, 8, 12 or 24 h, and "unmetered only".
   - Constraints: network, battery not low.
   - An on-demand queue (`APPEND_OR_REPLACE`) handles "refresh now" and OPML imports.
   - At most 4 feeds are fetched in parallel. Per-feed refreshes are serialised by a mutex, so a pull-to-refresh and the worker can't interleave on the same feed.
   - The worker retries (exponential backoff from 15 min) only when every feed failed, which usually means offline.
5. **Subscribing and importing:**
   - Subscribe-by-URL fetches first and inserts only on success, so a typo never leaves a dead subscription.
   - OPML import inserts placeholder rows (OPML title, folder path) without network access, then queues a background refresh. A 300-feed import returns at once.
   - Export writes nested folder outlines from the stored folder path, so other apps' folders survive a round trip.
6. **Settings storage:** the two refresh preferences live in SharedPreferences. DataStore isn't worth a dependency for two values.
7. **Navigation:** for now, state-based switching between Library, Settings and the podcast page. A navigation library is a lasting choice; it's decided when S1-06 adds the player.

## Options considered
- **OkHttp/Ktor for fetching:** better HTTP/2 and caching, but a dependency, and the KMP fetcher logic already sits behind `FeedHttp`. Swapping the transport later is a one-class change.
- **Deleting episodes that left the feed:** simpler data, but it breaks downloads and history for shows that only publish their last 50 items. Rejected.
- **A separate database per concern (library vs. SEM):** looser coupling, but two files to back up consistently and no cross-database foreign keys. Rejected.

## Consequences
- **Cleartext HTTP is allowed app-wide (`network_security_config.xml`). Felix to confirm.** Many feeds and enclosures are still `http://`, and refusing them makes those shows unplayable. These requests contain only the feed or audio URL and a generic `SemaPod/<version>` User-Agent, so no user data. Anyone on the network path can see which feeds are fetched over http. Alternative: try https first, fall back to http per host.
- Feed hosts see the phone's IP and the generic User-Agent on every refresh (rule 1 allows RSS fetches). There is no per-host jitter yet. A future refinement is to spread fetches across the refresh window.
- `PodcastIndexClient` uses its own small HTTP transport (`player-discovery`). The two transports may be merged later; not worth it yet.
- Not covered yet:
  - Paging through `nextPageUrl`, which is rare and comes later.
  - Respecting `Retry-After`.
  - Per-feed refresh intervals.
  - Artwork display: there's no image loader yet; it comes with S1-01's design work.
- Robolectric (MIT, test-only) is now part of the JVM test setup for Room and repository tests.
