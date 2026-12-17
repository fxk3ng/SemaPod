# ADR-021: People pages from Podcast Index, Wikidata, Wikipedia, Open Library, OpenAlex and MusicBrainz

**Status:** accepted (Felix, 2026-12-10: "always investigate guest data on episodes"; "if they are free, go ahead") · **Relates to:** S4-06a/b (people lookup), S5-17 (research in `docs/research/people-apis.md`), S5-19, S5-20, CLAUDE.md rule 1

## Context
- Before this, the person card was a dialog with Wikipedia's lead and a button out to the article. Felix: "the wiki page is pretty ugly, it should rather appear in the Journal format and cover info from the sources rather than linking to wikipedia".
- Podcast Index's `search/byperson` is a full-text search over titles, notes and person tags. German shows carry almost no `podcast:person` tags. What it does give is the shows where the name occurs, and the show's author.
- Open Library, OpenAlex and MusicBrainz are free and keyless. Wikidata links people to them by id: P648, P496/P10283 and P434.

## Options
1. Keep linking out to Wikipedia. This sends nothing new, but Felix rejected it.
2. Search each source by name. This catches more people, but sends the name to four services and brings in many namesakes.
3. **Search only Podcast Index by name. Ask the others only by the id Wikidata gives for a person already matched.**

## Decision
Option 3.

**What leaves the phone:**
- Podcast Index gets the name (as it already did for directory search) whenever an episode page with people opens and the people lookup setting is on.
- Wikidata gets the person's Q-id and the Q-ids of the items its statements name. Labels come back in the phone's language and English.
- Wikipedia gets the article title.
- Open Library, OpenAlex and MusicBrainz each get only the id.
- All requests use the generic User-Agent `SemaPod/<version>`. Nothing about the listener is sent.

**How hits count:**
- A Podcast Index hit counts only when the whole name, with accents folded, is in the title, the notes or the show's author.
- Someone hosts a show when they are its author, or when they appear in ≥ 3 of its episodes.
- When Podcast Index says someone hosts the show of the episode being looked at, they are listed as host there, even if the notes made them a guest.

**Caching:**
- Results are cached for 30 days in `person_profile` (by Q-id) and `person_podcasts` (by name key), DB v21.
- When a source fails, only its part of the page is left out until the next refresh.

**Credits:**
- Wikipedia text is CC BY-SA 4.0. The page credits the article and the credit opens it; this is the page's only link out.
- The other sources are CC0 and are credited by name as a courtesy.

## Consequences
- CLAUDE.md rule 1 lists the people lookups.
- `docs/THIRD_PARTY.md` lists each data source and its licence.
- The Settings switch for the people lookup covers all of it. With the switch off, no lookups run.
- A person's books, research and albums show only once Wikidata confirms who they are (status ACCEPTED or CHOSEN). An unconfirmed name gets only its podcasts.
- The episode count Podcast Index gives is a lower bound, because one page of results is capped at 60 episodes. A host of a big show can appear with only a few episodes.
