# ADR-011: SEM storage, full-text engine, vector store

- **Status:** Accepted for the storage layout and the vector store. **Full-text engine: Proposed, needs Felix** (CLAUDE.md names FTS5; see the finding below).
- **Date:** 2026-12-06
- **Task:** S2-01

## Context
PLAN S2 defines the Semantic Episode Model: words, utterances, speakers, chapters, ads, entities, summary and embeddings, plus per-stage provenance. Each stage's output must be stored separately, so one stage can be re-run when its model improves. Transcripts need full-text search (S2-09 in-episode, S2-10 library-wide), and chunks need semantic search (S2-07, S2-10, S4-08).

## Decision: storage layout (accepted)
- **One table per SEM part** in the existing app DB (`semapod.db`, v6; one file keeps S1-09 backups consistent):
  - `sem_word`, `sem_utterance`, `sem_speaker`, `sem_chapter`, `sem_ad`, `sem_entity` + `sem_entity_mention`, `sem_summary`, `sem_embedding`.
  - All are `ON DELETE CASCADE` from `episode`.
- **`sem_stage`** (episodeId, stage, modelId, stageVersion, inputHash, completedAtMs). Each `replace…` DAO call swaps one part *and* writes its stage record in one transaction. The S2-02 orchestrator decides from these whether a stage must re-run.
- **Chapters:** `sem_chapter` holds `AI` and `USER` chapters; publisher chapters stay in `publisher_chapter` (S1-07). Re-running AI chaptering and `clearAnalysis` never touch `USER` rows.
- **Domain API:** `SemStore` maps the rows to sema-core types (`SemanticEpisodeModel` and friends).
- **Vectors** are stored L2-normalised as little-endian float32 BLOBs (`Vector.toBytes`), with `modelId` and `dim` per row. Vectors of different models or dimensions are never compared.
- **Stable rowids:** `sem_utterance` and `sem_embedding` have an explicit INTEGER PRIMARY KEY. The full-text index references utterances by rowid, and `VACUUM` / `VACUUM INTO` (backups) may renumber implicit rowids.

## Decision: vector store (accepted)
- **Brute-force cosine** (PLAN: "brute-force cosine first; ADR if switching"). `SemVectorStore` streams `sem_embedding` in keyset pages (512 rows) through a top-k min-heap, so memory is one page whatever the library size.
- **Cost estimate (not measured):** one dot product per stored vector, ~23 M multiply-adds for 1 000 episodes × 60 chunks × 384 dims. Measure on a phone before considering an ANN index (e.g. sqlite-vec or HNSW); that switch would get its own ADR.

## Finding: Android's SQLite has no FTS5
- **Probe:** `CREATE VIRTUAL TABLE … USING fts5(x)` on the emulator (API 36, platform SQLite 3.50.4) and in Robolectric (3.50.6, which mirrors the Android build options). FTS3 and FTS4 work in both; FTS5 fails with "no such module: fts5". Apps can't load extensions into the framework SQLite.
- **Room** supports only `@Fts3`/`@Fts4` entities anyway.

## Options for the full-text engine
1. **FTS4 on the platform SQLite (implemented now).**
   - How: Room `@Fts4(contentEntity = SemUtteranceEntity)`. Room generates the content-sync triggers. Tokenizer `unicode61 remove_diacritics=2` (SQLite ≥ 3.27; minSdk 31 ships 3.32).
   - Pros: no new dependency, no APK growth. Prefix search, `snippet()`, diacritic folding.
   - Cons: no built-in bm25 ranking (it would have to be computed from `matchinfo()` in Kotlin). No trigram tokenizer, so **Japanese/Chinese text isn't segmented**: a JA query only matches whole whitespace-delimited runs, and JA is a QA language (PLAN §1). The SQLite version differs per Android release.
2. **Bundled SQLite** (`androidx.sqlite:sqlite-bundled`, Apache-2.0) with Room's `BundledSQLiteDriver`.
   - Pros: FTS5 (bm25, trigram tokenizer for CJK substring search), the same SQLite version on every phone, and a KMP path for an iOS sema-data later.
   - Costs:
     - About 1–2 MB per ABI.
     - The DB layer moves to the driver API: `openHelper` goes away, which affects S1-09's `VACUUM INTO` and the raw `android.database.sqlite` checks in backup/restore.
     - Robolectric tests need the bundled native library on the host.
     - A one-time switch of all DB code.
3. **Keep FTS4 for Latin scripts and add our own CJK bigram indexing** (a second FTS4 table fed with character bigrams). No new dependency, but it's custom tokenizer code to maintain.

## Recommendation (for Felix)
**Option 2**, decided before S2-09/S2-10 build UI on top of search:
- It keeps CLAUDE.md's "SQLite FTS5".
- It gives JA proper search and bm25 ranking.
- One SQLite everywhere removes a class of per-device bugs.

Until then, option 1 works, and the engine is an implementation detail behind `SemStore.search` / `SemDao`. Switching is a migration that drops `sem_utterance_fts`, creates the FTS5 table and runs `INSERT … ('rebuild')`. No SEM data is lost.

## Consequences
- **Backups:** S1-09 backups include all SEM data automatically (same DB file). Restoring an older backup migrates through 5→6.
- **Tests (Robolectric):**
  - Every SEM part round-trips with its stage record.
  - Re-running a stage replaces only its own output; `USER` chapters survive re-runs and `clearAnalysis`.
  - FTS: prefix and diacritic matching, re-indexing on replace, safe handling of FTS operators in user input (`FtsQuery`), and cascade deletes that also clean the index.
  - The paged vector search equals the exhaustive ranking and isolates models, kinds and dimensions.
  - Migration 5→6 is done by Room itself; the FTS triggers are created by Room's `onPostMigrate`, which `MigrationTestHelper.runMigrationsAndValidate` would skip.
