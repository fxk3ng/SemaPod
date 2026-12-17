# ADR-004: AI contracts and capability routing

- **Status:** Accepted (implements PLAN S0-04; no "DEFAULT – confirm" items touched)
- **Date:** 2026-12-05
- **Task:** S0-04

## Context
CLAUDE.md rule 2: feature code never calls a model SDK. It goes through `ai-api`, and a `CapabilityRouter` picks OS AI → bundled NPU/GPU → bundled CPU. PLAN S0-04 sketches the interfaces. A few things weren't decided yet:
- how language support affects the order;
- what happens when a provider fails mid-job (quota, heat, missing model);
- how streaming ASR survives a fallback.

S0-02 (ADR-002) supplied facts that shape the answers:
- Gemini Nano's Prompt API is validated for EN/KO only.
- AICore enforces per-app quotas (`PER_APP_BATTERY_USE_QUOTA_EXCEEDED`).
- ML Kit word timing gives start times only.
- A known speaker count brings diarization to oracle DER.

## Options
1. **Static order by tier only.** Simple, but it would send German prompts to Nano although a bundled model has full support.
2. **Score-based selection** (quality × speed × energy weights per provider/language). Most flexible, but needs per-device numbers we don't have yet (ADR-002 has one device).
3. **Support level first, then tier, with typed failures and cool-downs.** Deterministic, testable, and uses only what providers can say about themselves.

## Decision
Option 3. It's implemented in `ai-api` (`DefaultCapabilityRouter`), and the fakes are in `ai-fake`.

- **Ordering:** every provider reports `supports(lang)` as FULL, DEGRADED or NONE. The candidates are all FULL providers in tier order, then all DEGRADED ones in tier order, with registration order breaking ties within a tier. So a FULL bundled model beats a DEGRADED OS model, and DEGRADED is used only when nothing is FULL.
- **Typed failures:** a provider that can't serve a request throws `AiUnavailableException(reason)`, and the router moves to the next candidate. Any other exception is a bug and propagates: no silent fallbacks that hide defects.
- **Cool-downs** (in memory, reset on app start):

  | Reason | Cool-down |
  |---|---|
  | `NOT_SUPPORTED` | rest of session |
  | `QUOTA_EXHAUSTED` | 1 h |
  | `THERMAL` | 5 min |
  | `BUSY` | 0 |
  | `NOT_INSTALLED`, `LANGUAGE_UNSUPPORTED`, `INPUT_TOO_LONG` | 0 (skipped for that call only) |

  The values are in `RouterPolicy`. Failures seen outside a call, e.g. an OS callback, go in through `reportUnavailable`.
- **Streaming ASR:** `transcribe()` returns a cold `Flow<AsrSegment>`.
  - If the engine fails, the next one resumes at the end of the last **final** segment (`AsrOptions.resumeFromMs`). Final segments it re-emits from before that point are dropped.
  - Non-final segments are provisional by contract.
  - Only engine errors trigger fallback, never collector errors (exception transparency).
- **Contract details that come from S0-02:**
  - `Word.endMs` is mandatory. Engines with start-only timing must fill it from the next word or an `Aligner`.
  - `DiarizationOptions.expectedSpeakers` carries the speaker count from `<podcast:person>`.
  - `LlmRequest` defaults to 256 output tokens.
- **Platform independence:** `ai-api`, `ai-fake` and `sema-core` commonMain must not import `android.*`, `androidx.*`, `java.*` or `javax.*`. A detekt `ForbiddenImport` rule scoped to `**/commonMain/**` enforces this, because with only JVM targets today the compiler wouldn't catch it.

## Consequences
- Router behaviour is fully unit-tested with stubs: 15 tests covering every fallback path, plus 9 for the fakes, including a mid-episode ASR fallback.
- Providers must implement `supports()` honestly and cheaply, because it runs on every routing decision. Android providers (S2) should cache AICore status and not call `checkStatus()` each time.
- Quality differences *within* the same support level (e.g. Whisper base vs. small) are expressed only through registration order. If ADR-002's per-device numbers show that this isn't enough, revisit with option 2 and keep this interface.
- Cool-downs are not persisted. After a restart a quota-exhausted Nano gets one failing call before the router moves on, which is acceptable.
- `CONTRACT_VERSION` = 1. Bump it on any incompatible interface change.
