# How SemaPod works

This document explains the inside of SemaPod: the modules, the 16 stages of the analysis with every window and threshold,
the playback sound chain, and what to change to tune it. What the app does for a listener is in the
[README](../README.md).

Every speed in this file was measured on one phone, a Pixel 10 Pro, unless it says otherwise. File paths without a module
are in `sema-core/src/commonMain/kotlin/app/semapod/sema/core/`.

**Contents:** [The whole system](#the-whole-system) · [Modules](#modules-and-what-they-may-depend-on) ·
[How the analysis works](#how-the-analysis-works) · [All windows and hops](#all-windows-and-hops-at-a-glance) ·
[Stage by stage](#stage-by-stage) · [Playback sound](#playback-sound-chain) · [Languages](#languages) ·
[Where the time goes](#where-the-time-goes) · [Quality and speed](#quality-and-speed) ·
[Tuning](#tuning-what-to-change-and-how) · [Network and privacy](#network-and-privacy) · [Decisions](#decisions)

---

## The whole system

```mermaid
flowchart TB
    subgraph NET["Network (only these)"]
        direction LR
        FEEDS["Feeds, artwork,<br/>publisher transcripts"]
        AUDIO["Episode audio"]
        DIR["Directories:<br/>Podcast Index, fyyd, Apple"]
        WIKI["Wikidata, Wikipedia,<br/>Open Library, OpenAlex, MusicBrainz"]
    end

    subgraph UI["app + feature modules: Compose UI"]
        direction LR
        LIB["Library, episodes,<br/>calendar, search"]
        PLAYER["Player, transcript,<br/>speakers"]
        CLIPS["Clip editor<br/>feature-clips"]
        SET["Settings, models,<br/>appearance"]
    end

    subgraph PLAY["Player modules"]
        direction LR
        FEED["player-feed<br/>player-library<br/>player-discovery"]
        DL["player-download"]
        PB["player-playback<br/>Media3 ExoPlayer"]
        CACHE["Stream cache<br/>1 GB"]
    end

    subgraph ANALYSIS["Analysis"]
        direction LR
        WORK["sema-analysis<br/>WorkManager, decode to<br/>16 kHz mono PCM"]
        CORE["sema-core (Kotlin Multiplatform)<br/>pipeline, ads, chapters, speakers,<br/>loudness, prompts"]
    end

    subgraph AI["AI behind one interface"]
        direction TB
        ROUTER["ai-api<br/>CapabilityRouter"]
        OS["ai-android-os<br/>ML Kit speech, Gemini Nano"]
        BUNDLED["ai-android-bundled<br/>YAMNet, pyannote + CAM++,<br/>DeepFilterNet3"]
    end

    DSP["sema-dsp<br/>loudness, voice chain, limiter"]
    DATA[("sema-data<br/>Room + FTS5")]
    VOICES[("Voiceprints<br/>encrypted files, no backup")]

    FEEDS --> FEED
    DIR --> FEED
    WIKI --> LIB
    AUDIO --> DL
    AUDIO --> CACHE
    FEED --> DATA
    DL --> WORK
    CACHE --> WORK
    CACHE --> PB
    DL --> PB
    WORK --> CORE
    CORE --> ROUTER
    ROUTER --> OS
    ROUTER --> BUNDLED
    CORE --> DATA
    CORE --> VOICES
    DATA --> UI
    UI --> PB
    DATA -- "ads, gains, voices" --> PB
    PB --> DSP
    BUNDLED -- "speech clean-up" --> DSP
    DSP --> EAR(["Audio output"])
    CLIPS -- "same sound chain" --> DSP
```

## Modules and what they may depend on

```mermaid
flowchart LR
    app --> features["feature-transcript<br/>feature-speakers<br/>feature-people<br/>feature-clips<br/>feature-dashboard"]
    app --> player["player-feed, -library,<br/>-discovery, -download,<br/>-playback, -backup"]
    app --> analysis["sema-analysis"]
    app --> os["ai-android-os"]
    app --> bundled["ai-android-bundled"]
    features --> core["sema-core"]
    features -- clips only --> dsp["sema-dsp"]
    features -- clips only --> mp3["sema-mp3 (LAME)"]
    player --> data["sema-data"]
    player -- playback only --> dsp
    analysis --> data
    data --> core
    dsp --> core
    core --> api["ai-api"]
    os --> api
    bundled --> api
```

`sema-core` and `ai-api` contain no Android imports. Feature code never calls a model directly: it asks the
`CapabilityRouter`, which tries the system's model first and then a bundled one. The wiring is in
`app/src/main/java/app/semapod/di/` (`AiWiring`, `AnalysisWiring`, `ChapterWiring`, `SpeakerWiring`, `LoudnessWiring`).

---

## How the analysis works

An analysis starts when a download or a fully cached stream is complete, when such an episode starts playing, or when
you ask for it. It has 16 stages. Each starts as soon as the stages it needs are done, so independent ones run side by
side (`pipeline/StageOrder.kt`, ADR-027). Each stores its result with a hash of its inputs, so after a stop it continues
where it was, and only stages whose inputs changed run again. A stage whose own rules changed can keep an older result
that would come out the same (`PipelineStage.keeps`, ADR-031); otherwise every stage after it would run again.

A podcast can also be downloaded only for this (ADR-030): overnight, on Wi-Fi and the charger. As soon as every stage that
listens is done the file is deleted; what is left works on text and finishes when the app is opened.

```mermaid
flowchart TB
    FILE[/"Episode file"/] --> SOURCE["1 SOURCE<br/>usable publisher transcript?"]
    SOURCE --> HEAD["2 HEAD<br/>first 10 min decoded,<br/>first 3 min recognised"]
    HEAD -. "early ads" .-> SKIP(["Player can skip"])
    HEAD --> DEC["Decode to 16 kHz mono<br/>10 min segments, 4 in parallel"]
    DEC --> ACOUSTIC["3 ACOUSTIC<br/>YAMNet 975 ms / 480 ms hop<br/>silences in 10 ms blocks"]
    ACOUSTIC --> SPOTS["4 SPOTS<br/>fingerprints 64 ms / 32 ms hop<br/>against known spots"]
    HEAD --> Q{"Publisher<br/>transcript?"}
    SPOTS -. "where ads are likely" .-> ASR
    Q -- yes --> SYNC["5 SYNC<br/>12 s probes where the<br/>offset changes, finds<br/>inserted ads"]
    Q -- no --> ASR["6 ASR<br/>30 s windows, 2 s overlap,<br/>likely ad regions first"]
    ASR -. "early ads" .-> SKIP
    SYNC --> ADS["7 ADS<br/>LLM, cues, sound,<br/>memory, fusion"]
    ASR --> ADS
    ADS --> SKIP
    ADS --> PRINTS["8 PRINTS<br/>remember this episode's spots"]
    HEAD --> CAST["9 CAST<br/>hosts and guests from the notes<br/>and the opening"]
    ASR --> CAST
    SPOTS --> DIARIZE["10 DIARIZE (optional)<br/>pieces of 10 min at most,<br/>10 s windows / 1 s hop"]
    SYNC --> MERGE["11 MERGE<br/>words + turns = utterances"]
    ASR --> MERGE
    DIARIZE --> MERGE
    MERGE --> NAMES["12 NAMES<br/>who is each speaker"]
    CAST --> NAMES
    MERGE --> LOUD["13 LOUDNESS<br/>400 ms blocks / 100 ms hop"]
    MERGE --> EMBED["14 EMBED<br/>blocks of about 10 s"]
    EMBED --> CHAPTERS["15 CHAPTERS<br/>60 s before vs. 60 s after"]
    ADS --> CHAPTERS
    CHAPTERS --> SUMMARIES["16 SUMMARIES<br/>titles, summaries, quotes"]
    NAMES --> SUMMARIES
```

**Order of work.** Ads come first on purpose: pre-rolls play first, so the head is analysed before the rest is even
decoded, and likely ad regions are recognised before the rest of the episode. Titles and summaries come last.

**Side by side.** The recognizer mostly waits for its audio feed, so speaker recognition runs at the same time. While the
first minutes are recognised, the rest is decoded and analysed. A stage that can't go on holds up only what needs it:
Gemini Nano answers only while SemaPod is in front, but speakers, loudness and text vectors don't wait for it. The system's
recognizer and language model each get one request at a time.

**Streams on mobile data.** The player fetches 10 minutes ahead. A look-ahead (`AheadStage`) analyses each new part
(from 1.5 MB on, about 90 s at 128 kbit/s) with a 90 s overlap, so ads can be skipped before the file is complete.

**Streams of an episode analysed from another copy** (ADR-034). Hosts insert other ads into every fetch, so the
analysis's times don't fit a stream fetched later. `StreamMatcher` matches the stream to the analysed copy by sound
as it is cached, and the ads move to their places in the stream; the stream's own inserted ads are skipped too.

**Four stages exist in the code but are not wired in:** `DECODE`, `VAD`, `LANGID` and `ALIGN`. The consequences matter
for tuning:
- Stages decode on first use, so a separate DECODE isn't needed.
- Without VAD, **speech recognition hears every 30 s window**, also pure music. The language comes from the feed.
- Without ALIGN, publisher transcripts keep their own word times (spread over a cue when the file has only cue times).

### What runs where

| Task | Model | Runs on | Without it |
|---|---|---|---|
| Speech recognition | ML Kit GenAI Speech, Basic mode; Advanced only for languages Basic doesn't know | Android system service | publisher transcripts only |
| Language model | Gemini Nano through ML Kit Prompt (AICore) | system, only while SemaPod is in front | cue words for ads, keyword titles, no summaries |
| Speech and music | YAMNet, float32, 4.1 MB | bundled, LiteRT on the CPU | no sound signal for ads |
| Speakers | pyannote segmentation-3.0 (6 MB) and CAM++ (30 MB) | bundled, sherpa-onnx on the CPU, arm64 | no speakers |
| Speech clean-up | DeepFilterNet3 | bundled, Rust/tract on the CPU, arm64 | no clean-up |
| Text vectors | hashed word stems, 1,024 dimensions | Kotlin, every phone | – |

---

## All windows and hops at a glance

Analysis audio is always **16 kHz, mono, 16 bit** (115 MB per hour, deleted after the analysis).

| What | Window | Hop | Overlap | Per hour of audio |
|---|---|---|---|---|
| Resampler kernel (to 16 kHz) | ≈ 5.0 ms, Kaiser sinc (241 taps at 48 kHz) | 1 output sample | – | 57.6 M samples |
| Silence detector | 10 ms RMS | 10 ms | 0 % | 360,000 blocks |
| YAMNet (speech, music) | 975 ms (15,600 samples) | 480 ms (7,680) | 51 % | ≈ 7,500 inferences |
| ├ its own spectrogram | 25 ms | 10 ms | 60 % | inside the model |
| Music bed under speech | 10 s mean (21 frames) | 480 ms | – | ≈ 7,500 |
| Audio fingerprint | 64 ms Hann (1,024) | 32 ms (512) | 50 % | 112,500 FFTs, ≈ 94,000 hashes |
| Speech recognition | 30 s, heard with 2 s more on each side | 30 s | 4 s heard twice, only between sessions | 120 windows |
| ├ one recognizer session | up to 20 windows = 10 min | – | – | 6 or more |
| ├ audio fed to ML Kit | 100 ms chunks | 100 ms | 0 % | 36,000 chunks |
| Transcript sync, search | 12 s probe | 120 s grid, only where the offset changes; else every 10 min | – | about 9 without inserted ads |
| Transcript sync, ad edge | 16 s probe centred on the edge | bisection, up to 12 rounds | – | per inserted ad |
| Ad search with the LLM | ≤ 1,200 tokens ≈ 3,600 characters, about 4 min of speech | window minus 6 lines | 6 lines | about 15 to 20 calls (calculated) |
| Speaker segmentation (pyannote) | 10 s (160,000) | **1 s** (16,000) | **90 %** | ≈ 3,600 inferences |
| ├ its output frames | 62 ms receptive field (991) | 16.9 ms (270) | – | – |
| Voice features for CAM++ | 25 ms, 80 mel bands | 10 ms | 60 % | – |
| Diarization piece | ≤ 10 min, equal pieces | = piece | 0 % | 6 |
| Loudness (BS.1770-4) | 400 ms | 100 ms | 75 % | 36,000 blocks |
| Chapter blocks | ≥ 10 s of whole utterances | = block | 0 % | up to 360 |
| Topic comparison | 6 blocks before, 6 after (≈ 60 s each) | 1 block | – | up to 360 |
| DeepFilterNet3 (playback, 48 kHz) | 20 ms FFT (960) | 10 ms (480) | 50 % | while listening |

The internals of YAMNet, pyannote, CAM++ and DeepFilterNet3 belong to the trained models. pyannote's 1 s hop is the one
exception: it is a setting of sherpa-onnx (`windowShiftRatio`, default 0.1), and SemaPod doesn't override it.

---

## Stage by stage

### Decode and resample
`sema-analysis/…/audio/MediaCodecPcmStore.kt`, `ParallelDecode.kt`, `SpliceAligner.kt`; `audio/Resampler.kt`

The platform's MediaCodec decodes, the result is mixed to mono, resampled and stored with dither. Files from 20 minutes
on are cut into segments that are decoded in parallel and joined by cross-correlation, because seeking in a VBR MP3
isn't sample-accurate.

| Setting | Value | Where |
|---|---|---|
| Segment length; decoders at once | 10 min; 4 | `Segments.LENGTH_US`, `ParallelDecode.PARALLEL` |
| Lead before a cut; tail after it | 35 s; 1 s | `LEAD_US`, `TAIL_US` |
| Pieces for the first 10 min | 150 s | `HEAD_PIECE_US` |
| Joining: reference; correlation; quietest reference | 1 s; ≥ 0.8; −50 dBFS | `Resume.REF`, `MIN_CORRELATION`, `MIN_RMS` |
| Low pass: −6 dB point; transition; stop band | 7.5 kHz; 1 kHz; 80 dB | `CUTOFF_RATIO`, `TRANSITION_RATIO`, `STOPBAND_DB` |

The passband is flat to 7 kHz and the group delay is zero, so a time in the analysis audio is the time in the episode.

### 1 SOURCE
`pipeline/SourceStage.kt`. A publisher transcript replaces speech recognition when it reaches at least 50 % of the
episode (`MIN_COVERAGE`).

### 2 HEAD and look-ahead
`ads/HeadStage.kt`, `ads/AheadStage.kt`. Decodes the first 601 s (`HEAD_MS`), searches them for known spots and
recognises the first 180 s (`AdRegions.EDGE_MS`) at the fast rate. The look-ahead for streams repeats 90 s
(`OVERLAP_MS`) of the previous step.

### 3 ACOUSTIC
`acoustic/Acoustics.kt`, `ai-android-bundled/…/YamnetTagger.kt`. Stores speech and music probability per 480 ms frame
(8 bit each) and the silences. Music is the largest of four AudioSet classes: music, background music, theme music,
jingle.

| Setting | Value | Where |
|---|---|---|
| Window; hop | 15,600; 7,680 samples | `WINDOW`, `HOP` |
| Interpreters, one thread each | 4 in front, 2 in the background, never more than half the cores | `FOREGROUND_WORKERS`, `WORKERS` |
| Audio read at once | 125 frames = 1 min | `PIECE_FRAMES` |
| Silence | below −45 dBFS for at least 300 ms, in 10 ms blocks | `Silences.FLOOR_DB`, `MIN_MS`, `BLOCK_MS` |

### 4 SPOTS and 8 PRINTS
`ads/Landmarks.kt`, `ads/SpotPrints.kt`. Audio fingerprints from pairs of spectral peaks. Every skipped spot is
remembered; later episodes of any show are searched for it. Works without a transcript and gives exact edges.

| Setting | Value | Where |
|---|---|---|
| FFT; hop; bins | 1,024; 512; 1 to 256 (15.6 Hz to 4 kHz) | `N`, `HOP`, `BINS` |
| Peak neighbourhood | ± 8 frames (256 ms) × ± 12 bins (188 Hz) | `T_NB`, `F_NB` |
| Peak height above the frame's mean | 2.0 in ln, ≈ 17 dB | `THRESHOLD` |
| Pairs per peak; reach | 4; up to 40 frames (1.28 s) and ± 60 bins (938 Hz) | `FAN`, `DT_MAX`, `DF_MAX` |
| A hit needs | 30 landmarks on one offset, at least 5 s | `MIN_HITS`, `MIN_MS` |
| A match snaps to the spot's edge within | 31 frames ≈ 1 s | `EDGE_FRAMES` |
| Remembered | spots of 5 to 180 s from the 100 newest episodes | `MAX_MS`, `SPOT_EPISODES` |
| Confidence of a hit | 0.90 | `CONFIDENCE` |

SPOTS also stores the episode's own landmarks (`StreamMatch.kt`, ADR-034), thinned to one in eight by hash. A stream
of the episode with other inserted ads is matched against them: each stream landmark votes for its shift, per block
of about 10 s; neighbouring blocks with one shift are a piece of the show's own audio.

| Setting (`StreamMatch`) | Value | Name |
|---|---|---|
| Landmarks kept | 1 in 8, by hash (about 70 KB an hour) | `KEEP` |
| Block; votes a shift needs | 312 frames ≈ 10 s; 6 (± 1 frame) | `BLOCK_FRAMES`, `MIN_VOTES` |
| A gap is an inserted ad from | 5 s, if the lengths differ by 1 s or the analysed copy had an ad there | `MIN_INSERT_MS`, `LENGTH_SLACK_MS` |
| Kept at each edge of an inserted ad | 1 s | `MARGIN_MS` |

### 5 SYNC
`sync/InsertionFinder.kt`, `sync/EdgeRefiner.kt`, `sync/TranscriptIndex.kt`. Puts a publisher transcript on the timeline
of your copy of the file. Short probes are recognised and located in the transcript; where the offset jumps, audio was
inserted. Inserted audio only ever adds to the offset, so between two places with the same offset there is nothing to
find, and the search goes on only between different ones. In simulation this recognises about 10 % of the episode.

| Setting (`InsertionFinder.Config`) | Value | Name |
|---|---|---|
| Probe; grid; equal offsets trusted over | 12 s; 120 s; 10 min | `windowMs`, `stepMs`, `trustMs` |
| Probe at an edge; rounds | 16 s; at most 12 | `edgeWindowMs`, `maxRefine` |
| Offsets count as equal within | 6 s | `tolMs` |
| Evidence to find a place | 3 word pairs within 4 s | `minVotes`, `clusterMs` |
| Evidence to confirm a place | 21 nats within ± 3 s | `minConfirmScore`, `confirmTolMs` |
| Kept at each edge for safety | 1 s | `padMs` |

### 6 ASR
`pipeline/stages/AsrStages.kt`, `ads/AdRegions.kt`, `ai-android-os/…/MlKitSpeechAsr.kt`

Window *k* owns `[k·30 s, (k+1)·30 s)` and hears 2 s more on each side. A word belongs to the window that holds its
middle. Up to 20 neighbouring windows share one recognizer session, so inside a session nothing is heard twice. Each
window is stored when it is done.

While the sound analysis still looks for likely ads, the rest of the decoded first 10 minutes is recognised in sessions
of 5 windows (`SHORT_SESSION`).

ML Kit loses words without saying so: it restarts at least every minute and skips audio meanwhile (3 to 7 s were
measured, more while the processor is busy), and now and then it returns nothing for a whole stretch of up to a minute.
So at the end the windows with a gap in their words are recognised once more, and the version with more words stays.

Order: (1) the first 3 minutes, (2) the other likely ad regions, that is music-bed blocks and known spots ± 20 s and the
last 3 minutes, (3) up to 5 rounds that extend a region by 60 s while an ad reaches its edge, (4) everything else, (5) the gaps.

| Setting | Value | Where |
|---|---|---|
| Window; overlap on each side | 30 s; 2 s | `AsrWindows.WINDOW_MS`, `OVERLAP_MS` |
| The same word twice at a border | starts within 300 ms | `JITTER_MS` |
| Windows per session | 20 | `SESSION_WINDOWS` |
| Feed rate, best | 4 × real time, German 8 × | `BEST_SPEED`, `GERMAN_BEST_SPEED` |
| Feed rate, fast | 8 ×, German 12 × | `FAST_SPEED`, `GERMAN_FAST_SPEED` |
| Feed rate, fastest | 12 ×, German 16 × | `FASTEST_SPEED`, `GERMAN_FASTEST_SPEED` |
| Chunk sent to ML Kit | 100 ms of 16-bit PCM | `CHUNK_MS` |
| Ad regions: margin; edges; growth | 20 s; 180 s; 60 s, 5 rounds | `PAD_MS`, `EDGE_MS`, `STEP_MS`, `GROW_ROUNDS` |
| Gap worth a second look | 4 to 70 s without a word, above −45 dBFS; at most 20 windows | `Holes` |
| Recognizer failed silently | 3 empty windows in a row above −45 dBFS | `MIN_RUN`, `MIN_RMS` |

**Languages:** Settings → Models & storage offers every language Android can recognise on this phone. ML Kit has no list of
them, so SemaPod asks it about each of 75 (`SpeechLocales`). ML Kit's Advanced mode, which some newer phones have, is
always fed at 4 ×; it hasn't been tried.

Which rate is used is a setting ([Quality and speed](#quality-and-speed)). Only one session runs at a time: two
at once share Android's speech service and lose words without an error.

### 7 ADS
`ads/AdStage.kt`, `ads/AdFusion.kt`, `ads/AdAcoustics.kt`, `ads/AdMemory.kt`, `ads/TranscriptLines.kt`, `ads/AdCues.kt`

```mermaid
flowchart LR
    W["Words"] --> L["Numbered lines<br/>3 to 20 s"]
    L --> LLM["Gemini Nano<br/>line ranges + sponsor + quote<br/>0.65"]
    L --> MEM["Read heard before<br/>in this show<br/>0.70 to 0.85"]
    L --> CUE["Cue words<br/>code, URL, offer"]
    A["YAMNet + silences"] --> BED["Music-bed blocks<br/>12 to 240 s"]
    F["Fingerprints"] --> SPOT["Known spot<br/>0.90"]
    LLM --> FUSE["Fusion<br/>adds up, at most 0.95"]
    MEM --> FUSE
    CUE --> FUSE
    BED --> FUSE
    SPOT --> FUSE
    FUSE --> D{"≥ 0.80?"}
    D -- yes --> S(["skip"])
    D -- no --> M(["only mark"])
```

| Signal | Effect on the confidence | Where |
|---|---|---|
| Language model alone | starts at 0.65 | `LLM_BASE` |
| Remembered read | starts at 0.70, up to + 0.15 | `MEMORY_BASE`, `MEMORY_SLOPE` |
| Model and memory agree | + 0.10 | `AGREE` |
| Code, sponsor phrase or known sponsor | + 0.20 | `STRONG_CUE` |
| Web address | + 0.15 | `URL_CUE` |
| Offer or small print | + 0.10 | `OFFER_CUE` |
| First or last 10 % of the episode | + 0.05 | `POSITION`, `EDGE_SHARE` |
| Lies in a music-bed block | + 0.10, takes the block's edges | `AdAcoustics.BED` |
| Music-bed block with only a cue | starts at 0.60 | `CUED_BASE` |
| Cue words without a model | starts at 0.50 | `CUES_ONLY` |
| Longer than 4 min | − 0.20 | `LONG_MS`, `LONG_PENALTY` |
| Transcript not synchronised | × 0.8 | `UNSYNCED_FACTOR` |
| Skip from | 0.80 | `SKIP`, `AdRules.MIN_CONFIDENCE` |

| Shape | Value | Where |
|---|---|---|
| Transcript line | 3 to 20 s, or a pause of 1.5 s | `MIN_LINE_MS`, `MAX_LINE_MS`, `PAUSE_MS` |
| Window for the model; overlap; answer | 1,200 tokens; 6 lines; 200 tokens | `MAX_WINDOW_TOKENS`, `OVERLAP_LINES`, `MAX_OUTPUT` |
| Music bed: mean over; on above | 10 s; 0.08 | `SMOOTH_MS`, `BED_ON` |
| Block edges: silence; jingle; snap within | ≥ 1 s; ≥ 0.9 s; 6 s | `SPLICE_MS`, `STING_MS`, `SNAP_MS` |
| Gap closed between two ads; gap that is an ad itself | ≤ 20 s; ≤ 75 s | `TOUCH_MS`, `BETWEEN_MS` |
| Two pieces of one sponsor's read | ≤ 3 min apart | `SAME_SPONSOR_MS` |
| Remembered read | 256 hashes of 3-word groups, half must recur | `SKETCH`, `SHINGLE_WORDS`, `MIN_CONTAINMENT` |

The model must quote words from the lines it names; 70 % of them must really be there (`QUOTE_SUPPORT`).

With *Likely places* ([Quality and speed](#quality-and-speed)) the model reads only the windows with a cue word, a music
bed, a known spot or a remembered read, their neighbours, and the first and last window.

### 9 CAST
`people/CastStage.kt`, `people/CastEvidence.kt`. Reads the title, the show notes and the feed. Of the transcript only
the opening: "<show>, die Schlagzeilen des Tages mit X und Y" names the day's presenters, which shows with rotating
presenters write nowhere else (`people/SpokenOpening.kt`). So CAST waits for the transcript. The model proposes hosts and guests (2,500 characters of notes, 200 tokens of answer); rules check every name against the
text. A person the episode is only about is not a guest. A show that names somebody new in the same place of most
titles names its guests there (`people/TitleHabit.kt`).

The episode page uses the same rules for episodes without an analysis. Wikidata allows about ten requests a minute: the app waits as long as it is told, and finishes the lookup after the page is left. A person matched on Wikidata keeps that match;
it holds in the whole show, and a failed request never replaces it (`app/…/people/PeopleRepository.kt`).

### 10 DIARIZE (off by default)
`ai-android-bundled/…/SherpaDiarizer.kt`, `ChunkLinker.kt`

The episode is cut into equal pieces of at most 10 minutes to limit memory. In each piece pyannote finds up to 3
speakers per 10 s window, CAM++ makes a 512-value voice vector, and clustering groups them. Then the pieces' speakers are
linked by voice.

| Setting | Value | Where |
|---|---|---|
| Piece; threads | ≤ 10 min; 1, 2 or 4 | `CHUNK_MS`, `AnalysisTuning.speakerThreads` |
| Segmentation window; hop | 10 s; 1, 2.5 or 5 s | model metadata; `AnalysisTuning.speakerStepMs` |
| Clustering threshold in a piece | 0.5: too many voices on purpose | `THRESHOLD` |
| Shortest speech; pause that splits | 0.3 s; 0.5 s | `MIN_ON_S`, `MIN_OFF_S` |
| Voice vector from | the longest turns ≥ 0.5 s, 60 s in all | `MIN_TURN_S`, `VOICE_S` |
| Link across pieces; same voice inside one | cosine ≥ 0.50; ≥ 0.75 | `minSimilarity`, `sameVoice` |
| Too little speech to stand alone | < 15 s joins the closest from 0.25 | `minOwnMs`, `FLOOR` |
| Quoted in passing, shown as nobody | < 15 s and < 5 % of the talk | `PassingVoices` |

Measured on three AMI meetings: mean diarization error rate 0.115, 0.22 to 0.30 × real time, up to 700 MB of memory.
That was with a hop of 1 s. On six AMI meetings, scored in 10 min pieces on a Mac, hops of 1, 2.5 and 5 s gave error
rates of 0.188, 0.245 and 0.276 and took 0.10, 0.04 and 0.02 × real time. Both used the earlier threshold of 1.0.

Measured on ten podcasts whose transcripts say who speaks (10 min each, hop 2.5 s, on a Mac): 4 % of the speech goes to
the wrong voice, and the number of speakers is right in all ten. With the threshold of 1.0 it was 11 % and six of ten.
The values were chosen on these ten; six AMI meetings went from 10.2 % to 5.5 % with them (ADR-024).

When a publisher's transcript already names two or more speakers, this stage can be left out (`trustNames`).

### 11 MERGE
`pipeline/stages/SpeakerStages.kt`. Each word gets the turn it overlaps most, or the nearest within 1 s
(`NEAREST_TURN_MS`). A new utterance starts at a speaker change, after a pause of 1.5 s (`MAX_PAUSE_MS`) or at 30 s
(`MAX_UTTERANCE_MS`).

### 12 NAMES
`speakers/SpeakerNaming.kt`, `speakers/NamingEvidence.kt`, `speakers/VoiceBook.kt`. Evidence adds up per speaker and
person; a name needs 0.5 (`MIN_SCORE`).

| Evidence | Weight | Where |
|---|---|---|
| Publisher's label | 1.0 | `SpeakerNaming.name` |
| Introduces themself ("I'm …", "ich bin …") | 0.9 | `INTRO` |
| Voice known from other episodes | 0.5 at cosine 0.60, 1.0 from 0.85, and 0.08 ahead of the next | `VOICE_MIN`, `VOICE_SURE`, `VOICE_MARGIN` |
| Addressed by name | 0.2 each, at most 0.6 | `CALL`, `ADDRESSED_CAP` |
| Welcomes the listeners in the first 4 min | 0.5 for one host, 0.25 each for several | `OPENING_ONE`, `OPENING_SEVERAL`, `OPENING_MS` |
| Is the other of two main speakers when the one who welcomes names the only guest | 0.6 | `GUEST` |
| One host, one guest, two main voices: says "mein Gast", "spreche ich heute mit" (host) or "danke für die Einladung" (guest) in the first 4 min | 0.6 each | `RoleWording` |

A voice is learned from 30 s of speech (`MIN_LEARN_MS`) and a sure name (0.85). A show keeps up to 40 people with 6
episodes each.

### 13 LOUDNESS
`loudness/Bs1770.kt`, `loudness/LoudnessPlan.kt`, `loudness/LoudnessStage.kt`. ITU-R BS.1770-4 with K-weighting
calculated for 16 kHz, 400 ms blocks every 100 ms, gates at −70 LUFS and −10 LU. A block counts for a speaker only when
it lies completely in their turns; overlapping speech counts for nobody.

| Setting | Value | Where |
|---|---|---|
| Target | −16 LUFS | `DEFAULT_TARGET_LUFS` |
| Largest change | ± 15 dB | `MAX_BOOST_DB`, `MAX_CUT_DB` |
| Own gain needs | 20 s of speech, otherwise the episode's gain | `MIN_SPEECH_S` |
| Change between speakers | raised cosine, 100 ms | `DEFAULT_RAMP_MS` |
| Longer gaps get the episode's gain | > 5 s | `LONG_GAP_MS` |

It measures the analysis audio (mono, flat to 7 kHz), not the original stereo file. How far that moves the result hasn't
been measured.

### 14 EMBED and 15 CHAPTERS
`chapters/LexicalEmbedder.kt`, `chapters/TopicSegmenter.kt`, `chapters/ChapterStages.kt`. TextTiling: word use in the
60 s before a point is compared with the 60 s after it; deep valleys become chapter borders. Publisher chapters win when
there are at least two.

| Setting | Value | Where |
|---|---|---|
| Block; comparison window | ≥ 10 s; 6 blocks on each side | `BLOCK_MS`, `WINDOW` |
| Smoothing | 3 blocks | `TopicSegmenter.smooth` |
| A valley counts from | mean − 0.5 σ, and 35 % of the deepest | `CUTOFF_SD`, `MIN_RELATIVE_DEPTH` |
| Shortest chapter | 5 min (`COARSE` 10, `FINE` 2; no setting in the app) | `Granularity` |
| Refinement | ± 4 blocks, 2 passes | `REFINE_BLOCKS`, `REFINE_PASSES` |
| Snap to a pause or speaker change | ± 10 s | `BoundarySnapper.WINDOW_MS` |
| Model check of a border | up to 90 s of text on each side | `SIDE_MS` |
| Ads closer than this are one ad chapter | 20 s | `JOIN_GAP_MS` |

### 16 SUMMARIES
`summary/SummaryStage.kt`, `llm/Chunker.kt`, `llm/MapReduce.kt`, `llm/LlmRunner.kt`. A chapter that fits into one prompt
is summarised at once; a longer one in parts whose notes are then summarised. Quotes are chosen by line number, so their
text always comes from the transcript. Ads are left out.

| Setting | Value | Where |
|---|---|---|
| Input limit | read from the phone; 4,000 tokens on the Pixel 10 Pro | `DEFAULT_TOKEN_LIMIT` |
| Token estimate | 3 characters = 1 token | `CHARS_PER_TOKEN` |
| Share of the limit used for content | 85 % of what the prompt leaves | `BUDGET_FILL` |
| Answers: title; chapter; notes; episode | 32; 160; 160; 256 tokens | `TITLE_MAX_OUTPUT`, `CHAPTER_MAX_OUTPUT`, `NOTES_MAX_OUTPUT`, `EPISODE_MAX_OUTPUT` |
| Further tries after an unusable answer | 2 | `DEFAULT_RETRIES` |
| Sampling | top-k 1 | `MlKitPromptLlm` |

The prompts are in `sema-core/prompts/`. Answers are cached by model and content.

### Scheduling
`sema-analysis/…/Analysis.kt`, `AnalysisWorker.kt`. Started while the app is in front (Android 15 or newer), the analysis
runs as a foreground service without a time limit. Otherwise it runs in slices of 8 min (`SLICE`), cut off at 9.5 min
(`HARD_SLICE`). It pauses when Android reports severe heat and retries after 2, 4, 8 … minutes.

---

## Playback sound chain

```mermaid
flowchart LR
    DEC["Decoder"] --> DFN["Speech clean-up<br/>DeepFilterNet3<br/>(optional)"]
    DFN --> GAIN["Loudness gain<br/>per speaker"]
    GAIN --> HP["High pass"]
    HP --> PRES["Presence bell<br/>3.5 kHz"]
    PRES --> ESS["De-esser<br/>6.5 kHz"]
    ESS --> COMP["Compressor<br/>+ make-up"]
    COMP --> MUSIC["Music gain<br/>−8 dB (optional)"]
    MUSIC --> LIM["True-peak limiter<br/>−1 dBTP"]
    LIM --> FADE["Fade-in after a jump<br/>40 ms"]
    FADE --> SPEED["Skip silence, speed<br/>(Media3)"]
    SPEED --> OUT(["AudioTrack, 2 s buffer"])
```

| Part | Values | Where in `sema-dsp` |
|---|---|---|
| Gain smoothing | one-pole, 5 ms | `ScheduledGain.SMOOTH_MS` |
| Control rate of compressor and de-esser | every 16 samples (0.33 ms at 48 kHz) | `VoiceChain.CONTROL` |
| Level detector; de-esser detector | 10 ms; 3 ms | `LEVEL_MS`, `SIBILANCE_MS` |
| De-esser attack; release | 1 ms; 40 ms | `DE_ESS_ATTACK_MS`, `DE_ESS_RELEASE_MS` |
| Cross-fade between voices | 30 ms | `VoiceShaper.FADE_MS` |
| Limiter look-ahead; release; oversampling | 2 ms; 100 ms; 4 × with 12 taps per phase | `ATTACK_MS`, `RELEASE_MS`, `OVERSAMPLING`, `TAPS_PER_PHASE` |
| Limiter delay | ≈ 2.1 ms | `latencyFrames` |
| Music gain | −8 dB, 400 ms ramps, music of 3 s and more | `MusicBeds` in `sema-core` |

| Preset | High pass | Presence | De-esser | Threshold; ratio; knee; attack; release |
|---|---|---|---|---|
| Voice boost | 80 Hz | + 2.5 dB | – | −26 dB; 2.5:1; 8 dB; 5 ms; 120 ms |
| Night mode | 100 Hz | + 1.5 dB | 6 dB | −28 dB; 4:1; 10 dB; 3 ms; 200 ms |
| Remote microphone | 110 Hz | + 4 dB | 8 dB | −26 dB; 3:1; 8 dB; 5 ms; 120 ms |

DeepFilterNet3 runs at 48 kHz on its own thread with a 960-point FFT, hop 480, 32 ERB bands, deep filtering of order 5
below 4.8 kHz and 2 frames of look-ahead. Its delay is about 60 ms and is compensated. "Gentle" removes at most 12 dB,
"strong" has no limit. One stream takes about 37 % of a small core.

---

## Languages

| What | Languages |
|---|---|
| Transcription | every language Android can recognise on the phone, up to 75 |
| Ads, hosts and guests, introductions, titles from keywords | German, English and Arabic, Catalan, Chinese, Czech and Slovak, Danish, Dutch, Finnish, French, Greek, Hindi, Hungarian, Indonesian and Malay, Italian, Japanese, Korean, Norwegian, Polish, Portuguese, Romanian, Russian, Spanish, Swedish, Thai, Turkish, Ukrainian, Vietnamese |
| Music, known spots, repeated reads, loudness, speakers by voice | any |
| Summaries and the language model's ad search | what Gemini Nano can do; Google names English and Korean as validated |

The word lists are in `text/Lexicons*.kt`, one entry per language (ADR-029). **No native speaker has checked them, and no
real podcast outside German and English has been analysed with them.** Corrections are welcome: change the entry and the
sample sentences in `LanguageSamples.kt`. A new language needs the same two places and a line in `Lexicons.kt`.

Scripts are treated differently (`text/Scripts.kt`): Chinese and Japanese text is compared by pairs of characters, Thai by
four, because neither puts spaces between words. Where a script has no capitals, a name counts only after a label with a
colon, such as "ゲスト：". Names aren't picked out of a Japanese, Chinese or Thai transcript.

---

## Where the time goes

One German episode of 41 min on the Pixel 10 Pro, transcript made on the phone, app in front, on 2026-12-14. One run each
(`docs/analysis-speed.md` has all of them):

| Version and setting | Speakers | Total |
|---|---|---|
| Before the stages ran side by side, recognition *fast* | on, hop 1 s | 15 min 17 s |
| Now, the same values | on, hop 1 s | 12 min 55 s |
| Now, hop 2.5 s, 4 cores | on | 6 min 3 s |
| Now, recognition *fast* (before gaps were filled) | off | 4 min 49 s |

- **With speakers at a hop of 1 s, speaker recognition is the longest part** (about 11 min). It starts after about a minute
  and the transcript and the ads are there after about 5. At 2.5 s it takes about 4 min and ends before the recognizer.
- **Without it, speech recognition is the longest part** (about 4 of 5 min) and is limited by the feed rate.
- Decoding and YAMNet took about 50 s, all language-model stages together about 30 s.
- The battery got up to 5 °C warmer (33 to 38 °C). Battery use hasn't been measured.

---

## Quality and speed

Settings → On-device analysis has a slider with five levels. Each sets all values below; *Advanced* sets them one by one
(`tuning/AnalysisTuning.kt`, ADR-028). The order of the stages never changes.

| Value | Best quality | High quality | Balanced | Fast | Fastest |
|---|---|---|---|---|---|
| Feed rate (German) | 4 × (8 ×) | 4 × (8 ×) | 4 × (8 ×) while charging in the background, else 8 × (12 ×) | 8 × (12 ×) | 12 × (16 ×) |
| Feed rate in likely ad breaks | 4 × (8 ×) | 8 × (12 ×) | 8 × (12 ×) | 8 × (12 ×) | 12 × (16 ×) |
| Feed rate of SYNC's probes | 4 × (8 ×) | 4 × (8 ×) | 4 × (8 ×) | 8 × (12 ×) | 8 × (12 ×) |
| Model searches for sponsor reads | everywhere | everywhere | everywhere | likely places | likely places |
| pyannote hop | 1 s | 1 s | 1 s | 2.5 s | 5 s |
| Speakers named by the publisher | listen anyway | listen anyway | trust the names | trust the names | trust the names |
| Model checks chapter borders | yes | yes | yes | yes | no |

A new setting applies to episodes analysed from then on. Finished analyses stay.

**Battery (ADR-033).** Analyses run at the speed the level sets. An automatic one stops off the charger below 30 % or
with Battery Saver on, and goes on when the phone charges; one started by hand runs as asked. A hot phone pauses
every analysis.

---

## Tuning: what to change and how

Beyond the values above. Ordered by expected effect. These are conclusions from the code and the numbers above; none has been tried unless it
says so.

| Idea | Expected effect | Risk | Where |
|---|---|---|---|
| Skip windows without speech, using the stored YAMNet frames | saves recognition of music and long jingles | a wrongly skipped window loses words | `AsrWindows.plan` already takes speech regions; nothing supplies them |
| Feed rate above *fastest* | directly shortens the largest part | measured for English: 4 % of words lost at 8 ×, 9 % at 12 ×, 12 to 15 % at 16 ×. German held up to 16 × on 10 min of clean speech | `MlKitSpeechAsr.pace` |
| YAMNet hop 960 ms instead of 480 ms | half the inferences | coarser ad edges; smoothing and block lengths depend on it | `YamnetTagger.HOP` |
| More YAMNet interpreters | faster while cores are free | heat; not measured on the phone | `FOREGROUND_WORKERS` |
| Real token counts instead of an estimate (3 Latin letters per token, fewer in other scripts) | larger windows, fewer calls | small gain, the model part is short | `MlKitPromptLlm.countTokens` |
| One pass over the audio for YAMNet, fingerprints and loudness | less reading from storage | more complex stages | `AcousticStage`, `SpotStage`, `LoudnessStage` |

**Already tried without success:** two recognizer sessions at once (they lose words), YAMNet over whole minutes (slower
in the test), several threads inside one YAMNet interpreter (slower).

**Before you change a value**
1. Raise the stage's `version`. Otherwise episodes that are already analysed keep their old result.
2. A prompt is locked by a hash in `PromptLockTest`; raise its version too.
3. Thresholds belong together: `BED_ON` was measured with a 480 ms hop and a 10 s mean.
4. Compare before and after: `scripts/export_ads.sh` and `AdScore` rate ad skipping against labelled episodes, and
   `tools/ai-bench` measures recognition and speakers on the phone. The goals for ads are at least 90 % found and less
   than 2 % of content skipped by mistake. **These goals haven't been measured yet**, because there is no labelled set.

The decisions behind these values are in [`adr/`](adr), mainly 002 (models), 012 (pipeline), 015 (sync), 019 (ads),
020 (clean-up), 023 (streams), 024 (speakers), 027 (stages side by side), 028 (quality and speed) and 029 (languages).

---

## Network and privacy

The app contacts feed, artwork and audio hosts, the podcast directories (search text, country), Wikidata and Wikipedia
and, for people's pages, Open Library, OpenAlex and MusicBrainz. Looking up people sends their names and can be switched
off. Android downloads its speech and language models itself. Everything else stays on the phone. Voiceprints are
encrypted and are in no backup. The full list of hosts is in [privacy-review.md](privacy-review.md).

The microphone permission is required by Android's speech recognition even when it reads a file. SemaPod never records.
The first start asks for it, for notifications and for the models on one page (ADR-032); episodes analysed without
a recognizer are analysed again once there is one.

## Decisions

Choices with a lasting effect are recorded in [`adr/`](adr), each with the options that were considered. More notes:
[analysis-speed.md](analysis-speed.md) (measurements and ideas for speed),
[test-corpus.md](test-corpus.md) (audio used for tests) and [THIRD_PARTY.md](THIRD_PARTY.md) (components and licences).
