# ADR-007: Playback service, queue and listening state

- **Status:** Accepted (Felix may revisit the defaults marked *default*)
- **Date:** 2026-12-06
- **Task:** S1-06

## Context
S1-06 needs background playback with a system notification, lock screen and headset/Bluetooth control. It also needs speed, silence trimming, a sleep timer, bookmarks and a queue. Android Auto (S1-08), the SEM features (S2+: chapter skip, ad skip) and per-speaker DSP (`sema-dsp`, Media3 `AudioProcessor`s) will all hook into the same player. So the shape chosen now is long-lived.

## Options
1. **Media3 `MediaSessionService` + one `ExoPlayer`; the player's playlist is the queue.** The system notification comes from Media3 (`DefaultMediaNotificationProvider`). The app is one controller among others.
2. **Own queue model in the DB; the player holds only the current item.** This allows richer queue semantics, but every controller (notification "next", Bluetooth, Auto) would need custom commands to move through the queue.
3. **`MediaLibraryService`** now, for Auto browsing. It's a superset of option 1, but it needs a browse tree that we don't have yet.

## Decision
**Option 1**, as a `MediaLibraryService` with a minimal browse tree (root and "recent", both listing the queue). The 2026-12-06 emulator run showed why the library service is needed now: Android 16's System UI resume card only connects to a library service, and only when Media3's `MediaButtonReceiver` is declared (Media3 answers System UI's recent root itself and calls `onPlaybackResumption`). S1-08 extends the same tree for Android Auto (`BrowseTree`: root → Up next / Downloads / Podcasts → show → latest 50 episodes; "recent" → the episode that would resume). When a car or another app sets a single episode, it is played *now* in front of the existing queue (`QueueOps.playNow`) instead of replacing the queue; the app itself still sends whole playlists.

- **Module `player-playback`** (Android): `PlaybackService`, `PlaybackController` (app-side `MediaController` wrapper, `StateFlow<PlayerUiState>`), `PlaybackPersistence`, policies.
- **Controllers send episode ids only.** `onAddMediaItems`/`onSetMediaItems` resolve ids to URIs through `EpisodeMediaResolver` (DB lookup; local file first once S1-05 downloads exist). An external controller can't make the player fetch an arbitrary URL. This is why the exported service needs no permission.
- **Queue = player playlist**, mirrored to `queue_item` on every playlist change and restored (unprepared, so no network) when the service starts. `onPlaybackResumption` restores it for the system's "resume" card after a reboot.
- **Listening state** (`episode_state`): saved on pause, seek, item change, every 15 s while playing, and on service destroy (bounded 2 s blocking flush). All DB writes go through **one ordered channel**, so a slow write can't let an older position overwrite a newer one. An episode gets a row only once it has actually been played or seeked; merely queued or selected ones get none.
- **Completion** (*default*): an episode counts as played once at most **min(30 s, 2 % of duration)** is left, or when it plays through. The 30 s cap stops a 3 h episode being marked done 3.6 min early; the 2 % keeps short clips honest. Played-through episodes leave the queue. A finished episode restarts from 0; otherwise playback resumes **3 s before** the saved position. Positions under 5 s aren't treated as progress.
- **Seek increments** (*default*): back 15 s, forward 30 s.
- **Speed** 0.5–3.0× (`PlaybackParameters`, pitch-preserving Sonic time-stretch), global. **Skip silence** uses ExoPlayer's `SilenceSkippingAudioProcessor` (default thresholds). Both persist in SharedPreferences. Per-podcast speed is a later refinement.
- **Sleep timer:** off / 5–60 min / end of episode.
  - **Timed:** the last 10 s fade out **linearly in dB from 0 to −40 dB**, then pause, then volume is restored. A linear-amplitude ramp sounds like it holds and then drops off a cliff; equal dB steps sound even. −40 dB at the end makes the final pause inaudible on speech.
  - **End of episode:** `pauseAtEndOfMediaItems`.
  - The timer uses the `elapsedRealtime` clock and is published to controllers through session extras.
- **Audio attributes:** `USAGE_MEDIA` + `AUDIO_CONTENT_TYPE_SPEECH`, audio focus handled by ExoPlayer (ducks or pauses for calls and navigation prompts), "becoming noisy" → pause, `WAKE_MODE_NETWORK` for screen-off streaming.
- **Media3 `@UnstableApi`** (skip silence, pause at end of items, set-items/resumption callbacks): opted in at the service class. Re-check on every Media3 bump.
- **Navigation stays state-based** for now: mini player above the tab bar, full player and queue as overlays. Navigation Compose comes when Auto/notification deep links need routes.

## Consequences
- The notification, lock screen, Bluetooth and Wear all work through Media3 without custom code; Auto (S1-08) only needs a browse tree.
- `sema-dsp` processors (per-speaker loudness, ducking) plug into the same `ExoPlayer` via a custom `RenderersFactory`/`AudioSink`. That's the place to apply them, so no second player is needed.
- Chapter and ad skip (S2/S3) can be implemented as seeks from the service using SEM data, keeping all controllers consistent.
- DB schema v2 (auto-migration from v1, covered by `MigrationTest`).
- **Not measured:** battery drain while streaming, gapless transitions, skip-silence behaviour on real podcasts (default thresholds may trim natural pauses too aggressively). See DT-003.
- Follow-ups: per-podcast speed and skip-silence; "mark played/unplayed" in the episode list; drag-to-reorder in the queue; artwork (needs the S1-01 image loader); a skip-silence "time saved" counter for the dashboard (S4-08).
