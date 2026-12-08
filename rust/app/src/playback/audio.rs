//! Sound output through the system's default device (WASAPI on Windows, ALSA
//! on Linux, which PipeWire and PulseAudio both provide). FFmpeg resamples to
//! the device's own rate and channel count, so samples go to the card
//! unchanged.
//!
//! A computer with no sound device still gets its picture: the samples are
//! then consumed at the speed a device would play them, because the sound
//! clock is what paces the video.

use std::sync::Arc;

use anyhow::{Context as _, Result, bail};
use cpal::traits::{DeviceTrait, HostTrait, StreamTrait};
use cpal::{Device, FromSample, SampleFormat, SizedSample, StreamConfig, SupportedStreamConfig};

use super::shared::Shared;

pub struct Output {
    /// `None` when there is no usable sound device.
    device: Option<(Device, SupportedStreamConfig)>,
}

/// Keeps the sound running; dropping it stops it.
pub enum Sound {
    // Held for its `Drop`, which closes the device.
    #[allow(dead_code)]
    Device(cpal::Stream),
    /// The thread ends with the playback it paces (`Shared::stop`).
    Silent,
}

const SILENT_RATE: u32 = 48_000;
const SILENT_CHANNELS: usize = 2;

impl Output {
    pub fn default_device() -> Self {
        let device = cpal::default_host().default_output_device().and_then(|device| {
            let config = device.default_output_config().ok()?;
            Some((device, config))
        });
        if device.is_none() {
            eprintln!("No sound output device was found; playing without sound.");
        }
        Self { device }
    }

    pub fn sample_rate(&self) -> u32 {
        self.device.as_ref().map_or(SILENT_RATE, |(_, config)| config.sample_rate())
    }

    pub fn channels(&self) -> usize {
        self.device.as_ref().map_or(SILENT_CHANNELS, |(_, config)| usize::from(config.channels()))
    }

    pub fn start(self, shared: Arc<Shared>) -> Result<Sound> {
        let Some((device, supported)) = self.device else {
            return silent(shared);
        };
        let config = supported.config();
        let stream = match supported.sample_format() {
            SampleFormat::F32 => build::<f32>(&device, config, shared),
            SampleFormat::I16 => build::<i16>(&device, config, shared),
            SampleFormat::I32 => build::<i32>(&device, config, shared),
            SampleFormat::U16 => build::<u16>(&device, config, shared),
            other => bail!("The sound device uses an unsupported format ({other})."),
        }?;
        stream.play().context("Could not start sound output.")?;
        Ok(Sound::Device(stream))
    }
}

/// Takes samples as a device would, ten milliseconds at a time, and throws
/// them away.
fn silent(shared: Arc<Shared>) -> Result<Sound> {
    std::thread::Builder::new()
        .name("vw-silent-sound".into())
        .spawn(move || {
            let frames = shared.sample_rate as usize / 100;
            let mut scratch = vec![0f32; frames * shared.channels];
            let mut played = 0u64;
            let started = std::time::Instant::now();
            let mut chunks = 0u32;
            while !shared.stopped() {
                shared.fill_audio(&mut scratch, &mut played);
                chunks = chunks.wrapping_add(1);
                // Against the clock, not a fixed sleep, so it cannot drift.
                let due = started + std::time::Duration::from_millis(10) * chunks;
                std::thread::sleep(due.saturating_duration_since(std::time::Instant::now()));
            }
        })
        .context("Could not start a playback thread.")?;
    Ok(Sound::Silent)
}

fn build<T>(device: &Device, config: StreamConfig, shared: Arc<Shared>) -> Result<cpal::Stream>
where
    T: SizedSample + FromSample<f32>,
{
    let mut played = 0u64;
    let mut scratch: Vec<f32> = Vec::new();
    let muted = std::env::args().any(|arg| arg == "--mute-video");
    device
        .build_output_stream::<T, _, _>(
            config,
            move |output: &mut [T], _| {
                scratch.resize(output.len(), 0.0);
                shared.fill_audio(&mut scratch, &mut played);
                for (slot, sample) in output.iter_mut().zip(&scratch) {
                    *slot = T::from_sample(if muted { 0.0 } else { *sample });
                }
            },
            // Device changes and glitches surface as silence; nothing to log
            // that would help, and nothing secret either way.
            |_| {},
            None,
        )
        .context("Could not open sound output.")
}
