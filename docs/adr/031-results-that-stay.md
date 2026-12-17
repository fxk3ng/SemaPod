# ADR-031: Results that stay when the way they were made changes

- **Status:** Accepted (Felix, 2026-12-15: "Reanalysis triggered for no reason … This should have already been done prior")
- **Date:** 2026-12-15
- **Task:** S5-60

## Context
A stage is skipped when its stored record has the same version and input hash (ADR-012). The input hash also covers
the records of the stages it needs, so any change upstream runs everything after it again. Gemini Nano answers only
apps in front, so a re-run of the text stages shows "Analyse wartet" for hours. Three things changed hashes without
changing a result:
- **SOURCE hashed the episode's length.** The first play stores the player's exact length, which differs from the
  feed's in 44 of 45 analysed episodes on the Pixel. Playing an analysed episode ran all 16 stages again, from "listens
  for ad breaks" on.
- **ADS hashed the show's ad memory**, which grows with every new episode of the show. Each new episode found the ads,
  chapters and summaries of the older ones again.
- **Version bumps of DIARIZE, MERGE and CAST in S5-59** whose results were the same for most episodes: diarization off,
  numbered publisher labels only, one more guest cue.

## Options
| | For | Against |
|---|---|---|
| A. Hash results instead of inputs (each stage's output) | exact | every stage would have to hash what it stored; a large change to the runner |
| B. Never bump a version on a stage with stages after it | no new code | fixes stay unused for analysed episodes, or each fix needs a new key |
| **C. A stage may keep an older record it would reproduce** | small, local | each such rule has to be right; a wrong one keeps a stale result |

## Decision
C. `PipelineStage.keeps(ctx, stored)` (default false) is asked when version or hash differ. True: the record stays
as it is, so does every hash computed from it.
- SOURCE: hashes its decision (ASR, publisher exact or coarse) instead of the length; a record hashed the old way, with
  the feed's or the player's length, stays while the decision is the same.
- ADS: the memory is used but not hashed; a record hashed with the memory as it is now stays.
- DIARIZE: off, every version records the same nothing.
- MERGE: version 1 differs only in numbered labels, which NAMES and the screens leave out.
- CAST: version 4 stays; version 5 only added one guest cue.
- NAMES has no stages after it; it can change its hash freely.

## Consequences
- A version bump on a stage with dependants needs a `keeps` rule, or a reason why everything after it must run again.
- Episodes keep an older result where a rule says so: a cast of version 4 lacks the new guest cue until something
  else changes. Analysing an episode again from its page still runs everything.
