# ADR-030: Downloads that exist only for the analysis

- **Status:** Accepted (Felix, 2026-12-14: "download the podcast on wifi e.g. over night to run analysis, keep the analysis, podcast will get removed after analysis, so it also applies to streams")
- **Date:** 2026-12-14
- **Task:** S5-55

## Context
Analyses need the whole audio. Whoever streams gets one only after listening; whoever wants transcripts of many shows has to store many files. Two facts shape the solution:
- Gemini Nano answers only apps in front. Overnight, the transcript, the speakers and the sound analysis get done; ads from the text, chapters and summaries wait until SemaPod is opened. A file kept until "everything is done" would stay for days.
- The input hash of the listening stages contains the file's identity. Without the file there was none, so the waiting stages could never finish; and the same episode streamed later would have been analysed again.

## Options
| | For | Against |
|---|---|---|
| A. Stream the audio straight into the recognizer | no file at all | several stages read the audio, at different times; an interrupted analysis fetches it again |
| B. Download, delete when the whole analysis is complete | simple | files stay until the app is opened |
| **C. Download, delete when everything that listens is done** | files stay for hours | the analysis has to live on without its audio |

## Decision
C.
- **Per podcast** (`podcast.analyseOnly`, off by default), in the podcast's menu. It replaces "auto-download new episodes" for that podcast, and switches "analyse automatically" on. One setting says how many episodes both take: "Auto-download per show".
- **Wi-Fi and charging**, always, whatever the setting for other downloads says. Three files at a time; the next comes when one goes.
- `StageOrder.LISTENING` names the stages that listen. Once all of them are done `PipelineRunner` reports `onHeard`, and the file goes.
- **The audio's identity is kept with the analysis** (`audio_known`, "bytes:mtime"). Stages that have heard it stay done. A copy of the same length counts as the same audio, the rule that already decides whether ad marks fit a stream (ADR-023).
- **The listener comes first.** A file that is playing or queued stays, and becomes an automatic download. Tapping "download" keeps it as a normal one. Until then the episode isn't shown as downloaded.
- A file no analysis has come for in a week goes, and isn't fetched again.

## Consequences
- With dynamically inserted ads, a later stream can have another length. Then transcript and chapters still apply, ad marks don't skip, and a complete stream is analysed again, as before.
- Spot prints (how later episodes recognise the same ad) are taken after the ads are known, so they are missing for episodes whose audio has gone by then. Such shows recognise repeated spots later.
- Switching on speaker recognition afterwards needs the audio again.
