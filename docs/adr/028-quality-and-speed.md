# ADR-028: One slider between quality and speed, and each value on its own

- **Status:** Accepted (Felix, 2026-12-14: "some sort of a fader, where the user can pick between quality and speed, that sets all dependent values automatically … but also an advanced mode")
- **Date:** 2026-12-14
- **Task:** S5-45

## Context
ADR-027 makes the analysis faster without changing its results. What is left trades quality for time: how fast the recognizer is fed, how finely the speaker model steps, which passages the language model reads. How much quality somebody gives up for speed is their decision, not ours.

## Decision
`AnalysisTuning` (sema-core) holds every such value. The order of the stages is not among them: it is the same for everyone. Settings → On-device analysis offers
- **Basic:** a slider with five levels. Each sets all values, and from one level to the next none becomes slower.
- **Advanced:** each value on its own, starting from the slider's level. Going back to Basic restores that level.

| Value | Best quality | High quality | **Balanced** | Fast | Fastest |
|---|---|---|---|---|---|
| Transcription (feed; German) | 4× (8×) | 4× (8×) | 4× (8×) while charging in the background, else 8× (12×) | 8× (12×) | 12× (16×) |
| Likely ad breaks | best | fast | fast | fast | fastest |
| Placing a publisher's transcript | best | best | best | fast | fast |
| Search for sponsor reads | everywhere | everywhere | everywhere | likely places | likely places |
| Speaker model's step | 1 s | 1 s | 1 s | 2.5 s | 5 s |
| Speakers the publisher names | listen | listen | trust | trust | trust |
| Language model checks chapter borders | yes | yes | yes | yes | no |

The processor cores of the speaker model (1, 2, 4; default 2) are in Advanced only, because their effect hasn't been measured on the phone.

## What is measured
- **Transcription** (Pixel 10 Pro, 10 min of clean speech, S2-04i and S5-13): English loses 4 % of its words at 8× and 9 % at 12×; 8× runs at 7.2× real time, 12× at 10.1×. German lost nothing up to 16×.
- **Speaker step** (six AMI meetings in pieces of 10 min, same models with sherpa-onnx on a Mac, no collar):

| Step | Error rate (DER) | Missed | False | Confused | with a 0.25 s collar | Time, one meeting |
|---|---|---|---|---|---|---|
| 1 s | 0.188 | 0.081 | 0.041 | 0.065 | 0.122 | 0.102 × real time |
| 2.5 s | 0.245 | 0.077 | 0.046 | 0.122 | 0.184 | 0.040 × |
| 5 s | 0.276 | 0.069 | 0.057 | 0.150 | 0.212 | 0.020 × |

  A larger step mostly mixes up more speakers. The spread between meetings is large; in one of the six the 1 s step wasn't the best. How much time it saves on the phone hasn't been measured. These rates aren't comparable with ADR-024's 0.115, which scored three whole meetings with the pieces linked.
- **Likely places** (ad exports of a private library): all 42 ads that were skipped had a cue word, a music bed, a known spot or an earlier read; 5 of 11 that were only marked had none. 36 of 145 windows had to be read. A small set, and the ads were found by this same pipeline, so reads it never found aren't counted.

## Consequences
- **No value is part of a stage's input hash.** A finished analysis stays as it is; a new setting applies from the next one. Changing the slider must not start hours of work.
- **The 1 s step stays the default.** 2.5 s was planned for Balanced until the table above was complete: it confuses speakers almost twice as often. Speaker recognition runs beside the transcription anyway (ADR-027).
- **Balanced changes one default:** no speaker recognition where at least 90 % of a publisher's transcript carries the names of two or more people. Voices aren't learned from such an episode.
- **"Likely places" needs cue words** for the episode's language (28 since ADR-029). Without them the whole episode is searched.
- "Automatic" is best only while the phone charges *and* SemaPod isn't on the screen: somebody who looks at the app is waiting.
- The old transcription setting moves over: best → High quality, fast → Fast, automatic → Balanced.
