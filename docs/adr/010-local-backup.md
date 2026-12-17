# ADR-010: Local backup and restore

- **Status:** Accepted
- **Date:** 2026-12-06
- **Task:** S1-09

## Context
OS cloud backup and device-to-device transfer are off (rule 1, ADR-003). Users still need to move to a new phone, or recover from a reinstall, without losing subscriptions, listening history, the queue, bookmarks and settings. Later, SEM data (S2+), which is costly to recompute, joins that list. Everything must stay under the user's control: no SemaPod server, no account.

## Options
1. **One zip written through the Storage Access Framework** (the user picks Downloads, a USB stick, or a cloud folder they choose themselves). Restore = pick the file.
2. **Copy the raw DB file.** Not consistent while the app is writing (WAL), and settings would be missing.
3. **Export JSON of every table.** Schema-independent, but every new table needs exporter and importer code, and restore cost grows with the SEM.

## Decision
**Option 1**, with the database copied as SQLite.

- **File** (`semapod-backup-YYYY-MM-DD-HHmm.zip`):
  - `manifest.json`: format 1, DB schema version, app version, created time, podcast and episode counts.
  - `semapod.db`: made with `VACUUM INTO`, a transaction-consistent copy that includes the WAL, taken while the app keeps running.
  - `settings.json`: the allow-listed SharedPreferences files (`playback`, `downloads`, `library_refresh`), typed so Float/Int/Long survive.
  - `subscriptions.opml`: also usable in any other app.
  - Downloaded audio is **not** included, because of its size.
- **Restore is two-phase:**
  1. **Stage:** read only the known entry names (so there's no zip-slip), with a 1 GiB cap per entry. Validate: the manifest is present; format and schema are not newer than this app's (else "update the app first"); `PRAGMA integrity_check` = ok; DB `user_version` = the manifest's; the `podcast` table exists. Then rename into `filesDir/restore-pending`.
  2. **Swap at the next process start:** `StartupRestore.applyIfPending` runs first in `Application.onCreate`, before Hilt injects. So Room, WorkManager and the playback service have nothing open. It deletes the DB + WAL/SHM, copies the backup in, and drops download rows whose file isn't on this phone (and unfinished ones; `REMOVED` rows stay). It then replaces the allow-listed preferences and deletes the pending folder.
  - **Restart:** after the user confirms, the app restarts itself (restart activity task + process exit). An older schema migrates through the normal Room migrations on first open.
- **Failure behaviour:** a rejected file changes nothing. A swap interrupted by process death keeps the pending folder and is retried on the next start.

## Consequences
- **One code path for all data.** New tables (SEM, voiceprints, stats) are backed up without exporter code; only the schema migrations must stay complete, as they already must.
- **Privacy:** the backup contains the whole listening history and, later, SEM data and voiceprints. It goes only where the user saves it, unencrypted. Possible follow-up for Felix: an optional password (AES-GCM, key from PBKDF2/Argon2) before S3 voiceprints land.
- **Not covered:** merging a backup into existing data (restore replaces everything), and a scheduled automatic backup to a chosen folder.
- **Verified:** Robolectric tests (round trip, missing download files, rejection cases including a corrupt DB, a newer schema and path-traversal names). On the emulator through the real DocumentsUI pickers: back up to Downloads, change a setting and add a bookmark, restore; both changes were reverted and the app restarted cleanly.
