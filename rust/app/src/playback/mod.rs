//! Live playback. Windows plays through `gpu.rs` (Media Foundation fed by
//! the loopback relay), with `pipeline.rs` (Streamlink into FFmpeg) as its
//! fallback. Linux has only the FFmpeg pipeline so far, so the relay and the
//! container parsers that serve the native player are built there but unused.

mod audio;
#[cfg(windows)]
mod byte_stream;
#[cfg(windows)]
mod compressor;
#[cfg_attr(not(windows), path = "gpu_linux.rs")]
#[cfg_attr(not(windows), allow(dead_code))]
pub mod gpu;
mod job;
pub mod kick;
#[cfg(windows)]
mod media_source;
#[cfg_attr(not(windows), allow(dead_code))]
mod mp4;
mod pipeline;
#[cfg_attr(not(windows), allow(dead_code))]
pub mod relay;
#[cfg_attr(not(windows), allow(dead_code))]
pub mod resolver;
mod shared;
mod tools;
#[cfg_attr(not(windows), allow(dead_code))]
mod ts;
pub(crate) mod twitch;

pub use pipeline::{Pipeline, Watch};
