# ADR-014: Library search – indexes and result fusion

- **Status:** Accepted (S2-10, 2026-12-06)
- **Context:** PLAN S2-10 asks for library-wide search over transcripts, by words (FTS) and by meaning (embeddings), shown as chapter cards you can jump to. Most episodes on a phone are not analysed yet, but many feeds ship a publisher transcript (imported by S1-07).

## Decisions

1. **Two text sources, no double counting.**
   - Analysed episodes are searched through `sem_utterance_fts`.
   - Not-yet-analysed episodes are searched through a new `publisher_segment_fts` (DB v12). The v11 → v12 migration backfills it.
   - An episode with SEM utterances is excluded from the publisher index query.
2. **The publisher index is a plain FTS4 table**, holding its own copy of the text (episodeId and idx are `notindexed`). It is not an external-content table.
   - `publisher_transcript_segment` has no INTEGER PRIMARY KEY, so its implicit rowids may change on VACUUM, which would silently desynchronise an external-content index.
   - `PublisherDao.save` rewrites the index rows in the same transaction. It also drops rows of deleted episodes, because cascades don't reach virtual tables.
   - The text is stored twice. Publisher transcripts are small (about 100 kB per hour of speech).
3. **Ranking by reciprocal-rank fusion (k = 60) at chapter level.**
   - Hits are first grouped into the chapter that shows for the episode (USER > publisher > AI, `ChapterPrecedence`), or the whole episode if it has none.
   - Word matches rank chapters by hit count. Meaning matches rank them by best cosine.
   - Score = Σ 1/(k + rank). FTS4 has no BM25, and cosine scores aren't comparable to anything lexical, so rank fusion needs no calibration.
4. **Meaning search is optional.**
   - It goes through the `CapabilityRouter` embedder (rule 2), and the query must use the same `modelId` the chunks were embedded with.
   - If no embedder is available, the query is shorter than 4 characters, or the provider is exhausted, search falls back to words only, and the UI says so.
   - Cosine floor: 0.35. This is a placeholder until real embedders are measured (DT-014).
5. **Snippets** come from FTS `snippet()` with U+0002/U+0003 as match markers, so they can't collide with transcript text.

## Consequences

- Search works today on publisher transcripts. Meaning search becomes active as soon as an embedder provider is registered.
- Chapter titles and summaries are not indexed themselves (follow-up). A match inside a chapter's speech still lands on that chapter's card.
- Brute-force vector search over every chunk is fine for now (S2-01 measurements pending on a phone). Revisit if libraries grow past ~10⁵ chunks.
