# Feature comparison with AntennaPod (S5-11, 2026-12-09)

AntennaPod (GPL-3.0) was **read for reference only**: no code was copied. The point was to find player features that
people expect from a mature open-source podcast app and that SemaPod didn't have yet.

## AirPods auto-pause (the reason for the review)

AntennaPod has **no in-ear detection**. It pauses when the headphones disconnect (Android's `AUDIO_BECOMING_NOISY`)
and can resume when Bluetooth reconnects. SemaPod already did both (S1-23, `ResumeOnBluetooth`: playback paused up
to 30 s before a Bluetooth audio device connects carries on there).

Taking one AirPod out does **not** disconnect it, so neither app saw it. Apple sends the in-ear state only in BLE
proximity advertisements (manufacturer 0x004C, type 0x07). S5-07 reads those: **Settings → Playback → "Pause when an
AirPod comes out"**. It is opt-in and needs the "Nearby devices" permission. The bit layout is undocumented and
Android may filter these frames, so it has to be verified on the phone (DT-044, `adb logcat -s SemaPodEar`).

## Already in SemaPod

Pause on disconnect, resume on Bluetooth reconnect, remap of remote next/previous to skip; playback speed; skip
silence; loudness normalisation; sleep timer (minutes, end of episode, fade-out); chapters (feed, ID3
and AI); transcripts; queue with drag, enqueue / play next; swipe actions on episode rows; favourites and history;
auto-download per show with a keep count, Wi-Fi-only, delete played; OPML import/export and full backup; widget;
share with position; notifications for new episodes; directory search and charts.

## Added now

| Task  | Feature | Where |
|-------|---------|-------|
| S5-07 | Pause when an AirPod comes out (BLE, opt-in) | Settings → Playback |
| S5-08 | Per-podcast speed, skip the first / last N seconds | Podcast page → ⋮ → Playback for this podcast |
| S5-09 | Shake to restart the sleep timer in its last two minutes | Settings → Playback |
| S5-10 | Theme: as the phone / light / dark; pure black in dark mode | Settings → Appearance |

## Suggested, not built yet (rough order of value)

1. **Resume when wired headphones are plugged back in.** Ours does it for Bluetooth only. Small: `ACTION_HEADSET_PLUG`
   with the same "paused moments before" rule.
2. **Auto-download filter per podcast** (include / exclude keywords in the title, minimum length). Useful for feeds
   that mix trailers, re-runs and bonus episodes. Medium: a podcast column and a check in the download planner.
3. **Statistics** (listening time per show, time saved by speed and skip silence, by year). `feature-dashboard` is
   still a placeholder. Computed and kept on the phone, so it fits rule 1. Medium to large.
4. **Feeds behind a login** (HTTP basic auth, e.g. paid feeds) and **editing a feed's URL** after a move. Medium;
   credentials must stay in encrypted local storage and never in backups in plain text.
5. **Lock the queue** (no accidental drags) and a **"continuous playback" off switch** (stop after each episode
   without a sleep timer). Small each.
6. **Download log** (what failed and why). Small; helps support.
7. **Local folders as podcasts** (audiobooks, recordings via SAF). Medium; our analysis pipeline would work on them
   unchanged.
8. **Auto-enable the sleep timer** between set hours. Small, after S5-09 proves itself.

## Deliberately not taken

- **Sync (gpodder.net, Nextcloud):** sends subscriptions and play state to a server. That conflicts with rule 1 and
  needs Felix's decision; a self-hosted Nextcloud target would be the least objectionable option.
- **Proxy settings, custom data folder, HTML export, parental-style controls:** little value for the effort now.
- **Per-podcast volume adaptation:** our loudness normalisation already targets a common loudness per
  episode, which covers the reason AntennaPod offers it.
