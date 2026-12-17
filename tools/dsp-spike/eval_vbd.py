# Copyright 2026 Felix Knauff
# SPDX-License-Identifier: Apache-2.0
"""S3-06s: checks our DeepFilterNet3 glue on VoiceBank+DEMAND test (Valentini et al., CC-BY 4.0) against the
published numbers. PESQ via the `pesq` package (ITU-T P.862 reference code; measurement on the host only, never
shipped). Usage: python eval_vbd.py <model-dir> <vbd-dir> [n] [--gains-only] [--chunk-s S]"""
import sys
import os

import numpy as np
import soundfile as sf
from pesq import pesq
from scipy.signal import resample_poly

sys.path.insert(0, os.path.dirname(__file__))
import dfn  # noqa: E402


def si_sdr(ref, est):
    ref, est = ref - ref.mean(), est - est.mean()
    a = np.dot(est, ref) / np.dot(ref, ref)
    return 10 * np.log10(np.sum((a * ref) ** 2) / np.sum((a * ref - est) ** 2))


def main():
    model_dir, vbd = sys.argv[1], sys.argv[2]
    n = int(sys.argv[3]) if len(sys.argv) > 3 and sys.argv[3].isdigit() else 824
    gains_only = "--gains-only" in sys.argv
    chunk = float(sys.argv[sys.argv.index("--chunk-s") + 1]) if "--chunk-s" in sys.argv else None
    m = dfn.Dfn(model_dir)
    names = sorted(os.listdir(os.path.join(vbd, "clean_testset_wav")))[:n]
    rows = []
    for f in names:
        c, sr = sf.read(os.path.join(vbd, "clean_testset_wav", f), dtype="float32")
        x, _ = sf.read(os.path.join(vbd, "noisy_testset_wav", f), dtype="float32")
        assert sr == dfn.SR
        y, _, _ = dfn.enhance(m, x, chunk, gains_only=gains_only)
        c16, x16, y16 = (resample_poly(v, 1, 3) for v in (c, x, y))
        rows.append((pesq(16000, c16, x16, "wb"), pesq(16000, c16, y16, "wb"), si_sdr(c, x), si_sdr(c, y)))
    r = np.array(rows).mean(axis=0)
    print(f"{len(rows)} utterances: PESQ-WB noisy {r[0]:.2f} -> {r[1]:.2f}; SI-SDR noisy {r[2]:.1f} -> {r[3]:.1f} dB")


if __name__ == "__main__":
    main()
