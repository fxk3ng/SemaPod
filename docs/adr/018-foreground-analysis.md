# ADR-018: Analysis started from the app runs as a foreground service

**Status:** accepted (Felix, 2026-12-07) · **Supersedes:** the "no foreground service" point of ADR-012

## Context
- ADR-012 kept analysis a plain WorkManager job: Android stops a job after 10 minutes, so long episodes ran in 8-minute slices with a continuation each (S2-04d). It deferred a foreground service for "analyse now" until stage timings were measured on a phone.
- Measured on the Pixel 10 Pro (2026-12-07, 79-min episode):
  - Decode ~11 min, ASR ~20 min (ML Kit fed at 4× real time).
  - Every slice boundary restarts the run. A decode that is cut off has to seek back and splice (S2-04d).
  - A job in a background process runs on the little cores only (`/dev/cpuset/background` = CPUs 0–2). Speech Services, which serves the job, inherits that.
- API 35 added the `mediaProcessing` foreground service type for on-device media work. It allows up to 6 h per 24 h, then `Service.onTimeout`. `dataSync` is meant for transfers, and `specialUse` needs a Play justification.

## Options
1. **Keep slices only.** Simple, but every run is limited as above.
2. **Expedited work.** Quota-limited and meant for short tasks. It doesn't lift the 10-minute limit for long ones.
3. **WorkManager foreground worker, type `mediaProcessing`, when allowed.** Same worker, same resume logic; `setForeground` either succeeds or the run stays a sliced job.

## Decision
- Option 3.
- **How it runs:**
  - `AnalysisWorker` calls `setForeground` (type `mediaProcessing`) on API 35+.
  - It succeeds when the run starts while SemaPod is in front: "analyse now", `retryWaiting()` on app start, or a download finishing while the app is open.
  - From the background Android refuses (`ForegroundServiceStartNotAllowedException`), and the run is the sliced job of ADR-012/S2-04d.
  - Below API 35 the run is always sliced.
- **While foreground:**
  - No slice deadline and no hard timeout. WorkManager doesn't stop foreground work when JobScheduler's job ends.
  - A silent, low-importance notification: overall progress, the episode title, *Stop* (cancels the episode's work, as on the analysis page), tap to open the app.
  - Thermal pauses, constraint loss, cancel and the 6 h timeout all stop the run the usual way, and the next run resumes from the stored chunks.
- **Manifest:** WorkManager has one `SystemForegroundService`, shared with downloads. The app manifest declares the union `dataSync|mediaProcessing`. `FOREGROUND_SERVICE_MEDIA_PROCESSING` comes from `sema-analysis`.

## Consequences
- **Play Console:** a foreground-service declaration for `mediaProcessing` is needed: "transcribes and analyses downloaded podcast episodes on the device, started by the user; progress notification with Stop".
- **Overnight runs** (BACKGROUND mode, charging) start in the background and stay sliced. That is fine for unattended work. A run the user watches gets the full phone.
- **Privacy is unchanged:** nothing leaves the device. The notification shows only the episode title.
- **Measuring on device:** DT-023.
