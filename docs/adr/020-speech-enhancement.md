# ADR-020: Speech enhancement: DeepFilterNet3 for noisy speech, EQ for coloured speech

**Status:** accepted (Felix, 2026-12-08, after the listening test: "no clear winner, DFN sounds good"). First step shipped as S3-06a; the gating and the EQ path follow once Felix has a badly recorded show to test with · **Relates to:** PLAN S3-06/S3-07, ADR-019 (YAMNet acoustic pass), S1-12d (playback-thread budget)

## Context
- **Felix (2026-12-08):** consider DeepFilterNet together with `android.media.audiofx.DynamicsProcessing` to upscale and enhance poorly recorded podcasts. His example of a simply recorded show: Vorpolitisch.
- **DeepFilterNet** (v0.5.6, Aug 2023, the latest release):
  - Code and weights are MIT/Apache-2.0.
  - DFN3 runs at 48 kHz: FFT 960, hop 480, 32 ERB gains, plus a deep filter of order 5 on bins 0–95 (≤ 4.8 kHz).
  - Lookahead is 2 frames (40 ms), so the algorithmic delay is 60 ms with the STFT.
  - Weights are about 8.6 MB fp32. The "ll" variant has no lookahead but double the hidden sizes (39 MB).
  - Runtimes: Rust libDF on tract, with a C API (`capi.rs`) and a frame-by-frame streaming API; ONNX exports.
  - No official Android build.
- **The playback thread has no headroom** with the screen off on a little core (S1-12d: 36–40 % after the fix).

## Measurements (S3-06s)
- **Our own glue around the ONNX graphs is correct:**
  - VoiceBank+DEMAND test, 824 utterances: PESQ-WB 1.97 → **3.16**, SI-SDR 8.4 → 18.9 dB. The paper reports 3.17.
  - Glue = STFT, features, feature shift, ERB mask, deep filter. STFT→ISTFT is exact to 1.2e-7.
- **ERB gains alone (no deep filter): PESQ 1.92, worse than the noisy input.** The gains below 4.8 kHz are only trained to be overwritten by the deep filter.
  - So "store the cheap gains, apply them at playback" is out.
  - Storing the deep-filter coefficients would take about 99 k values/s, more than the audio.
- **Pixel 10 Pro, tract, single thread, frame by frame, 60 s file:**

  | Core | RTF |
  |---|---|
  | little (2.25 GHz) | 0.37 |
  | mid (3.05 GHz) | 0.106 |
  | prime (3.78 GHz) | 0.075 |

  - Host M1 with ONNX Runtime on full sequences: RTF 0.105 for the model alone.
  - **Energy was not measured.**
- **Real podcasts (30 excerpts from 13 shows, YAMNet speech/music per 0.975 s):**
  - Produced shows are mostly clean. DFN's local SNR estimate saturates at 35 dB in 18 of 30 excerpts, and on that speech DFN is nearly transparent (SDR ≈ 30 dB, −0.24 dB level).
  - **It removes music:** in music frames the SDR is 0–3 dB, so intros, beds and stings are largely erased.
  - Low local SNR in produced shows comes almost only from music and ads. Chunking into 30 s with 2 s warm-up deviates from whole-file processing by −34 dB (10 s chunks: −31 dB). Audibility not checked yet.
- **Vorpolitisch is not noisy** (local SNR 34.8 dB like the studio shows). Compared with five produced shows (octave power relative to 1 kHz):
  - no high-pass: 63 Hz at −2…−5 dB instead of −9…−27;
  - about +6 dB at 250–500 Hz;
  - about +8 dB at 4–8 kHz.
  - Level range and pause floor are normal, and the room (crude decay-after-offset proxy) is no worse.
  - A matched EQ to the mean of the produced shows (1/3-octave smoothed, ±6 dB, no boosts above 10 kHz) comes out as: −6 dB at 63 Hz, −4…−6 dB at 125–500 Hz, +1 dB at 1 kHz, −5…−6 dB at 4–8 kHz.
- **"Upscaling":** DFN does no bandwidth extension. Narrowband or low-bitrate guests stay band-limited. That would need a separate model class, which was not evaluated.

## Options
1. **DFN in the playback chain (real time).** About 37 % of a little core on top of the playback thread. Risk of dropouts (S1-12d), and continuous battery cost while listening. 60 ms extra latency doesn't matter for playback (we buffer 2 s).
2. **DFN offline during analysis, enhanced audio stored for the stretches that need it**, spliced in at playback. About 6–22 min CPU per hour of audio, plus storage for the enhanced stretches only. Splicing in Media3 is work.
3. **DFN on its own thread just ahead of playback** (a ring buffer, like the 2 s AudioTrack buffer), with gating so it runs only where needed. Same CPU as option 1 where active, but off the playback thread.
4. **No DFN; EQ, de-esser and compressor only** (S3-06 as planned).

## Decision
- **Apply enhancement only where it helps, never across the board.** Gate per stretch or speaker: YAMNet speech and not music (ADR-019's pass), DFN local SNR below about 20 dB, and the per-speaker profile.
- **Coloured speech (the Vorpolitisch case) → matched EQ in `sema-dsp`.** Measure the speech LTAS per speaker during analysis, fit 5–6 biquads (HPF, low-mid cut, presence/de-ess) against a target curve, then the de-esser and gentle compressor from S3-06. Cheap, sample-accurate, follows seeks.
- **Noisy speech → DFN3 via libDF/tract (C API, JNI), behind the `ai-api` boundary like other models.** Start with option 3 (own thread, gated, attenuation limit about 12 dB as the default), and fall back to option 2 if the battery cost is too high.
- **DynamicsProcessing → global, untimed settings only** (free-tier voice boost, night mode). It runs in audioserver after the AudioTrack buffer, so time-varying, per-speaker changes would land up to 2 s late and wouldn't follow seeks.

## Implementation (S3-06a, 2026-12-08)
The first step is deliberately simpler than the decision: a manual switch to test with, no gate yet.
- **Per-podcast switch, no gate.** "Clean up speech" in the podcast menu and in Player → Audio. Sema tier only (SPEAKER_DSP full access). Default off. "Strong" (a global preference) lifts the 12 dB attenuation limit.
- **Option 3.** `SpeechEnhanceProcessor` (first in the sink's chain, before loudness and the limiter) hands blocks to an `EnhanceWorker` thread (THREAD_PRIORITY_AUDIO), which runs the stream and returns aligned output. Back-pressure: at most 250 ms waits for the model; the player buffers ahead instead.
- **Decided at flush.** The switch is read per stream at each flush (new item, seek); changing it while playing seeks in place, so it applies at once with a 40 ms fade (S3-02d). Episodes that are off pass through on the playback thread at no cost.
- **Alignment.** The stream's latency is dropped at the start and flushed with zeros at the end: output frame k is input frame k, so ad marks, chapters and the loudness curve stay in place.
- **Stereo → enhanced dual mono** (DFN3 is mono). Fine for talk; music beds lose their width (and get suppressed anyway).
- **Native side.** `native/sema-dfn` (Rust): libDF v0.5.6 on tract with the DFN3 weights embedded, rubato for 44.1 kHz ↔ 48 kHz, a 5-function JNI API. Built with `native/sema-dfn/build.sh` (NDK, API 31, 16 KB pages); the arm64-v8a `.so` (21 MB) is committed because CI has no Rust toolchain. Other ABIs: the provider reports itself unavailable and the switch does nothing.
- **Behind `ai-api`.** `SpeechEnhancer`/`EnhancerStream`, `CapabilityRouter.speechEnhancer()`; `DfnSpeechEnhancer` in `ai-android-bundled`; `FakeSpeechEnhancer` for tests.

## Consequences
- S3-06 gets two new building blocks: LTAS measurement plus EQ fitting, and a DFN provider. The plan's biquad chain stays.
- **New dependency if accepted:** libDF (Rust) with tract (MIT/Apache-2.0), cross-compiled per ABI, plus about 8 MB of weights. THIRD_PARTY entries on adoption.
- **Open:**
  - Energy per hour on the Pixel, with the switch on (DT-033).
  - Whether chunk or thread restarts are audible.
  - Whether the gate keeps DFN off music reliably enough.
  - 44.1 kHz sources need resampling to 48 kHz and back for DFN.
