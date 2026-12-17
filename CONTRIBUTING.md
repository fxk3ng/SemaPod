# Contributing to SemaPod

Bug reports, ideas and pull requests are welcome. For anything larger, please open an issue first.

## Rules the project won't bend
1. **On-device only.** Audio, transcripts, analyses, voiceprints and listening data never leave the phone. The hosts the
   app may contact are listed in `docs/privacy-review.md`. No analytics, no crash reporters.
2. **Models only through `ai-api`.** The system's model first, then a bundled one. Feature code never calls a model SDK.
3. **Licences.** Don't copy code from GPL projects. Every new dependency and model needs an entry in
   `docs/THIRD_PARTY.md` and in the notices under Settings → About; the build checks the latter.
4. **No secrets.** Keys belong in `secrets.properties`, which Git ignores.
5. **No measured-looking numbers that weren't measured.** Say on which phone and how.

## Before a pull request
```bash
./gradlew ktlintFormat
./gradlew assembleDebug test lint detekt ktlintCheck checkLicenseHeaders
```
- Every `*.kt` and `*.kts` file starts with the licence header; the build checks it.
- Functions in `sema-core` need unit tests. `sema-core` and `ai-api` must stay free of Android imports.
- Test data: invented names and texts only. No publisher's show notes, transcripts or audio.
- If you change what an analysis stage produces, raise its `version`. Prompts are locked by `PromptLockTest`.
- A decision with lasting effect gets a record in `docs/adr/`.

Emulators have neither Gemini Nano nor Android's speech models. Please say which phone you tested on.

Task numbers in comments (`S3-01g`) refer to `docs/PLAN.md`, `ADR-019` to `docs/adr/`. Some comments mention
`docs/PROGRESS.md` or `CLAUDE.md`: those are working notes and not part of this repository.

By contributing you agree that your contribution is licensed under the Apache License 2.0.
