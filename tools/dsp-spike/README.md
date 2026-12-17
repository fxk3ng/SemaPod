# tools/dsp-spike (S3-06s)

Host-only scripts from the speech-enhancement spike (ADR-020). Nothing here ships or runs in the app.

Setup (models and data are downloaded to a scratch directory, never committed):
```
uv venv venv && VIRTUAL_ENV=venv uv pip install onnxruntime numpy scipy soundfile pesq ai-edge-litert
# DeepFilterNet v0.5.6 source archive (github.com/Rikorose/DeepFilterNet), models/DeepFilterNet3_onnx.tar.gz
# VoiceBank+DEMAND test sets (datashare.ed.ac.uk/handle/10283/2791): clean_testset_wav, noisy_testset_wav
```

| Script | What |
|---|---|
| `dfn.py` | DeepFilterNet3 ONNX with our own STFT / feature / mask / deep-filter glue; whole file or chunked |
| `eval_vbd.py` | PESQ-WB and SI-SDR on VoiceBank+DEMAND (checks the glue against the paper) |
| `survey.py` | Per excerpt: YAMNet speech/music share next to DFN's local SNR and how much it changes speech and music |
| `match_eq.py` | Matched-EQ demo: speech LTAS vs a target from reference clips, 1/3-octave, ±6 dB, linear-phase FIR |

Pixel timing: `deep-filter` from libDF, cross-compiled (`cargo build --release --target aarch64-linux-android -p deep_filter --bin deep-filter --features bin,tract,wav-utils,transforms,default-model`, NDK clang as linker; `cargo update -p time` for Rust ≥ 1.80), pushed to `/data/local/tmp`, run with `taskset` per cluster, deleted afterwards.
