# Analysis speed: where the time goes and what could make it faster (S5-13, 2026-12-09)

> **Since 2026-12-14 (S5-41 to S5-45):** stages run side by side (ADR-027), recognition goes on during the sound analysis,
> the sync listens to less audio, and feed rate, speaker step and others are settings (ADR-028). The times below are from
> before, except for the next section.

## Before and after, measured on the Pixel 10 Pro (2026-12-14, S5-51)

One German episode, 41 min, no publisher transcript, app in front, started at 33 °C battery temperature, all results and
cached answers of the language model deleted before each run. **One run each**, so small differences may be
chance. The 11 s gap in every run is music (YAMNet).

| Run | Version | Recognition | Speaker hop | Total | ASR done after | Speaker step | Words | Gaps over 4 s |
|---|---|---|---|---|---|---|---|---|
| A | before S5-42 | fast | 1 s | 917 s | 319 s | 558 s | 6,475 | 1 |
| B | S5-50 | fast | 1 s | 761 s | 284 s | 651 s | 6,279 | 10 |
| D | S5-50 | fast | off | 289 s | 262 s | – | 6,297 | 3, one of 60 s |
| C | S5-50 | fast, ads best | 2.5 s | 337 s | 307 s | 245 s | 6,369 | 4 |
| F | + low priority | as B | 1 s | 757 s | 263 s | 669 s | 6,266 | 5, one of 55 s |
| G | + low priority | as C | 2.5 s | 344 s | 300 s | 253 s | 6,238 | 6, one of 48 s |
| H | + gaps filled (S5-51) | as B | 1 s | 775 s | 302 s | 684 s | 6,426 | 4 |
| I | + gaps filled (S5-51) | as C | 2.5 s | 363 s | 335 s | 256 s | 6,434 | 1 |

- **Faster by 15 %** at the same values (A to H). Speaker recognition then decides the total, because it runs on alone.
- **Where the words went** (recognizer's log, run G): it works in stretches of up to a minute. After each it restarts and
  skips audio; a skip of 6.2 s was exactly a gap in the transcript. Once per run or so, decoding a stretch fails ("Result
  lattice is not set") and it returns an empty result, without an error. Also without the diarizer (run D).
- **Filled:** windows with gaps are recognised once more. Cost: about 35 s of recognition. Left over: 0.8 % and 0.6 % fewer
  words than run A. The failure happened in H and in I as well; no large gap remained.
- **Low priority for the diarizer:** run F lost less than B (leaving the 55 s aside), run G no less than C. Costs about 3 % of
  the diarizer's time. Kept because it can't hurt the recognizer; its benefit isn't proven.
- **The word count says nothing about right or wrong words.**

## Older measurements

### Measured on the Pixel 10 Pro (stage records in the app database, 2026-12-09)

| Episode | Length | Transcript | Wall time, first to last stage |
|---|---|---|---|
| 37102 | 61 min | ML Kit ASR | 716 s (ASR alone ≈ 522 s) |
| 39014 | 57 min | ML Kit ASR | 453 s |
| 39038 | 39 min | publisher transcript (aligned) | 218 s |

Stages overlap, so per-stage gaps are only approximate. Roughly:
- **ASR is about 70 % of an ASR episode.** 522 s for 61 min is about 7× real time, which is what the ML Kit feed
  rate allows (S2-04i: fed at 8×, it runs at about 7× real time; at 4×, about 3.3×).
- **Acoustic pass (decode + YAMNet): 105–389 s.**
- **LLM stages (ads, chapters, summaries) with Gemini Nano: 20–60 s together.** Small.

## Why the obvious tricks don't apply

- **Parallel ASR sessions:** tried on 2026-12-07. Two ML Kit sessions share Speech Services and silently drop words
  (176 of ~1,180 kept), so ASR runs one session at a time on purpose.
- **Feeding faster than 8×:** English lost 4 % of its words at 8×, 9 % at 12× and 12–15 % at 16×.
- **A mid-range phone (ASUS Zenfone 10, 2026-12-15), 10 minutes from minute 5, with the debug pace tool:** in front
  with the screen on, German kept the same 1,630 words at 3×, 4×, 6× and 8× (8× took 76 s), and English lost 3 % at
  8× and 6 % at 12× against 4×, like on the Pixel. In the background with the screen off the same phone dropped whole
  minutes at any pace (German 4×: 927 words; 8×: 591), and `fillHoles` then makes them up again, which in the first
  analysis on that phone brought 8× down to an effective 3.6× real time. The feed rates stay as they are; what costs
  time there is the screen-off state, not the rate.
- **Running the acoustic pass alongside ASR** (done after all in S5-44, in sessions of 2.5 minutes): ASR uses the acoustic pass to transcribe the likely ad regions first
  (S3-01h), so ads are skippable soon after the download. Overlapping the two would undo that.
- **Already done:** head first (S3-01j), MediaCodec decode in parallel segments, ad regions first, LLM answers
  cached by content, stages resumable after any stop. (Corrected 2026-12-13: silent windows are not skipped, the app
  wires no VAD.)

## What was done and what could still help

1. **Faster feed rate for German: done (S5-13b),** 8× instead of 4× (best quality) and 12× instead of 8× (fast, ad
   regions), both below the 16× at which German kept its WER in S2-04i (10 min of clean speech). Still to check on a
   German podcast with crosstalk (DT-050, `tools/ai-bench` ASR suite); if words go missing, step back to 6×/10×.
2. **YAMNet over whole minutes: tried, no gain (S5-13b).** Exported YAMNet from its TF Hub weights with a
   fixed one-minute input (125 frames per call). On the Mac it took 817 ms per minute against 672 ms for the
   bundled model per window, and its scores differed (speech decision agreed on 119 of 125 frames). The patches
   overlap 50 % either way, so the network runs 125 times per minute in both; only the spectrogram is shared.
   Dropped.
3. **YAMNet threads: done differently (S5-13b).** LiteRT on the Mac, bundled model: 1 thread 5.2 ms/frame,
   2 threads 6.1 ms/frame (the model is too small for intra-op threads to pay), two single-threaded interpreters
   side by side 2.4 ms/frame. The tagger now runs 2 interpreters with one thread each in the background (the same
   two cores as before) and up to 4 in the foreground service, never more than half the cores. **Not measured on
   the Pixel yet** (DT-051).
4. **A second recognizer for parallel windows.** A bundled engine doesn't share Speech Services, so it could
   transcribe other windows at the same time as ML Kit. Candidate: NVIDIA Parakeet TDT 0.6B v3 (25 European
   languages; model CC-BY-4.0, sherpa-onnx Apache-2.0). Reported phone speeds are only about 3–5× real time
   (RTF 0.2–0.3, unverified, throttling-dependent), so on its own it isn't faster than ML Kit. Running alongside it,
   the two would add up. It needs a spike with ai-bench and Felix's OK for a new model and dependency.
5. **ML Kit "Advanced" mode** (Gemini Nano, Pixel 10 only): no published speed figures. Worth one ai-bench run. Since
   S5-46 it is used for languages the Basic mode doesn't know; still never run.

Sources: sherpa-onnx NeMo transducer docs (k2-fsa.github.io/sherpa), the ML Kit GenAI Speech Recognition docs
(developers.google.com/ml-kit/genai/speech-recognition/android), and the TensorFlow Models issue on variable-length
YAMNet in TFLite (github.com/tensorflow/models/issues/10235).
