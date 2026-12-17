# Hosts and guests: free data sources, and what Podcast Index adds (2026-12-10)

Asked by Felix: free-to-use APIs for more information on hosts and guests, and what the Podcast Index API (key added) can do, especially for telling hosts from guests. Desk research only: the Podcast Index calls could not be tried, because they need the API secret as well as the key (below).

## What SemaPod already does (S4-06a/b)
- `podcast:person` from the episode's and the show's RSS (role host/guest), names from titles and show notes, and the feed's author.
- Wikidata (humans only, namesakes told apart). The show's own Wikidata item gives presenter P371, creator P170 and author P50. Wikipedia supplies the lead paragraph and image.

## Podcast Index API (api.podcastindex.org/api/1.0, spec v1.12.1)
- **Auth:** every keyed call sends `User-Agent`, `X-Auth-Key`, `X-Auth-Date` (unix seconds, 3-minute window) and `Authorization` = sha1(key + secret + date), in hex. The secret never leaves the phone, but it is needed for every keyed endpoint. Only the Apple-replacement `/search` and `/lookup`, the `/value/*` calls, `/hub/pubnotify` and the static files work without a key. `apikey.txt` holds one 20-character key, and there is no secret, so the app can't use it yet. The key is now in the git-ignored `local.properties` (`PODCAST_INDEX_API_KEY`); `PODCAST_INDEX_API_SECRET` is still missing.
- **People data:**
  - Episode objects carry `persons`: `id` (Podcast Index's person id), `name`, `role`, `group`, `href`, `img`. This is the same `podcast:person` tag we read from the RSS ourselves; the new part is a stable person id across shows. Feed objects have no `persons` field.
  - `/search/byperson?q=…&max=…`: "all of the episodes where the specified person is mentioned", searching person tags, episode title and description, and feed owner and author. `PodcastIndexClient.episodesByPerson` already implements it; nothing calls it yet.
  - Feed objects: `author`, `ownerName`, `podcastGuid`, `funding`, `value`, `categories`. `ownerName` and `author` are good host evidence, but we read the same fields from the RSS.
  - Also in episode objects: `transcripts` (url, type), `chaptersUrl`, `soundbites`, `socialInteract`. We get these from the feed already.
- **What it could add:**
  1. **"Also heard in…"** on a person: their other episodes and shows (`search/byperson`). New for listeners, and it doubles as discovery.
  2. **Host or guest, across shows:** someone named in many episodes of *this* show (or as its owner or author) hosts it. Someone named in single episodes of many shows is a guest there. Within one show this needs no API (recurrence over its episodes is local). `byperson` adds the across-shows view.
  3. **Namesakes:** a Wikidata candidate whose name turns up in podcasts of the same category is more likely the right person.
- **Terms:** [Terms of Service](https://github.com/Podcastindex-org/legal/blob/main/TermsOfService.md). The spec states no rate limits; I didn't verify caching or attribution terms in that document.
- **Rule 1:** the allowed calls to Podcast Index are search text (plus country for Apple). A person's name typed or tapped by the listener is search text. Looking up the guests of every episode *automatically* tells Podcast Index what is being listened to. Proposal: on demand only, when the listener opens a person and asks for "also heard in".

## Other free sources
A key embedded in the app shares its quota across every install. Small free tiers therefore don't scale, whatever their price.

| Source | What for | Access | Fit |
|---|---|---|---|
| Wikidata / Wikipedia | everyone notable; presenter/creator on show items | free, no key | in use |
| Wikimedia Commons | photo, licence and author for attribution | free, no key | small add-on |
| Open Library (authors) | authors on book tours: bio, books, photo | free, no key, "aggressive" limits if abused | good, via Wikidata P648 |
| OpenAlex | researchers: institution, topics, works (CC0) | small keyless budget; a free key raises it | good for science guests, via Wikidata P10283 / ORCID P496 |
| MusicBrainz | musicians (core data CC0) | free, 1 request/s per IP, UA required | music shows, via Wikidata P434 |
| ORCID public API | researcher profiles | free registration | overlaps OpenAlex |
| Podchaser | real host and guest credits across shows: the best data for the distinction | 25,000 points a month free (vendor's figure); commercial service | quota shared by all users; terms to check; would need approval |
| Taddy | podcast data, transcripts paid | 500 requests a month free; no caching on our side | doesn't scale; no |
| Listen Notes | podcast search, no people credits | small free tier | no |

Going through Wikidata identifiers (P648, P10283, P434, P496) means looking up *the person already matched*, by id, not searching names. That is precise and sends nothing about the listener's episodes.

## Recommendation
1. **Now, no network:** tell host from guest locally: recurrence of a name across the show's episodes (person tags, titles, notes), feed author and owner, the show's Wikidata presenters, and later the speaker share from diarization.
2. **With the Podcast Index secret:** "Also heard in…" on a person, on demand (`search/byperson`). It also feeds the across-shows host/guest evidence.
3. **Needs Felix's OK (new hosts under rule 1):** enrich an already matched person from Open Library, OpenAlex and MusicBrainz by their Wikidata id.
4. **Not now:** Podchaser and Taddy (quota per app key, commercial terms).

Sources: [Podcast Index API spec](https://raw.githubusercontent.com/Podcastindex-org/docs-api/master/docs/pi_api.json), [Podchaser API vs Listen Notes](https://Podchaser.com/articles/api/podchaser-api-vs-listen-notes-api), [Rephonic on Podchaser API](https://rephonic.com/blog/podchaser-api/), [Taddy pricing](https://taddy.org/developers/pricing), [Taddy vs Podcast Index](https://taddy.org/blog/podcastindex-vs-taddy-podcast-api), [OpenAlex rate limits](https://docs.openalex.org/how-to-use-the-api/rate-limits-and-authentication), [MusicBrainz rate limiting](https://musicbrainz.org/doc/MusicBrainz_API/Rate_Limiting), [Open Library API](https://openlibrary.org/developers/api).
