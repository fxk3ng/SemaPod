# Copyright 2026 Felix Knauff
# SPDX-License-Identifier: Apache-2.0
"""S3-06s: matched EQ demo. Correction = target LTAS (mean of reference clips) - clip LTAS, both speech-only power
spectra, smoothed to 1/3 octave, clamped to +-MAX_DB, applied as a linear-phase FIR (offline demo only; on the
phone this would be fitted to a few biquads or DynamicsProcessing pre-EQ bands).
Usage: python match_eq.py <out.wav> <clip.wav> <ref1.wav> [ref2.wav ...]"""
import sys

import numpy as np
import soundfile as sf
from scipy.signal import fftconvolve, welch

MAX_DB, NFFT, LO, HI = 6.0, 8192, 50.0, 10_000.0


def ltas(x, sr):
    f, p = welch(x, sr, nperseg=NFFT)
    return f, 10 * np.log10(p + 1e-20)


def third_octave(f, db):
    out = np.empty_like(db)
    for i, fc in enumerate(f):
        m = (f >= fc / 2 ** (1 / 6)) & (f <= fc * 2 ** (1 / 6))
        out[i] = 10 * np.log10(np.mean(10 ** (db[m] / 10))) if m.any() else db[i]
    return out


def main():
    out, clip, refs = sys.argv[1], sys.argv[2], sys.argv[3:]
    x, sr = sf.read(clip, dtype="float64")
    f, lx = ltas(x, sr)
    lt = np.mean([ltas(sf.read(r, dtype="float64")[0], sr)[1] for r in refs], axis=0)
    norm = lambda l: l - np.mean(l[(f > 300) & (f < 3000)])  # compare shapes, not levels
    corr = third_octave(f, norm(lt)) - third_octave(f, norm(lx))
    corr = np.clip(corr, -MAX_DB, MAX_DB)
    corr[(f < LO) | (f > HI)] = np.clip(corr[(f < LO) | (f > HI)], -MAX_DB, 0)  # never boost the extremes (above 10 kHz: codec low-pass edges)
    h = np.fft.fftshift(np.fft.irfft(10 ** (corr / 20), n=NFFT)) * np.hanning(NFFT)
    y = fftconvolve(x, h, mode="same")
    y *= np.sqrt(np.sum(x * x) / np.sum(y * y))  # same level, so A/B is fair
    sf.write(out, y.astype(np.float32), sr, subtype="PCM_16")
    for fc in (63, 125, 250, 500, 1000, 2000, 4000, 8000, 16000):
        print(f"{fc:>6} Hz {corr[np.argmin(abs(f - fc))]:+5.1f} dB")


if __name__ == "__main__":
    main()
