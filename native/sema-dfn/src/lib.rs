// Copyright 2026 Felix Knauff
// SPDX-License-Identifier: Apache-2.0
//! S3-06a (ADR-020): DeepFilterNet3 for one mono stream at any sample rate, sample count in = sample count out.
//!
//! Input at `sr` is resampled to 48 kHz (rubato, FFT-based), enhanced frame by frame (480 samples, libDF/tract),
//! and resampled back. Output lags input by a constant [`Stream::latency`] samples: the algorithmic delay (STFT +
//! lookahead, 1440 samples at 48 kHz, plus the resamplers') and a zero prefill that covers block buffering, so
//! `process` never runs short.

mod jni_api;

use df::tract::{DfParams, DfTract, RuntimeParams};
use ndarray::Array2;
use rubato::{FftFixedInOut, Resampler};
use std::collections::VecDeque;

const MODEL_SR: usize = 48_000;
const HOP: usize = 480;
/// STFT delay (fft 960 - hop 480) plus the model's lookahead (2 frames).
const MODEL_DELAY_48K: usize = 480 + 2 * HOP;
/// Resampler chunk at the model rate: 10 ms.
const CHUNK_48K: usize = 480;

pub struct Stream {
    model: DfTract,
    /// The model as `DfTract::new` left it. A reset restores this copy: libDF's own `init()` appends to the noisy
    /// frame buffer without clearing it (v0.5.6), so each call delays the deep-filter band (< 4.8 kHz) and the
    /// mixed-back noisy signal by another 5 hops (50 ms) against the rest: heard as a doubled voice.
    pristine: DfTract,
    up: Option<FftFixedInOut<f32>>,
    down: Option<FftFixedInOut<f32>>,
    pending_in: Vec<f32>,
    at48: Vec<f32>,
    out48: Vec<f32>,
    out: VecDeque<f32>,
    prefill: usize,
    latency: usize,
    noisy: Array2<f32>,
    enh: Array2<f32>,
}

impl Stream {
    pub fn new(sr: usize, atten_lim_db: f32) -> Result<Self, String> {
        let rp = RuntimeParams::default_with_ch(1).with_atten_lim(atten_lim_db);
        let model = DfTract::new(DfParams::default(), &rp).map_err(|e| e.to_string())?;
        let (up, down) = if sr == MODEL_SR {
            (None, None)
        } else {
            let chunk_in = CHUNK_48K * sr / MODEL_SR;
            let up = FftFixedInOut::<f32>::new(sr, MODEL_SR, chunk_in.max(1), 1).map_err(|e| e.to_string())?;
            let down = FftFixedInOut::<f32>::new(MODEL_SR, sr, CHUNK_48K, 1).map_err(|e| e.to_string())?;
            (Some(up), Some(down))
        };
        let in_chunk = up.as_ref().map_or(HOP, |r| r.input_frames_next());
        let out_chunk = down.as_ref().map_or(HOP, |r| r.output_frames_next());
        let at_sr = |n48: usize| (n48 * sr).div_ceil(MODEL_SR);
        // Worst-case samples held back by block processing: one input chunk, one model hop, one output chunk.
        let prefill = in_chunk + at_sr(HOP) + out_chunk;
        let resampler_delay = up.as_ref().map_or(0, |r| at_sr(r.output_delay()))
            + down.as_ref().map_or(0, |r| r.output_delay());
        let latency = prefill + at_sr(MODEL_DELAY_48K) + resampler_delay;
        let mut s = Stream {
            pristine: model.clone(),
            model,
            up,
            down,
            pending_in: Vec::new(),
            at48: Vec::new(),
            out48: Vec::new(),
            out: VecDeque::new(),
            prefill,
            latency,
            noisy: Array2::zeros((1, HOP)),
            enh: Array2::zeros((1, HOP)),
        };
        s.reset();
        Ok(s)
    }

    /// Output lags input by this many samples at the stream's rate.
    pub fn latency(&self) -> usize {
        self.latency
    }

    /// Forgets all audio (a seek): model state, resamplers, buffers.
    pub fn reset(&mut self) {
        self.model = self.pristine.clone();
        if let Some(r) = self.up.as_mut() {
            r.reset();
        }
        if let Some(r) = self.down.as_mut() {
            r.reset();
        }
        self.pending_in.clear();
        self.at48.clear();
        self.out48.clear();
        self.out.clear();
        self.out.extend(std::iter::repeat(0.0).take(self.prefill));
    }

    /// Enhances `input` into `output` (same length).
    pub fn process(&mut self, input: &[f32], output: &mut [f32]) -> Result<(), String> {
        self.pending_in.extend_from_slice(input);
        self.feed()?;
        for o in output.iter_mut() {
            *o = self.out.pop_front().unwrap_or(0.0);
        }
        Ok(())
    }

    fn feed(&mut self) -> Result<(), String> {
        // Up to 48 kHz.
        match self.up.as_mut() {
            None => self.at48.append(&mut self.pending_in),
            Some(r) => {
                while self.pending_in.len() >= r.input_frames_next() {
                    let n = r.input_frames_next();
                    let y = r.process(&[&self.pending_in[..n]], None).map_err(|e| e.to_string())?;
                    self.pending_in.drain(..n);
                    self.at48.extend_from_slice(&y[0]);
                }
            }
        }
        // The model, one hop at a time.
        let mut used = 0;
        while self.at48.len() - used >= HOP {
            self.noisy.row_mut(0).assign(&ndarray::ArrayView1::from(&self.at48[used..used + HOP]));
            self.model.process(self.noisy.view(), self.enh.view_mut()).map_err(|e| e.to_string())?;
            self.out48.extend(self.enh.row(0).iter());
            used += HOP;
        }
        self.at48.drain(..used);
        // Back down.
        match self.down.as_mut() {
            None => self.out.extend(self.out48.drain(..)),
            Some(r) => {
                while self.out48.len() >= r.input_frames_next() {
                    let n = r.input_frames_next();
                    let y = r.process(&[&self.out48[..n]], None).map_err(|e| e.to_string())?;
                    self.out48.drain(..n);
                    self.out.extend(y[0].iter());
                }
            }
        }
        Ok(())
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    /// A tone in 44.1 kHz comes out with the stated latency (cross-correlation peak) and its level.
    #[test]
    fn latency_is_what_it_says() {
        for sr in [44_100usize, 48_000] {
            let mut s = Stream::new(sr, 100.0).unwrap();
            let n = sr * 3;
            // Speech-band harmonic tone with an onset at 1 s; DFN keeps stationary tones mostly, enough to align.
            let x: Vec<f32> = (0..n)
                .map(|i| {
                    if i < sr { 0.0 } else {
                        let t = i as f32 / sr as f32;
                        0.2 * ((2.0 * std::f32::consts::PI * 220.0 * t).sin() + 0.5 * (2.0 * std::f32::consts::PI * 440.0 * t).sin())
                    }
                })
                .collect();
            let mut y = vec![0.0; n];
            for (a, b) in x.chunks(441).zip(y.chunks_mut(441)) {
                s.process(a, b).unwrap();
            }
            let onset = |v: &[f32]| v.iter().position(|s| s.abs() > 0.02).unwrap();
            let lag = onset(&y) as i64 - onset(&x) as i64;
            let want = s.latency() as i64;
            assert!((lag - want).abs() <= (sr as i64) / 1000 * 3, "sr {sr}: lag {lag}, latency {want}");
        }
    }

    /// Every band comes out once, at the stated latency, also after resets (seeks). Broadband noise bursts, so the
    /// deep-filter band (< 4.8 kHz) is measured too; a tone can't tell a 50 ms copy from its own period.
    /// libDF's `init()` grew the noisy frame buffer on each call: two copies of the low band 50 ms apart.
    #[test]
    fn one_copy_at_the_stated_latency_after_resets() {
        let sr = 44_100usize;
        let mut s = Stream::new(sr, 12.0).unwrap();
        let mut seed = 0x2545_f491u32;
        let x: Vec<f32> = (0..sr * 12)
            .map(|i| {
                seed ^= seed << 13;
                seed ^= seed >> 17;
                seed ^= seed << 5;
                let noise = seed as f32 / u32::MAX as f32 - 0.5;
                // 4 Hz bursts, like syllables
                let env = (2.0 * std::f32::consts::PI * 4.0 * i as f32 / sr as f32).sin().max(0.0);
                0.3 * noise * env
            })
            .collect();
        let mut y = vec![0.0; x.len()];
        for (k, (a, b)) in x.chunks(4096).zip(y.chunks_mut(4096)).enumerate() {
            if k > 0 && k % 20 == 0 {
                s.reset(); // three seeks in place
            }
            s.process(a, b).unwrap();
        }
        let lat = s.latency();
        // The last 4 s, after the third reset; output frame n + lat is input frame n.
        let from = sr * 8;
        // Output n + lat + lag against input n; white noise decorrelates within a sample, so search ±1 ms.
        let corr = |lag: i64| -> f64 {
            let (mut xy, mut xx, mut yy) = (0f64, 0f64, 0f64);
            for n in from..x.len() - lat - sr / 10 {
                let (a, b) = (x[n] as f64, y[((n + lat) as i64 + lag) as usize] as f64);
                xy += a * b;
                xx += a * a;
                yy += b * b;
            }
            xy / (xx * yy).sqrt()
        };
        let ms = (sr / 1000) as i64;
        let at_latency = (-ms..=ms).map(corr).fold(0f64, f64::max);
        let fifty_ms_late = (49 * ms..=51 * ms).map(corr).fold(0f64, f64::max);
        assert!(at_latency > 0.3, "at the latency: {at_latency:.3}");
        assert!(fifty_ms_late < at_latency / 4.0, "a copy 50 ms late: {fifty_ms_late:.3} vs {at_latency:.3}");
    }
}
