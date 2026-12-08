//! The native player's place on Linux. On Windows (`gpu.rs`) Media Foundation
//! decodes the relayed stream on the GPU; Linux plays through the FFmpeg
//! pipeline (`pipeline.rs`) for now, so this type is never built. It exists so
//! the player view is the same code on both systems.

use anyhow::{Result, bail};

/// A snapshot for the stats panel and the control bar.
#[derive(Clone, Default)]
pub struct Stats {
    pub latency: Option<f64>,
    pub buffer: Option<f64>,
    pub broadcast_latency: Option<f64>,
    pub width: u32,
    pub height: u32,
    pub fps: f64,
    pub dropped_frames: Option<u64>,
    pub bitrate_kbps: Option<f64>,
    pub stall_recoveries: u32,
    pub compressor_active: bool,
}

pub struct GpuPlayback {
    pub resolved_ms: Option<u128>,
    pub first_frame_ms: Option<u128>,
    pub frames: u64,
    never: std::convert::Infallible,
}

impl GpuPlayback {
    pub fn new(_login: &str, _quality: &str, _compression: bool) -> Result<Self> {
        bail!("Native video is not available on Linux yet.")
    }
    pub fn input_kind(&self) -> &'static str {
        match self.never {}
    }
    pub fn set_audio(&mut self, _muted: bool, _volume: f64) {}
    pub fn set_compression(&mut self, _enabled: bool) {}
    pub fn set_paused(&mut self, _paused: bool) {}
    pub fn go_live(&mut self) {}
    pub fn set_quality(&mut self, _quality: &str) -> Result<()> {
        Ok(())
    }
    pub fn quality(&self) -> &str {
        match self.never {}
    }
    pub fn qualities(&self) -> &[String] {
        match self.never {}
    }
    pub fn ad_break(&self) -> bool {
        match self.never {}
    }
    pub fn waiting_for_stream(&self) -> bool {
        match self.never {}
    }
    pub fn ads_skipped(&self) -> u32 {
        match self.never {}
    }
    pub fn switching(&self) -> bool {
        match self.never {}
    }
    pub fn ended(&self) -> bool {
        match self.never {}
    }
    pub fn video_size(&self) -> (u32, u32) {
        match self.never {}
    }
    pub fn last_stats(&self) -> Stats {
        match self.never {}
    }
    pub fn stats(&mut self) -> Stats {
        match self.never {}
    }
}
