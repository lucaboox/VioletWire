//! Electron's mention sounds (`mention-sound.ts`): a few short oscillator
//! voices with exponential envelopes, synthesized rather than bundled. Here
//! they are rendered on a worker thread, so the UI never waits on audio, and
//! played with `PlaySoundW` from a 16-bit WAV in memory on Windows, or
//! through the default sound device on Linux.

use std::f32::consts::TAU;
use std::sync::{OnceLock, mpsc};

const RATE: u32 = 44_100;

#[derive(Clone, Copy)]
enum Wave {
    Sine,
    Triangle,
}

struct Voice {
    wave: Wave,
    freq: f32,
    /// Glide target over the voice's duration.
    freq_end: Option<f32>,
    start: f32,
    duration: f32,
    gain: f32,
}

const fn voice(wave: Wave, freq: f32, freq_end: Option<f32>, start: f32, duration: f32, gain: f32) -> Voice {
    Voice { wave, freq, freq_end, start, duration, gain }
}

fn voices(id: &str) -> &'static [Voice] {
    use Wave::{Sine, Triangle};
    const PING: &[Voice] = &[
        voice(Sine, 740., None, 0., 0.22, 1.),
        voice(Sine, 987.77, None, 0.09, 0.22, 0.95),
    ];
    const CHIME: &[Voice] = &[
        voice(Sine, 659.25, None, 0., 0.5, 1.),
        voice(Sine, 830.61, None, 0.08, 0.5, 0.9),
        voice(Sine, 987.77, None, 0.16, 0.58, 0.85),
    ];
    const POP: &[Voice] = &[
        voice(Triangle, 900., Some(600.), 0., 0.17, 2.1),
        voice(Sine, 1800., None, 0., 0.09, 1.3),
    ];
    const KNOCK: &[Voice] = &[
        voice(Triangle, 220., Some(130.), 0., 0.16, 2.4),
        voice(Triangle, 1300., None, 0., 0.05, 1.4),
        voice(Triangle, 210., Some(125.), 0.17, 0.16, 2.3),
        voice(Triangle, 1250., None, 0.17, 0.05, 1.35),
    ];
    match id {
        "chime" => CHIME,
        "pop" => POP,
        "knock" => KNOCK,
        _ => PING,
    }
}

/// Mono samples in -1..1, matching WebAudio's exponential ramps: up to the
/// peak in 10 ms, then down to silence by the end of the voice.
fn render(id: &str, volume_percent: u8) -> Vec<f32> {
    let peak = f32::from(volume_percent.min(200)) / 100. * 0.3;
    let voices = voices(id);
    let length = voices
        .iter()
        .map(|voice| voice.start + voice.duration + 0.03)
        .fold(0., f32::max);
    let mut samples = vec![0f32; (length * RATE as f32) as usize];
    for voice in voices {
        let level = (peak * voice.gain).max(0.0001);
        let first = (voice.start * RATE as f32) as usize;
        let count = (voice.duration * RATE as f32) as usize;
        let mut phase = 0f32;
        for n in 0..count {
            let t = n as f32 / RATE as f32;
            let progress = t / voice.duration;
            let freq = match voice.freq_end {
                Some(end) => voice.freq * (end / voice.freq).powf(progress),
                None => voice.freq,
            };
            phase = (phase + freq / RATE as f32).fract();
            let wave = match voice.wave {
                Wave::Sine => (phase * TAU).sin(),
                Wave::Triangle => 1. - 4. * (phase - 0.5).abs(),
            };
            let envelope = if t < 0.01 {
                0.0001 * (level / 0.0001).powf(t / 0.01)
            } else {
                level * (0.0001 / level).powf((t - 0.01) / (voice.duration - 0.01))
            };
            if let Some(sample) = samples.get_mut(first + n) {
                *sample += wave * envelope;
            }
        }
    }
    samples
}

#[cfg(any(windows, test))]
fn wav(samples: &[f32]) -> Vec<u8> {
    let data = (samples.len() * 2) as u32;
    let mut out = Vec::with_capacity(44 + data as usize);
    out.extend_from_slice(b"RIFF");
    out.extend_from_slice(&(36 + data).to_le_bytes());
    out.extend_from_slice(b"WAVEfmt ");
    out.extend_from_slice(&16u32.to_le_bytes());
    out.extend_from_slice(&1u16.to_le_bytes()); // PCM
    out.extend_from_slice(&1u16.to_le_bytes()); // mono
    out.extend_from_slice(&RATE.to_le_bytes());
    out.extend_from_slice(&(RATE * 2).to_le_bytes());
    out.extend_from_slice(&2u16.to_le_bytes());
    out.extend_from_slice(&16u16.to_le_bytes());
    out.extend_from_slice(b"data");
    out.extend_from_slice(&data.to_le_bytes());
    for sample in samples {
        out.extend_from_slice(&((sample.clamp(-1., 1.) * 32767.) as i16).to_le_bytes());
    }
    out
}

/// Plays the samples and returns when they have finished.
#[cfg(windows)]
fn play(samples: &[f32]) {
    use windows::Win32::Media::Audio::{PlaySoundW, SND_MEMORY, SND_NODEFAULT, SND_SYNC};
    use windows::core::PCWSTR;
    let sound = wav(samples);
    // SAFETY: SND_MEMORY reads `sound`, which outlives the synchronous call.
    unsafe {
        let _ = PlaySoundW(PCWSTR(sound.as_ptr().cast()), None, SND_MEMORY | SND_SYNC | SND_NODEFAULT);
    }
}

/// Plays the samples and returns when they have finished. A missing or busy
/// sound device means no sound, never an error the user has to see.
#[cfg(not(windows))]
fn play(samples: &[f32]) {
    use cpal::traits::{DeviceTrait as _, HostTrait as _, StreamTrait as _};
    use cpal::{FromSample, SampleFormat, SizedSample};
    use std::sync::Arc;
    use std::sync::atomic::{AtomicBool, Ordering};

    fn open<T: SizedSample + FromSample<f32>>(
        device: &cpal::Device,
        config: cpal::StreamConfig,
        samples: Vec<f32>,
        done: Arc<AtomicBool>,
    ) -> Option<cpal::Stream> {
        let channels = usize::from(config.channels).max(1);
        // The device's rate is rarely the 44.1 kHz the sound is rendered at.
        let step = f64::from(RATE) / f64::from(config.sample_rate);
        let mut position = 0f64;
        device
            .build_output_stream::<T, _, _>(
                config,
                move |output: &mut [T], _| {
                    for frame in output.chunks_mut(channels) {
                        let index = position as usize;
                        let sample = match (samples.get(index), samples.get(index + 1)) {
                            (Some(a), Some(b)) => a + (b - a) * (position.fract() as f32),
                            (Some(a), None) => *a,
                            _ => {
                                done.store(true, Ordering::Release);
                                0.
                            }
                        };
                        position += step;
                        frame.fill(T::from_sample(sample));
                    }
                },
                |_| {},
                None,
            )
            .ok()
    }

    let Some(device) = cpal::default_host().default_output_device() else { return };
    let Ok(supported) = device.default_output_config() else { return };
    let done = Arc::new(AtomicBool::new(false));
    let config = supported.config();
    let (owned, flag) = (samples.to_vec(), done.clone());
    let stream = match supported.sample_format() {
        SampleFormat::F32 => open::<f32>(&device, config, owned, flag),
        SampleFormat::I16 => open::<i16>(&device, config, owned, flag),
        SampleFormat::I32 => open::<i32>(&device, config, owned, flag),
        SampleFormat::U16 => open::<u16>(&device, config, owned, flag),
        _ => None,
    };
    let Some(stream) = stream else { return };
    if stream.play().is_err() {
        return;
    }
    // The longest sound is under a second; never wait on a stalled device.
    let deadline = std::time::Instant::now() + std::time::Duration::from_secs(3);
    while !done.load(Ordering::Acquire) && std::time::Instant::now() < deadline {
        std::thread::sleep(std::time::Duration::from_millis(20));
    }
    // Let the device play out what it has already been given.
    std::thread::sleep(std::time::Duration::from_millis(60));
}

/// Plays a mention sound. A sound already playing is not interrupted, and
/// requests that arrive meanwhile are dropped rather than queued.
pub fn play_mention(id: &str, volume_percent: u8) {
    if volume_percent == 0 {
        return;
    }
    static WORKER: OnceLock<mpsc::SyncSender<(String, u8)>> = OnceLock::new();
    let worker = WORKER.get_or_init(|| {
        let (send, receive) = mpsc::sync_channel::<(String, u8)>(1);
        std::thread::Builder::new()
            .name("mention-sound".into())
            .spawn(move || {
                while let Ok((id, volume)) = receive.recv() {
                    play(&render(&id, volume));
                }
            })
            .ok();
        send
    });
    let _ = worker.try_send((id.to_owned(), volume_percent));
}

#[cfg(test)]
mod tests {
    use super::{render, wav};

    #[test]
    fn renders_every_sound_within_range() {
        for id in ["ping", "chime", "pop", "knock"] {
            let samples = render(id, 200);
            assert!(samples.len() > 4_000);
            assert!(samples.iter().all(|sample| sample.is_finite()));
            assert!(samples.iter().any(|sample| sample.abs() > 0.05));
            assert_eq!(wav(&samples).len(), 44 + samples.len() * 2);
        }
    }
}
