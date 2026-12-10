//! The native player on Linux. Windows (`gpu.rs`) hands the relayed playlist
//! to Media Foundation; here VioletWire is the HLS client itself. It reads the
//! loopback relay's playlist (ads already removed, starting on a key frame
//! near the live edge), downloads each media segment as Twitch writes it and
//! pipes the bytes into FFmpeg, which decodes (on the GPU when it can) to BGRA
//! frames and float PCM. Frames are shown as GPUI images paced by the sound
//! clock, as in `pipeline.rs`.
//!
//! Signed addresses never reach a command line: FFmpeg only ever sees its
//! standard input.
//!
//! It offers what the control bar expects from the Windows player: stream
//! quality, the volume normaliser, statistics, ad breaks waited out, and a
//! watchdog that reconnects a stream whose picture stops.

use std::collections::VecDeque;
use std::io::{Read as _, Write as _};
use std::net::{Ipv4Addr, TcpListener};
use std::process::{ChildStdin, Command, Stdio};
use std::sync::atomic::{AtomicU64, Ordering};
use std::sync::{Arc, Mutex, mpsc};
use std::time::{Duration, Instant};

use anyhow::{Context as _, Result, bail};
use gpui::RenderImage;

use super::audio::{Output, Sound};
use super::dynamics::{Dsp, Switch};
use super::pipeline::{Children, ffmpeg_arguments, read_audio, read_ffmpeg_log, read_video, spawn};
use super::shared::{Shared, lock};
use super::{relay, resolver, tools};
use crate::platform::Background as _;

/// How long a playing stream may go without a new frame before it reconnects.
const FREEZE_AFTER: Duration = Duration::from_secs(5);
/// A new decoder (start, quality change, reconnect) gets this long to show its
/// first frame.
const FIRST_FRAME_GRACE: Duration = Duration::from_secs(15);
/// Reconnects in a row without a single frame before playback gives up.
const MAX_RECONNECTS: u32 = 3;
const LOOKUP_TIMEOUT: Duration = Duration::from_secs(25);
const KICK_LOOKUP_TIMEOUT: Duration = Duration::from_secs(65);
const STATS_EVERY: Duration = Duration::from_millis(500);
/// Playlist reads that may fail in a row before the stream counts as gone.
const MAX_LIST_FAILURES: u32 = 12;
/// Tries at one segment before it is given up and the next one is fed.
const MAX_SEGMENT_TRIES: u32 = 6;
const MAX_INIT_BYTES: u64 = 1024 * 1024;

/// A snapshot for the stats panel and the control bar.
#[derive(Clone, Default)]
pub struct Stats {
    /// Seconds behind the newest media Twitch has published.
    pub latency: Option<f64>,
    /// Seconds of decoded sound waiting to be played.
    pub buffer: Option<f64>,
    /// Seconds from Twitch receiving the frame on screen to now.
    pub broadcast_latency: Option<f64>,
    pub width: u32,
    pub height: u32,
    pub fps: f64,
    pub dropped_frames: Option<u64>,
    pub bitrate_kbps: Option<f64>,
    pub stall_recoveries: u32,
    pub compressor_active: bool,
}

/// What a pending lookup is for.
#[derive(Clone, Copy, PartialEq, Eq)]
enum Purpose {
    Start,
    Quality,
    /// Return to the live edge (after a pause, or "Behind live").
    Live,
    Reconnect,
}

/// Why a decoder's input stopped.
enum Outcome {
    /// The stream continues at this segment after a break (an ad, usually):
    /// its timestamps start over, so it needs a fresh decoder.
    Discontinuity(u64),
    Ended,
    /// Playback fell out of the playlist's window.
    Behind,
    Failed(String),
}

/// What the feeder thread reports back.
#[derive(Default)]
struct Feed {
    outcome: Mutex<Option<Outcome>>,
    bytes: AtomicU64,
    /// PROGRAM-DATE-TIME (ms) of the first media fed: the decoder's time zero.
    origin_ms: Mutex<Option<f64>>,
    /// The same for the end of the newest listed segment.
    edge_ms: Mutex<Option<f64>>,
}

/// One FFmpeg process, the threads around it and the sound output.
struct Decoder {
    shared: Arc<Shared>,
    feed: Arc<Feed>,
    frames: u64,
    // Declaration order is drop order: stop the sound, then kill FFmpeg.
    _sound: Sound,
    _children: Children,
}

impl Drop for Decoder {
    fn drop(&mut self) {
        // Wakes the readers; killing FFmpeg then closes the pipes the feeder
        // and the readers are blocked on.
        self.shared.stop();
    }
}

impl Decoder {
    fn start(
        reader: relay::Reader,
        start_at: Option<u64>,
        fallback_date: Option<f64>,
        normaliser: &Switch,
    ) -> Result<Self> {
        let tools = tools::find()?;
        let output = Output::default_device();
        let shared = Arc::new(Shared::new(output.sample_rate(), output.channels()));
        shared.set_effect({
            let switch = normaliser.clone();
            let mut dsp = Dsp {
                sample_rate: shared.sample_rate as f32,
                channels: shared.channels,
                reduction: 0.,
            };
            Box::new(move |samples| {
                switch.active.store(true, Ordering::Release);
                if switch.enabled.load(Ordering::Acquire) {
                    dsp.process(samples);
                } else {
                    dsp.reduction = 0.;
                }
            })
        });

        // FFmpeg connects here to deliver audio. Loopback only.
        let listener = TcpListener::bind((Ipv4Addr::LOCALHOST, 0))
            .context("Could not open the audio channel.")?;
        let audio_url = format!("tcp://127.0.0.1:{}", listener.local_addr()?.port());

        let mut children = Children(Vec::new());
        let mut ffmpeg = Command::new(&tools.ffmpeg)
            .args(ffmpeg_arguments(&audio_url, shared.sample_rate, shared.channels))
            .stdin(Stdio::piped())
            .stdout(Stdio::piped())
            .stderr(Stdio::piped())
            .background()
            .spawn()
            .context("Could not start FFmpeg.")?;
        let input = ffmpeg.stdin.take();
        let frames = ffmpeg.stdout.take();
        let errors = ffmpeg.stderr.take();
        children.0.push(ffmpeg);
        let input = input.context("FFmpeg has no input.")?;
        let frames = frames.context("FFmpeg has no output.")?;

        let feed = Arc::new(Feed::default());
        spawn("vw-video", {
            let shared = shared.clone();
            move || read_video(&shared, frames)
        })?;
        spawn("vw-audio", {
            let shared = shared.clone();
            move || read_audio(&shared, &listener)
        })?;
        if let Some(errors) = errors {
            let shared = shared.clone();
            spawn("vw-ffmpeg-log", move || read_ffmpeg_log(&shared, errors))?;
        }
        spawn("vw-feed", {
            let (shared, feed) = (shared.clone(), feed.clone());
            move || {
                let outcome = Feeder {
                    reader,
                    input,
                    shared: &shared,
                    feed: &feed,
                    agent: ureq::Agent::config_builder()
                        .http_status_as_error(false)
                        .build()
                        .into(),
                }
                .run(start_at, fallback_date);
                *lock(&feed.outcome) = outcome;
                // `input` is dropped here: FFmpeg sees the end of its input,
                // plays out what it has and exits.
            }
        })?;

        let sound = output.start(shared.clone())?;
        Ok(Self {
            shared,
            feed,
            frames: 0,
            _sound: sound,
            _children: children,
        })
    }

    /// FFmpeg has stopped and everything it decoded has been shown.
    fn finished(&self) -> bool {
        self.shared.video_ended() && self.shared.video_queued() == 0
    }
}

enum Pumped {
    Done,
    /// Nothing was written; the same segment can be tried again.
    Nothing,
    /// FFmpeg is gone, or playback is stopping.
    Closed,
}

struct Feeder<'a> {
    reader: relay::Reader,
    input: ChildStdin,
    shared: &'a Shared,
    feed: &'a Feed,
    agent: ureq::Agent,
}

impl Feeder<'_> {
    /// Follows the playlist, writing each new segment to FFmpeg, until the
    /// stream ends or needs a new decoder. `None` when playback is stopping.
    fn run(mut self, start_at: Option<u64>, fallback_date: Option<f64>) -> Option<Outcome> {
        let mut next = start_at;
        let mut map: Option<String> = None;
        let mut fed = false;
        let mut failures = 0;
        let mut tries = 0;
        loop {
            if self.shared.stopped() {
                return None;
            }
            let Some(listing) = self.reader.listing() else {
                failures += 1;
                if failures > MAX_LIST_FAILURES {
                    return Some(Outcome::Failed("The stream stopped.".into()));
                }
                std::thread::sleep(Duration::from_millis(500));
                continue;
            };
            failures = 0;
            if let (Some(next), Some(first)) = (next, listing.segments.first())
                && first.sequence > next
            {
                return Some(Outcome::Behind);
            }
            // Each segment's date: its own tag, or the end of the one before
            // (the fragment Twitch is still writing has no tag yet).
            let mut running: Option<f64> = None;
            let mut progressed = false;
            for segment in &listing.segments {
                let date = segment.date.or(running);
                running = date.map(|date| date + segment.duration * 1000.);
                if progressed || next.is_some_and(|next| segment.sequence < next) {
                    continue;
                }
                if segment.encrypted || !segment.uri.starts_with("https://") {
                    return Some(Outcome::Failed("This stream's format is not supported.".into()));
                }
                if fed && (segment.discontinuity || segment.map != map) {
                    return Some(Outcome::Discontinuity(segment.sequence));
                }
                if !fed {
                    *lock(&self.feed.origin_ms) = date.or(fallback_date);
                    if let Some(address) = &segment.map {
                        if !address.starts_with("https://") || !self.write_init(address) {
                            return Some(Outcome::Failed(
                                "The stream's header could not be read.".into(),
                            ));
                        }
                        map = Some(address.clone());
                    }
                }
                match self.pump(&segment.uri) {
                    Pumped::Closed => {
                        return (!self.shared.stopped())
                            .then(|| Outcome::Failed("The decoder stopped.".into()));
                    }
                    Pumped::Nothing if tries < MAX_SEGMENT_TRIES => {
                        tries += 1;
                        break;
                    }
                    Pumped::Done | Pumped::Nothing => {
                        tries = 0;
                        fed = true;
                        next = Some(segment.sequence + 1);
                        // The list is stale after a download: read it again
                        // before the next segment (dates are still summed).
                        progressed = true;
                    }
                }
            }
            *lock(&self.feed.edge_ms) = running;
            if !progressed {
                if listing.ended {
                    return Some(Outcome::Ended);
                }
                std::thread::sleep(Duration::from_millis(350));
            }
        }
    }

    /// A fragmented-MP4 stream's initialisation segment.
    fn write_init(&mut self, address: &str) -> bool {
        let Ok(mut response) = self
            .agent
            .get(address)
            .config()
            .timeout_global(Some(Duration::from_secs(8)))
            .build()
            .call()
        else {
            return false;
        };
        if !response.status().is_success() {
            return false;
        }
        let mut bytes = Vec::new();
        let read = response
            .body_mut()
            .as_reader()
            .take(MAX_INIT_BYTES + 1)
            .read_to_end(&mut bytes);
        read.is_ok()
            && bytes.len() as u64 <= MAX_INIT_BYTES
            && self.input.write_all(&bytes).is_ok()
    }

    /// Copies one segment to FFmpeg as it arrives, so the fragment Twitch is
    /// still writing plays while it is written.
    fn pump(&mut self, address: &str) -> Pumped {
        let Ok(mut response) = self
            .agent
            .get(address)
            .config()
            .timeout_global(Some(Duration::from_secs(20)))
            .timeout_per_read(Some(Duration::from_secs(5)))
            .build()
            .call()
        else {
            std::thread::sleep(Duration::from_millis(300));
            return Pumped::Nothing;
        };
        if !response.status().is_success() {
            std::thread::sleep(Duration::from_millis(300));
            return Pumped::Nothing;
        }
        let mut reader = response.body_mut().as_reader();
        let mut chunk = [0u8; 32 * 1024];
        let mut written = false;
        loop {
            let count = match reader.read(&mut chunk) {
                Ok(0) => return if written { Pumped::Done } else { Pumped::Nothing },
                Ok(count) => count,
                // What was written cannot be taken back; the decoder
                // resynchronises on the next segment.
                Err(_) => return if written { Pumped::Done } else { Pumped::Nothing },
            };
            if self.shared.stopped() || self.input.write_all(&chunk[..count]).is_err() {
                return Pumped::Closed;
            }
            written = true;
            self.feed.bytes.fetch_add(count as u64, Ordering::Relaxed);
        }
    }
}

/// A new stream being prepared next to the playing one (a quality change).
/// It takes over once its playlist has live content.
struct Incoming {
    source: resolver::Resolved,
    relayed: relay::Relayed,
}

pub struct GpuPlayback {
    login: String,
    paused: bool,
    muted: bool,
    volume: f64,
    lookup: Option<(resolver::Resolution, Purpose, Instant)>,
    source: Option<resolver::Resolved>,
    /// The loopback relay's copy of `source`; dropping it ends the session.
    relayed: Option<relay::Relayed>,
    incoming: Option<Incoming>,
    requested_quality: String,
    decoder: Option<Decoder>,
    /// Where the next decoder starts, after a break in the stream.
    restart_at: Option<u64>,
    started: Instant,
    pub resolved_ms: Option<u128>,
    pub first_frame_ms: Option<u128>,
    pub frames: u64,
    reconnects_without_frames: u32,
    reconnecting: bool,
    frame_times: VecDeque<Instant>,
    last_frame_at: Instant,
    last_poll_at: Option<Instant>,
    stall_recoveries: u32,
    normaliser: Switch,
    stats: Stats,
    stats_at: Option<Instant>,
    bytes_sample: Option<(Instant, u64)>,
}

impl GpuPlayback {
    pub fn new(login: &str, quality: &str, compression: bool) -> Result<Self> {
        if !crate::format::is_channel(login) {
            bail!("Invalid channel.");
        }
        // Before any lookup: without FFmpeg nothing can play.
        tools::find()?;
        let quality = if resolver::is_quality(quality) { quality } else { "best" };
        let lookup = resolver::resolve(login, quality)?;
        let normaliser = Switch::default();
        normaliser.set(compression);
        Ok(Self {
            login: login.to_owned(),
            paused: false,
            muted: false,
            volume: 1.,
            lookup: Some((lookup, Purpose::Start, Instant::now())),
            source: None,
            relayed: None,
            incoming: None,
            requested_quality: quality.to_owned(),
            decoder: None,
            restart_at: None,
            started: Instant::now(),
            resolved_ms: None,
            first_frame_ms: None,
            frames: 0,
            reconnects_without_frames: 0,
            reconnecting: false,
            frame_times: VecDeque::new(),
            last_frame_at: Instant::now(),
            last_poll_at: None,
            stall_recoveries: 0,
            normaliser,
            stats: Stats::default(),
            stats_at: None,
            bytes_sample: None,
        })
    }

    pub fn input_kind(&self) -> &'static str {
        "ffmpeg"
    }

    pub fn set_audio(&mut self, muted: bool, volume: f64) {
        self.muted = muted;
        self.volume = volume.clamp(0., 1.);
        if let Some(decoder) = &self.decoder {
            decoder.shared.set_gain(if muted { 0. } else { self.volume });
        }
    }

    pub fn set_compression(&mut self, enabled: bool) {
        self.normaliser.set(enabled);
    }

    pub fn set_paused(&mut self, paused: bool) {
        self.paused = paused;
        if let Some(decoder) = &self.decoder {
            decoder.shared.set_paused(paused);
        }
        // Time spent paused is not a freeze.
        self.last_frame_at = Instant::now();
    }

    /// Resumes at the live edge: a fresh playlist and decoder replace the
    /// current ones, whose picture stays up until then.
    pub fn go_live(&mut self) {
        self.paused = false;
        self.last_frame_at = Instant::now();
        if self.decoder.is_none() || self.lookup.is_some() {
            self.set_paused(false);
            return;
        }
        match resolver::resolve_fresh(&self.login, &self.requested_quality) {
            Ok(lookup) => self.lookup = Some((lookup, Purpose::Live, Instant::now())),
            // Playing on from here catches up by itself.
            Err(_) => self.set_paused(false),
        }
    }

    /// Switches quality. The current picture keeps playing until the new
    /// playlist is ready.
    pub fn set_quality(&mut self, quality: &str) -> Result<()> {
        if !resolver::is_quality(quality) || quality == self.requested_quality {
            return Ok(());
        }
        self.requested_quality = quality.to_owned();
        self.lookup = Some((
            resolver::resolve(&self.login, quality)?,
            Purpose::Quality,
            Instant::now(),
        ));
        Ok(())
    }

    /// The quality being played, or being switched to.
    pub fn quality(&self) -> &str {
        &self.requested_quality
    }

    /// What the channel offers, best first; empty until known.
    pub fn qualities(&self) -> &[String] {
        self.source
            .as_ref()
            .map(|source| source.qualities.as_slice())
            .unwrap_or_default()
    }

    /// Twitch is showing an ad in place of the stream (it is filtered out).
    pub fn ad_break(&self) -> bool {
        self.relayed.as_ref().is_some_and(relay::Relayed::ad_break)
    }

    /// The playlist is known but no live content has arrived yet: usually a
    /// pre-roll ad.
    pub fn waiting_for_stream(&self) -> bool {
        self.decoder.is_none() && self.relayed.as_ref().is_some_and(|relayed| !relayed.ready())
    }

    pub fn ads_skipped(&self) -> u32 {
        self.relayed.as_ref().map_or(0, relay::Relayed::ads_skipped)
    }

    /// True while a stopped stream is reconnecting.
    pub fn switching(&self) -> bool {
        self.reconnecting
    }

    pub fn video_size(&self) -> (u32, u32) {
        self.decoder
            .as_ref()
            .and_then(|decoder| decoder.shared.frame_size())
            .unwrap_or_default()
    }

    /// The statistics as last measured, without measuring again.
    pub fn last_stats(&self) -> Stats {
        self.stats.clone()
    }

    /// Current statistics, refreshed at most every half second.
    pub fn stats(&mut self) -> Stats {
        if self.stats_at.is_some_and(|at| at.elapsed() < STATS_EVERY) {
            return self.stats.clone();
        }
        let now = Instant::now();
        self.stats_at = Some(now);
        let (width, height) = self.video_size();
        let mut stats = Stats {
            width,
            height,
            fps: self.measured_fps(),
            stall_recoveries: self.stall_recoveries,
            compressor_active: self.normaliser.is_active(),
            bitrate_kbps: self.stats.bitrate_kbps,
            ..Stats::default()
        };
        if let Some(decoder) = &self.decoder {
            let shared = &decoder.shared;
            if shared.playing() {
                let played = shared.clock();
                let origin = *lock(&decoder.feed.origin_ms);
                let edge = *lock(&decoder.feed.edge_ms);
                if let Some(origin) = origin {
                    let wall = std::time::SystemTime::now()
                        .duration_since(std::time::UNIX_EPOCH)
                        .map_or(0., |elapsed| elapsed.as_secs_f64() * 1000.);
                    stats.broadcast_latency =
                        Some((wall - origin) / 1000. - played).filter(|s| (0.0..120.).contains(s));
                    stats.latency = edge
                        .map(|edge| (edge - origin) / 1000. - played)
                        .filter(|seconds| (-1.0..120.).contains(seconds))
                        .map(|seconds| seconds.max(0.));
                }
                stats.buffer = Some(shared.buffered_seconds());
                stats.dropped_frames = Some(shared.dropped_frames());
            }
            let bytes = decoder.feed.bytes.load(Ordering::Relaxed);
            match self.bytes_sample {
                Some((at, previous)) if bytes >= previous => {
                    let seconds = now.duration_since(at).as_secs_f64();
                    if seconds >= 2. {
                        stats.bitrate_kbps = Some((bytes - previous) as f64 * 8. / 1000. / seconds);
                        self.bytes_sample = Some((now, bytes));
                    }
                }
                _ => self.bytes_sample = Some((now, bytes)),
            }
        }
        self.stats = stats;
        self.stats.clone()
    }

    fn measured_fps(&self) -> f64 {
        let (Some(oldest), Some(newest)) = (self.frame_times.front(), self.frame_times.back())
        else {
            return 0.;
        };
        let window = newest.duration_since(*oldest);
        if newest.elapsed() > Duration::from_secs(1) || window.is_zero() {
            return 0.;
        }
        (self.frame_times.len() - 1) as f64 / window.as_secs_f64()
    }

    /// Called while the window is hidden/minimized. On Linux, `shared.rs`
    /// already drops stale frames on its own thread, so nothing extra is needed.
    pub fn tick_hidden(&mut self) -> Result<()> {
        self.receive_lookup()
    }

    /// Called on every display refresh; returns a frame when a new one is due.
    pub fn poll(&mut self) -> Result<Option<Arc<RenderImage>>> {
        let now = Instant::now();
        // Polling stops while the window is hidden; that gap is not a freeze.
        if self
            .last_poll_at
            .is_none_or(|at| now.duration_since(at) > Duration::from_secs(1))
        {
            self.last_frame_at = now;
        }
        self.last_poll_at = Some(now);

        self.receive_lookup()?;
        self.advance_incoming();
        if self.decoder.is_none() {
            let Some(relayed) = &self.relayed else {
                return Ok(None);
            };
            // The relay lists nothing until live content arrives; a pre-roll
            // ad is a wait, not a failure.
            if let Some(failure) = relayed.failure() {
                bail!(failure);
            }
            if !relayed.ready() {
                self.last_frame_at = now;
                return Ok(None);
            }
            let start_at = self.restart_at.take();
            let fallback = if start_at.is_none() { relayed.start_date_ms() } else { None };
            let decoder = Decoder::start(relayed.reader(), start_at, fallback, &self.normaliser)?;
            decoder.shared.set_paused(self.paused);
            decoder.shared.set_gain(if self.muted { 0. } else { self.volume });
            self.decoder = Some(decoder);
            self.stats_at = None;
            self.bytes_sample = None;
            self.last_frame_at = now;
        }
        let Some(decoder) = self.decoder.as_mut() else {
            return Ok(None);
        };
        if decoder.finished() && !self.paused {
            let outcome = lock(&decoder.feed.outcome).take();
            let error = lock(&decoder.shared.ffmpeg_error).clone();
            let played = decoder.frames > 0;
            self.decoder = None;
            self.last_frame_at = now;
            return match outcome {
                Some(Outcome::Discontinuity(sequence)) => {
                    self.restart_at = Some(sequence);
                    Ok(None)
                }
                Some(Outcome::Ended) => return Err(resolver::Offline.into()),
                Some(Outcome::Behind) => self.reconnect().map(|()| None),
                Some(Outcome::Failed(reason)) if !played && self.frames == 0 => {
                    bail!(error.unwrap_or(reason))
                }
                None if !played && self.frames == 0 => {
                    bail!(error.unwrap_or_else(|| "The stream could not be started.".into()))
                }
                Some(Outcome::Failed(_)) | None => {
                    self.stall_recoveries += 1;
                    self.reconnect().map(|()| None)
                }
            };
        }
        let frame = decoder.shared.take_due_frame();
        if frame.is_some() {
            decoder.frames += 1;
            self.first_frame_ms
                .get_or_insert_with(|| self.started.elapsed().as_millis());
            self.frames += 1;
            self.reconnects_without_frames = 0;
            self.reconnecting = false;
            self.last_frame_at = now;
            self.frame_times.push_back(now);
            while self
                .frame_times
                .front()
                .is_some_and(|at| now.duration_since(*at) > Duration::from_secs(1))
            {
                self.frame_times.pop_front();
            }
        } else {
            self.watch_for_freeze(now)?;
        }
        Ok(frame)
    }

    fn receive_lookup(&mut self) -> Result<()> {
        let Some((lookup, purpose, started)) = &self.lookup else {
            return Ok(());
        };
        let (purpose, started) = (*purpose, *started);
        let timeout = if crate::kick::slug(&self.login).is_some() {
            KICK_LOOKUP_TIMEOUT
        } else {
            LOOKUP_TIMEOUT
        };
        let result = match lookup.result.try_recv() {
            Ok(result) => result,
            Err(mpsc::TryRecvError::Empty) if started.elapsed() < timeout => return Ok(()),
            _ => Err(anyhow::anyhow!("Stream lookup timed out.")),
        };
        self.lookup = None;
        let playing = self.decoder.is_some();
        let result =
            result.and_then(|source| Ok((relay::register(&source.url, false)?, source)));
        match result {
            Ok((relayed, source)) => {
                self.resolved_ms
                    .get_or_insert_with(|| self.started.elapsed().as_millis());
                if purpose == Purpose::Quality && playing && !self.paused {
                    self.incoming = Some(Incoming { source, relayed });
                    return Ok(());
                }
                self.replace_stream(source, relayed);
                Ok(())
            }
            // A failed quality change leaves the current stream playing.
            Err(_) if purpose == Purpose::Quality && playing => {
                if let Some(source) = &self.source {
                    self.requested_quality = source.quality.clone();
                }
                Ok(())
            }
            // So does a failed return to live: it plays on from where it is.
            Err(_) if purpose == Purpose::Live && playing => {
                self.set_paused(false);
                Ok(())
            }
            Err(error) if error.is::<resolver::Offline>() => Err(error),
            Err(error) if purpose == Purpose::Reconnect => {
                Err(error.context("The stream stopped and could not be reconnected."))
            }
            Err(error) => Err(error),
        }
    }

    /// The next poll builds a decoder for the new playlist; the last frame
    /// stays on screen until its first one.
    fn replace_stream(&mut self, source: resolver::Resolved, relayed: relay::Relayed) {
        self.decoder = None;
        self.incoming = None;
        self.restart_at = None;
        // A quality the channel lacks falls back to the best one.
        self.requested_quality = source.quality.clone();
        self.source = Some(source);
        self.relayed = Some(relayed);
        self.last_frame_at = Instant::now();
    }

    fn advance_incoming(&mut self) {
        let Some(incoming) = &self.incoming else {
            return;
        };
        if incoming.relayed.failure().is_some() {
            self.incoming = None;
            if let Some(source) = &self.source {
                self.requested_quality = source.quality.clone();
            }
        } else if incoming.relayed.ready()
            && let Some(incoming) = self.incoming.take()
        {
            self.replace_stream(incoming.source, incoming.relayed);
        }
    }

    fn watch_for_freeze(&mut self, now: Instant) -> Result<()> {
        if self.paused || self.lookup.is_some() {
            return Ok(());
        }
        // During an ad break the playlist stops growing and the picture waits
        // for the stream to come back; that is not a freeze.
        if self.ad_break() {
            self.last_frame_at = now;
            return Ok(());
        }
        let started = self.decoder.as_ref().is_some_and(|decoder| decoder.frames > 0);
        let allowed = if started { FREEZE_AFTER } else { FIRST_FRAME_GRACE };
        if now.duration_since(self.last_frame_at) > allowed {
            self.stall_recoveries += 1;
            self.reconnect()?;
        }
        Ok(())
    }

    /// Fetches a fresh playlist (signed addresses can expire) and rebuilds
    /// the decoder when it arrives.
    fn reconnect(&mut self) -> Result<()> {
        if self.reconnects_without_frames >= MAX_RECONNECTS {
            bail!("The stream stopped and could not be recovered.");
        }
        self.reconnects_without_frames += 1;
        self.reconnecting = true;
        self.last_frame_at = Instant::now();
        self.lookup = Some((
            resolver::resolve_fresh(&self.login, &self.requested_quality)?,
            Purpose::Reconnect,
            Instant::now(),
        ));
        Ok(())
    }
}
