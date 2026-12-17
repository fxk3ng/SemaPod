# SemaPod – Implementation Plan for Claude Code

> Version 1.0 · 2026-12-05 · Owner: Felix
> Read `CLAUDE.md` first; its rules override this file.
> Work phase by phase. Inside a phase, do tasks in order unless marked *(parallel ok)*.
> Each task lists **Goal → Steps → Done when**. "Done when" also always includes: build, unit tests and lint pass, and `docs/PROGRESS.md` is updated.

---

## 0. Product summary (context for every task)

| # | Feature | Needs SEM |
|---|---------|:---:|
| F1 | Standard podcast player | – |
| F1a | Publisher transcripts/chapters (Podcasting 2.0) | – |
| F2 | AI chapter marking | ✅ |
| F3 | Ad/sponsor detection + auto-skip | ✅ |
| F4 | AI chapter titles + summaries | ✅ |
| F5 | Cut-and-Sample clips | ✅ (manual works without) |
| F6 | Speaker analysis | ✅ |
| F7 | Speaker-specific audio DSP | ✅ |
| F8 | Host/guest wiki | partly |
| F9 | Dashboard "Listening Brain" (the Today tab; optional, off) | partly |

Everything is free for everyone (ADR-026, 2026-12-13). The paid tier of the first version of this plan is gone.

## 1. Decisions & defaults

Felix has decided the first four items. The **DEFAULT – confirm** items are working assumptions: build with them and don't stall, but don't make them hard to change.

| Topic | Value |
|---|---|
| Platform | Android first (minSdk 31). Keep `sema-core` + `ai-api` KMP-ready for iOS |
| AI compute | On-device only. OS AI first, bundled-model fallback |
| Business model | Free and open source, voluntary support (ADR-026) |
| Languages | Multilingual from launch |
| Launch QA languages | **DEFAULT – confirm:** DE, EN, ES, FR, PT, IT, NL, JA |
| Base app | **Decided by spike S0-01** (Pocket Casts MPL fork vs. fresh Media3 build) |
| Background analysis | **DEFAULT – confirm:** auto-analyze new downloads of *starred* shows when charging + unmetered + thermal OK. Everything else on demand |
| Cross-user data sharing | **DEFAULT – confirm:** none. Leave an interface seam (`SharedIntelligenceSource`) with a no-op implementation |
| Sync | **DEFAULT – confirm:** none in v1. Local export/import of DB + OPML |
| Clip sharing | **DEFAULT – confirm:** share file + text with episode link. No hosted web player |

## 2. Known platform constraints (design around these)

- **ML Kit Prompt API (Gemini Nano):** input must stay under ~4,000 tokens, outputs should be short, and AICore enforces a per-app inference quota. Docs list few validated languages (English, Korean). → Use chunked map-reduce for every LLM job, cache results, and route non-validated languages to the bundled LLM.
- **ML Kit GenAI Speech Recognition:** Basic mode runs on most API 31+ devices; Advanced mode (Gemini Nano) runs on very few devices so far. Word-level timestamps are not guaranteed. → Whisper-class fallback is required, plus a separate alignment step.
- **Gemini Nano** exists only on recent flagships, and emulators have none. → `ai-fake` providers are first-class.
- **Diarization:** there is no OS API. Use bundled models only (pyannote-style segmentation + WeSpeaker embeddings via LiteRT/onnxruntime, or sherpa-onnx).
- **Dynamic ad insertion:** ads differ per download. Detect per file.

Verify each constraint against current docs in spike S0-02. Record any change in ADR-002.

---

## Phase S0 – Spikes & foundations (≈3–4 weeks)

### S0-01 Base app decision → ADR-001
**Goal:** choose between a Pocket Casts Android fork and a fresh Media3 build.
**Steps:**
1. Clone `github.com/Automattic/pocket-casts-android` into a scratch dir outside the repo. Check its license (MPL-2.0), last commit date, open-issue trend, and build health.
2. List every backend dependency: sync, accounts, discover, search, servers, Firebase, analytics, crash reporting. Estimate how much work it takes to remove or replace each one.
3. Check whether a stripped build can play an RSS feed added by URL with no account.
4. Estimate the effort for the fresh path: Media3 + Compose player covering the F1 feature list (§S1).
**Done when:** `docs/adr/001-base-app.md` gives a recommendation with effort estimates, risks and a removal list. **Stop and ask Felix to approve** before S1.

### S0-02 AI capability probe app → ADR-002
**Goal:** know what really runs, and how well, before building on it.
**Steps:**
1. Create a minimal `tools/ai-bench` Android app module.
2. Implement the probe: AICore/Gemini Nano availability + `getBaseModelName()`, ML Kit Speech Recognition modes, LiteRT delegates (GPU, NPU/QNN), RAM, thermal headroom.
3. Run a benchmark harness on a 10-min reference clip per language: ML Kit speech (Basic/Advanced) vs. Whisper (tiny/base/small quantized; whisper.cpp or sherpa-onnx). Record RTF (real-time factor), WER vs. reference transcript, peak RAM, energy estimate, and whether word timestamps are present.
4. Diarization benchmark: DER on 2–4 speaker clips; RTF.
5. LLM benchmark: chapter-title and ad-classification prompts on Gemini Nano vs. a small Gemma-class model via LiteRT-LM. Measure latency, token limits and output quality per language.
**Done when:** the harness runs on the emulator using the fakes/CPU path; `docs/DEVICE_TESTS.md` has step-by-step bench instructions for Felix's phones; and ADR-002 holds the provider matrix template, with any results that could be measured.

### S0-03 Repo skeleton *(parallel ok after S0-01 draft)*
**Steps:** create the module layout from CLAUDE.md, version catalog, Hilt, detekt + ktlint, CI workflow (GitHub Actions: build, test, lint), `docs/` files (PROGRESS, THIRD_PARTY, DEVICE_TESTS, test-corpus), license header check.
**Done when:** `./gradlew assembleDebug test lint` is green in CI on an empty app.

### S0-04 AI interfaces + fakes
**Goal:** freeze the contracts everything else codes against.
```kotlin
// ai-api (KMP, commonMain)
interface AsrEngine {
    val id: String
    suspend fun supports(lang: LanguageTag?): Support          // Full | Degraded | No
    fun transcribe(audio: PcmSource, opts: AsrOptions): Flow<AsrSegment>  // streaming, resumable
}
data class AsrSegment(val words: List<Word>, val lang: LanguageTag, val isFinal: Boolean)
data class Word(val text: String, val startMs: Long, val endMs: Long, val conf: Float)

interface Aligner      { suspend fun align(audio: PcmSource, text: List<AsrSegment>): List<Word> }
interface Vad          { fun regions(audio: PcmSource): Flow<AudioRegion> }      // speech|music|silence
interface LangId       { suspend fun detect(audio: PcmSource, window: TimeRange): LanguageTag }
interface Diarizer     { suspend fun diarize(audio: PcmSource, speech: List<AudioRegion>): DiarizationResult }
data class DiarizationResult(val turns: List<SpeakerTurn>, val embeddings: Map<SpeakerId, FloatArray>)

interface LlmEngine {
    val maxInputTokens: Int
    suspend fun countTokens(text: String): Int
    suspend fun generate(req: LlmRequest): LlmResult            // structured JSON output preferred
    suspend fun supports(lang: LanguageTag): Support
}
interface Embedder     { suspend fun embed(texts: List<String>): List<FloatArray>; val dim: Int }

interface CapabilityRouter {
    suspend fun asr(lang: LanguageTag?): AsrEngine
    suspend fun llm(lang: LanguageTag): LlmEngine
    // … one per task; order = OS → bundled NPU/GPU → bundled CPU
}
interface DeviceCapabilities { suspend fun probe(): CapabilityReport }
```
**Steps:** implement the interfaces above, `ai-fake` providers (deterministic output from fixture JSON), and `CapabilityRouter` with priority rules + unit tests (provider unavailable, language unsupported, quota exhausted → falls back).
**Done when:** router tests cover all fallback paths.

---

## Phase S1 – Player MVP (F1, F1a) (≈8–10 weeks)

Follow ADR-001. For a fork: strip backend, rebrand, then fill gaps. For a fresh build: implement everything below.

| ID | Task | Done when |
|---|---|---|
| S1-01 | Rebrand / package id `app.semapod`, icons, theme (Material You) | No Pocket Casts/AntennaPod strings or assets remain (grep check script in CI) |
| S1-02 | Feed engine: RSS/Atom parse incl. iTunes + Podcasting 2.0 tags (`transcript`, `chapters`, `person`, `soundbite`, `season`, `episode`, `guid`) | Parser unit tests on ≥10 real-world feed fixtures |
| S1-03 | Podcast Index API client (search, trending, by-person, by-guid); key from secrets | Signed-auth unit tests; works without key → feature hidden |
| S1-04 | Subscriptions, OPML 2.0 import/export **in Settings** (SAF file picker; tolerant of other apps' exports), refresh scheduling. No accounts (ADR-001) | Round-trip OPML test + import fixtures exported from ≥ 3 other podcast apps |
| S1-05 | Downloads (WorkManager, rules, storage limits), streaming | Instrumented test with local HTTP server |
| S1-06 | Media3 playback service + MediaSession, notification, speed, silence trim, sleep timer, bookmarks, queue | Manual checklist + service unit tests |
| S1-07 | Chapters: ID3 CHAP + P2.0 JSON; publisher transcripts (VTT/SRT/JSON/HTML) import into SEM | Fixtures parse into `Chapter` / `Word` lists |
| S1-08 | Android Auto, widget, Chromecast *(parallel ok)* | Manual checklist in DEVICE_TESTS |
| S1-09 | Local backup/restore (DB + settings + OPML) from Settings via SAF; replaces OS cloud backup / D2D transfer, which stay off | Restore test |
| S1-10 | ~~Entitlements with debug unlock; Play Billing stub~~ | removed again in S5-39 (ADR-026) |
| S1-12 | Playback settings: skip lengths; earbuds' double/triple press (and "next"/"previous" in the notification, car, watch) skip within the episode or change episodes | Robolectric test; DT-026 |
| S1-20 | Basics from other apps: long-press menus (episodes, podcasts), any episode's transcript without playing or downloading, pinch-to-size library grid, Settings → Player (artwork size, time left, screen on), analysis progress on episode rows and page | Unit test; DT-028 |
| S1-21 | UI/UX pass: episode rows (relative days, play button with progress ring, status icons, no dividers), library rows with latest episode, player (chapter navigator, timeline with chapter gaps and ads, labelled controls, Audio sheet, tabs), episode page (one main button, labelled actions), settings home with pages, transcript highlight, draggable queue; screen render harness | Unit tests, rendered screens; DT-030 |
| S1-22 | Library Journal (Felix 2026-12-08): new episodes as a magazine (lead, pairs, briefs; teaser from the analysis summary or cleaned show notes), Day / Week / Month, category chips from the feed's categories (also for List and Grid), date headings in the List | Unit tests (teaser, sections, recency), migration test, screen renders; DT-035 |
| S1-23 | Keep playing when Bluetooth connects (Felix 2026-12-08): undo a pause the system made as earbuds, a speaker or a car connected (a companion app's connection sound taking the focus; a device switch), setting in Playback | Unit tests (rule), Robolectric with a real player; DT-036 |
| S1-24 | Audio sheet: what needs this episode's analysis (even loudness, ad modes) is greyed out until the analysis made it; skip silence and "clean up speech" say they work right away (Felix 2026-12-08) | Unit tests (readiness) |
| S1-25 | Custom skip lengths (1 s – 10 min) and sleep times (1 min – 12 h): a "Custom…" entry with a number input (Felix 2026-12-08) | Unit tests (input); DT-039 |
| S1-26 | "Continue listening" row at the top of the Library: recently played, unfinished episodes; tap resumes, long press opens (Felix 2026-12-09) | Unit tests; DT-041 |

**Phase exit:** internal Play track build plays any RSS feed with no account.

---

## Phase S2 – Sema Core: pipeline, transcript, chapters, summaries (F2, F4) (≈10–12 weeks)

### SEM data model (`sema-core` + `sema-data`)
```
Episode → transcript: Word{text,startMs,endMs,conf,speakerId?,lang}
        → utterances: Utterance{speakerId,startMs,endMs,text}
        → speakers:   Speaker{id,embedding,label?,personId?,loudness:LoudnessStats}
        → chapters:   Chapter{startMs,endMs,title,summary,source: PUBLISHER|AI|USER}
        → adSegments: Ad{startMs,endMs,type: PREROLL|MIDROLL|POSTROLL|HOST_READ|DAI,sponsor?,confidence,signals}
        → entities:   Entity{type,name,mentions[],wikidataId?}
        → summary, keyTopics[], chunkEmbeddings[]
        → pipelineVersion, stageVersions{stage→modelId}, createdAt
```
Store each stage's output separately, so a single stage can be re-run when a model improves.

| ID | Task | Done when |
|---|---|---|
| S2-01 | Room schema for SEM + FTS5 over words/utterances + simple vector store (brute-force cosine first; ADR if switching) | Migration tests; FTS query test |
| S2-02 | Pipeline orchestrator: stages 0–10 (below) as resumable WorkManager chain; checkpoint per stage + per audio chunk; constraints charging/unmetered/thermal; progress Flow; cancel/resume | Kill-and-resume test with fakes reaches identical SEM |
| S2-03 | Stage 0 source check: use publisher transcript when present; skip ASR, still diarize/align if timing is coarse | Unit test both branches |
| S2-04 | Stages 1–5: MediaCodec decode → 16 kHz mono PCM chunks on disk; VAD; LangID per region; ASR (30 s windows, overlap, de-dup of overlap words); alignment to word timestamps | Fake end-to-end test; real-model path behind provider |
| S2-05 | Stages 6–7: diarization + merge words×turns → utterances | Merge unit tests incl. overlapping speech |
| S2-06 | LLM toolkit: token-budgeted chunker, map-reduce runner, JSON schema output + repair/retry, per-language prompt templates, result cache keyed by (stage, modelId, inputHash), quota-hit fallback | Unit tests with fake LLM incl. malformed JSON |
| S2-07 | Chaptering: embeddings → similarity curve → candidate breaks (TextTiling-style) → snap to pauses/turns → LLM verify/merge per window. Granularity coarse/normal/fine. Publisher chapters win on placement | Golden-fixture tests: boundary F1 within ±15 s ≥ 0.7 on fixtures |
| S2-08 | Titles + summaries: chapter titles (specific, no filler, in episode language), chapter summary (1–2 sentences), episode TL;DR (3 bullets), key quotes with timestamps; optional translation to UI language | Snapshot tests with fake LLM; prompt files versioned in `sema-core/prompts/` |
| S2-09 | Transcript UI: synced auto-scroll, tap-to-seek, speaker colors, search in episode, chapter rail, user edits of chapters (rename/move/merge → USER) | Compose UI tests |
| S2-10 | Library-wide search: FTS + semantic (embeddings) → results as jumpable chapter cards | Search tests on fixture library |
| S2-11 | Progressive results: chapters/ads appear while the pipeline runs; playback works throughout | Manual + Flow tests |
| S2-12 | Chapters on the phone: register MERGE, EMBED, CHAPTERS, SUMMARIES; a lexical fallback embedder; ADS runs before them; the player shows the phone's own transcript and chapters | Chain test; DT-027 |

**Phase exit:** fixture episodes produce useful chapters and summaries via fakes. DEVICE_TESTS covers real phones.

---

## Phase S3 – Ads, speakers, Sema DSP (F3, F6, F7) (≈8 weeks)

| ID | Task | Done when |
|---|---|---|
| S3-01 | Ad detector: fuse signals → confidence. (a) LLM utterance-window classifier (sponsor phrasing, promo codes, URLs; multilingual prompts), (b) acoustic: music-bed on/offset, loudness/spectral jumps, embedding not matching episode speakers, (c) position prior, (d) per-show known-sponsor + ad-read fingerprint memory | Fixture targets: recall ≥ 0.9, false-skip rate < 2 % of non-ad time |
| S3-01e | Ad breaks from the transcript: neighbouring ads close into one break, a spot-sized gap between two skipped ads becomes a spot; disclaimer cue; confidences rounded (0.65 + 0.15 < 0.8 in floats) | Unit tests on the Kettle 23991 break shapes |
| S3-01f | (b) Acoustic pass (ADR-019): YAMNet (bundled, LiteRT) music/speech/jingle per 0.48 s + loudness and silence steps over the whole episode → splice boundaries and music-bounded blocks; ad edges snap to them | Boundary error ≤ 1 s on the fixture breaks; runtime measured on the Pixel |
| S3-01g | (d) Ad audio fingerprints (ADR-019): landmark hashes of skipped spots, matched in every new episode across shows; a hit is an ad with exact edges, no ASR needed. The show promoting itself is never skipped, remembered or printed | A known spot found again in another episode with edges ≤ 0.1 s off |
| S3-01h | Ad-first analysis order (ADR-019): acoustic pass + fingerprint hits → "first investigation" regions → fast ASR of those → ADS; then the rest for chapters; then the full transcript | Ad marks of a 60-min episode ready before the full ASR; measured on the Pixel |
| S3-01i | Follow-ups from 23994: early regions grow while an early ad reaches their edge, head region first; a degraded full pass keeps early skips; a growing spot library doesn't re-scan | Unit tests; Pixel timing |
| S3-01j | Head first: a HEAD stage decodes the first 10 min ahead (segment 0 of the full decode), scans it for remembered spots and transcribes its first minutes fast, with early ad passes | Unit tests; Pixel: time from analysis start to head ads |
| S3-01k | Early ad passes never take back: a pass with the model busy keeps what an earlier early pass found | Unit test; Pixel: 38004 |
| S2-04j | A finished transcript survives upstream changes that don't change its words (the duration the player corrects on first play): ASR stores a content key (audio, language, recognizer, version, speech regions) and only renews its record | Unit test; no re-recognition on the Pixel after a first play |
| S2-04i | Transcription setting Automatic / Fast / Best quality: ML Kit pace from the measured ceiling; Best re-transcribes slowly (or with a better engine later) | Clean pace × WER measurement (de, en) recorded in ADR-002 |
| S2-04k | Parallel decode: long files in 10-min segments, four platform decoders at once, joined by correlation splice | Lag vs ffmpeg constant over a 3.8 h episode; decode time on the Pixel |
| S2-13 | Automatic analysis optional (Felix 2026-12-08): Settings → "Analyse automatically" and a per-podcast switch; queued automatic runs end when switched off; "analyse now" on the analysis page always runs | Migration, worker, scheduler and gate tests; DT-037 |
| S2-14 | Chapter titles: a model busy in the background (AICore BACKGROUND_USE_BLOCKED), out of quota or too hot pauses the title and chapter stages instead of ending them untitled for good (Felix 2026-12-09: "Chapter 1, Chapter 2" on Kettle) | Unit tests; DT-040 |
| S3-02 | Skip behavior: auto / button / mark-only; per-show "support creator" allow-list for host-reads; 10 s undo; 30–80 ms crossfade at skip; timeline markers | Player tests |
| S3-03 | Speaker naming: P2.0 `person` tags → LLM introduction detection → per-show voiceprint library (local, encrypted at rest) → one-tap user confirm/correct | Unit tests per source; delete-person wipes embeddings |
| S3-04 | Speaker features: speaker filter playback (with short context lead-in), "topic X by person A" search (semantic search ∩ speaker), talk-time stats | Tests on fixtures |
| S3-05 | `sema-dsp` loudness alignment: per-speaker integrated loudness (ITU-R BS.1770-4, K-weighting, gating) from diarized segments → gain map → Media3 `AudioProcessor` applying look-ahead gain ramps (default 100 ms, raised-cosine) at turn boundaries; target −16 LUFS default, configurable; true-peak limiter after gain | Offline DSP unit tests: synthetic 2-speaker signal with 12 dB offset → output speaker delta ≤ 1 LU; no clicks (check max sample-to-sample delta); limiter ceiling −1 dBTP |
| S3-06 | Per-speaker profiles: gain trim, HPF, presence EQ (biquads), de-esser, gentle compressor; presets "bad remote mic", "night mode"; global voice boost + music-bed ducking | DSP unit tests per block (frequency response, attack/release) |
| S3-07 | DSP UI: speaker lanes on timeline, before/after loudness, A/B bypass | Compose UI tests |

**DSP note:** Felix is an audio engineer. Write DSP code with explicit sample-rate handling, denormal protection, and no allocation in the audio thread, and document filter designs in code comments.

---

## Phase S4 – Clips, people wiki, dashboard (F5, F8, F9) (≈8–10 weeks)

| ID | Task | Done when |
|---|---|---|
| S4-01 | Clip editor: select by chapter / speaker turn / transcript text range / free waveform range; snap to word boundaries and pauses; zoomable waveform; ±50 ms nudge | UI tests |
| S4-02 | Prehear: looped playback with pre/post-roll, A/B raw vs. processed | Manual checklist |
| S4-03 | Export: fades, optional DSP, cut out ads inside range; M4A/AAC + Opus via Media3 Transformer; metadata with attribution (show, episode, timestamp, link) | Export test verifies duration ±20 ms and metadata |
| S4-04 | Audiogram export: waveform + live captions + cover → MP4 | Test renders 10 s clip |
| S4-05 | Clip library: tags, notes, search, share sheet (file + text + episode link), deep link `semapod://episode/{guid}?t=` | Deep-link test |
| S4-06 | People resolver: candidates from P2.0 `person` + transcript entities → Wikidata entity search/SPARQL → score by name + description vs. transcript context → auto-accept above threshold, else ask user. Wikipedia REST summary in UI language. Cache with TTL; proper User-Agent; rate limits | Tests with recorded HTTP fixtures (no live calls in tests) |
| S4-06a | People v1 (pulled forward, Felix): candidates from `podcast:person`, the show's author and names in titles/show notes → Wikidata humans (P31=Q5) → exact name + description/episode-word overlap + prominence → accept, or ask the listener; Wikipedia summary in the UI language, else English; cache 30 days; on the episode page only when it opens; Settings switch | Unit tests (rules, matcher, JSON fixtures); migration test; DT-029 |
| S4-06b | People: guests addressed in titles ("…, Name?") and introduced in notes ("Name is a …"); strong-source names shown without a Wikidata match; namesakes settled by the show's Wikidata item (P371/P170/P50), Wikipedia co-mention with the other people or the show, a media occupation for hosts, the on-device LLM last (Felix 2026-12-08) | Unit tests with live-shaped fixtures; DT-034 |
| S4-07 | Person card: photo, bio, links, roles, "appears in" (library + Podcast Index by-person), quotes/topics from transcripts, talk time; manual link editing | UI tests |
| S4-08 | Dashboard "Listening Brain" v1: Today strip (queue of unplayed *chapters* sized to the user's usual session length), topic map (topic clusters from chunk embeddings across library; tap → chapters), continue-the-thread, people you listen to, time saved (ads + silence + speed), ask-your-library (semantic search + on-device LLM answer citing chapter cards), clip shelf, listening rhythm heatmap, weekly recap card | Each card has an empty state and works with fake data; dashboard renders < 300 ms from cache |
| S4-09 | ~~Play Billing, quota, paywall~~ | dropped (ADR-026) |
| S4-10 | Model manager UX: language packs download/delete, storage view, "lite" pack | Instrumented test with fake model server |

**Phase exit:** open beta build.

---

## Phase S5 – Hardening & launch
- Performance pass against the targets below, measured by Felix on real devices (DEVICE_TESTS).
- Accessibility (TalkBack, font scaling), localization of UI strings for the QA languages.
- Privacy review: network call audit (list every host contacted; must match CLAUDE.md rule 1), data-safety form draft.
- License review: THIRD_PARTY.md complete, MPL obligations met, model attributions shown in an About screen.

| Target | Flagship | Mid-range |
|---|---|---|
| 60-min episode, full pipeline, on charger | ≤ 10 min | ≤ 30 min |
| Battery for 60-min analysis, unplugged | ≤ 8 % | ≤ 15 % |
| Model storage for 2 languages | ≤ 1.5 GB | lite pack ≤ 600 MB |
| WER vs. reference | within 15 % relative of a cloud Whisper-large baseline | — |

## Phase S6 – iOS (later, don't start)
Reuse `sema-core` + `ai-api` via KMP. Swift/SwiftUI shell. Providers: SpeechAnalyzer/SpeechTranscriber (iOS 26+), Foundation Models framework, Core ML ports of the bundled models. Note only: Pocket Casts iOS is also MPL-2.0.

---

## Test corpus (`testdata/`, see `docs/test-corpus.md`)
- Use only short CC0/CC-BY clips (≤ 3 min each) with reference transcripts, speaker labels, chapter boundaries and ad spans (hand-labelled JSON).
- Coverage: ≥ 2 clips per QA language, 2–5 speakers, one clip with deliberately mismatched mic gains (≥ 10 dB), one with host-read ad, one with inserted DAI-style ad, one bilingual.
- Large real episodes for benchmarking stay on Felix's devices, outside the repo.

## Data sources
RSS + Podcasting 2.0 namespace · Podcast Index API (free key) · Wikidata (wbsearchentities + SPARQL) · Wikipedia REST summary API · model downloads (Play Asset Delivery / own CDN, TBD in ADR). Every other host needs Felix's approval.

## References
- Pocket Casts Android (MPL-2.0): https://github.com/Automattic/pocket-casts-android
- AntennaPod (GPL-3.0, reference only): https://github.com/AntennaPod/AntennaPod
- ML Kit GenAI: https://developers.google.com/ml-kit/genai
- ML Kit Prompt API limits: https://developers.google.com/ml-kit/genai/prompt/android/get-started
- Podcasting 2.0 namespace: https://github.com/Podcastindex-org/podcast-namespace
- Podcast Index API: https://podcastindex-org.github.io/docs-api/
- sherpa-onnx: https://github.com/k2-fsa/sherpa-onnx
- On-device diarization (LiteRT): https://huggingface.co/litert-community/Speaker-Diarization-LiteRT
- Apple SpeechAnalyzer: https://developer.apple.com/documentation/speech/speechanalyzer
