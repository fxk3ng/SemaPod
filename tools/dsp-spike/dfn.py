# Copyright 2026 Felix Knauff
# SPDX-License-Identifier: Apache-2.0
"""S3-06s spike: DeepFilterNet3 (ONNX) offline on the host, with our own STFT/feature/deep-filter glue.

The glue follows the published DeepFilterNet v0.5.6 pipeline (MIT/Apache-2.0; read for reference, written anew):
  - 48 kHz, Vorbis window, FFT 960, hop 480, analysis scaled by 1 / (N^2 / (2 hop)), plain overlap-add synthesis
    with the same window. Algorithmic delay of the STFT loop: N - hop = 480 samples.
  - ERB features: band power (mean |X|^2 over the band's bins), 10 log10(. + 1e-10), exponential mean
    normalisation (alpha 0.99, state init linspace(-60, -90)), divided by 40.
  - Complex features (bins 0..95): divided by sqrt of an exponential mean of |X| (init linspace(1e-3, 1e-4)).
  - Features shifted 2 frames earlier (conv lookahead), zero-padded at the end.
  - Stage 1: ERB gains (32 bands) copied to the band's bins. Stage 2: deep filter, order 5, lookahead 2, on bins
    0..95: Y[t,f] = sum_n C[t,f,n] X[t-2+n,f]; above bin 95 the stage-1 output.

Usage: python dfn.py <model-dir> <in.wav> <out.wav> [--atten-lim DB] [--chunk-s S] [--gains-only]
"""
import argparse
import math
import time

import numpy as np
import onnxruntime as ort
import soundfile as sf

SR, N, HOP, NB_ERB, NB_DF, ORDER, DF_LA, CONV_LA = 48_000, 960, 480, 32, 96, 5, 2, 2
ALPHA = 0.99


def erb_widths(sr=SR, fft=N, nb=NB_ERB, min_nb=2):
    f2e = lambda f: 9.265 * math.log1p(f / (24.7 * 9.265))
    e2f = lambda e: 24.7 * 9.265 * (math.exp(e / 9.265) - 1.0)
    lo, hi = f2e(0.0), f2e(sr / 2)
    step, width = (hi - lo) / nb, sr / fft
    out, prev, over = [], 0, 0
    for i in range(1, nb + 1):
        fb = int(round(e2f(lo + i * step) / width))
        n = fb - prev - over
        if n < min_nb:
            over, n = min_nb - n, min_nb
        else:
            over = 0
        out.append(n)
        prev = fb
    out[-1] += 1  # fft/2 + 1 bins
    out[-1] -= sum(out) - (fft // 2 + 1)
    return np.array(out)


WIDTHS = erb_widths()
assert WIDTHS.sum() == N // 2 + 1, WIDTHS.sum()
BAND_OF_BIN = np.repeat(np.arange(NB_ERB), WIDTHS)
WINDOW = np.sin(0.5 * np.pi * np.sin(0.5 * np.pi * (np.arange(N) + 0.5) / (N // 2)) ** 2).astype(np.float32)
WNORM = 1.0 / (N * N / (2 * HOP))


def stft(x):
    """x padded with N at the end (as the reference); frame t covers samples [t*HOP - (N-HOP), t*HOP + HOP)."""
    x = np.concatenate([np.zeros(N - HOP, np.float32), x, np.zeros(N, np.float32)])
    t = (len(x) - N) // HOP + 1
    idx = np.arange(N)[None, :] + HOP * np.arange(t)[:, None]
    return (np.fft.rfft(x[idx] * WINDOW, axis=1) * WNORM).astype(np.complex64)


def istft(spec, length):
    """Overlap-add with the same window. numpy's irfft divides by N, realfft's inverse doesn't: hence * N. With hop
    N/2 and the Vorbis window (w^2 + shifted w^2 = 1) analysis * WNORM followed by this is the identity."""
    frames = np.fft.irfft(spec, n=N, axis=1).astype(np.float32) * WINDOW * N
    out = np.zeros(HOP * (len(frames) - 1) + N, np.float32)
    for t, f in enumerate(frames):
        out[t * HOP:t * HOP + N] += f
    return out[N - HOP:N - HOP + length]


def features(spec):
    power = np.zeros((len(spec), NB_ERB), np.float32)
    np.add.at(power.T, BAND_OF_BIN, (np.abs(spec) ** 2).T)
    power /= WIDTHS
    db = 10 * np.log10(power + 1e-10)
    erb = np.empty_like(db)
    s = np.linspace(-60, -90, NB_ERB, dtype=np.float32)
    for t in range(len(db)):
        s = db[t] * (1 - ALPHA) + s * ALPHA
        erb[t] = (db[t] - s) / 40
    cs = spec[:, :NB_DF]
    u = np.linspace(1e-3, 1e-4, NB_DF, dtype=np.float32)
    cf = np.empty_like(cs)
    for t in range(len(cs)):
        u = np.abs(cs[t]) * (1 - ALPHA) + u * ALPHA
        cf[t] = cs[t] / np.sqrt(u)
    return erb, cf


def shift(a, k):
    return np.concatenate([a[k:], np.zeros((k,) + a.shape[1:], a.dtype)]) if k else a


class Dfn:
    def __init__(self, model_dir, threads=1):
        o = ort.SessionOptions()
        o.intra_op_num_threads = threads
        o.inter_op_num_threads = 1
        mk = lambda f: ort.InferenceSession(f"{model_dir}/{f}", o, providers=["CPUExecutionProvider"])
        self.enc, self.erb_dec, self.df_dec = mk("enc.onnx"), mk("erb_dec.onnx"), mk("df_dec.onnx")
        self.model_s = 0.0

    def run(self, erb, cf):
        t0 = time.perf_counter()
        fe = shift(erb, CONV_LA)[None, None].astype(np.float32)
        fs = np.stack([shift(cf.real, CONV_LA), shift(cf.imag, CONV_LA)])[None].astype(np.float32)
        e0, e1, e2, e3, emb, c0, lsnr = self.enc.run(None, {"feat_erb": fe, "feat_spec": fs})
        m = self.erb_dec.run(None, {"emb": emb, "e3": e3, "e2": e2, "e1": e1, "e0": e0})[0]
        coefs = self.df_dec.run(None, {"emb": emb, "c0": c0})[0]
        self.model_s += time.perf_counter() - t0
        return m[0, 0], coefs[0], lsnr[0, :, 0]


def apply(spec, gains, coefs, atten_lim_db=None, gains_only=False):
    out = spec * gains[:, BAND_OF_BIN]
    if not gains_only:
        c = coefs.reshape(len(spec), NB_DF, ORDER, 2)
        c = c[..., 0] + 1j * c[..., 1]  # [T, F, n]
        x = np.concatenate([np.zeros((ORDER - 1 - DF_LA, NB_DF), spec.dtype), spec[:, :NB_DF],
                            np.zeros((DF_LA, NB_DF), spec.dtype)])
        y = np.zeros((len(spec), NB_DF), np.complex64)
        for n in range(ORDER):
            y += c[:, :, n] * x[n:n + len(spec)]
        out[:, :NB_DF] = y
    if atten_lim_db:
        lim = 10 ** (-abs(atten_lim_db) / 20)
        out = spec * lim + out * (1 - lim)
    return out


def enhance(model, x, chunk_s=None, warm_s=2.0, **kw):
    """Whole file, or chunks with a warm-up overlap (the GRUs restart each chunk; the warm-up is discarded)."""
    spec = stft(x)
    erb, cf = features(spec)
    if not chunk_s:
        g, c, lsnr = model.run(erb, cf)
    else:
        step, warm = int(chunk_s * SR / HOP), int(warm_s * SR / HOP)
        g = np.empty((len(spec), NB_ERB), np.float32)
        c = np.empty((len(spec), NB_DF, ORDER * 2), np.float32)
        lsnr = np.empty(len(spec), np.float32)
        for a in range(0, len(spec), step):
            s = max(0, a - warm)
            e = min(len(spec), a + step + CONV_LA)
            gi, ci, li = model.run(erb[s:e], cf[s:e])
            n = min(step, len(spec) - a)
            g[a:a + n], c[a:a + n], lsnr[a:a + n] = gi[a - s:a - s + n], ci[a - s:a - s + n], li[a - s:a - s + n]
    return istft(apply(spec, g, c, **kw), len(x)), g, lsnr


def main():
    p = argparse.ArgumentParser()
    p.add_argument("model"), p.add_argument("inp"), p.add_argument("out")
    p.add_argument("--atten-lim", type=float), p.add_argument("--chunk-s", type=float)
    p.add_argument("--gains-only", action="store_true")
    a = p.parse_args()
    x, sr = sf.read(a.inp, dtype="float32", always_2d=True)
    assert sr == SR, f"needs {SR} Hz, got {sr}"
    x = x.mean(axis=1)
    m = Dfn(a.model)
    t0 = time.perf_counter()
    y, g, lsnr = enhance(m, x, a.chunk_s, atten_lim_db=a.atten_lim, gains_only=a.gains_only)
    dt = time.perf_counter() - t0
    sf.write(a.out, y, SR, subtype="PCM_16")
    dur = len(x) / SR
    print(f"{dur:.1f} s audio, {dt:.2f} s total (RTF {dt / dur:.3f}), model {m.model_s:.2f} s, "
          f"lsnr median {np.median(lsnr):.1f} dB")


if __name__ == "__main__":
    main()
