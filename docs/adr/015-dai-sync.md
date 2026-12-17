# ADR-015: Publisher transcript sync and inserted-ad detection

- **Status:** Accepted (S2-03b, 2026-12-06)
- **Context:**
  - Many hosts insert ads into every download (dynamic ad insertion, DAI). The publisher's transcript and chapters describe the version without those ads.
  - On the Pixel, two NACHTSCHICHT files were 127 s and 37 s longer than the feed's version. The transcript drifted by every ad before the playing position, and the pre-roll wasn't skipped.
  - Felix wants the ads skipped precisely, from transcript analysis, without audio leaving the phone. He approved ML Kit speech recognition, including the microphone permission it requires.

## Decisions

1. **Sparse probes, not a full transcription.**
   - A new stage, SYNC (between LANGID and ASR), recognizes short windows of the downloaded file and locates them in the publisher transcript.
   - A 12 s probe every 2 min gives the offset, file time minus publisher time, per stretch. A jump in the offset is inserted audio.
   - Simulated cost: about 16 % of the episode recognized. At ML Kit's streaming pace (4× real time) that is about 2.5 min for a one-hour episode.
2. **Two ways to read a probe** (`TranscriptIndex`):
   - **Free search:** word pairs vote for an offset. Pairs that recur in the episode ("in der") don't vote. The vote cluster is 4 s wide, about two cues' interpolation errors.
   - **Confirm at an expected offset:** evidence is the surprisal of the words that line up within a 400 ms band of offsets. A word occurring n times in an episode of length T matches by chance with p ≈ n·band/T, so it adds −ln p.
   - The confirm threshold is 21 nats. In simulation, pure-ad windows scored at most about 20 (p99 about 17), and windows with 8 s of content at least about 23 (p01).
3. **Edges come from the file, not from publisher times.**
   - The content extent of a probe is the chain of recognized words that follows the transcript's word order. Each step goes to one of the next 4 transcript words, at a time consistent with the local offset, which the chain follows across cues.
   - The chain grows from the seed that yields the longest run, so a chance match inside an ad never starts it.
   - A chain end reached across 2 or more unmatched words is trimmed. That is ad speech that happened to continue the sentence.
4. **Refinement** (`EdgeRefiner`):
   - Bisect the gap. Once a probe lands in the ad, bisect each edge against it. For the last window, probe centred on the edge, so half the window is known content.
   - An edge is pinned only when content stops inside a window and a second, overlapping look confirms that it doesn't go on. A pinned edge replaces earlier, possibly chance-extended values.
   - Content with a third offset splits the gap. This handles two breaks within one coarse step.
   - Inserted audio only ever adds to the offset, so a match with an offset outside its neighbours' range is ad speech and is ignored.
5. **Asymmetric on purpose.**
   - Skipping content is worse than hearing a second of ad. Each edge keeps 1 s on the content side (`padMs`).
   - Unconverged insertions are stored with lower confidence (0.5 against 0.9), so the player can treat them differently.
6. **Storage:**
   - SYNC writes three things in one transaction (`saveSynced`):
     - the publisher words moved to file time;
     - `AdType.DAI` segments, replacing only earlier DAI rows, so S3-01's ad detector keeps its own;
     - the map as the `sync` artifact, used to shift publisher segments, chapters and search hits.
   - SYNC always starts from the publisher's own times, so a re-run after a new download doesn't shift twice.
   - Its input includes the audio fingerprint (each download has its own ads), the feed duration, the language and the recognizer's id. It runs again once a recognizer becomes available. Without one, it records a skip.
7. **Post-roll** is audio past the feed's declared length. It only counts as converged when a feed duration is known.

## Measured in simulation

Simulation: `InsertionFinderTest`, 150 random episodes per setting, 25–90 min long, with 0–3 mid-rolls and a pre-roll in half of them.

- The recognizer drops and substitutes words. The 16 % WER setting matches ADR-002 for ML Kit Basic; the 30 % setting is a stress case.
- Publisher times drift ±1.5 s, continuously from one cue to the next.
- Ad speech uses the episode's own word distribution: a Zipf distribution over 1,500 words, which is harsher than real speech.

| | 16 % WER | 30 % WER |
|---|---|---|
| Insertions converged | 96 % | 93 % |
| Edge error, converged (negative = ad heard) | median −0.8 s, p05 −2.5 s, p95 ≈ 0 | median −0.8 s, p05 −2.5 s, p95 +0.0 s |
| Content cut > 0.5 s | < 0.5 % of edges | < 1 % |
| Content cut > 1 s | 0 | 1 of 596 edges (1.2 s) |
| Audio recognized | 16 % | 17 % |

Real ML Kit output on real episodes is still to be measured on the Pixel (DT-016).

## Consequences

- The player gets precise DAI segments for every downloaded episode with a publisher transcript, once ML Kit is wired up (next task).
- Streams (not downloaded) aren't synced yet. A look-ahead variant that probes ahead of the play position is a follow-up.
- Host-read ads that are part of the publisher's own audio and transcript are not DAI. They are S3-01's job (LLM classifier on the transcript).
- Feeds whose declared duration is wrong (some report the length with ads) make post-roll detection unreliable. The mid-rolls and pre-roll don't depend on it.

## Addendum 2026-12-14 (S5-43): fewer probes
Inserted audio only ever adds to the offset, so equal offsets at two places mean that nothing was inserted between them. The coarse search now takes the first and the last point of its 120 s grid, halves every stretch whose ends differ, and looks once at least every 10 minutes (`trustMs`) where they agree: an ad replaced by a shorter one could hide between two equal offsets.

300 simulated episodes (25 to 90 min, 0 to 4 inserted ads, 16 % word errors), 597 ads:

| | every 120 s | only where it changes |
|---|---|---|
| Recognized | 16.1 % | 10.0 % |
| Edges converged | 576 | 576 |
| Ad left at an edge, median / 95 % | 0.9 s / 3.3 s | 0.9 s / 3.3 s |
| Most content cut | 0.8 s | 0.8 s |
| Episodes with a wrong word time | 3 | the same 3 |

An hour without inserted ads needs 9 probes instead of 30. `SyncStage.version` stays: finished results are as good.
