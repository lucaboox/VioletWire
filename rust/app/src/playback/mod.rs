//! Live playback. Both systems resolve a stream and read it through the
//! loopback relay, which removes ads and starts near the live edge. Windows
//! (`gpu.rs`) hands the relay to Media Foundation; Linux (`gpu_linux.rs`)
//! fetches the relayed segments itself and decodes them with FFmpeg.
//! `pipeline.rs` (Streamlink into FFmpeg) is the fallback on both. The
//! container parsers serve Media Foundation's inputs, so on Linux parts of
//! them are built but unused.

mod audio;
#[cfg(windows)]
mod byte_stream;
#[cfg(windows)]
mod compressor;
mod dynamics;
#[cfg_attr(not(windows), path = "gpu_linux.rs")]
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
