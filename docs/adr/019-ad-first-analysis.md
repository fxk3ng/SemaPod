# ADR-019: Ad-first analysis with an acoustic pass and ad audio fingerprints

**Status:** accepted (Felix, 2026-12-07: "go ahead with that order") · **Relates to:** ADR-012, ADR-015, ADR-017, ADR-018

## Context
- **Felix's priorities:** (1) the best possible ad skipper, as early as possible; (2) chapter marks; (3) the full transcript.
- **Today's analysis runs strictly in stage order:** a 79-min episode needs a ~6–11 min decode and ~20 min of ASR at 4× before ADS sees a single word.
- **Kettle 23991 on the Pixel (2026-12-07):** the transcript was good, but ad breaks came out in pieces.
  - A spot without a "Support for the show comes from" opener (Ripple) was missed.
  - A spot was caught only at its end (base44: 15 of 66 s).
  - There were 10–40 s gaps between the spots.
- **DAI breaks are spliced audio:** separately produced spots with their own loudness and music, and short silences at the splices.
- **The same DAI spot recurs bit for bit** across episodes and shows of a network.
- **Google Recorder** has no API for other apps and transcribes only its own recordings, so it can't serve as an engine. ML Kit "Advanced" (Gemini Nano on the TPU) was much worse than Basic in ADR-002.
- **ML Kit Basic:** a first measurement suggested 13–23× real time when fed at 16–32× (S2-04h). The clean measurement (S2-04i, ADR-002) put the usable ceiling at 8× (7× real time): English loses words beyond it.

## Decision
1. **Acoustic pass (S3-01f)**
   - Right after decoding, over the whole episode: YAMNet (Apache-2.0, ~4 MB, bundled; MobileNet-v1, ≈ 70 M MAC per 0.96 s frame, hop 0.48 s), through LiteRT on CPU/GPU/NPU via the router.
   - Plus BS.1770 short-term loudness steps and silence gaps.
   - Output: splice candidates (short silence with a loudness or class change), music-bounded blocks, and music/jingle onsets and offsets.
   - Stored as an artifact. Ad edges from the transcript snap to the nearest splice within ±3 s.
2. **Ad audio fingerprints (S3-01g)**
   - Our own landmark hashing (spectral peak pairs, Wang 2003; our own implementation, no Chromaprint) of every skipped spot, kept on the device across all shows.
   - A new episode is scanned against them right after decoding. A hit is an ad with exact edges, before any ASR.
3. **First investigation regions and order (S3-01h)**
   - The regions are fingerprint hits, music-bounded blocks of 15–180 s, and pre/mid/post-roll positions.
   - ASR runs on those regions first (fast pace), then ADS, so the skipper works.
   - Then ASR of the rest → CHAPTERS → SUMMARIES.
   - The full transcript comes last.
   - Chunks keep this resumable: a window recognized for the ad pass isn't recognized again.
   - **As built (2026-12-07):**
     - The regions are acoustic blocks and fingerprint hits ± 20 s, plus the first and last 3 min (`AdRegions`).
     - ASR recognises their windows first. An early ad pass (`AdStage.early`) runs before them (remembered spots alone) and after them.
     - The early pass's ads carry an ADS record with input hash `early`, so the full ADS still runs after ASR and replaces them.
     - The early pass never overwrites an earlier run's full result. A busy or background-refused LLM gives cues instead of a pause.
     - CHAPTERS still wait for the whole transcript; "rest for chapters before the full transcript" isn't split out, because chapters need the whole episode.
   - **Head first (S3-01j, 2026-12-07):**
     - A HEAD stage runs before the full decode. It decodes the first 10 min in four pieces at once, written as segment 0 of the full parallel decode, so nothing is decoded twice.
     - It scans the head against the remembered spots and runs an early pass.
     - It recognises the head's first 3 min fast (growing while an ad runs to the edge, within the head), stored as ASR's own chunks, with early passes.
     - Pre-rolls are the first ads a listener meets, usually right after the download.
   - **Order after ASR (S2-12, 2026-12-07):** ADS and PRINTS run right after ASR, before ALIGN, DIARIZE, MERGE, LOUDNESS, EMBED, CHAPTERS and SUMMARIES. The chapter and summary stages make many Gemini Nano calls and pause while the model is busy; the full ad pass must not wait behind them.
4. **Transcription setting (S2-04i)**
   - *Fast*: the measured ML Kit ceiling.
   - *Best quality*: a slow re-pass, or a better engine later.
   - *Automatic*: fast for ads and chapters, best while charging.
   - The ad pass always runs fast.
   - **As built:** Fast feeds ML Kit at 8×, Best at 4×; Automatic is Best while charging, Fast otherwise, asked before each recognizer session. The ad regions are always Fast.
   - A changed setting applies to what is still to transcribe: a finished transcript is not redone. A *Best* re-pass has no measured benefit yet (8× loses about 4 % of English words), so it waits for a reason.
5. **Transcript-level break rules (S3-01e)** stay as the fallback when the acoustic pass is unavailable.

## Consequences
- **New model, YAMNet:** Apache-2.0, needs an attribution line in THIRD_PARTY. A model is bundled, never fetched at run time without need (CLAUDE.md rule 1 allows model downloads; bundling avoids them).
- **On-device only:** fingerprints are a local database of hashes, never shared (rule 1). They are deleted with the show's data.
- **Stage order changes:** the pipeline gets an AUDIO stage before SYNC/ASR, and ASR splits into an ad pass and a rest pass. The input hashes keep finished work valid.
- **Measured before claimed:** YAMNet runtime, boundary accuracy against hand-marked breaks of Kettle 23991, and the ML Kit pace ceiling.
