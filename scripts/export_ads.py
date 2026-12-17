#!/usr/bin/env python3
# Copyright 2026 Felix Knauff
# SPDX-License-Identifier: Apache-2.0
"""S3-01m: exports the ad corpus from a copy of the app's database.

For every analysed episode it writes, into the output directory (default testdata/ads-local/, git-ignored):
  <slug>.ads.json        detections, publisher chapters, and `truth` (kept from an existing file, else null)
  <slug>.transcript.txt  the phone's transcript, one utterance per line, with the detected ads marked inline

Label an episode by filling `truth` with the real ads (startMs/endMs) and `labeledBy`, then run
  ./gradlew :sema-core:jvmTest -PadCorpus --tests '*AdCorpusReport*'

Usage: scripts/export_ads.sh (copies the database from the phone, runs this, deletes the copy), or
  python3 -I scripts/export_ads.py <semapod.db> [out-dir]
Nothing leaves the machine; the files name episodes of the developer's own library.
"""
import hashlib
import json
import os
import re
import sqlite3
import sys


def slug(podcast, stable_id):
    base = re.sub(r"[^A-Za-z0-9]+", "-", podcast or "podcast").strip("-")[:30] or "podcast"
    return f"{base}_{hashlib.sha1(stable_id.encode()).hexdigest()[:8]}"


def clock(ms):
    s = ms // 1000
    return f"{s // 3600}:{s % 3600 // 60:02d}:{s % 60:02d}"


def words_to_lines(words, pause_ms=700, max_ms=9000):
    lines, cur = [], None
    for w in words:
        if cur and (w["startMs"] - cur["endMs"] > pause_ms or w["startMs"] - cur["startMs"] > max_ms):
            lines.append(cur)
            cur = None
        if cur is None:
            cur = {"startMs": w["startMs"], "endMs": w["endMs"], "speakerId": w["speakerId"], "text": w["text"]}
        else:
            cur["endMs"] = w["endMs"]
            cur["text"] += " " + w["text"]
    return lines + ([cur] if cur else [])


def main():
    db_path = sys.argv[1]
    out = sys.argv[2] if len(sys.argv) > 2 else os.path.join(os.path.dirname(__file__), "..", "testdata", "ads-local")
    os.makedirs(out, exist_ok=True)
    db = sqlite3.connect(f"file:{db_path}?mode=ro", uri=True)
    db.row_factory = sqlite3.Row
    episodes = db.execute(
        """
        SELECT e.id, e.stableId, e.title, e.durationS, p.title AS podcast
        FROM episode e JOIN podcast p ON p.id = e.podcastId
        WHERE e.id IN (SELECT episodeId FROM sem_ad UNION SELECT episodeId FROM sem_utterance)
        ORDER BY p.title, e.pubDateMs
        """
    ).fetchall()
    written = 0
    for e in episodes:
        ads = db.execute(
            "SELECT startMs, endMs, type, sponsor, confidence, signals FROM sem_ad WHERE episodeId = ? ORDER BY startMs",
            (e["id"],),
        ).fetchall()
        chapters = db.execute(
            "SELECT startMs, endMs, title FROM publisher_chapter WHERE episodeId = ? AND toc = 1 ORDER BY startMs",
            (e["id"],),
        ).fetchall()
        lines = db.execute(
            "SELECT startMs, endMs, speakerId, text FROM sem_utterance WHERE episodeId = ? ORDER BY startMs",
            (e["id"],),
        ).fetchall()
        if not lines:  # ASR words only (no utterances yet): lines at pauses > 0.7 s or every ~9 s
            lines = words_to_lines(db.execute(
                "SELECT startMs, endMs, speakerId, text FROM sem_word WHERE episodeId = ? ORDER BY startMs",
                (e["id"],),
            ).fetchall())
        last = max([u["endMs"] for u in lines] + [a["endMs"] for a in ads] + [0])
        duration = max((e["durationS"] or 0) * 1000, last)
        name = slug(e["podcast"], e["stableId"])
        path = os.path.join(out, name + ".ads.json")
        old = {}
        if os.path.exists(path):
            with open(path, encoding="utf-8") as f:
                old = json.load(f)
        case = {
            "name": f"{e['podcast']} – {e['title']}",
            "durationMs": duration,
            "labeledBy": old.get("labeledBy"),
            "truth": old.get("truth"),
            "detected": [
                {
                    "startMs": a["startMs"],
                    "endMs": a["endMs"],
                    "type": a["type"],
                    "sponsor": a["sponsor"],
                    "confidence": round(a["confidence"], 3),
                    "signals": [s for s in (a["signals"] or "").split(",") if s],
                }
                for a in ads
            ],
            "chapters": [{"startMs": c["startMs"], "endMs": c["endMs"], "title": c["title"]} for c in chapters],
        }
        with open(path, "w", encoding="utf-8") as f:
            json.dump(case, f, ensure_ascii=False, indent=1)
            f.write("\n")
        with open(os.path.join(out, name + ".transcript.txt"), "w", encoding="utf-8") as f:
            f.write(f"{case['name']}\n{clock(duration)}\n\n")
            marks = sorted(
                [(a["startMs"], f"▶ AD {a['type']} {a['confidence']:.2f} {a['signals'] or ''} until {clock(a['endMs'])}") for a in ads]
                + [(c["startMs"], f"§ CHAPTER {c['title']}") for c in chapters]
            )
            i = 0
            for u in lines:
                while i < len(marks) and marks[i][0] <= u["startMs"]:
                    f.write(f"            {marks[i][1]}  [{clock(marks[i][0])}]\n")
                    i += 1
                who = f"{u['speakerId']}: " if u["speakerId"] else ""
                f.write(f"[{clock(u['startMs'])}] {who}{u['text']}\n")
            for at, text in marks[i:]:
                f.write(f"            {text}  [{clock(at)}]\n")
        written += 1
    print(f"{written} episodes → {os.path.abspath(out)}")


if __name__ == "__main__":
    main()
