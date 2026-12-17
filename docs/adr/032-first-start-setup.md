# ADR-032: The first start sets up the analysis

- **Status:** Accepted (Felix, 2026-12-15: "Request all needed permissions and model downloads at first start.")
- **Date:** 2026-12-15
- **Task:** S5-62

## Context
SemaPod's analysis needs three things it cannot have without the listener: the microphone permission (Android's
on-device speech recognizer requires it even for files, ADR-016), the recognizer's language packs, which Android
downloads, and on phones that have it Gemini Nano. Before this task SemaPod asked for each one only when it was
first needed: the microphone in Settings → On-device analysis, a language pack in the middle of an analysis, Gemini
Nano on the models page. The first test on a second phone without Gemini Nano (ASUS Zenfone 10, 2026-12-15) showed
how that goes:
- The first three downloads were analysed without the microphone permission. Their recognition was recorded as
  "skip: no recognizer", and nothing ran it again once the permission came: one episode kept one untitled "Chapter 1"
  and no transcript until the listener started the analysis again by hand.
- The English language pack was asked for in the middle of that analysis.

## Options
| | For | Against |
|---|---|---|
| A. Ask when needed (as before) | asks only for what is used | the first analyses run without a recognizer; a dialog in the middle of an analysis |
| **B. One setup page on the first start, all in one go** | the first analysis has everything; one explanation for all | a page before the library; a language pack that may never be used (English) |
| C. A step-by-step onboarding of several pages | room for more explanation | longer, more to maintain |

## Decision
B. The first start shows one page: notifications (Android 13 and later), the microphone with the same explanation as
in Settings, and the models: transcription for the phone's language, the library's languages and English, and Gemini
Nano where the phone offers it. "Set up everything" asks for the permissions one after the other and then downloads
what the phone can get; "Later" leaves it all to Settings. The page is shown once, also once after the update on
phones that had SemaPod before.
- The downloads belong to the app, not the page (`ModelFetcher`): leaving the page doesn't stop them.
- On a phone without Gemini Nano the page says what that means: transcripts, ads by sound and typical words, chapters
  with key words as titles, no summaries.
- **Catch-up:** episodes whose recognition or sync was skipped for want of a recognizer are queued again when the
  microphone permission arrives (noticed whenever the app comes to the front, whatever way it was given) and when a
  speech language finishes downloading (`RecognizerCatchUp`). They are queued like a download's analysis, so the
  "Analyse automatically" switches apply.

## Consequences
- Nothing new leaves the phone: Android downloads its models itself, as before (CLAUDE.md rule 1).
- English is downloaded on every phone set up with "Set up everything", used or not. Android keeps one pack per
  language for all apps.
- A language pack downloaded later (a new show's language) still comes when it is first needed, or from the models
  page; a show added later doesn't trigger a download by itself.
