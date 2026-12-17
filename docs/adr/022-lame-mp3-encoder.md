# ADR-022: MP3 clips from any episode with LAME (LGPL), built from source as its own library

**Status:** accepted (Felix, 2026-12-10: "LGPL is fine for this project") · **Relates to:** S5-14 (clips), S5-21, CLAUDE.md rule 3

## Context
- Before this, clips were MP3 only for MP3 episodes, because their frames were copied. AAC/M4A and Opus episodes could be clipped only as Opus or WAV. Fades ruled out MP3, since copied frames can't fade.
- Android has no MP3 encoder (MediaCodec offers AAC, Opus, AMR and FLAC).
- LAME 3.100 (2017, the latest release) is LGPL-2.0-or-later. Its LICENSE asks for three things: link to it as a separate library, acknowledge it with a link to the project, and give modifications back.

## Options
1. **LAME from source** (ndk-build), unmodified, as `libmp3lame.so`, with our JNI shim in a second library.
2. A prebuilt LAME AAR from a third party. It would be smaller to add, but we couldn't check what's in it, and the LGPL source and relinking duties would still be ours.
3. Shine (a fixed-point MP3 encoder). It is LGPL-2.0 too, with lower quality and no psychoacoustic model.

## Decision
Option 1.

**Packaging:**
- Module `sema-mp3`. `src/main/cpp/lame` holds the encoder library files of the release, exactly as published. The archive's SHA-256 is recorded in `README.semapod`.
- `config/config.h` stands in for the configure script's output. `Android.mk` builds `libmp3lame.so` from the LAME sources and `libsemamp3.so` (our JNI shim, calling only `lame.h`), dynamically linked to it, so LAME can be swapped for another build of it (LGPL §6).
- The NDK version is pinned in the version catalog, for all four ABIs the app ships.

**Encoding:**
- CBR at the input's rate: mono 64 kbps, two channels joint stereo at 128 kbps, `-q 2`.
- More than two channels are downmixed to stereo first.
- LAME's Info/LAME frame is written over the reserved first frame. It carries the frame count, encoder delay and padding, for exact length and gapless playback.
- The app writes the ID3v2.3 tag; LAME's own tag writing is off.

**When frames are copied:** an MP3 episode cut without fades is still copied frame by frame (lossless and fast). Everything else is encoded.

**Licence duties:**
- The LGPL text and the notice ship as assets and show under Settings → About → Open-source licences.
- THIRD_PARTY lists LAME with the attribution link.

## Consequences
- The APK grows by LAME's code for four ABIs, roughly 0.2–0.3 MB each (to be measured on the release build).
- The build now needs NDK 28.2 (`ndk` in `libs.versions.toml`).
- JVM unit tests can't load the native library. The file layout is tested with a fake encoder, the encoder itself on a host build of the same sources (in development) and on the phone (DT-059).
- **Source offer:** LAME is unmodified, so the notice points to the exact upstream archive and its hash, and the repo holds the build files. **Felix to confirm** whether a written offer with a contact address should be added for the release.

## Addendum S5-28 (2026-12-11): an MP3 encoder with fewer duties?
Felix asked to consider an encoder with fewer licence obligations. Looked at:

| Candidate | Licence | Verdict |
|---|---|---|
| Shine (savonet/shine, fixed point) | LGPL (package listings; the repo's COPYING is marked "other") | Same duties as LAME, lower quality. No gain. |
| lieff/mp3-enc-bsd | BSD-2 notice by Andreas Johansson (1998) | Its files (`musicin.c`, `l3psy.c`, `tonal.c`, `portableio.c`, `ieeefloat.c`) are the ISO "dist10" reference encoder, whose own terms the notice doesn't cover. 4 commits, 2018, unmaintained; dist10's quality is far below LAME. **Rejected:** unclear terms are a bigger risk than a clean LGPL (CLAUDE.md: ask before unclear terms). |
| go-mp3 (MIT, Go) | MIT | A Go library, CBR only, quality behind LAME by its own account. A Go runtime in the APK for one encoder is out of proportion. |
| lamejs, LAME wrappers | LGPL (LAME inside) | Same as now. |
| AAC-LC in M4A from the phone's own encoder (MediaCodec via Media3 Transformer, already used) | none for us (part of Android) | No third-party code, no duties, plays everywhere clips are shared (iOS, browsers, messengers). But it isn't MP3, which Felix asked for in S5-21. |

**Conclusion:** there is no permissively licensed MP3 encoder of usable quality with clear provenance. MP3 patents have expired; the duties come only from the code's licence. Two ways to lower them:
1. **Keep LAME and ship its source inside the APK.** LGPL-2.0 §6(a) is met by accompanying the binary with the library's complete source, so no written offer with a contact address is needed. The vendored subset is 940 KB (a few hundred KB zipped as an asset). The relinking duty is already met (`libmp3lame.so` is its own library).
2. **Make AAC/M4A the clip format** and drop LAME: no duties at all, a smaller APK, but no MP3.

**Waiting for Felix:** 1 (recommended, keeps MP3) or 2. Nothing changed in code.

**Decided (Felix, 2026-12-11):** option 1. **Built in S5-30:** `sema-mp3`'s `zipLameSource` task zips what is built (the kept LAME files with COPYING, `config.h`, `Android.mk`, the notice, the LGPL text; 235 KB, reproducible order, no timestamps) into the assets. Settings → About → "LAME source code" saves it through the system's file picker. The written-offer question is closed.

