# ADR-005: Feed engine – module, XML parsing, fixtures

- **Status:** Accepted (no "DEFAULT – confirm" items touched; one open question for Felix, see Consequences)
- **Date:** 2026-12-05
- **Task:** S1-02

## Context
ADR-001 chose a fresh build, so SemaPod parses RSS on the device itself. No server does it for us (rule 1). The parser feeds subscriptions and refresh (S1-04), chapters and publisher transcripts (S1-07), and, via `podcast:person`, the people wiki (S4) and the diarization speaker hint (`DiarizationOptions.expectedSpeakers`, ADR-004).

Things that shape the decision:
- **iOS later:** RSS parsing is pure logic. It belongs in a KMP module, where commonMain can't use `javax.xml`, `XmlPullParser` or any other platform parser.
- **Real feeds aren't XML:** undeclared HTML entities (`&nbsp;`, `&eacute;`), bare `&`, unescaped HTML in `<description>`, namespace prefixes that are never declared, windows-1252 bytes, truncated downloads. A strict parser rejects the whole feed. Users read that as "SemaPod can't play my podcast".
- **Size:** big feeds are 5–20 MB with 3,000+ items (The Daily: 20.8 MB). A full DOM of that is a lot of objects on a low-end phone.
- **Security:** feeds are untrusted input. DTD entity expansion means billion-laughs and XXE risks.

## Options
1. **Platform parsers behind an `expect`/`actual`:** `XmlPullParser` on Android, `NSXMLParser` on iOS. Both are strict and behave differently, so leniency would need two implementations and the tests would only run per platform.
2. **xmlutil 1.0.2** (pdvrieze, Apache-2.0, KMP, active). Good for well-formed XML and serialization. Its core reader is still a conforming XML parser, so it fails on undeclared entities and broken nesting, and we'd add a dependency only to fight its strictness.
3. **Ksoup or another KMP HTML parser** in XML mode. Lenient, but a large dependency built for HTML trees, and namespace support is weak.
4. **Own lenient tokenizer in commonMain** (~300 lines) and a streaming mapper. Zero dependencies, it behaves the same on every platform, and recovery rules are designed for feeds and tested on host.

## Decision
**Option 4**, in a new KMP module `player-feed` (`app.semapod.player.feed`). It has no dependencies beyond the KMP convention (coroutines).

- **Tokenizer (`xml/LenientXml.kt`)** never throws.
  - 111 named entities (the 5 XML ones plus common HTML ones) and numeric references are resolved. Unknown ones and bare `&` are kept verbatim.
  - A `<` that can't start a tag is text.
  - DOCTYPE (including the internal subset), comments and PIs are skipped. **DTD entities are never expanded**, so the parser is immune to billion-laughs and XXE by construction.
- **Nesting recovery:**
  - An end tag for an ancestor closes the open elements implicitly. Stray end tags are ignored.
  - EOF closes everything, so a truncated feed keeps the items that arrived.
  - Nesting beyond 64 levels is dropped rather than recursed into.
- **Streaming:** channel-level elements are kept. Each `<item>`/`<entry>` is built as a small tree, mapped to `FeedEpisode` and dropped. No whole-feed DOM.
- **Namespaces:** matched by URI, case-insensitively and ignoring a trailing slash (podcastindex.org's own feed declares `…/Podcastindex-org/…`). Matched by the conventional prefix when the feed never declared it.
- **Encodings (KMP, no JVM charsets):**
  - Detection order: BOM, then the XML declaration, then UTF-8.
  - Supported: UTF-8, UTF-16 LE/BE, ISO-8859-1, windows-1252 and ISO-8859-15.
  - Anything else decodes as UTF-8 with a warning.
  - The HTTP `Content-Type` charset is ignored for now. Callers in S1-04 can pass already-decoded text.
- **Formats:**
  - RSS 2.0, RSS 1.0/RDF, Atom 1.0.
  - iTunes tags, Google Play author/image fallbacks, `content:encoded`, Media RSS fallback for enclosures, `dc:date`.
  - Podcasting 2.0: `guid`, `locked`, `medium`, `funding`, `person` (role/group default `host`/`cast` per spec), `transcript`, `chapters`, `soundbite`, `season`, `episode`.
  - Paging and moves: `atom:link rel=self/next`, `itunes:new-feed-url`.
- **Dates:**
  - RFC 822 with real-world deviations: missing weekday or seconds, full month names, 2-digit years, 27 named zones, `+01:00`.
  - ISO 8601 as well.
  - `-0000` and unknown zone names are UTC.
  - Done with our own civil-date arithmetic (Hinnant), because kotlinx-datetime would be a dependency for two functions.
- **Episode identity:** `stableId` = guid, else enclosure URL, else link, else title@date. Items with neither a title nor any media are dropped with a warning.
- **Errors:** `FeedParseException` only when the document isn't a feed (HTML page, empty, `<rss>` without `<channel>`). Everything else is recovered and reported in `FeedParseResult.warnings`, which are for logs and not shown to users.

### Fixtures and how they're verified (PLAN S1-02: "≥10 real-world feed fixtures")
- **Synthetic, committed (`commonTest/Fixtures.kt`):**
  - 12 fixtures, each reproducing one real-world quirk.
  - All text is invented, so they can live in git and run in CI.
  - Plus date/duration tables whose expected epoch values were computed independently with Python `datetime`.
- **Real-world, not committed:**
  - `tools/feeds/fetch_feed_fixtures.py` downloads 13 public feeds from 12 hosting platforms into the git-ignored `testdata/feeds/real/`.
    - Platforms: NPR, self-hosted P2.0, BBC, Simplecast, Buzzsprout, Transistor, Libsyn, Podlove ×2, Deutschlandfunk, Spotify/Anchor, Acast, Fireside.
  - It writes an **independent oracle** per feed with Python's strict ElementTree and `email.utils`. The oracle shares no code with the parser and covers:
    - item, media, date and duration counts;
    - unique guids;
    - P2.0 transcript, chapter and person counts;
    - a checksum over every item's pubDate.
  - `RealFeedsTest` (jvmTest) compares the two and skips when the folder is absent.
  - The real feeds already caught two oracle bugs: Python treats `-0000` as local time, and ElementTree compares namespace URIs case-sensitively. The parser was right in both cases.

## Consequences
- No new dependency, so nothing to add to THIRD_PARTY.md. We own the leniency rules and their bugs. Every new quirk becomes a synthetic fixture.
- **Open question for Felix:** may real third-party feed XML be committed, e.g. trimmed to a few items? Show notes are the publishers' copyright, so the default is *no*. CI therefore runs only the synthetic fixtures; the real-feed test runs wherever someone has fetched them. If the answer is yes, move a trimmed copy into `testdata/feeds/` and drop the skip.
- Show-notes HTML (`contentHtml`) is raw publisher HTML. S1's episode screen must sanitise it (allow-list) before rendering, and never load remote images or scripts from it without the user acting (rule 1: no tracking pixels).
- Not covered yet:
  - HTTP fetching, conditional GET (ETag / Last-Modified) and paging through `nextPageUrl` → S1-04.
  - Parsing the chapters JSON and transcript files → S1-07.
  - Podlove Simple Chapters (`psc:`, inline in the feed) → S1-07 (Logbuch and Freak Show use them).
- Performance has only been measured on the host JVM: the 20.8 MB / 3,059-item feed parses in ~0.16 s on an M-series Mac. Phone numbers go into DEVICE_TESTS when S1-04 wires the refresh. They're not claimed here.
