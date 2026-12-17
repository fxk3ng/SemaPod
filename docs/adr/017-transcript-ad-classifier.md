# ADR-017: Host-read ads from the transcript: Gemini Nano windows, quotes, cue fusion

- **Status:** Accepted (S3-01, 2026-12-06). Signals (b) acoustic and (d) known-sponsor memory are still to come.
- **Context:**
  - SYNC (ADR-015) finds inserted (DAI) ads, but not ads the hosts read themselves, which are part of the publisher's audio and transcript.
  - Sponsor chapters (S3-02b) only help when the publisher marks them.
  - PLAN S3-01 asks for fused signals and a false-skip rate under 2 % of non-ad time.
  - Gemini Nano (ML Kit Prompt API) is installed on the Pixel 10 Pro (ADR-002).

## Decisions

1. **Stage ADS** (stage 11, runs last) reads SYNC's words (the publisher transcript on this file's timeline) or ASR's words. Lines are sentence-sized: a line ends at a sentence end once it's 3 s long, at a 1.5 s pause, or at 20 s.
2. **Classifier:** numbered lines in windows of at most 1,200 estimated tokens, with a 6-line overlap. The prompt is `ad-detect` (English instructions; the content can be in any language).
   - The model answers with line ranges, a brand and a **quote**. A range is used only if at least 70 % of the quote's words (3+ letters) occur in the claimed lines, and the range lies inside the window.
   - Times always come from the transcript, never from generated text.
   - A window answered unusably counts as "no ads" and is noted in the stage record ("(N failed)").
3. **Fusion and confidence** (`AdFusion`); the player skips from 0.8:

   | Evidence | Confidence |
   |---|---|
   | Classifier alone | 0.65 (+0.05 in the first or last 10 %) → only marked |
   | Classifier plus a code or sponsor phrase | +0.2 |
   | Classifier plus a web address | +0.15 |
   | Classifier plus an offer | +0.1 |

   - The sum is capped at 0.95. After that cap:
     - More than 4 min: −0.2.
     - Words still on the feed timeline (SYNC skipped): ×0.8. Such ads never skip by themselves.
   - Cues without a classifier only mark (0.5).
   - A read inside an inserted ad is dropped. DAI rows stay SYNC's: `saveAds` replaces only non-DAI rows.
4. **Provider:** `MlKitPromptLlm` (ai-android-os), OS tier.
   - FULL for en/ko and DEGRADED for other languages; that is Google's validation, not ours.
   - It never starts a model download.
   - Tokens are estimated at 3 characters per token instead of asking AICore for each line.
   - AICore refuses apps in the background (`BACKGROUND_USE_BLOCKED`): this becomes BUSY, and the stage **pauses** (the worker retries) instead of settling for cues.
5. **Provenance:** the input hash contains the LLM id and the prompt version, so a newly available model or a prompt change re-runs the stage. The model id records `cues:<reason>` when no model answered.

## Verified on the Pixel 10 Pro (2026-12-06)

- **NACHTSCHICHT "Neue Front…"** (38 min, synced): Nano ran in the foreground in about 8 s.
- **Prompt v1** had example numbers in the answer format. Nano copied them (`{"first":12,"last":19}`), and the whole episode fit one window. The result was a false "ad" in the interview, 0.70, so marked only.
- **Prompt v2:** placeholders instead of numbers, quotes required, windows capped. All windows answered `{"ads": []}`, no false positives, and the three inserted ads stayed.
- **Signal Stories 183:** with v2, the only hit was the announcement "We're gonna take a quick ad break". The ads themselves are inserted and aren't in the transcript.
- **Bitfunk "Smart-TVs …" (S3-01b):** v2 found two hits that would have **skipped** (0.85). Both were false:
  - The episode's discussion of targeted TV advertising. The bare word "Werbung" counted as a sponsor cue, and the brand was "unspecified (implied …)".
  - The outro (the article in the magazine; mail to the show). The e-mail address counted as a URL cue.
- **Fixes in S3-01b:**
  - Sponsor cues are phrases only (no bare Werbung, Anzeige, supported by or Partner).
  - URL cues are ignored on contact lines.
  - A hit needs a named brand (not N/A, unspecified or implied).
  - Prompt v3 lists advertising as a topic, the show's intro and outro, and break announcements as not ads.
  - A fallback to cues while a model exists is retried on the next analysis.
- **Results after the fixes:**
  - c't: no hits; the 3 inserted ads were kept.
  - Signal Stories: one mark (0.68, not skipped) on the host's merch shop and his other podcast. That's a real house ad.
  - 2 of the episode's windows answered unusably; this is recorded in the stage's provenance.

## Consequences

- **Recall on real host reads is not measured yet.** The German shows tested with publisher transcripts carry no host reads in the transcript; their ads are inserted. The show with clear host reads (Max Feldmann) has no transcript, so it needs ML Kit's en-US model (a download) and full ASR first. The PLAN targets (recall ≥ 0.9, false skips < 2 %) need a labelled fixture set.
- **Analysis in the background** (after a download with the screen off) pauses at ADS until the app is in front. A trigger on app start is a follow-up.
- Nano is not validated for German: German ads are found with a DEGRADED model until a bundled model (Gemma) is benchmarked for this task.

## Addendum 2026-12-06: per-show memory (S3-01 d)
Confident host reads (≥ 0.8) are stored per episode as text sketches (bottom-256 MinHash of 3-word shingles) with their sponsor. Later episodes of the show find near-verbatim repeats without the LLM (≥ 50 % sketch containment, 0.70–0.85 confidence), and known sponsor names count as a strong cue.

We chose text over an audio fingerprint for two reasons: host reads are re-recorded, so their audio differs while their wording barely changes, and inserted ads are already found by SYNC.

The risk is that a false positive gets remembered. Only skip-confident reads are stored, and they expire with the 30-newest-episodes window.

