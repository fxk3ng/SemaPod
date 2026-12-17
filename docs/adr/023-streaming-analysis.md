# ADR-023: AI analysis for streamed episodes

**Status:** accepted (Felix, 2026-12-11); guard shipped in S5-26, Option B in S5-27 · **Relates to:** ADR-018, ADR-019, CLAUDE.md rule 1

## Context
- **Asked (Felix, 2026-12-11):** which AI analysis features can also serve episodes that are streamed and not downloaded, for example a look-ahead ad skip.
- **Today the analysis needs a downloaded file.**
  - `PcmStore.fingerprint()` is null without one.
  - The first stage that needs audio (HEAD, DECODE) stops the pipeline with `PipelinePaused(NO_AUDIO)`.
  - Only SOURCE (the publisher's transcript) runs. Every later stage, including the text-only SUMMARIES, waits behind DECODE.
- **The player already marks ads in streams from publisher chapters titled as sponsor blocks** (`AdRules`, `SponsorChapters`). Everything else comes from `sem_ad`, so it exists only for analysed downloads.
- **Measured speeds that bound a look-ahead** (`docs/analysis-speed.md`, ADR-019, all on the Pixel):
  - ML Kit Basic ASR runs at about 7× real time, fed at 8×.
  - The acoustic pass and spot fingerprints are cheap next to ASR.
  - Gemini Nano runs only with SemaPod in front (ADR-018). Otherwise the ad pass falls back to cue words.
  - **Not measured:** battery and heat for analysing while streaming.
- **Dynamically inserted ads (DAI):** every fetch of the same URL can carry other spots of other lengths. Positions found in one copy of the file are only valid for that copy.
- **Rule 1 allows audio downloads.** Fetching the stream's own bytes ahead of the play head is the same kind of request as streaming. Nothing about the listener is sent.

## Finding: a skip risk in today's code
1. An episode is downloaded and analysed.
2. Its download is later deleted: "delete played", the storage limit, or by hand.
3. When it is streamed again, `AdMarksSource` still applies the `sem_ad` rows of the analysed file.
4. With DAI, the stream may carry other spots of other lengths, so a skip can land in the content.

The project's own rule is that skipping content is worse than hearing an ad (`AdRules`). **Proposed guard:** while streaming, detected ads are only marked, not skipped. The exception is when the stream's length (HTTP Content-Length, which ExoPlayer knows) equals the size recorded in the analysed file's fingerprint. Sponsor chapters keep working as now.

## What can carry over

| Feature | Without any audio | With the stream's bytes cached (Option B) |
|---|---|---|
| Publisher transcript, publisher chapters | yes (today) | yes |
| Sponsor-chapter ad marks | yes (today) | yes |
| Summary, TL;DR, people from the transcript | yes, if the pipeline lets text stages pass DECODE (Phase 4) | yes |
| AI chapters | titles yes; times only right without DAI | yes, exact |
| Remembered DAI spots (fingerprints) | no | yes, cheap, minutes ahead of the play head |
| Acoustic ad blocks (music, splices) | no | yes |
| Host-read and unknown ads (ASR + ADS) | only from a publisher transcript, times unsafe with DAI | yes, ASR at ~7× real time, with Gemini Nano in front or cue words |
| Transcript search, speakers | publisher transcript only | progressively, all of it once cached |
| Per-speaker loudness, speech enhancement | no | after the whole file is cached (needs whole-episode statistics) |

## Options
- **A. Text only.** Run what needs no audio for streamed episodes: SOURCE and SUMMARIES, plus people. Small change: stages declare whether they need audio, and the runner skips the audio stages instead of pausing. There is no look-ahead skip.
- **B. One fetch: play from a cache and analyse the same bytes.**
  - Streams play through a Media3 `SimpleCache` (`CacheDataSource`). A `CacheWriter` fills the rest of the file ahead of the play head.
  - The pipeline reads the cached bytes through a `MediaDataSource`, so what is analysed is byte for byte what plays, DAI included.
  - A look-ahead loop keeps a window ahead of the play head analysed: by default the next 10 min, running remembered spots, then the acoustic pass, then ASR of ad regions, then the early ad pass. Its results land in `sem_ad`, and the existing skipper uses them unchanged.
  - Once the file is complete, the normal full pipeline runs, as for a download.
  - The cache is not a download: it is capped (LRU) and not listed with the downloads. It is cleared when the episode is played or after some days.
- **C. A second fetch for analysis only.** Rejected: with DAI it analyses other ads than the listener hears.

## Proposed decision
1. **Now:** the skip guard above (small, safety).
2. **Then Option B in phases:**
   1. Play streams through the cache.
   2. `PcmStore` over the cache.
   3. The look-ahead window: spots, acoustic, ASR of ad regions, early ADS.
   4. The full pipeline once the file is complete.
3. **Option A** for episodes that are never fetched ahead (mobile data with the prefetch off).

## Decisions (Felix, 2026-12-11)
1. **Prefetch on mobile data:** only the look-ahead window (about 10 MB per 10 min at 128 kbit/s). Wi-Fi fetches the whole file.
2. **Cache size for streamed audio:** 1 GB, separate from the download limit.
3. **The skip guard:** ship it first (S5-26).

## The guard as built (S5-26)
- **Analysis side:** DECODE and HEAD record the length in bytes of the file they read, as the `audio_bytes` artifact (`AnalysedAudio`).
- **Player side:** every open of an episode's audio goes through a measuring `DataSource` (`PlayedAudio`). Items carry `episode-<id>` as their custom cache key, so the source knows the episode. It records `position + bytes left` and whether the file is local.
- **Rule** (`AudioMatch`): a detected ad skips only if the opened copy has the analysed length. Analyses from before S5-26 have no record; they keep skipping in a downloaded file and only mark in a stream. Before anything was opened, the download decides. Sponsor chapters are not affected.
- **Why length:** a different inserted spot changes the byte count; a byte-identical length after a different DAI fill is possible but unlikely (both spots would need the same encoded size). A content hash would need the whole stream first.

## Consequences
- More audio data on the network than streaming alone, at most one copy of the file per listen. It goes to the same host as the stream, and nothing else is sent (rule 1 holds).
- The look-ahead competes with playback for the CPU. Battery and heat while streaming need a device measurement before any claim (DEVICE_TESTS).
- Gemini Nano's need for the app in front stays: with the screen off, the look-ahead uses fingerprints, acoustic blocks and cue words. Those cover known DAI spots well and new host reads less well.

## Option B as built (S5-27)
- **Cache:** `StreamCache`, a Media3 `SimpleCache` in `noBackupFilesDir/stream-audio`, 1 GB, least recently used out first, keyed `episode-<id>`. The player reads http(s) through it (`CacheDataSource`); local files are read as before.
- **Prefetch:** `StreamPrefetch` in the playback service, for the current item when it is a stream and the analysis would run for it (`StreamPrefetchGate` = auto-analysis allowed).
  - Unmetered network: the whole file in one fetch (`CacheWriter`).
  - Metered: from 30 s before the play head to 10 min after it, estimated from the file's average bytes per ms (`PrefetchPlan`), every 30 s.
  - Up to 5 failures in a row, then it waits until playback starts again.
- **Mixed fills:** an incomplete file whose oldest part is over 24 h old is dropped before it plays again (`forgetIfStale`). A complete file is always one fill.
- **Analysis:** once the file is complete, `StreamCacheListener` starts it (as a finished download does), and playing such an episode does too. The pipeline reads a copy (`StreamAudioCopies`, `filesDir/analysis-stream`), made when needed and deleted when the analysis is complete. Its fixed modification time keeps the input hashes stable across copies.
- **Skips:** the analysed length is the cached file's, and the player opens the same cached file, so S5-26's guard lets those ads skip.
- **Not built yet:** the analysis of the 10-min window itself (spots, acoustic, ASR on a partial file). On mobile data the file becomes complete only once it was listened through, so ads in a first listen on mobile data are only skipped where the publisher marks them. On Wi-Fi the whole file is there within the first minutes, and HEAD (the first 10 min) follows at the analysis speed. S5-27b closes this; see below.


## The look-ahead as built (S5-27b)
- **Trigger:** after each window fetch on metered networks, `StreamCacheListener.grew`. `LookAhead` (app) runs a step if the episode is not downloaded and its file is not complete, the gate allows it, and the cached start grew by at least 1.5 MB (about 1.5 min at 128 kbit/s) since its last step. One step at a time; another episode's step waits for the next window.
- **What it reads:** only the contiguous cached start from byte 0 (`StreamCache.prefixLength`, `getCachedLength`). It is appended to `filesDir/analysis-ahead/<id>-<length>.prefix`. The file is named after the stream's total length, so a different fill starts a new copy. A listen resumed mid-episode on mobile data has a gap at the start: no look-ahead, marks only, as before.
- **Decode:** `GrowingPcm` decodes only what is new. It seeks a few seconds before the stored end and aligns on the stored tail (the resume path of S2-04d, sequential, never parallel: the header's duration is the whole episode's). It was measured on the Pixel 10 Pro with an MP3 from the app's own LAME, cut mid-frame twice: same length as the whole decode (0 samples difference), no whole-sample slip at either splice. A sub-sample phase stays (−0.04 and +0.15 samples at 16 kHz, correlation 0.998 and 0.974 against the whole decode), from the resampler's fresh phase. It doesn't matter for ASR or landmarks. An MP4 with its index at the end can't be opened until it is complete. The step fails, logs and waits; such files get the full analysis only.
- **Stages:** `SOURCE` and `AheadStage`, recorded as HEAD:
  1. Landmarks of what is new, scanned against the remembered spots. It starts 90 s before the last step's end, so a spot cut by the end of the cached part is seen whole. The hits are merged with the earlier ones, the stronger of two overlapping hits of one spot staying, and the early ad pass runs.
  2. `AsrStage.ahead`: the new part recognised fast, grown around early ads, as HEAD does with the first minutes. Windows are stored as ASR's chunks; the window the cached part ends in waits for the next step.
  3. `ahead:until_ms`, and `audio_bytes` = the stream's total length, so S5-26's guard lets these ads skip in the cached stream that is playing.
- **Hand-over:** once the file is complete, the look-ahead's files go and any running step is cancelled first, then the full analysis runs. Its HEAD finds a different input and runs again; ASR reuses the windows recognised in the look-ahead.
- **Not in the look-ahead:** the acoustic pass (music beds, loudness) and the LLM pass over the whole text. Early passes use what the words and the fingerprints give. There is no look-ahead status of its own in the UI.
- **Not measured yet:** battery, heat and how far ahead of the play head the analysis keeps up on a phone (DT-066).
