# Privacy review (Phase S5)

State of the code on 2026-12-12 (S5-35). Method: every URL, HTTP client and intent in the main sources, the merged manifest, and the build guards. **Not done yet:** watching the real traffic on the phone (DT-085).

## 1. Every host the app contacts

| Host | When | What it gets | Rule 1 |
|---|---|---|---|
| Feed hosts (from the user's subscriptions) | refresh, subscribe, pull down | feed URL; cache headers; the user name and password, if the feed URL contains them, to that host only | RSS |
| Artwork hosts (URLs in feeds and charts) | an image is shown | image URL | artwork |
| Publishers' chapter and transcript files (URLs in feeds) | an episode with such files is imported | file URL | part of RSS |
| Audio hosts and the trackers they chain | download, streaming, prefetch | audio URL, byte range | audio |
| `api.podcastindex.org` | search, people lookup | search text, or a host's or guest's name; API key; time | directory, people |
| `api.fyyd.de` | search | search text | directory |
| `itunes.apple.com` | search, charts | search text or chart ids; country | directory, charts |
| `rss.marketingtools.apple.com` | charts | country | charts |
| `www.wikidata.org` | people lookup, linking a person | a name or ids | Wikidata |
| `<language>.wikipedia.org` | people lookup | names, article title | Wikipedia |
| Wikimedia and Open Library images (URLs from their answers) | a person's page is shown | image URL | see open point 2 |
| `openlibrary.org`, `api.openalex.org`, `musicbrainz.org` | a person's page | only the id from Wikidata | people (ADR-021) |
| Google, through Android (ML Kit, AICore) | a speech language or Gemini Nano is downloaded | Android's request, not ours | models |

Every request of ours carries `SemaPod/<version>` and nothing about the listener. Like any request it shows the IP address.

## 2. What doesn't leave the phone
- Audio given to the analysis, transcripts, analyses, audio fingerprints (spots and episodes, ADR-034), voiceprints, clips, questions to the library, the listening log, the queue and positions.
- Android backup and device transfer are off for all of it (`allowBackup=false`, `data_extraction_rules`). The user's own backup file goes where the user saves it; voiceprints are not in it.
- **Guards in the build:** no Firebase Analytics, Crashlytics, Play measurement or Sentry on the class path; no transport backend for Google's logger (ADR-016).

The user can send things themselves: share a clip or a link, export a backup or OPML, open a link in the browser.

## 3. Found and fixed
- **Streaming sent Android's own user agent**, which names the phone model and build, to every audio host. Downloads, feeds, artwork and lookups never did. Fixed in S5-35 and tested against a local server.

## 4. Permissions

| Permission | Why |
|---|---|
| Internet, network state | feeds, audio, search; Wi-Fi-only downloads |
| Foreground services (playback, data sync, media processing), wake lock, boot completed (WorkManager) | playing, downloading, analysing |
| Notifications | player, new episodes, progress |
| Microphone | ML Kit asks for it even when it reads a file. SemaPod never records |
| Nearby devices (Bluetooth scan, never for location) | only for pausing when an earbud is taken out; asked for when that is switched on |
| Vibrate | the sleep timer's shake to restart |

## 5. Data-safety form, draft for Felix
Not legal advice, and Google's wording at submission decides.

| Question | Draft answer |
|---|---|
| Does the app collect or share required user data types? | Search text leaves the phone and goes to Podcast Index, fyyd and Apple. The cautious answer is "In-app search history: collected, not linked to the user, for app functionality" |
| Encrypted in transit? | **Not all:** feeds and audio may come over plain http when the publisher offers nothing else (ADR-006). Searches and lookups use https |
| Can users ask for deletion? | We keep no data. On the phone: listening history, voices and analyses can each be deleted; uninstalling removes everything |
| Audio, voice recordings | Not collected. Voiceprints of podcast speakers are made and kept on the phone, encrypted, and can be deleted |
| Ads, analytics, accounts | None |

## 6. Open points
1. **Felix:** does the Data safety form need an entry for what ML Kit and AICore do themselves? Google publishes a disclosure per SDK; to be read for the pinned versions before submission.
2. **Felix:** rule 1 allows "artwork" for feeds and names Wikidata, Wikipedia and the people sources. Portraits and book covers from their image hosts are the same services, but the rule doesn't name those hosts.
3. A privacy policy with a public address is needed for the Play listing.
4. A measurement on the phone (DT-085).
