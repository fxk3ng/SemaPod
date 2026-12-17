# ADR-009: Publisher chapters and transcripts

- **Status:** Accepted
- **Date:** 2026-12-06
- **Task:** S1-07

## Context
Feeds can carry their own chapters and transcripts: a Podcasting 2.0 `podcast:chapters` JSON file, ID3v2 `CHAP` frames inside the MP3, and `podcast:transcript` files (WebVTT, SubRip, P2.0 JSON, P2.0 HTML). F1a puts these in the free tier. S2-03 skips on-device ASR when a usable publisher transcript exists, and S2-07 lets publisher chapters win on placement. So this is the first data in the SEM, and it has to be reliable before S2 builds on it.

## Options
1. **Parse in `sema-core` (pure Kotlin, KMP), fetch and store in Android modules.** The parsers are testable on the JVM and reusable on iOS.
2. **Let Media3 read the ID3 chapters** (its `ChapterFrame` metadata) and parse only JSON/transcripts ourselves. Media3 only sees the tag once playback starts, and only through the player, so the chapter list can't be shown or stored before playing.
3. **Fetch publisher files at feed refresh.** That's one request per episode per refresh for files most users never open, so it costs bandwidth and load on the publishers.

## Decision
**Option 1**, with lazy import.

- **Parsers** (`sema-core/publisher`):
  - `ChaptersJson`: P2.0 v1.2, lenient (string times, a bare array, hidden `toc:false` chapters).
  - `Id3Chapters`:
    - v2.3/v2.4; tag-level and frame-level unsynchronisation; the data-length indicator; extended headers.
    - v2.4 frame sizes wrongly written as plain integers (detected by which reading lands on the next frame).
    - All four text encodings; `CTOC` order. Compressed/encrypted frames are skipped.
  - `Transcripts`:
    - **VTT:** voices; a cue without `<v>` continues the previous speaker; karaoke `<mm:ss.mmm>` tags give exact word times.
    - **SRT** and **HTML:** `<cite>`/`<time>`/`<p>`.
    - **JSON:** word-level segments merge into speaker turns, split on pauses > 1.5 s; phrase-level segments are kept as is.
- **Word times:** `WordTiming.EXACT` when the file gives them. Otherwise `INTERPOLATED`: the cue's span is spread over its words in proportion to characters + 1. That's accurate to about a word, which is enough for tap-to-seek. S2-03 must re-align (forced alignment) before using these times for clip edges or ad boundaries.
- **Chapter normalisation:** sort, drop duplicate starts, close open ends with the next start, and clip ends that overlap the next chapter.
- **Podlove Simple Chapters** (`psc:chapters`, inline in the item; common in German-language feeds):
  - The feed engine parses them.
  - The library stores them on the episode as P2.0 JSON (`episode.inlineChaptersJson`, DB v5), so `ChaptersJson` is the only chapter parser.
- **Import** (`player-library/PublisherImporter`):
  - Runs when an episode becomes current in the player.
  - **Chapters, in priority order:**
    1. The P2.0 JSON file.
    2. Inline Podlove chapters: used when there's no file or it was unusable; no request needed.
    3. The ID3 tag of the *downloaded* file. Only the tag is read, capped at 8 MiB. A stream-only episode is checked again once downloaded.
  - **Transcript:** candidates in the order JSON → VTT → SRT → HTML; the first that parses to ≥ 1 segment wins.
  - **Retry:** each part is fetched once. Network errors, 429 and 5xx leave it open for the next play; 4xx and unparseable files close it.
  - **Limits:** 2 MiB for chapters, 16 MiB for transcripts. Manual redirects (≤ 5); the charset comes from Content-Type.
- **Network:** requests go only to URLs the publisher put in its own feed, with the generic `SemaPod/<version>` User-Agent. No user data is sent. This is feed content under CLAUDE.md rule 1 (like the enclosure), not a new kind of call.
- **Storage** (DB v4, auto-migration 3→4):
  - `publisher_chapter` and `publisher_transcript_segment`.
  - `publisher_import`: the per-part state (`chaptersJsonDone`, `id3Checked`, `transcriptDone`, origin, URL, timing, last error).
  - Word rows are *not* stored yet. S2-01 defines the SEM word table with FTS5 and derives words from the segments, or re-parses.
- **UI (minimal; the full transcript UI is S2-09):**
  - The player shows the current chapter under the title.
  - Tabs: Chapters / Transcript / Bookmarks. The current item is highlighted; tapping an item seeks to it.

## Consequences
- Fixtures are synthetic (in the tests) in the exact shapes of the specs, so there are no licensing questions. Real-feed behaviour was checked on the emulator against one public Buzzsprout feed (JSON chapters + JSON transcript with speakers); see DT-005.
- Found along the way: Media3 ignores `seekTo(ms)` while a restored queue item is unprepared (placeholder timeline, not seekable). `PlaybackController` now falls back to `seekTo(index, ms)`, which also fixes ±15/30 s before the first play.
- **Not handled yet:**
  - Chapter images in the player (needs the S1-01 image loader).
  - Transcript language choice when several languages are offered (the first by format preference wins).
  - Re-import when a publisher replaces a file.
