# ADR-034: A stream matched to the analysed copy by sound

- **Status:** Accepted (Felix, 2026-12-17: "yes, build the stream matching by sound")
- **Date:** 2026-12-17
- **Task:** S5-71
- **Amends:** ADR-023 (ads skip only in the analysed copy), ADR-030 (download only to analyse)

## Context
Hosts that insert ads per download serve every fetch of an episode with other spots, of other lengths. ADR-023 lets
detected ads skip only in the copy the analysis heard, compared by length in bytes; in any other copy they are only
marked, because their times are off by the difference of the inserted ads before them. With "download only to
analyse" (ADR-030) that is the normal case: the episode is analysed from a night download, deleted, and streamed later.
In every such episode checked on the Pixel the stream's length differed from the analysed copy's, so nothing was
skipped while streaming, and the stream's own inserted ads were not even known.

## Options
| | For | Against |
|---|---|---|
| A. Analyse the stream again once it is complete | everything fits the stream | a whole analysis (recognition most of all) per listen; nothing before the file is complete |
| **B. Match the stream to the analysed copy by sound** | the show's own audio is the same in both fills, only shifted; a stream is matched in seconds; works while it is still being fetched | a print of the analysed copy has to be kept; only episodes analysed from now on have one |
| C. Match by the transcript (recognise probes of the stream, as SYNC does) | no print to keep | needs the recognizer while playing, slow, and coarse at the edges |

## Decision
B.
- **Print:** SPOTS already computes the whole episode's landmarks (pairs of spectral peaks) when the spot library has
  prints. It now always does and also stores them, thinned to one in eight by hash (`audio:print`, about 70 KB an
  hour). SPOTS results of version 1 stay (`keeps`), so no analysis runs again for this; those episodes have no print.
- **Match:** as a stream of another length is cached (each prefetch window, or once the whole file is there), its new
  part is decoded and its landmarks added (`GrowingPrints`). Every landmark votes for the shift to the analysed
  landmarks with its hash; per block of about 10 s the shift with at least 6 votes wins. Runs of landmarks agreeing
  with one shift are pieces of the show's own audio; what lies between them are gaps. The map (`audio:stream_map`)
  belongs to one length of the stream.
- **Ads:** an analysed ad of which at least half is found in the stream moves with its piece and skips as in the
  analysed copy. One the stream doesn't hold (an ad inserted into the analysed copy only) goes. A gap of 5 s or more
  on the stream's side is an inserted ad of the stream when the two sides differ in length by 1 s or more, or when the
  analysed copy had an ad there. It skips as an inserted ad, 1 s inside its edges, so the show's audio around it is
  never skipped. Past the part matched so far, ads are marked where the last shift puts them, not skipped.
- **Look-ahead:** the look-ahead (S5-27b) no longer runs for an episode already analysed from a whole copy. It saved the
  stream's length as the analysed one, which would have let the other copy's ads skip at their old times.
- Matching runs only where the prefetch runs (the podcast is analysed automatically), on the stream cache's own files.
  Nothing leaves the phone.

## Consequences
- In streams of shows analysed overnight, host reads and the analysed copy's ads skip at their places in the stream,
  and the stream's own inserted ads skip too.
- Episodes analysed before this change have no print and behave as before (marked only).
- The transcript and chapters keep the analysed copy's times; in a matched stream they are off by the shift. The same
  map could move them too (not done yet).
- On Wi-Fi the whole file is fetched in one go and matched afterwards (the decode takes a few seconds to a minute):
  a pre-roll at the very start may already play before the map exists.
- A complete stream is still analysed in full afterwards where automatic analysis allows it (S5-27); then that
  analysis is the stream's own and the map is no longer used.
