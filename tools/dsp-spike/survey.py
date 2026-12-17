# Copyright 2026 Felix Knauff
# SPDX-License-Identifier: Apache-2.0
"""S3-06s: per excerpt, YAMNet's speech/music share (the bundled model; class 0 Speech, 132 Music) next to what
DeepFilterNet3 does: median local SNR, how far the output moves from the input in speech and in music frames, and
the level change. Usage: python survey.py <spike-dir> <yamnet.tflite>; excerpts in <spike-dir>/pod/*.wav."""
import glob
import os
import sys

import numpy as np
import soundfile as sf
from ai_edge_litert.interpreter import Interpreter
from scipy.signal import resample_poly

sys.path.insert(0, os.path.dirname(__file__))
import dfn  # noqa: E402

SPEECH, MUSIC, WIN = 0, 132, 15_600


def yamnet_frames(interp, x48):
    x = resample_poly(x48, 1, 3).astype(np.float32)
    inp, out = interp.get_input_details()[0], interp.get_output_details()[0]
    res = []
    for a in range(0, len(x) - WIN + 1, WIN):
        interp.resize_tensor_input(inp["index"], [WIN])
        interp.allocate_tensors()
        interp.set_tensor(inp["index"], x[a:a + WIN])
        interp.invoke()
        s = interp.get_tensor(out["index"]).reshape(-1, 521).mean(0)
        res.append((s[SPEECH], s[MUSIC]))
    return np.array(res)


def main():
    spike, model = sys.argv[1], sys.argv[2]
    interp = Interpreter(model_path=model)
    m = dfn.Dfn(f"{spike}/work/DeepFilterNet3_onnx/tmp/export")
    os.makedirs(f"{spike}/pod/out", exist_ok=True)
    print(f"{'clip':10} {'speech':>6} {'music':>6} {'lsnr':>5} {'SDRsp':>6} {'SDRmu':>6} {'dLevel':>6}")
    for f in sorted(glob.glob(f"{spike}/pod/*.wav")):
        x, _ = sf.read(f, dtype="float32")
        y, _, lsnr = dfn.enhance(m, x, 30.0)
        sf.write(f"{spike}/pod/out/{os.path.basename(f)}", y, dfn.SR, subtype="PCM_16")
        ym = yamnet_frames(interp, x)
        sec = dfn.SR * WIN // 16_000  # samples per YAMNet frame at 48 kHz
        sdr = {True: [0.0, 0.0], False: [0.0, 0.0]}
        for i, (sp, mu) in enumerate(ym):
            a, b = x[i * sec:(i + 1) * sec], y[i * sec:(i + 1) * sec]
            k = bool(mu > sp)
            sdr[k][0] += np.sum(a * a)
            sdr[k][1] += np.sum((a - b) ** 2)
        db = lambda p: f"{10 * np.log10(p[0] / p[1]):6.1f}" if p[1] > 0 else "     –"
        lvl = 10 * np.log10(np.sum(y * y) / np.sum(x * x))
        print(f"{os.path.basename(f)[:-4]:10} {np.mean(ym[:, 0] > ym[:, 1]):6.0%} {np.mean(ym[:, 1] >= ym[:, 0]):6.0%} "
              f"{np.median(lsnr):5.1f} {db(sdr[False])} {db(sdr[True])} {lvl:6.2f}")


if __name__ == "__main__":
    main()
