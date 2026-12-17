#!/usr/bin/env python3
# Copyright 2026 Felix Knauff
# SPDX-License-Identifier: Apache-2.0
"""
Downloads real-world podcast feeds for the player-feed parser tests (PLAN S1-02) and writes an independent
oracle for each one.

    python3 -I tools/feeds/fetch_feed_fixtures.py [--out testdata/feeds/real]

The output dir is git-ignored: the feeds are third-party content (see docs/test-corpus.md). For every feed
<name>.xml this writes <name>.properties with counts computed by Python's strict ElementTree parser, which
shares no code with the Kotlin parser. RealFeedsTest (player-feed/src/jvmTest) compares against them and
skips when the dir is missing, so CI and fresh clones still pass.

Only public RSS URLs are fetched (an allowed network category, CLAUDE.md rule 1); no user data is sent.
Downloads go through curl because the macOS python.org build often lacks a CA bundle.
"""
import argparse
import subprocess
import sys
import xml.etree.ElementTree as ET
from datetime import timezone
from email.utils import parsedate_to_datetime
from pathlib import Path

# name -> URL. Chosen to cover different hosting platforms and generators, not for content.
FEEDS = {
    "npr": "https://feeds.npr.org/510289/podcast.xml",
    "podcasting20": "https://mp3s.nashownotes.com/pc20rss.xml",  # self-hosted, heavy Podcasting 2.0 use
    "bbc": "https://podcasts.files.bbci.co.uk/p02nq0gn.rss",
    "simplecast": "https://feeds.simplecast.com/54nAGcIl",  # ~20 MB, large-feed case
    "buzzsprout": "https://feeds.buzzsprout.com/231452.rss",
    "transistor": "https://feeds.transistor.fm/build-your-saas",
    "libsyn": "https://joeroganexp.libsyn.com/rss",
    "podlove-logbuch": "https://logbuch-netzpolitik.de/feed/m4a",  # German, Podlove Simple Chapters
    "podlove-freakshow": "https://freakshow.fm/feed/m4a",
    "dlf": "https://www.deutschlandfunk.de/forschung-aktuell-104.xml",  # German public broadcaster
    "anchor": "https://anchor.fm/s/1311c8b8/podcast/rss",  # Spotify for Creators
    "acast": "https://feeds.acast.com/public/shows/the-rest-is-history-podcast",
    "fireside": "https://feeds.fireside.fm/linuxunplugged/rss",
}

ITUNES = "{http://www.itunes.com/dtds/podcast-1.0.dtd}"
PODCAST_URIS = ("https://podcastindex.org/namespace/1.0",
                "https://github.com/podcastindex-org/podcast-namespace/blob/main/docs/1.0.md")
MEDIA = "{http://search.yahoo.com/mrss/}"
UA = "SemaPod-dev-fixture-fetch/0.1"


def podcast_tags(item, local):
    """Namespace URIs compared case-insensitively: podcastindex.org's own feed declares "Podcastindex-org"."""
    wanted = {f"{{{u}}}{local}".lower() for u in PODCAST_URIS}
    return [c for c in item if isinstance(c.tag, str) and c.tag.lower() in wanted]


def text(el):
    return (el.text or "").strip() if el is not None else ""


def pubdate_s(raw):
    """RFC 2822 via the stdlib; None when Python can't parse it either.

    "-0000" means UTC with the local zone unknown (RFC 2822 3.3). Python returns a naive datetime for it, and
    .timestamp() would then apply the host's zone, so it's pinned to UTC here.
    """
    try:
        dt = parsedate_to_datetime(raw)
    except (TypeError, ValueError, IndexError):
        return None
    return int((dt if dt.tzinfo else dt.replace(tzinfo=timezone.utc)).timestamp())


def oracle(path: Path) -> dict:
    root = ET.parse(path).getroot()
    channel = root.find("channel")
    items = channel.findall("item")
    has_media = 0
    for it in items:
        enc = [e for e in it.findall("enclosure") if (e.get("url") or "").strip()]
        mc = [m for m in it.findall(f"{MEDIA}content") if (m.get("url") or "").strip()]
        has_media += bool(enc or mc)
    titled_or_media = sum(1 for it in items if text(it.find("title")) or text(it.find(f"{ITUNES}title"))
                          or it.find("enclosure") is not None or it.find(f"{MEDIA}content") is not None)
    dates = [pubdate_s(text(it.find("pubDate"))) for it in items if text(it.find("pubDate"))]
    return {
        "title": text(channel.find("title")),
        # Checksum over every item date Python could parse; compared only if it parsed all of them.
        "pubDatesPythonParsed": sum(d is not None for d in dates),
        "pubDateSumSeconds": sum(d for d in dates if d is not None),
        "episodes": titled_or_media,
        "withMedia": has_media,
        "withPubDate": sum(1 for it in items if text(it.find("pubDate"))),
        "withDuration": sum(1 for it in items if text(it.find(f"{ITUNES}duration"))),
        "uniqueGuids": len({text(it.find("guid")) for it in items if text(it.find("guid"))}),
        "transcripts": sum(len([t for t in podcast_tags(it, "transcript") if t.get("url")]) for it in items),
        "chapters": sum(1 for it in items if any(c.get("url") for c in podcast_tags(it, "chapters"))),
        "itemPersons": sum(len([p for p in podcast_tags(it, "person") if text(p)]) for it in items),
    }


def write_properties(path: Path, values: dict):
    def esc(v):
        return str(v).replace("\\", "\\\\").replace("\n", " ").encode("ascii", "backslashreplace").decode()
    path.write_text("".join(f"{k}={esc(v)}\n" for k, v in values.items()), encoding="ascii")


def main():
    ap = argparse.ArgumentParser(description=__doc__.split("\n\n")[1])
    ap.add_argument("--out", default="testdata/feeds/real")
    ap.add_argument("--no-download", action="store_true", help="recompute the oracles from the files already in --out")
    args = ap.parse_args()
    out = Path(args.out)
    out.mkdir(parents=True, exist_ok=True)
    failed = []
    for name, url in FEEDS.items():
        xml = out / f"{name}.xml"
        if args.no_download:
            if not xml.exists():
                failed.append(f"{name}: missing (run without --no-download)")
                continue
            r = subprocess.CompletedProcess([], 0)
        else:
            r = subprocess.run(["curl", "-sSfL", "--max-time", "60", "-A", UA, "-o", str(xml), url],
                               capture_output=True, text=True)
        if r.returncode != 0:
            failed.append(f"{name}: {r.stderr.strip()}")
            xml.unlink(missing_ok=True)
            continue
        try:
            values = oracle(xml)
        except (ET.ParseError, AttributeError) as e:  # not strict-XML: keep the feed, no oracle
            values = {"strictParseError": e}
        values["url"] = url
        write_properties(out / f"{name}.properties", values)
        print(f"{name:20} {xml.stat().st_size / 1e6:6.1f} MB  {values}")
    if failed:
        print("failed:\n  " + "\n  ".join(failed), file=sys.stderr)
    return 1 if failed else 0


if __name__ == "__main__":
    sys.exit(main())
