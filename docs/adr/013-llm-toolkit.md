# ADR-013: LLM toolkit: cache, repair and fallback

- **Status:** Accepted
- **Date:** 2026-12-06
- **Task:** S2-06

## Context
Chaptering, titles, summaries and the ad classifier (S2-07, S2-08, S3-01) all ask an LLM. The primary target is Gemini Nano via ML Kit Prompt: about 4k input tokens, short outputs, a per-app battery quota, and JSON that small models often get almost right. The fallback is a bundled Gemma-class model. Analyses run in the background over hours and must survive quota hits, process death and reboots without paying twice for the same call.

## Decisions
1. **One entry point:** `LlmRunner` in sema-core. Stages never call `LlmEngine.generate` themselves.
2. **Result cache keyed by (stage, modelId, inputHash):**
   - inputHash is FNV-1a 64 over the template id, version and language, the rendered system and user prompt, the schema and the output limit.
   - The cache is global, not per episode: the same question to the same model gets the same answer.
   - Room table `llm_cache` with LRU pruning (20 000 rows). It is *not* cascaded from episodes; pruning removes orphans.
   - A 64-bit hash over ≤ 10⁵ live rows gives a collision probability of ~10⁻⁹. Accepted.
3. **JSON handling:**
   - Repair locally first: fences, chatter, trailing commas, truncation closed after the last complete element.
   - Then check against a JSON-Schema subset, then the caller's decoder.
   - A failure is retried on the same engine (2 retries by default), with the exact problem appended (`$.chapters[1].start: expected integer`). A `MAX_TOKENS` cut doubles the output limit, capped at 1024.
4. **Fallback:**
   - An engine that still fails after its retries throws `AiUnavailableException(INVALID_OUTPUT)`, a new reason with no cool-down. The router then tries the next engine (a bigger model may comply).
   - When every engine fails *only* on output, the runner throws `LlmOutputException`. Stages handle that with a heuristic fallback; it is not retried later, because it is deterministic.
   - Quota, thermal, or a missing model across the whole chain gives `NoProviderException`. `AnalysisJob` now maps this to RETRY (before, it would have failed the work).
5. **Map-reduce:**
   - Map calls run sequentially, so an interrupted run leaves a cached prefix.
   - Reduce is a tree packed by the serving engine's tokenizer.
   - The content budget is (maxInputTokens − prompt overhead) × 0.85.
6. **Prompts:**
   - `PromptTemplate` (id, version, lang) with one-pass `{{var}}` substitution, so transcript text is never re-expanded.
   - `PromptLibrary` falls back from the full tag (`pt-BR`) to the language (`pt`) to `en`.
   - Changing a prompt's wording means bumping its version, which invalidates its cache entries.

## Consequences
- **Budget follows the best engine at the start of a call.** If a fallback engine has a smaller context, it reports INPUT_TOO_LONG and the router moves on. Re-chunking for a smaller fallback is not done; revisit if a real chain has that shape.
- **Cache lookup is by the preferred engine's id first.** Answers cached from an engine that is currently cooled down are not used by its fallback. That's deliberate: a different model gives a different answer.
- **Cached answers are stored after validation.** A cache hit is re-validated before use, so a schema change can't serve stale shapes.
- **Prompts are versioned files (S2-08).** They live in `sema-core/prompts/` and are compiled to Kotlin at build time. `PromptLockTest` enforces a version bump for every wording change, so cached answers to old wording are never reused for new wording.
