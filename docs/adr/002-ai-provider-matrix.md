# ADR-002: On-device AI provider matrix

- **Status:** Proposed. Pixel 10 Pro (Tensor G5) fully measured on 2026-12-05. A second device class (non-Tensor, mid-range) and the full 8-language ASR run are pending (DEVICE_TESTS DT-001) before this is Accepted.
- **Date:** 2026-12-05
- **Task:** S0-02

## Context
CLAUDE.md rule 2: every AI task goes through `ai-api`, and the `CapabilityRouter` tries **OS provider → bundled model on NPU/GPU → CPU**. To fill the router's tables we need to know what actually runs on real phones, and how well: availability, quality (WER, DER, task accuracy), speed (RTF, latency), memory, energy and thermals. PLAN §2 lists platform constraints that S0-02 has to verify.

The harness is `tools/ai-bench`, a developer app that never ships. It has no network permission and is driven by adb or buttons. It writes one JSON report per run. Bench data comes from `tools/ai-bench/scripts/prepare_bench_data.py` and stays out of the repo (test-corpus.md, "Benchmark data").

### Method
| Metric | Definition |
|---|---|
| WER / CER | Levenshtein S+D+I over reference tokens after NFKC, lowercase and punctuation strip. CER (characters) for ja/zh/th/lo/km/my, WER otherwise. Reference = FLEURS normalized transcription |
| RTF | wall time / audio duration, for transcribe or diarize only. Model load time is reported separately (`loadS`) |
| DER | (miss + false alarm + confusion) / scored speech. Frame-based (10 ms), 0.25 s collar, overlap scored, optimal speaker mapping (Hungarian). Run twice per clip: threshold clustering and oracle speaker count |
| LLM | Fresh conversation per case, greedy / temperature 0–0.2, JSON-only prompts. Ad classification: accuracy against labelled snippets (18 cases, 8 languages, incl. host-read ads and a product-mention-but-not-ad trap). Chapter titles: JSON validity and word count, with output kept for manual review. Latency, TTFT, prefill/decode tok/s where the engine reports them |
| Peak RSS | VmRSS of the bench process, sampled every 50 ms. **AICore runs out of process**, so Gemini Nano and ML Kit speech memory is *not* included |
| Energy | Battery charge-counter delta × nominal voltage. Only valid unplugged; reported as null while charging |
| Thermal | PowerManager thermal status and 10 s headroom forecast, before and after each row |

## Options (per capability)
| Capability | OS provider | Bundled NPU/GPU | Bundled CPU |
|---|---|---|---|
| ASR | ML Kit GenAI Speech Recognition, Basic (platform recognizer) / Advanced (Gemini Nano) | LiteRT Whisper (GPU/NPU delegates) | Whisper tiny/base/small int8 via sherpa-onnx (ONNX Runtime) |
| Diarization | none (no OS API) | LiteRT port of segmentation + embedding (later) | pyannote seg-3.0 + CAM++ embedding + clustering via sherpa-onnx |
| LLM (titles, ad classification, summaries) | Gemini Nano via ML Kit Prompt API | LiteRT-LM on GPU / NPU. Shootout of 8 models: Qwen3-0.6B, Qwen3.5-0.8B, Qwen2.5-1.5B, LFM3-1.7B, Gemma 4 E2B (generic + Tensor G5 build), SmolLM3-3B, Phi-4-mini | LiteRT-LM CPU, same models |
| Embeddings, LangId, VAD | (S0-04 / S2 scope, not benchmarked here) | | |

## PLAN §2 constraints, checked against current docs (2026-12-05)
| Constraint in PLAN | Status | Notes |
|---|---|---|
| Prompt API input < ~4,000 tokens, short outputs | **Confirmed, but read it at runtime.** | The bench logs `getTokenLimit()` per device. Docs advise ≤ 256 output tokens. Design stays chunked map-reduce |
| Per-app inference quota | **Confirmed.** | AICore enforces per-app quotas. Long-term overuse returns `PER_APP_BATTERY_USE_QUOTA_EXCEEDED`, so the router must treat it as "fall back to bundled", not as an error |
| Prompt API validated languages: English, Korean | **Confirmed.** | Other QA languages route to the bundled LLM unless the bench shows acceptable quality per language |
| Speech Basic on most API 31+ devices; Advanced on very few | **Confirmed.** | Advanced: Pixel 10 series (+ some Nano chipsets). Basic locales are mostly *beta*. On our Pixel 10 Pro only de-DE Basic was installed; everything else was DOWNLOADABLE |
| Word timestamps not guaranteed | **Refined.** | `enableWordTiming` returns a **start offset per word only, no end time**. Word end times need an aligner or the next word's onset. Bench records `timing = START_ONLY` |
| Gemini Nano only on recent flagships, none on emulator | **Confirmed.** | Pixel 10 Pro: Prompt API was `DOWNLOADABLE`; the bench's download (allowed host) succeeded and reported `nano-v4-full`. FAST/PREVIEW variants `UNAVAILABLE` |
| No OS diarization API | **Confirmed.** | |

## Provider matrix

### Device: Pixel 10 Pro / Tensor G5 / 16 GB / Android 17 (API 37), 2026-12-05
Reports: `bench-20261205-150026` (main run, killed by LOW_MEMORY at LFM3 on "NPU"), `-212127` (ML Kit speech variants, Gemma 4, SmolLM3, Phi-4), `-214816` (with the Tensor NPU runtime), `-215630` (SmolLM3 rerun), `-220303`/`-220738`/`-221029` (generic models on the NPU path, one per run), plus the morning's ASR/diarization runs. Summarised with `tools/ai-bench/scripts/summarize_report.py`. **The phone was on the charger for every run, so there are no energy numbers.** Thermal status stayed at 0 (none) throughout.

**ASR** (FLEURS nl, read speech)

| Provider | Audio | WER | RTF | Peak RSS | Timing | Notes |
|---|---|---|---|---|---|---|
| ML Kit Basic, STREAMING, fed at 4× real time | 120 s | **0.165** | 0.28 (pacing-bound) | 393 MB* | start only | best result |
| ML Kit Basic, fed at 1× | 120 s | 0.162 | 1.03 | 327 MB* | start only | same accuracy as 4× |
| ML Kit Advanced (Gemini Nano), 4× | 120 s | 0.492 | 0.35 | 333 MB* | start only | degrades when fed fast |
| ML Kit Advanced, 1× | 120 s | 0.212 | 1.03 | 339 MB* | start only | |
| ML Kit, whole file in STREAMING mode | 120 s | – | – | – | – | `ERROR_TYPE_AUDIO_BUFFER_OVERFLOW` |
| ML Kit, ONE_SHOT mode | 120 s | – | – | – | – | rejects `enableWordTiming` |
| Whisper base int8, sherpa-onnx CPU 4t | 600 s / 120 s | 0.474 / 0.662 | 0.14–0.15 | 985 MB | **none** | engine returned 0 timestamps |
| Whisper tiny int8, CPU 4t | 600 s / 120 s | 0.804 / 0.850 | 0.05–0.06 | 767 MB | **none** | |

\* bench process only; the recognizer runs in AICore. ML Kit needed `RECORD_AUDIO` granted even for file input (`ERROR_TYPE_INSUFFICIENT_PERMISSION` without it).

**Diarization** (sherpa-onnx pyannote-seg-3.0 + CAM++, AMI ES2004a / IS1009a, 4 speakers, first 600 s)

| Clustering threshold | DER ES2004a (clusters) | DER IS1009a (clusters) |
|---|---|---|
| 0.5 (sherpa default) | 0.415 (24) | 0.542 (27) |
| 0.7 | 0.210 (9) | 0.253 (13) |
| 0.9 | 0.165 (5) | 0.193 (7) |
| **1.0 (new default)** | **0.159 (4)** | **0.136 (4)** |
| 1.1 | 0.344 (3) | 0.136 (4) |
| 1.2 | 0.458 (2) | 0.458 (1) |
| oracle speaker count | 0.159 | 0.136 |

Miss rate 10.4 % / 5.2 % (the segmentation model, not clustering, sets this floor). RTF ≈ 0.13, peak RSS 420–480 MB.

**LLM** (19 cases: 18 scored ad-vs-content classifications in 8 languages including host-read ads and a product-mention trap, plus 1 Dutch chapter title reviewed by hand. Greedy decoding, ≤ 64 output tokens.)

| Engine | Ad accuracy | Valid JSON | Latency | TTFT | Prefill tok/s | Decode tok/s | Load | Peak RSS | File |
|---|---|---|---|---|---|---|---|---|---|
| **Gemini Nano (ML Kit Prompt)** | **18/18** | 19/19 | **0.63 s** | 0.32 s | – | – | 0.2 s | 0.3 GB* | system |
| **Gemma 4 E2B, Tensor G5 build, NPU** | **18/18** | 19/19 | **1.31 s** | **0.23 s** | **940** | 23.5 | 2.0 s | **0.9 GB** | 3.2 GB |
| Gemma 4 E2B, generic, CPU | 18/18 | 19/19 | 2.02 s | 0.91 s | 180 | 22.4 | 2.8 s | 2.0 GB | 2.6 GB |
| Gemma 4 E2B, generic, GPU | 18/18 | 19/19 | 2.11 s | 0.42 s | 442 | 15.0 | 28 s | 1.8 GB | 2.6 GB |
| LFM3-1.7B int8, CPU / GPU | 18/18 | 19/19 | 2.5 s | 1.0–1.2 s | 137–163 | 13–14 | 6–36 s | 1.8–2.7 GB | 1.8 GB |
| Phi-4-mini q8, CPU / GPU | 18/18 | 19/19 | 10.1 / 6.9 s | 4.3 / 2.8 s | 35 / 55 | 2.9 / 6.1 | 13 / 80 s | 5.3 / 2.9 GB | 3.9 GB |
| Qwen3.5-0.8B int8, CPU | 16/18 | 19/19 | 1.32 s | 0.68 s | 234 | 24.3 | 8.6 s | 2.4 GB | 1.0 GB |
| Qwen3-0.6B, CPU / GPU | 10–11/18 | 19/19 | 4–28 s† | – | 58–202 | 6–12 | – | 1–1.9 GB | 0.6 GB |
| Qwen2.5-1.5B q8, CPU | 10/18 | 19/19 | 3.2 s | 1.65 s | 98 | 11.1 | 4.7 s | 2.8 GB | 1.6 GB |
| Qwen2.5-1.5B q8, GPU | 9/18 | 18/19 | 44.6 s | 6.2 s | 60 | **0.5** | 44 s | 2.6 GB | |
| SmolLM3-3B q4, CPU / GPU (with `/no_think`)‡ | 15/18 | 19/19 | 7.5 / 4.9 s | 3.9 / 2.2 s | 25 / 43 | 7.7 / 11.1 | 4 / 10 s | 2.8 / 0.7 GB | 2.0 GB |

\* AICore runs out of process. † 28 s/case on CPU was measured while Android had the app paused in the background. ‡ The first run scored 0/18 because SmolLM3 ignores `ThinkingConfig` and spent all 64 tokens in its "thought" channel. The row shows the rerun with `/no_think` in the system prompt (report `-215630`).

**NPU findings**
- Without `litert-npu-runtime-google-tensor`, LiteRT registers only CPU and GPU accelerators. `Backend.NPU` then still "works" on a fallback path that needs 6–8 GB RSS. LFM3 was killed for LOW_MEMORY at 7.5 GB. The main run's NPU rows for Qwen3, Qwen3.5 and Qwen2.5 are that fallback, not NPU numbers.
- With the runtime (and native libs extracted), the NPU accelerator registers. Only the **device-specific** Gemma 4 G5 build gets real NPU speed: 5× the CPU prefill at less than half the memory.
- Generic files on `Backend.NPU` with the runtime installed, one model per run:

  | Model | Ad accuracy | Latency (vs CPU) | Decode tok/s | Peak RSS |
  |---|---|---|---|---|
  | Qwen3.5-0.8B | 16/18 | 2.6 s (1.3 s) | 18.5 | 8.2 GB |
  | Qwen3-0.6B | 11/18 | 8.3 s (CPU ran backgrounded) | 5.1 | 2.8 GB |
  | Qwen2.5-1.5B | 10/18 | 5.2 s (3.2 s) | 10.1 | 8.4 GB |
  | SmolLM3-3B (`/no_think`) | 15/18 | 13.7 s (7.5 s) | 5.9 | 7.2 GB |
  | LFM3-1.7B | – | – | – | killed (LOW_MEMORY) during load |
  | Phi-4-mini | – | – | – | killed (LOW_MEMORY) during load |

  Accuracy is unchanged and every model is slower than on CPU, so none of them actually gains anything from the NPU. Gemma 4's generic file was not tried on the NPU, because the G5 build covers that path on this phone.
- `Backend.GOOGLE_TENSOR` is rejected by LiteRT-LM 0.20.1's native code ("Not recognized backend: 4"). On Tensor the NPU is reached through `Backend.NPU(nativeLibraryDir)`.
- The bench previously reported every failed init as "Engine is not initialized": `close()` on the half-built engine masked the real error. That's fixed. The Qwen3.5 GPU failure happened before the fix and wasn't retried.

**Output format:** Gemini Nano and Gemma 4 wrap JSON in Markdown code fences (```` ```json ````) despite "JSON only" prompts. Phi-4 and Qwen don't.

## Measured
See the provider matrix above (one device so far).

## Decision (provisional, one device)
1. **ASR:**
   - OS first: **ML Kit Basic**, `STREAMING` mode, with SemaPod feeding decoded PCM through a pipe at a controlled multiple of real time. 4× costs no accuracy; find the ceiling (8×, 16×) in S2.
     - **Ceiling, measured 2026-12-07 (S2-04i, PROGRESS):** German held its WER up to 16×. English lost 4 % of its words at 8×, 9 % at 12× and 12–15 % at 16×; 32× drops 30–45 % in both.
     - **Used:** 8× for *Fast* (7× real time) and for the ad regions; 4× for *Best quality*.
   - Word end times come from the next word's onset or an `Aligner` (ADR-004 contract).
   - ML Kit Advanced only at ≤ 1× and only where it beats Basic per language (not the case for nl).
   - Bundled fallback: Whisper via sherpa-onnx, but **base is too weak for non-English** (nl WER 0.47–0.66) and returns no timestamps in our setup. **Whisper small/turbo and the timestamp issue are S2 spikes** before Whisper can be the fallback.
2. **Diarization:** sherpa pyannote-3.0 + CAM++, clustering threshold **1.0** (now the bench default). When `podcast:person` gives a speaker count, use it (oracle-N matched the best threshold on both clips). Re-tune on real podcast audio in S2.
3. **LLM:**
   - OS first: **Gemini Nano** when AVAILABLE. Google validates only EN/KO, so the router marks other languages DEGRADED (ADR-004) until a larger per-language eval. Nano got 18/18 across 8 languages here, but on 2–4 cases per language.
   - Bundled: **Gemma 4 E2B** (Apache-2.0). On Tensor G5 use the G5 NPU build; elsewhere the generic file on GPU if init succeeds, else CPU.
   - **Never route a generic model to the NPU** (fallback path, 6–8 GB RSS, LMK kills).
   - LFM3-1.7B matched Gemma's accuracy at 70 % of the size but stays out unless Felix approves its licence. Phi-4-mini is too slow and large. The Qwen models and SmolLM3 (15/18, 5–7 s) aren't accurate or fast enough on the ad task.
4. **Parsing:** every LLM caller strips Markdown code fences before JSON parsing (sema-core, with tests).

## Consequences
- **Microphone permission:** ML Kit speech requires `RECORD_AUDIO` even when transcribing files. SemaPod would have to request the microphone permission for its core feature. That's a UX and trust cost, although no audio leaves the device. **Felix to decide (S2):** request it with a clear rationale, or make Whisper the default ASR and ML Kit opt-in.
- **Model downloads:** Gemma 4 E2B is 2.6 GB generic and 3.2 GB for G5. It must be an opt-in, Wi-Fi-only, resumable download with a storage check (an allowed host under rule 1), and the router must treat "not downloaded" as NOT_INSTALLED.
- **Per-device model choice:** the ModelManager (S2) picks the build by SoC (Tensor G5 → G5 file). The app needs `litert-npu-runtime-google-tensor` (Apache-2.0) and extracted native libs, ideally Play-delivered per device. Other vendors (Qualcomm, MediaTek) have their own runtimes and builds: unmeasured.
- **Router tables (ADR-004):** registration order on Tensor G5 is Nano → Gemma 4 G5 NPU → Gemma 4 GPU → Gemma 4 CPU. ASR is ML Kit Basic → Whisper CPU. This ordering is from one device, so the second device class is needed before Accepted.
- **Energy is unmeasured:** every run was on AC power. One unplugged run is needed (DT-001).
- **Bench hygiene:** always keep the phone unlocked with the bench in front. Run memory-hungry engines one per run, and check `dumpsys activity exit-info` after a silent stop.
