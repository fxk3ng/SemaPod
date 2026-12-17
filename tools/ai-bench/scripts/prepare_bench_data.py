#!/usr/bin/env python3
# Copyright 2026 Felix Knauff
# SPDX-License-Identifier: Apache-2.0
"""
Prepares benchmark data for tools/ai-bench on the host, outside the repo, then (optionally) pushes it to a phone.

    python3 -I tools/ai-bench/scripts/prepare_bench_data.py --out ~/semapod-bench [--langs de,en,...] [--whisper tiny,base,small]
                                                             [--llm qwen3-0.6b] [--push SERIAL]

Downloads (stdlib only, cached in --out/cache):
  * FLEURS dev split (google/fleurs, CC-BY-4.0): per language, utterances are concatenated in file order until
    >= --seconds (default 600 s), with 0.3 s silence between them. Reference = the normalized FLEURS transcriptions.
  * AMI meetings ES2004a, IS1009a (Mix-Headset, CC-BY-4.0) + RTTMs from BUTSpeechFIT/AMI-diarization-setup
    (Apache-2.0, "only_words" references).
  * sherpa-onnx Whisper int8 models (MIT weights), pyannote segmentation-3.0 (MIT), 3D-Speaker CAM++ VoxCeleb
    embedding (Apache-2.0).
  * LiteRT-LM models from litert-community on Hugging Face (Qwen3 0.6B, Apache-2.0 by default).

Nothing here is committed. Large data stays on the host and the phone (docs/test-corpus.md, "Benchmark data").
"""
import argparse
import array
import csv
import struct
import json
import shutil
import subprocess
import sys
import tarfile
import urllib.request
import wave
from pathlib import Path

FLEURS = "https://huggingface.co/datasets/google/fleurs/resolve/main/data/{cfg}/{file}"
FLEURS_CFG = {"de": "de_de", "en": "en_us", "es": "es_419", "fr": "fr_fr", "pt": "pt_br", "it": "it_it", "nl": "nl_nl", "ja": "ja_jp"}
AMI_WAV = "https://groups.inf.ed.ac.uk/ami/AMICorpusMirror/amicorpus/{m}/audio/{m}.Mix-Headset.wav"
AMI_RTTM = "https://raw.githubusercontent.com/BUTSpeechFIT/AMI-diarization-setup/main/only_words/rttms/test/{m}.rttm"
AMI_MEETINGS = ["ES2004a", "IS1009a"]
SHERPA = "https://github.com/k2-fsa/sherpa-onnx/releases/download"
SEGMENTATION = f"{SHERPA}/speaker-segmentation-models/sherpa-onnx-pyannote-segmentation-3-0.tar.bz2"
EMBEDDING = f"{SHERPA}/speaker-recongition-models/3dspeaker_speech_campplus_sv_en_voxceleb_16k.onnx"
HF = "https://huggingface.co/litert-community/{repo}/resolve/main/{file}"
# id: (repo, file, licence, backends or None = any). Licences checked 2026-12-05; see docs/THIRD_PARTY.md.
LLMS = {
    "qwen3-0.6b": ("Qwen3-0.6B", "Qwen3-0.6B.litertlm", "Apache-2.0", None),
    "qwen3.5-0.8b": ("Qwen3.5-0.8B", "Qwen3.5-0.8B_int8.litertlm", "Apache-2.0", None),
    "qwen2.5-1.5b": ("Qwen2.5-1.5B-Instruct", "Qwen2.5-1.5B-Instruct_multi-prefill-seq_q8_ekv4096.litertlm", "Apache-2.0", None),
    # LFM Open License v1.0: no commercial use for orgs with >= USD 10M revenue. Bench only; product use needs Felix.
    "lfm3-1.7b": ("LFM3-1.7B-LiteRT", "LFM3-1.7B_int8_ekv4096.litertlm", "LFM-1.0 (restricted)", None),
    "gemma4-e2b": ("gemma-4-E2B-it-litert-lm", "gemma-4-E2B-it.litertlm", "Apache-2.0", ["CPU", "GPU"]),
    "gemma4-e2b-g5": ("gemma-4-E2B-it-litert-lm", "gemma-4-E2B-it_Google_Tensor_G5.litertlm", "Apache-2.0", ["GOOGLE_TENSOR", "NPU"]),
    "smollm3-3b": ("SmolLM3-3B", "SmolLM3-3B_q4_block32_ekv4096.litertlm", "Apache-2.0", None),
    "phi4-mini": ("Phi-4-mini-instruct", "Phi-4-mini-instruct_multi-prefill-seq_q8_ekv4096.litertlm", "MIT", None),
}
SHOOTOUT = ",".join(LLMS)
SR = 16_000
GAP_S = 0.3


def fetch(url: str, dest: Path) -> Path:
    if dest.exists() and dest.stat().st_size > 0:
        return dest
    dest.parent.mkdir(parents=True, exist_ok=True)
    tmp = dest.with_suffix(dest.suffix + ".part")
    print(f"  downloading {url}", flush=True)
    if shutil.which("curl"):
        # curl uses the OS trust store; python.org builds on macOS often have no CA bundle installed.
        subprocess.run(["curl", "-fL", "--retry", "3", "-sS", "-A", "semapod-ai-bench-prep/1.0", "-o", str(tmp), url], check=True)
    else:
        req = urllib.request.Request(url, headers={"User-Agent": "semapod-ai-bench-prep/1.0"})
        with urllib.request.urlopen(req) as r, open(tmp, "wb") as f:
            shutil.copyfileobj(r, f, length=1 << 20)
    tmp.rename(dest)
    return dest


def read_wav_pcm16(data: bytes) -> tuple[int, int, bytes]:
    """Returns (sample_rate, channels, PCM16-LE bytes). Accepts PCM16 and IEEE float32 (FLEURS uses float32)."""
    if data[:4] != b"RIFF" or data[8:12] != b"WAVE":
        raise ValueError("not RIFF/WAVE")
    pos, fmt, ch, sr, bits = 12, None, 0, 0, 0
    while pos + 8 <= len(data):
        cid, size = data[pos:pos + 4], struct.unpack_from("<I", data, pos + 4)[0]
        body = data[pos + 8:pos + 8 + size]
        if cid == b"fmt ":
            fmt, ch, sr = struct.unpack_from("<HHI", body, 0)
            bits = struct.unpack_from("<H", body, 14)[0]
            if fmt == 0xFFFE:  # WAVE_FORMAT_EXTENSIBLE: real format in the sub-format GUID
                fmt = struct.unpack_from("<H", body, 24)[0]
        elif cid == b"data":
            if fmt == 1 and bits == 16:
                return sr, ch, bytes(body)
            if fmt == 3 and bits == 32:
                f = array.array("f")
                f.frombytes(body[: len(body) // 4 * 4])
                pcm = array.array("h", (max(-32768, min(32767, int(round(x * 32767.0)))) for x in f))
                return sr, ch, pcm.tobytes()
            raise ValueError(f"unsupported WAV format {fmt}/{bits} bit")
        pos += 8 + size + (size & 1)
    raise ValueError("no data chunk")


def build_fleurs(lang: str, out: Path, cache: Path, seconds: float) -> dict:
    cfg = FLEURS_CFG[lang]
    tsv = fetch(FLEURS.format(cfg=cfg, file="dev.tsv"), cache / cfg / "dev.tsv")
    tgz = fetch(FLEURS.format(cfg=cfg, file="audio/dev.tar.gz"), cache / cfg / "dev.tar.gz")
    # dev.tsv columns: id, file_name, raw_transcription, transcription, phonemes, num_samples, gender
    rows = [r for r in csv.reader(open(tsv, encoding="utf-8"), delimiter="\t", quoting=csv.QUOTE_NONE) if len(r) >= 4]
    by_file = {r[1]: r[3] for r in rows}
    frames, texts, total = [], [], 0.0
    gap = b"\x00\x00" * int(GAP_S * SR)
    with tarfile.open(tgz, "r:gz") as tar:
        for member in tar:
            name = Path(member.name).name
            if not member.isfile() or name not in by_file:
                continue
            sr, ch, pcm = read_wav_pcm16(tar.extractfile(member).read())
            if sr != SR or ch != 1:
                continue
            frames += [pcm, gap]
            texts.append(by_file[name])
            total += len(pcm) / 2 / SR + GAP_S
            if total >= seconds:
                break
    wav_path = out / "audio" / f"fleurs_{cfg}.wav"
    wav_path.parent.mkdir(parents=True, exist_ok=True)
    with wave.open(str(wav_path), "wb") as w:
        w.setnchannels(1)
        w.setsampwidth(2)
        w.setframerate(SR)
        w.writeframes(b"".join(frames))
    sep = "" if lang == "ja" else " "
    (out / "audio" / f"fleurs_{cfg}.txt").write_text(sep.join(texts), encoding="utf-8")
    print(f"  fleurs {lang}: {len(texts)} utterances, {total:.0f} s")
    return {"id": f"fleurs-{lang}", "lang": lang, "wav": f"audio/fleurs_{cfg}.wav", "reference": f"audio/fleurs_{cfg}.txt"}


def build_ami(meeting: str, out: Path, cache: Path, seconds: float) -> dict:
    wav = fetch(AMI_WAV.format(m=meeting), cache / "ami" / f"{meeting}.wav")
    with wave.open(str(wav)) as w:
        if w.getframerate() != SR or w.getsampwidth() != 2:
            sys.exit(f"{meeting}: expected 16 kHz PCM16, got {w.getframerate()} Hz / {8 * w.getsampwidth()} bit")
    shutil.copy(wav, out / "audio" / f"{meeting}.wav")
    fetch(AMI_RTTM.format(m=meeting), out / "audio" / f"{meeting}.rttm")
    return {"id": f"ami-{meeting}", "wav": f"audio/{meeting}.wav", "rttm": f"audio/{meeting}.rttm", "maxSeconds": seconds}


def untar(archive: Path, dest: Path) -> None:
    with tarfile.open(archive) as t:
        t.extractall(dest, filter="data")


def main() -> None:
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--out", type=Path, default=Path.home() / "semapod-bench")
    ap.add_argument("--langs", default=",".join(FLEURS_CFG))
    ap.add_argument("--seconds", type=float, default=600.0, help="target length of each ASR clip / diarization window")
    ap.add_argument("--whisper", default="tiny,base,small")
    ap.add_argument("--llm", default="qwen3-0.6b",
                    help=f"comma list of {sorted(LLMS)}, 'shootout' for all of them (~17 GB), empty for none")
    ap.add_argument("--extra-llm", action="append", default=[], metavar="ID=PATH",
                    help="add a local .litertlm you obtained yourself, e.g. a Gemma model (check its licence first)")
    ap.add_argument("--push", metavar="SERIAL", help="adb serial to push to after preparing")
    a = ap.parse_args()

    out, cache = a.out.expanduser(), a.out.expanduser() / "cache"
    (out / "audio").mkdir(parents=True, exist_ok=True)
    (out / "models").mkdir(parents=True, exist_ok=True)
    manifest = {"asrClips": [], "diarClips": [], "whisperModels": [], "llmModels": []}

    print("ASR reference clips (FLEURS dev, CC-BY-4.0)")
    for lang in [x for x in a.langs.split(",") if x]:
        manifest["asrClips"].append(build_fleurs(lang, out, cache, a.seconds))

    print("Diarization clips (AMI, CC-BY-4.0)")
    for m in AMI_MEETINGS:
        manifest["diarClips"].append(build_ami(m, out, cache, a.seconds))

    print("Whisper models (sherpa-onnx int8)")
    for size in [x for x in a.whisper.split(",") if x]:
        name = f"sherpa-onnx-whisper-{size}"
        if not (out / "models" / name).is_dir():
            untar(fetch(f"{SHERPA}/asr-models/{name}.tar.bz2", cache / f"{name}.tar.bz2"), out / "models")
        manifest["whisperModels"].append({"id": f"whisper-{size}", "dir": f"models/{name}", "prefix": size})

    print("Diarization models")
    seg_dir = out / "models" / "sherpa-onnx-pyannote-segmentation-3-0"
    if not seg_dir.is_dir():
        untar(fetch(SEGMENTATION, cache / "seg.tar.bz2"), out / "models")
    fetch(EMBEDDING, out / "models" / Path(EMBEDDING).name)
    manifest["diarization"] = {"segmentation": "models/sherpa-onnx-pyannote-segmentation-3-0/model.onnx",
                               "embedding": f"models/{Path(EMBEDDING).name}"}

    print("LLM models (LiteRT-LM)")
    for llm_id in [x for x in (SHOOTOUT if a.llm == "shootout" else a.llm).split(",") if x]:
        repo, file, lic, backends = LLMS[llm_id]
        fetch(HF.format(repo=repo, file=file), out / "models" / file)
        entry = {"id": llm_id, "file": f"models/{file}", "license": lic}
        if backends:
            entry["backends"] = backends
        manifest["llmModels"].append(entry)
    for spec in a.extra_llm:
        llm_id, path = spec.split("=", 1)
        src = Path(path).expanduser()
        shutil.copy(src, out / "models" / src.name)
        manifest["llmModels"].append({"id": llm_id, "file": f"models/{src.name}", "license": "user-supplied"})

    (out / "manifest.json").write_text(json.dumps(manifest, indent=2), encoding="utf-8")
    print(f"Wrote {out / 'manifest.json'}")

    if a.push:
        push(a.push, out)


def push(serial: str, out: Path) -> None:
    """
    Stages the data in /data/local/tmp, then copies it into the (debuggable) bench app's internal files/bench via
    run-as. Files adb pushes straight into Android/data/<pkg> stay owned by shell, and the app can't read them.
    The app must be installed first, and reinstalling it with connectedAndroidTest wipes the data.
    """
    pkg, stage = "app.semapod.aibench", "/data/local/tmp/semapod-bench"
    adb = ["adb", "-s", serial]
    subprocess.run(adb + ["shell", "mkdir", "-p", stage], check=True)
    for item in ["manifest.json", "audio", "models"]:
        subprocess.run(adb + ["push", "--sync", str(out / item), stage + "/"], check=True)
    copy = (f"cd {stage} && tar cf - manifest.json audio models | "
            f"run-as {pkg} sh -c 'rm -rf files/bench && mkdir -p files/bench && tar xf - -C files/bench'")
    subprocess.run(adb + ["shell", copy], check=True)
    subprocess.run(adb + ["shell", "rm", "-rf", stage], check=True)  # don't hold the data twice on the phone
    print(f"Copied into {pkg}:files/bench on {serial}.")


if __name__ == "__main__":
    main()
