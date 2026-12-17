# Test corpus (`testdata/`)

Rules (PLAN.md "Test corpus"):
- Only **CC0 or CC-BY** audio, at most **3 min** per clip. Large real episodes stay on Felix's devices, never in the repo.
- Every clip has a hand-labelled JSON sidecar: reference transcript (word timings where available), speaker labels, chapter boundaries and ad spans.
- Coverage goals: ≥ 2 clips per QA language (DE, EN, ES, FR, PT, IT, NL, JA — DEFAULT, to be confirmed); 2–5 speakers; one clip with ≥ 10 dB mic-gain mismatch; one host-read ad; one inserted DAI-style ad; one bilingual clip.

## Clips
| File | Language | Speakers | Duration | License | Source URL | Attribution text | Labels |
|---|---|---|---|---|---|---|---|
| _(none yet)_ | | | | | | | |

## Benchmark data (S0-02, **not in the repo**)
Large benchmark audio lives on the host (`~/semapod-bench` by default) and on test phones (`/sdcard/Android/data/app.semapod.aibench/files/bench/`). `tools/ai-bench/scripts/prepare_bench_data.py` builds it reproducibly.
| Set | What | License | Attribution |
|---|---|---|---|
| FLEURS dev (google/fleurs) | Per QA language: dev utterances concatenated in archive order to ≥ 600 s (0.3 s gaps), with the normalized transcriptions joined as reference | CC-BY-4.0 | "FLEURS: Few-shot Learning Evaluation of Universal Representations of Speech", Conneau et al., 2022 |
| AMI Meeting Corpus ES2004a, IS1009a (Mix-Headset) | 4-speaker meetings, first 600 s scored | CC-BY-4.0 | AMI Consortium, University of Edinburgh |
| AMI RTTM references (BUTSpeechFIT/AMI-diarization-setup, `only_words`) | Diarization ground truth | Apache-2.0 (setup repo); derived from AMI annotations (CC-BY-4.0) | Landini et al., BUT |
| AMI Meeting Corpus EN2002b, TS3003a, ES2004a, ES2004b, IS1009a, IS1009c, whole meetings (same set) | Error rate at speaker steps of 1, 2.5 and 5 s (S5-45, ADR-028), scored in 10 min pieces on a Mac; not kept | CC-BY-4.0 | AMI Consortium, University of Edinburgh |
| AMI Meeting Corpus IS1009a, TS3003a, ES2004b, whole meetings (Mix-Headset, test split as published in `diarizers-community/ami`, config `ihm`, on Hugging Face) | Diarizer eval (S3-03a, `DiarizerEvalTest`): 16 kHz mono WAV plus an RTTM built from the set's speaker turns; pushed to the test app's `files/ami/` | CC-BY-4.0 | AMI Consortium, University of Edinburgh |
| Synthetic fixture (built into the bench app) | 20 s, 2 tone "speakers", 27-word reference | own (generated) | — |

Caveats: FLEURS is read speech, so expect WER to be lower than on real podcasts. AMI Mix-Headset is far-field-ish meeting audio with plenty of overlap, so expect DER to be higher than on studio podcasts. Neither replaces the hand-labelled podcast clips required above.

## Ad corpus (S3-01m, **not in the repo**)
Hand-labelled ads of real episodes, in `testdata/ads-local/` (git-ignored: it names episodes of the developer's own library, and the transcripts are the publishers' content). `scripts/export_ads.sh` exports the phone's detections and transcripts; a person fills `truth`. Format: `AdCorpus` in `sema-core/ads/AdCorpus.kt`. Report: `./gradlew :sema-core:jvmTest -PadCorpus --tests '*AdCorpusReport*'`.

## Speech-enhancement data (S3-06s, **not in the repo**)
| Set | What | License | Attribution |
|---|---|---|---|
| VoiceBank+DEMAND test (Valentini-Botinhao et al., Edinburgh DataShare 10283/2791) | 824 noisy/clean pairs, 48 kHz; checks the DFN glue (PESQ, SI-SDR) | CC-BY-4.0 | "Noisy speech database for training speech enhancement algorithms and TTS models", C. Valentini-Botinhao, University of Edinburgh, 2017 |
| Podcast excerpts (60 s, from the developer's downloaded episodes and one public Vorpolitisch episode) | Survey of DFN on real shows; A/B set in `~/semapod-spike/S3-06s/` | publishers' copyright; local listening only | — |

## Podcast feeds (S1-02)
- **Synthetic, committed:** `player-feed/src/commonTest/.../Fixtures.kt`. Invented text, each fixture reproducing one real-world quirk (ADR-005).
- **Real-world, not in the repo:** `python3 -I tools/feeds/fetch_feed_fixtures.py` downloads 13 public feeds into the git-ignored `testdata/feeds/real/` and writes an ElementTree/`email.utils` oracle (`<name>.properties`) next to each. `RealFeedsTest` (player-feed jvmTest) checks the parser against them, and skips when the folder is empty.
  - The feeds and their show notes are the publishers' copyright. Use them for local testing only, and don't commit them unless Felix decides otherwise (ADR-005).
  - Feeds change daily, so the oracle is recomputed on every fetch. `--no-download` recomputes it from the files already there.

| Name | Host / generator | Why it's in the set |
|---|---|---|
| npr | NPR | large public broadcaster |
| podcasting20 | self-hosted | heavy Podcasting 2.0 use; namespace URI declared in mixed case |
| bbc | BBC | Media RSS alongside iTunes |
| simplecast | Simplecast | 20.8 MB, 3,000+ items |
| buzzsprout | Buzzsprout | transcripts, chapters, persons |
| transistor | Transistor | transcripts, chapters, persons |
| libsyn | Libsyn | 2,700+ items, `-0000` dates |
| podlove-logbuch, podlove-freakshow | Podlove Publisher | German, Podlove Simple Chapters, many persons |
| dlf | Deutschlandfunk | German public broadcaster |
| anchor | Spotify for Creators | XSL stylesheet PI |
| acast | Acast | `-0000` dates |
| fireside | Fireside | transcripts, chapters, 2,400 persons |

## OPML (S1-04)
- **Synthetic, committed:** `player-feed/src/commonTest/.../opml/OpmlTest.kt`. Invented names and URLs, modelled on the structure of other apps' exports.
- **Real exports (pending):** OPML files exported from ≥ 3 podcast apps on Felix's devices. They contain his subscriptions, so they stay local unless he decides otherwise.

## Generated fixtures (no external content)
| Fixture | Where | What | License |
|---|---|---|---|
| Chaptering golden set | `sema-core/src/commonTest/.../chapters/ChapterFixtures.kt` | 4 seeded synthetic transcripts (30–80 min, 2–3 speakers) with known topic boundaries; generated at test time from a fixed syllable inventory | Our own (generated), no third-party text |

| Clip tones (S5-14) | `feature-clips/src/test/resources/tones-*.mp3`, `feature-clips/src/androidTest/resources/tones-vbr.mp3` | 6 s: 440 Hz, 880 Hz, 1320 Hz for 2 s each at −18 dBFS, 44.1 kHz. Made with ffmpeg's sine source and LAME 3.100 (`-V 4` stereo with LAME tag; `-b 64 -m m` mono). Checks that a cut of 2.0–4.0 s is the 880 Hz stretch | Our own (generated), CC0 |
