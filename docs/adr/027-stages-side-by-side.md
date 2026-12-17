# ADR-027: Analysis stages run side by side

- **Status:** Accepted (Felix, 2026-12-14: "implement your recommended ones")
- **Date:** 2026-12-14
- **Task:** S5-42

## Context
The 16 stages ran strictly one after another (ADR-012). Two things made that slow:
- Speech recognition takes about 70 % of an analysis, and nearly all of that is waiting: the recognizer gets the audio at a fixed multiple of real time (S2-04i), so the processor has little to do. Speaker recognition (13–18 min per hour of audio on two cores, ADR-024) only started after it, although it needs nothing but the audio.
- Gemini Nano refuses apps in the background. The ad stage then pauses, and everything behind it waited too, also the stages that never ask the model (speakers, loudness, text vectors).

## Options
| | For | Against |
|---|---|---|
| A. Move stages around in the sequence | small change | either the recognizer or the diarizer still waits |
| B. Two fixed lanes (recognizer, processor) | simple to picture | a paused stage still holds up its lane |
| **C. Each stage names what it waits for** | overlaps whatever can overlap; a pause holds up only what depends on it | the dependencies must be right |

## Decision
C. `StageOrder` lists for each stage the ones it waits for. `PipelineRunner` starts a stage as soon as those are done.
- **Wrong dependencies show at once:** a stage that puts the record of another into its input hash without waiting for it fails (`StageContext.upstreamHash`), and a test checks that no stage waits for one declared after it.
- **A stage that pauses or has no provider** holds up only what depends on it. The others finish, then the run reports the pause and is retried as before.
- **HEAD says when it is `ready`:** the rest of the file is decoded and analysed while the recognizer works through the first minutes. The head is read from its own copy, because the full decode takes over its file.
- **One recognizer session and one question to the language model at a time**, in the whole app: both system services fail or lose words otherwise. Locks in the two ML Kit classes see to that, not the order of stages.
- **The diarizer waits for the sound analysis,** because both want the big cores.
- **Speaker recognition can be interrupted:** each finished piece (10 minutes of audio at most) is kept, encrypted like the voices themselves. Before, a run in the background lost all of it at Android's 10-minute limit and started over each time. A piece itself can't be interrupted, so none is started that wouldn't end before that limit.

## Consequences
- The order is no longer the order of the results: hosts and guests may be there before the transcript. Ads still come first among what needs the recognizer.
- Progress: one bar, every stage with the same share; it names the first running stage.
- More runs at once: more heat, and up to 0.7 GB for the diarizer while the recognizer works. Whether the recognizer loses words next to a busy processor must be measured on the phone (DT-091).
- **Measured (2026-12-14, S5-51):** it does, 3.0 % in a 41-minute episode. The diarizer now runs at low priority, and windows with gaps in their words are recognised again; 0.6 to 0.8 % fewer words than before side-by-side remained. That is below the 1 % we had set as the limit, so the diarizer keeps running next to the recognizer. The total fell from 917 to 775 s with the same settings.
- It is not a setting. The quality and speed settings (ADR-028) only change what stages do, never when.
