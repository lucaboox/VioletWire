//! The volume normaliser's arithmetic: a dynamics compressor matching the
//! Electron player's WebAudio `DynamicsCompressorNode` (threshold -18 dB,
//! 12 dB knee, 4:1, 20 ms attack, 250 ms release) including WebAudio's
//! automatic make-up gain, so quiet voices come up and loud moments come down
//! the same way in every client. Windows runs it inside Media Engine
//! (`compressor.rs`); Linux runs it on the samples going to the sound card.

use std::sync::{
    Arc,
    atomic::{AtomicBool, Ordering},
};

const THRESHOLD_DB: f32 = -18.0;
const KNEE_DB: f32 = 12.0;
const RATIO: f32 = 4.0;
const ATTACK_SECONDS: f32 = 0.02;
const RELEASE_SECONDS: f32 = 0.25;

/// Shared between the player (which flips it) and the audio thread.
#[derive(Clone, Default)]
pub struct Switch {
    pub(super) enabled: Arc<AtomicBool>,
    /// Set once Media Engine has actually routed audio through the effect.
    pub(super) active: Arc<AtomicBool>,
}

impl Switch {
    pub fn set(&self, enabled: bool) {
        self.enabled.store(enabled, Ordering::Release);
    }
    pub fn is_active(&self) -> bool {
        self.active.load(Ordering::Acquire)
    }
}

/// The static curve: output level for an input level, both in dBFS, with a
/// quadratic soft knee centred on the threshold.
fn curve(level: f32) -> f32 {
    let over = level - THRESHOLD_DB;
    if 2.0 * over < -KNEE_DB {
        level
    } else if 2.0 * over.abs() <= KNEE_DB {
        let into = over + KNEE_DB / 2.0;
        level + (1.0 / RATIO - 1.0) * into * into / (2.0 * KNEE_DB)
    } else {
        THRESHOLD_DB + over / RATIO
    }
}

/// WebAudio's make-up gain: (1 / gain at full scale)^0.6, about +8.1 dB here.
fn makeup_db() -> f32 {
    -curve(0.0) * 0.6
}

pub(super) struct Dsp {
    pub(super) sample_rate: f32,
    pub(super) channels: usize,
    /// Smoothed gain reduction in dB (≤ 0).
    pub(super) reduction: f32,
}

impl Dsp {
    pub(super) fn process(&mut self, samples: &mut [f32]) {
        if self.channels == 0 || self.sample_rate <= 0.0 {
            return;
        }
        let attack = (-1.0 / (ATTACK_SECONDS * self.sample_rate)).exp();
        let release = (-1.0 / (RELEASE_SECONDS * self.sample_rate)).exp();
        let makeup = makeup_db();
        for frame in samples.chunks_exact_mut(self.channels) {
            let peak = frame.iter().fold(0.0f32, |peak, sample| peak.max(sample.abs()));
            let level = 20.0 * peak.max(1e-6).log10();
            let target = curve(level) - level;
            let coefficient = if target < self.reduction { attack } else { release };
            self.reduction = coefficient * self.reduction + (1.0 - coefficient) * target;
            let gain = 10f32.powf((self.reduction + makeup) / 20.0);
            for sample in frame {
                // Make-up gain can push a transient past full scale before the
                // envelope catches it; never hand the renderer a clipped value.
                *sample = (*sample * gain).clamp(-1.0, 1.0);
            }
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn curve_matches_the_webaudio_settings() {
        // Well below the knee: untouched.
        assert!((curve(-40.0) + 40.0).abs() < 1e-4);
        // Far above: 4:1 from the threshold.
        assert!((curve(0.0) - -13.5).abs() < 1e-4);
        // Continuous at the knee edges.
        assert!((curve(-24.0) + 24.0).abs() < 1e-3);
        assert!((curve(-12.0) - (THRESHOLD_DB + 6.0 / RATIO)).abs() < 1e-3);
        assert!((makeup_db() - 8.1).abs() < 1e-3);
    }

    #[test]
    fn loud_audio_is_turned_down_and_quiet_audio_up() {
        let mut dsp = Dsp { sample_rate: 48_000.0, channels: 2, reduction: 0.0 };
        let mut loud = vec![0.9f32; 48_000 * 2];
        dsp.process(&mut loud);
        let settled = loud[loud.len() - 1];
        assert!(settled < 0.9, "loud audio was not reduced: {settled}");
        assert!(loud.iter().all(|sample| sample.abs() <= 1.0));

        let mut dsp = Dsp { sample_rate: 48_000.0, channels: 2, reduction: 0.0 };
        let mut quiet = vec![0.01f32; 4_800 * 2];
        dsp.process(&mut quiet);
        assert!(quiet[quiet.len() - 1] > 0.02, "quiet audio got no make-up gain");
    }
}
