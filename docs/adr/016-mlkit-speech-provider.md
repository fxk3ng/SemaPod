# ADR-016: ML Kit speech recognizer as the OS ASR provider, without Google's usage logging

- **Status:** Accepted: option 1, Felix 2026-12-06 (S2-03c)
- **Context:**
  - SYNC (ADR-015) and, later, ASR for shows without a transcript need a recognizer on the phone. ADR-002 picked ML Kit GenAI speech recognition, Basic mode, fed as a STREAMING pipe at 4× real time, with no loss in accuracy.
  - ML Kit requires `RECORD_AUDIO` even for file input (ADR-002). Felix approved asking for it with a clear explanation ("ask for any permission needed to create the best results without external commercial APIs").
  - ML Kit ships Google's datatransport stack with the Clearcut backend (`transport-backend-cct`), which uploads usage events (API, latency, errors, device model) to Google. Rule 1 forbids that. Felix decided: strip the logger, verify on the Pixel that recognition still works and nothing is uploaded, and stop if ML Kit breaks without it.

## Decisions

1. **Provider:** `MlKitSpeechAsr` (ai-android-os) implements `AsrEngine`, OS tier, registered first in the router.
   - Decoded 16 kHz mono PCM goes through a `ParcelFileDescriptor` pipe in 100 ms PCM16 chunks at 4× real time.
   - Word timings are start-only, so each word ends where the next starts; the last one gets 350 ms. ML Kit gives no confidence, so every word gets 0.8.
   - Locale: ML Kit wants a region. Candidates, in order: the full tag; the device's region for that language; the language's main region (de → DE, en → US, pt → BR, ...); the bare language. The first one with status `AVAILABLE` wins (`SpeechLocales`). Hits are cached per language; misses are checked again next time, because a language model may be installed later.
   - Declines (router falls through) without the permission (`NOT_INSTALLED`), at another sample rate (`NOT_SUPPORTED`), or when no candidate locale is installed (`LANGUAGE_UNSUPPORTED`).
2. **Permission:** declared in the manifest. Requested from Settings → On-device analysis, after a dialog that says SemaPod never records, why Android needs it, and that audio and transcripts stay on the phone. After a permanent deny, the row opens the system's app settings. Without it, SYNC records "skip: no recognizer", and its input hash includes the recognizer id, so it runs again once one is usable.
3. **No usage upload** (option 1 below, chosen by Felix):
   - `transport-backend-cct` ships, because ML Kit needs its classes to start. Its manifest registration (meta-data `backend:…CctBackendFactory` on `TransportBackendDiscovery`) is removed with `tools:node="remove"`, so transport-runtime has no backend to send ML Kit's events to and deletes them on the phone.
   - `check<Variant>NoTransportBackend` runs with every assemble and `check`, and fails if the merged manifest registers any transport backend. Verified: dropping the removal fails the debug build.
   - `check<Variant>NoUploaders` runs before every build and fails if Firebase Analytics/Crashlytics, Play measurement or Sentry is in the variant's runtime classpath.
4. **Debug hook:** debug builds have `DebugAnalysisReceiver` to start an episode's analysis from adb, for device tests. It isn't in release builds.

## Verification on the Pixel 10 Pro (2026-12-06), first attempt

- **With `transport-backend-cct` excluded, ML Kit doesn't start.** `SpeechRecognition.getClient` throws `NoClassDefFoundError: com/google/android/datatransport/cct/CCTDestination`: ML Kit's logger reads `CCTDestination.INSTANCE` while the client is built (seen in `mlkit_genai_speech.zzadq` and `mlkit_common` bytecode). The analysis worker failed.
- The provider now catches `LinkageError` and declines (`NOT_SUPPORTED`). SYNC records "skip: no recognizer" and the analysis succeeds. That's the state on the phone now.
- While the app ran (feed refresh, decode, the failed ML Kit start), a 2 s sample of `/proc/net/{tcp,udp}{,6}` for SemaPod's UID showed one remote endpoint: 116.203.58.233:443 (a Hetzner host, the feed refresh). No Google endpoint.

These three bullets cover the first attempt, with the backend library excluded. Per Felix's instruction, I stopped and presented the options; he chose 1:

1. **Keep the backend library, remove only its registration (recommended).** Uploads go through the backend listed in the merged manifest: meta-data `backend:com.google.android.datatransport.cct.CctBackendFactory` on `TransportBackendDiscovery`. Remove that entry with `tools:node="remove"` and the classes exist, so ML Kit starts, but transport-runtime finds no backend for "cct" and deletes the queued events locally. The build guard would then check the merged manifest instead of the classpath. To verify on the Pixel: recognition works, and the socket sampler shows no Google endpoints over a full SYNC.
2. **Our own empty `CCTDestination` class** in Google's package, without the backend library. It works too, but we'd be shadowing a Google class, which is more fragile across ML Kit updates.
3. **No ML Kit; Whisper (bundled) as the recognizer.** Fully under our control, but ADR-002 found that Whisper base is too weak for German and returned no timestamps. Small or turbo needs the S2 spike first, so SYNC would wait for that.
4. **Accept ML Kit's logging.** This contradicts rule 1 and isn't recommended.

## Consequences

- SYNC runs where ML Kit Basic has an installed language model. On the Pixel only de-DE was installed. Other languages report `DOWNLOADABLE`, and the provider doesn't download yet. Follow-up: offer a language download (an allowed host).
- The ML Kit Terms of Service review owed since S0-02 must confirm that leaving out the logging backend is acceptable. Until then, this is a risk Felix knowingly accepted.
- If a future ML Kit version registers its backend some other way (for example in code), the manifest guard won't see it. DT-017's socket check catches that on the device. Whisper (bundled) is the fallback path.
