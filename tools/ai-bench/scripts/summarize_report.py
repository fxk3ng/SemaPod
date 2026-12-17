#!/usr/bin/env python3
# Copyright 2026 Felix Knauff
# SPDX-License-Identifier: Apache-2.0
"""
Turns a bench report (results/bench-*.json from tools/ai-bench) into markdown tables for ADR-002.

    python3 -I tools/ai-bench/scripts/summarize_report.py bench-20261205-150026.json [more.json ...]

Several reports are merged per engine (later rows win), so a partial run plus a rerun of a few engines can be
summarised together. Means are over successful cases only; failures are counted separately. Energy columns
appear only for rows measured off the charger (the charge counter is meaningless while charging).
"""
import json
import statistics as st
import sys
from collections import OrderedDict, defaultdict


def mean(rows, key):
    vals = [r[key] for r in rows if isinstance(r.get(key), (int, float))]
    return st.mean(vals) if vals else None


def fmt(v, digits=1, pct=False):
    if v is None:
        return "–"
    return f"{v * 100:.0f} %" if pct else f"{v:.{digits}f}"


def peak_rss(rows):
    vals = [(r.get("resources") or {}).get("peakRssMb") for r in rows]
    vals = [v for v in vals if isinstance(v, (int, float))]
    return max(vals) if vals else None


def merged(reports, suite):
    by_engine = OrderedDict()
    for rep in reports:
        fresh = defaultdict(list)
        for r in rep.get(suite, []):
            fresh[r.get("engine")].append(r)
        for engine, rows in fresh.items():  # a later report replaces an engine wholesale
            by_engine[engine] = rows
    return by_engine


def asr_table(reports):
    out = ["| Engine | Clip | Status | WER/CER | RTF | Timing | Peak RSS MB | Notes |", "|---|---|---|---|---|---|---|---|"]
    for engine, rows in merged(reports, "asr").items():
        for r in rows:
            if r.get("phase") == "load":
                continue
            er = r.get("errorRate") or {}
            rate = f"{er['rate']:.3f} ({er.get('unit', '?')[0]}ER)" if isinstance(er.get("rate"), (int, float)) else "–"
            out.append(f"| {engine} | {r.get('clip', '')} | {r.get('status')} | {rate} | "
                       f"{fmt(r.get('rtf'), 3)} | {r.get('timing', '')} | {fmt(peak_rss([r]), 0)} | "
                       f"{(r.get('reason') or r.get('notes') or '')[:90]} |")
    return "\n".join(out)


def diar_table(reports):
    out = ["| Engine | Clip | Threshold | DER | Miss | FA | Confusion | Speakers (ref/hyp) | RTF |", "|---|---|---|---|---|---|---|---|---|"]
    for engine, rows in merged(reports, "diarization").items():
        for r in rows:
            if r.get("phase") == "load" or r.get("status") != "ok":
                continue
            out.append(f"| {engine} | {r.get('clip', '')} | {r.get('threshold', '')} | {fmt(r.get('der'), 3)} | "
                       f"{fmt(r.get('missRate'), 3)} | {fmt(r.get('falseAlarmRate'), 3)} | {fmt(r.get('confusionRate'), 3)} | "
                       f"{r.get('refSpeakers', '')}/{r.get('hypSpeakers', '')} | {fmt(r.get('rtf'), 3)} |")
    return "\n".join(out)


def llm_tables(reports):
    head = ("| Engine | OK/total | Accuracy | Valid JSON | Latency s | TTFT s | Prefill tok/s | Decode tok/s | "
            "Load s | Peak RSS MB | Error |")
    out = [head, "|---|---|---|---|---|---|---|---|---|---|---|"]
    per_task = defaultdict(dict)
    per_lang = defaultdict(dict)
    for engine, rows in merged(reports, "llm").items():
        load = next((r for r in rows if "case" not in r), {})
        cases = [r for r in rows if "case" in r]
        ok = [r for r in cases if r.get("status") == "ok"]
        err = next((str(r.get("reason") or r.get("error") or "") for r in rows if r.get("status") != "ok"), "")
        scored = [r for r in ok if r.get("correct") is not None]
        acc = sum(bool(r["correct"]) for r in scored) / len(scored) if scored else None
        js = sum(bool(r.get("validJson")) for r in ok) / len(ok) if ok else None
        out.append(f"| {engine} | {len(ok)}/{len(cases)} | {fmt(acc, pct=True)} | {fmt(js, pct=True)} | "
                   f"{fmt(mean(ok, 'latencyS'), 2)} | {fmt(mean(ok, 'ttftS'), 2)} | {fmt(mean(ok, 'prefillTps'), 0)} | "
                   f"{fmt(mean(ok, 'decodeTps'), 1)} | {fmt(load.get('loadS'), 1)} | "
                   f"{fmt(load.get('loadPeakRssMb') or peak_rss([load] + ok), 0)} | {err[:70]} |")
        for key, bucket in (("task", per_task), ("lang", per_lang)):
            groups = defaultdict(list)
            for r in scored:
                groups[r.get(key)].append(bool(r["correct"]))
            for g, vals in groups.items():
                bucket[engine][g] = f"{sum(vals)}/{len(vals)}"
    sections = ["\n".join(out)]
    for title, bucket in (("Accuracy by task", per_task), ("Accuracy by language", per_lang)):
        cols = sorted({c for v in bucket.values() for c in v if c is not None})
        if not cols:
            continue
        rows = [f"| Engine | {' | '.join(cols)} |", "|---|" + "---|" * len(cols)]
        rows += [f"| {e} | {' | '.join(v.get(c, '–') for c in cols)} |" for e, v in bucket.items()]
        sections.append(f"**{title}**\n\n" + "\n".join(rows))
    return "\n\n".join(sections)


def main(paths):
    reports = [json.load(open(p, encoding="utf-8")) for p in paths]
    first = reports[0]
    dev = first.get("device", {})
    charging = [((r.get("resources") or {}).get("charging")) for rep in reports for s in ("asr", "llm", "diarization")
                for r in rep.get(s, [])]
    print(f"Device: {dev.get('model')} ({dev.get('socModel')}), Android {dev.get('androidRelease')}, "
          f"{dev.get('totalRamMb')} MB RAM. Reports: {', '.join(r.get('startedAt', '?') for r in reports)}; "
          f"finished: {', '.join(str(r.get('finishedAt', 'no (partial)')) for r in reports)}.")
    if charging and all(charging):
        print("All rows measured while charging: no energy figures.")
    print("\n### Probe\n")
    print("```json\n" + json.dumps(first.get("probe"), indent=1)[:4000] + "\n```")
    if any(rep.get("asr") for rep in reports):
        print("\n### ASR\n\n" + asr_table(reports))
    if any(rep.get("diarization") for rep in reports):
        print("\n### Diarization\n\n" + diar_table(reports))
    if any(rep.get("llm") for rep in reports):
        print("\n### LLM\n\n" + llm_tables(reports))


if __name__ == "__main__":
    if len(sys.argv) < 2:
        sys.exit(__doc__)
    main(sys.argv[1:])
