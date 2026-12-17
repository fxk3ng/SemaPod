# ADR-033: As fast as the phone allows, never at the battery's cost

- **Status:** Accepted (Felix, 2026-12-15: "the App should always make use of the best performance the Phone can
  deliver. Also detect the battery state to prevent battery from draining through analysis.")
- **Date:** 2026-12-15
- **Task:** S5-63

## Context
Before this task the analysis paused only when the phone ran hot (THERMAL_STATUS_SEVERE) or Android stopped it.
Automatic analyses started when Android said the battery was "not low" (about 15 %) and then ran to the end, on
battery as well. The first runs on a second phone (ASUS Zenfone 10, no Gemini Nano) showed where the time goes there:
recognition 753 of 818 s for a 42-minute German episode, of which 699 s was the recognizer listening, fed at a fixed
multiple of real time; decoding about 40 s; everything else a few seconds.

## Options
| | For | Against |
|---|---|---|
| A. Slow down on battery (fewer threads, slower feed) | runs everywhere | takes longer and uses about the same energy in the end; the recognizer's pace is set by word accuracy, not by the battery |
| **B. Full speed, but stop off the charger below a charge and in Battery Saver** | each run as fast as it can be; the battery keeps a reserve | an automatic analysis may wait for the next charge |
| C. Only on the charger | no battery use at all | a downloaded episode has no transcript until night |

## Decision
B.
- **Speed:** the analysis uses what the phone offers: a foreground service where Android allows one (the big cores),
  sound analysis with interpreters by the number of cores, the speaker step with the threads the quality level sets,
  the OS's models before bundled ones (ADR-004). The recognizer is fed at the rate the quality level sets (ADR-028):
  above it words are lost, measured on the Pixel (S2-04i). That rate, not the phone's compute, limits most runs.
- **Battery:** an automatic analysis stops off the charger below 30 % charge or with Battery Saver on, checked before
  each stage and at every checkpoint (about every 30 s of audio). It goes on by itself once the phone charges (a job
  that requires charging). An analysis the listener started by hand runs as asked.
- Hot phones pause as before.

## Consequences
- On battery, an automatic analysis uses at most the charge above 30 %.
- Whether the recognizer keeps its words at faster rates on other phones is unmeasured: measuring that per phone
  (S2-04i on the ASUS) would let a strong phone run faster without losing words.
