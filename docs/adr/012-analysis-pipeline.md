# ADR-012: Analysis pipeline orchestration

- **Status:** Accepted
- **Date:** 2026-12-06
- **Task:** S2-02

## Context
PLAN S2-02 asks for a pipeline over stages 0–10 that can be resumed, with:
- a checkpoint per stage and per audio chunk;
- charging, unmetered and thermal constraints;
- a progress Flow, and cancel/resume.

Done means a kill-and-resume test with fakes reaches an identical SEM. Analysing a 1 h episode on a phone takes minutes. Android stops background work freely: there's a 10-minute execution limit, constraints get lost, the user swipes the app away, or the phone gets hot.

## Decision
- **Stage list** (`StageId`, sema-core): SOURCE(0), DECODE(1), VAD(2), LANGID(3), ASR(4), ALIGN(5), DIARIZE(6), MERGE(7), EMBED(8), CHAPTERS(9), SUMMARIES(10).
  - PLAN names the stages only implicitly; this is the order of S2-03…S2-08.
  - New stages are appended only (ads in S3, entities in S4).
  - `key` is the persistent id in `sem_stage`.
- **Stage contract** (`PipelineStage`): `inputHash(ctx)` + `run(ctx, inputHash)`.
  - A stage stores its output and its `StageRecord` together through `SemRepository`.
  - The runner checks afterwards that the record was written.
- **Skip rule:** a stage is skipped when its stored record has the same `version` and `inputHash`.
  - The input hash covers the upstream records (`StageContext.upstreamHash`, FNV-1a 64), so a re-run upstream re-runs everything downstream, and only that.
  - A model change counts only if the stage puts the model id into its hash. That's deliberate: a temporary fallback to a weaker provider shouldn't trigger re-analysis once the better one is back.
- **Chunk checkpoints** (`ChunkStore`, table `sem_chunk`, one row per finished chunk):
  - A long stage skips the chunks it finds, so at most the chunk in flight is lost.
  - The runner clears a stage's chunks once the stage is complete.
- **Pausing** (`RunGuard`): asked before each stage and at every `ctx.checkpoint()`.
  - Android's `AnalysisGuard` pauses when the worker is stopped, or at `PowerManager.THERMAL_STATUS_SEVERE` and above, because WorkManager has no thermal constraint.
  - A paused run returns `Paused`, and the worker returns `Result.retry()`.
- **One resumable worker per episode, not a chain of one worker per stage.** The runner's skip rule gives the same "continue at the next stage" behaviour without passing state between WorkRequests.
  - Unique work `analysis-<episodeId>`.
  - **Background:** charging + unmetered + battery not low + storage not low, KEEP.
  - **On demand:** storage not low, REPLACE (upgrades a waiting background job).
  - **No foreground service** (superseded by ADR-018 for runs started from the app): a stopped run loses at most one chunk. Android 14+ has no fitting FGS type for on-device CPU work before API 35's `mediaProcessing`, and `dataSync` and `specialUse` would be wrong or need Play justification.
- **Progress:** `PipelineProgress` (stage, fraction, overall) goes to `setProgress`. `AnalysisScheduler.state(episodeId)` maps WorkInfo to `Idle / Waiting / Running(stage, overall) / Done / Failed` for the UI.
- **Stage artifacts** (added in S2-04): intermediate outputs that later stages read but the SEM doesn't model go to `sem_artifact` (episode, key, text), written with the stage record in one transaction. Currently `vad` (regions) and `langid` (language windows).
- **No provider right now** (`AiUnavailableException`: model not installed, quota, thermal) makes the worker retry later; any other exception fails it.
- **Module:** `sema-analysis` (Android) holds the worker, scheduler and guard, plus `Set<PipelineStage>` as a Hilt multibinding. Each stage module contributes `@IntoSet`; the set is empty until S2-03.

## Consequences
- **Proven by tests:**
  - **sema-core** (in-memory store, ai-fake providers): killed after 2 of 5 ASR chunks, a fresh runner produces an SEM identical to the uninterrupted run and transcribes only the 3 missing chunks.
  - Unchanged stages are skipped, and an upgraded MERGE re-runs MERGE and EMBED but not ASR. The guard pauses mid-stage, and progress is monotonic.
  - **sema-analysis** (Room + Robolectric): the same against `sem_chunk`, plus scheduler constraints and policies via work-testing.
- **Throughput:** without a foreground service, background analysis runs in WorkManager slices of up to 10 minutes. That's fine for "while charging overnight". For "analyse now" in S2-11, consider an expedited request or the `mediaProcessing` FGS on API 35+, once real stage timings are measured on a phone.
- **Not decided here:** which episodes are auto-analysed. PLAN §1's default is "new downloads of *starred* shows", which needs a starring feature, and the free-tier quota (S4-09) gates `ON_DEMAND`.
