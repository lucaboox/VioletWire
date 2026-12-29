//! Loopback HTTP HLS ad-filtering relay for Android Media3 / ExoPlayer.
//!
//! Fetches the upstream Twitch/Kick media playlist, strips stitched-ad segments
//! (`Amazon` title or `twitch-stitched-ad` DATERANGE), preserves monotone local
//! media sequence numbers, inserts `#EXT-X-DISCONTINUITY` after ad breaks, and
//! serves the filtered playlist over `127.0.0.1` behind a per-process random
//! secret so no other app can use it.

use std::collections::{HashMap, VecDeque};
use std::io::{BufRead, BufReader, Read, Write};
use std::net::{Ipv4Addr, TcpListener, TcpStream};
use std::sync::{
    Arc, Mutex, OnceLock, PoisonError,
    atomic::{AtomicBool, AtomicU32, AtomicU64, Ordering},
};
use std::time::{Duration, Instant};

use anyhow::{Context as _, Result, bail};
use serde::Serialize;

const MAX_SEGMENTS: usize = 18;
const MAX_SEEN: usize = 512;
const MAX_REQUEST_BYTES: u64 = 8 * 1024;
const MAX_PLAYLIST_BYTES: u64 = 512 * 1024;
const CACHE_FOR: Duration = Duration::from_millis(300);

#[derive(Debug, Clone, Serialize)]
pub struct RelayHandle {
    pub session_id: u64,
    pub url: String,
}

#[derive(Debug, Clone, Serialize)]
pub struct RelayStatus {
    pub active: bool,
    pub ad_break: bool,
    pub ads_skipped: u32,
    pub ended: bool,
}

struct Segment {
    sequence: u64,
    discontinuity: bool,
    tags: Vec<String>,
    uri: String,
    uri_key: String,
    duration: f64,
    prefetch: bool,
}

#[derive(Default)]
struct Playlist {
    started: bool,
    segments: VecDeque<Segment>,
    next_sequence: u64,
    seen: HashMap<String, u64>,
    seen_order: VecDeque<String>,
    pending_discontinuity: bool,
    discontinuity_sequence: u64,
    version: u32,
    ended: bool,
    cached: Option<(Instant, String)>,
}

struct Session {
    upstream: String,
    low_latency: bool,
    playlist: Mutex<Playlist>,
    ad_break: AtomicBool,
    ads_skipped: AtomicU32,
    ended: AtomicBool,
}

struct Relay {
    port: u16,
    secret: String,
    agent: ureq::Agent,
    sessions: Mutex<HashMap<u64, Arc<Session>>>,
    next: AtomicU64,
    requests: AtomicU32,
}

struct RequestPermit(Arc<Relay>);
impl Drop for RequestPermit {
    fn drop(&mut self) {
        self.0.requests.fetch_sub(1, Ordering::AcqRel);
    }
}

static RELAY: OnceLock<Result<Arc<Relay>, String>> = OnceLock::new();

fn lock<T>(mutex: &Mutex<T>) -> std::sync::MutexGuard<'_, T> {
    mutex.lock().unwrap_or_else(PoisonError::into_inner)
}

fn get_relay() -> Result<Arc<Relay>> {
    RELAY
        .get_or_init(|| start_server().map_err(|e| e.to_string()))
        .clone()
        .map_err(|e| anyhow::anyhow!(e))
}

fn start_server() -> Result<Arc<Relay>> {
    let listener = TcpListener::bind((Ipv4Addr::LOCALHOST, 0))
        .context("Could not bind loopback HLS relay.")?;
    let mut secret_bytes = [0u8; 16];
    getrandom::fill(&mut secret_bytes).map_err(|_| anyhow::anyhow!("Could not generate secret."))?;
    let secret: String = secret_bytes.iter().map(|b| format!("{b:02x}")).collect();

    let relay = Arc::new(Relay {
        port: listener.local_addr()?.port(),
        secret,
        agent: ureq::Agent::config_builder()
            .timeout_global(Some(Duration::from_secs(8)))
            .http_status_as_error(false)
            .build()
            .into(),
        sessions: Mutex::new(HashMap::new()),
        next: AtomicU64::new(1),
        requests: AtomicU32::new(0),
    });

    let serving = relay.clone();
    std::thread::Builder::new()
        .name("vw-core-relay".into())
        .spawn(move || {
            for stream in listener.incoming().flatten() {
                if !stream.peer_addr().is_ok_and(|p| p.ip().is_loopback()) {
                    continue;
                }
                if serving
                    .requests
                    .fetch_update(Ordering::AcqRel, Ordering::Acquire, |c| {
                        (c < 32).then_some(c + 1)
                    })
                    .is_err()
                {
                    continue;
                }
                let permit = RequestPermit(serving.clone());
                let relay = serving.clone();
                let _ = std::thread::Builder::new()
                    .name("vw-core-relay-req".into())
                    .spawn(move || {
                        let _permit = permit;
                        relay.serve(stream);
                    });
            }
        })?;
    Ok(relay)
}

pub fn register(upstream: &str, low_latency: bool) -> Result<RelayHandle> {
    if !(upstream.starts_with("https://") || upstream.starts_with("http://")) {
        bail!("Invalid upstream playlist URL.");
    }
    let relay = get_relay()?;
    let id = relay.next.fetch_add(1, Ordering::Relaxed);
    let session = Arc::new(Session {
        upstream: upstream.to_owned(),
        low_latency,
        playlist: Mutex::new(Playlist::default()),
        ad_break: AtomicBool::new(false),
        ads_skipped: AtomicU32::new(0),
        ended: AtomicBool::new(false),
    });
    lock(&relay.sessions).insert(id, session);
    Ok(RelayHandle {
        session_id: id,
        url: format!("http://127.0.0.1:{}/{}/{id}/live.m3u8", relay.port, relay.secret),
    })
}

pub fn stop(session_id: u64) {
    if let Ok(relay) = get_relay() {
        lock(&relay.sessions).remove(&session_id);
    }
}

pub fn status(session_id: u64) -> RelayStatus {
    let Ok(relay) = get_relay() else {
        return RelayStatus {
            active: false,
            ad_break: false,
            ads_skipped: 0,
            ended: false,
        };
    };
    match lock(&relay.sessions).get(&session_id) {
        Some(session) => RelayStatus {
            active: true,
            ad_break: session.ad_break.load(Ordering::Acquire),
            ads_skipped: session.ads_skipped.load(Ordering::Acquire),
            ended: session.ended.load(Ordering::Acquire),
        },
        None => RelayStatus {
            active: false,
            ad_break: false,
            ads_skipped: 0,
            ended: false,
        },
    }
}

enum ServeReply {
    Playlist(String),
    RetryLater,
    NotFound,
}

impl Relay {
    fn serve(&self, mut stream: TcpStream) {
        let _ = stream.set_read_timeout(Some(Duration::from_secs(10)));
        let _ = stream.set_write_timeout(Some(Duration::from_secs(10)));
        let path = read_path(&stream);
        let reply = path
            .as_deref()
            .map(|p| self.respond(p))
            .unwrap_or(ServeReply::NotFound);
        let (status, content_type, extra, bytes) = match reply {
            ServeReply::Playlist(text) => (
                "200 OK",
                "application/vnd.apple.mpegurl",
                "",
                text.into_bytes(),
            ),
            ServeReply::RetryLater => (
                "503 Service Unavailable",
                "text/plain",
                "Retry-After: 1\r\n",
                Vec::new(),
            ),
            ServeReply::NotFound => ("404 Not Found", "text/plain", "", Vec::new()),
        };
        let head = format!(
            "HTTP/1.1 {status}\r\nContent-Type: {content_type}\r\nContent-Length: {}\r\nCache-Control: no-cache, no-store\r\n{extra}Connection: close\r\n\r\n",
            bytes.len()
        );
        let _ = stream.write_all(head.as_bytes());
        let _ = stream.write_all(&bytes);
        let _ = stream.flush();
    }

    fn respond(&self, path: &str) -> ServeReply {
        let Some(rest) = path.strip_prefix('/').and_then(|p| p.strip_prefix(self.secret.as_str())) else {
            return ServeReply::NotFound;
        };
        let Some(id) = rest
            .strip_prefix('/')
            .and_then(|p| p.strip_suffix("/live.m3u8"))
            .and_then(|p| p.parse::<u64>().ok())
        else {
            return ServeReply::NotFound;
        };
        let Some(session) = lock(&self.sessions).get(&id).cloned() else {
            return ServeReply::NotFound;
        };
        self.refresh(&session)
    }

    fn refresh(&self, session: &Session) -> ServeReply {
        {
            let playlist = lock(&session.playlist);
            if let Some((at, body)) = &playlist.cached
                && at.elapsed() < CACHE_FOR
            {
                return ServeReply::Playlist(body.clone());
            }
        }
        // Perform the upstream HTTP fetch outside the playlist mutex so we
        // never block concurrent requests across an 8s network timeout.
        let fetched = self.fetch(&session.upstream);
        let mut playlist = lock(&session.playlist);
        let text = match fetched {
            Ok(Some(text)) => text,
            Ok(None) => {
                // Upstream returned 404/410: stream went offline.
                session.ended.store(true, Ordering::Release);
                playlist.ended = true;
                if playlist.started
                    && let Some(body) = playlist.render()
                {
                    playlist.cached = Some((Instant::now(), body.clone()));
                    return ServeReply::Playlist(body);
                }
                return ServeReply::NotFound;
            }
            Err(_) => {
                if let Some((_, body)) = &playlist.cached {
                    return ServeReply::Playlist(body.clone());
                }
                return ServeReply::RetryLater;
            }
        };
        let parsed = parse(&text, &session.upstream, session.low_latency);
        // A passing 404 must not leave a stream that came back marked offline.
        session.ended.store(parsed.ended, Ordering::Release);
        session
            .ad_break
            .store(parsed.segments.last().is_some_and(|s| s.ad), Ordering::Release);
        if playlist.started {
            playlist.merge(parsed, &session.ads_skipped);
        } else if !playlist.begin(parsed, &session.ads_skipped) {
            // Twitch pre-roll ad in progress: tell ExoPlayer to retry shortly
            // rather than aborting fatally with 404.
            return ServeReply::RetryLater;
        }
        if let Some(body) = playlist.render() {
            playlist.cached = Some((Instant::now(), body.clone()));
            ServeReply::Playlist(body)
        } else if let Some((_, body)) = &playlist.cached {
            ServeReply::Playlist(body.clone())
        } else {
            ServeReply::RetryLater
        }
    }

    /// Returns `Ok(None)` when upstream responds 404/410 (stream offline/ended).
    fn fetch(&self, url: &str) -> Result<Option<String>> {
        let mut response = self.agent.get(url).call()?;
        let status = response.status().as_u16();
        if matches!(status, 404 | 410) {
            return Ok(None);
        }
        if !response.status().is_success() {
            bail!("Playlist returned {status}");
        }
        Ok(Some(
            response
                .body_mut()
                .with_config()
                .limit(MAX_PLAYLIST_BYTES)
                .read_to_string()?,
        ))
    }
}

struct ParsedSegment {
    key: String,
    discontinuity: bool,
    tags: Vec<String>,
    uri: String,
    uri_key: String,
    duration: f64,
    ad: bool,
    prefetch: bool,
}

struct Parsed {
    segments: Vec<ParsedSegment>,
    version: u32,
    media_sequence: Option<u64>,
    ended: bool,
}

fn uri_key(uri: &str) -> String {
    uri.split('?').next().unwrap_or(uri).to_owned()
}

fn date_ms(text: &str) -> Option<f64> {
    let text = text.trim().trim_matches('"');
    let seconds = crate::unix_from_rfc3339(text)? as f64;
    let fraction = text
        .get(19..)
        .and_then(|rest| rest.strip_prefix('.'))
        .map(|rest| rest.trim_end_matches('Z'))
        .and_then(|digits| format!("0.{digits}").parse::<f64>().ok())
        .unwrap_or(0.);
    Some((seconds + fraction) * 1000.)
}

fn attributes(list: &str) -> HashMap<String, String> {
    let mut found = HashMap::new();
    let mut rest = list;
    while !rest.is_empty() {
        let Some((key, after)) = rest.split_once('=') else {
            break;
        };
        let (value, next) = if let Some(quoted) = after.strip_prefix('"') {
            match quoted.split_once('"') {
                Some((v, n)) => (v, n.strip_prefix(',').unwrap_or(n)),
                None => (quoted, ""),
            }
        } else {
            match after.split_once(',') {
                Some((v, n)) => (v, n),
                None => (after, ""),
            }
        };
        found.insert(key.trim().to_owned(), value.to_owned());
        rest = next;
    }
    found
}

fn ad_ranges(text: &str) -> Vec<(f64, f64)> {
    text.lines()
        .filter_map(|line| line.trim().strip_prefix("#EXT-X-DATERANGE:"))
        .filter_map(|list| {
            let found = attributes(list);
            let id = found.get("ID").map(String::as_str).unwrap_or_default();
            let class = found.get("CLASS").map(String::as_str).unwrap_or_default();
            if class != "twitch-stitched-ad" && !id.starts_with("stitched-ad-") {
                return None;
            }
            let start = date_ms(found.get("START-DATE")?)?;
            let end = found
                .get("END-DATE")
                .and_then(|e| date_ms(e))
                .or_else(|| {
                    found
                        .get("DURATION")
                        .or_else(|| found.get("PLANNED-DURATION"))
                        .and_then(|s| s.parse::<f64>().ok())
                        .filter(|s| *s > 0.)
                        .map(|s| start + s * 1000.)
                })
                .unwrap_or(start);
            Some((start, end))
        })
        .collect()
}

fn absolutize_tag_uri(line: &str, base: &str) -> String {
    let Some(start) = line.find("URI=\"") else {
        return line.to_owned();
    };
    let uri_start = start + 5;
    let Some(rel_end) = line[uri_start..].find('"') else {
        return line.to_owned();
    };
    let uri_end = uri_start + rel_end;
    let resolved = absolute(&line[uri_start..uri_end], base);
    format!("{}{resolved}{}", &line[..uri_start], &line[uri_end..])
}

pub(crate) fn absolute(uri: &str, base: &str) -> String {
    if uri.starts_with("https://") || uri.starts_with("http://") {
        return uri.to_owned();
    }
    let base = base.split('?').next().unwrap_or(base);
    if uri.starts_with('/')
        && let Some(scheme_end) = base.find("://")
    {
        let after_scheme = scheme_end + 3;
        let origin_end = base[after_scheme..]
            .find('/')
            .map_or(base.len(), |slash| after_scheme + slash);
        return format!("{}{uri}", &base[..origin_end]);
    }
    match base.rfind('/') {
        Some(slash) => format!("{}{uri}", &base[..=slash]),
        None => uri.to_owned(),
    }
}

fn parse(text: &str, base: &str, low_latency: bool) -> Parsed {
    let ads = ad_ranges(text);
    let mut parsed = Parsed {
        segments: Vec::new(),
        version: 3,
        media_sequence: None,
        ended: false,
    };
    let (mut tags, mut discontinuity) = (Vec::new(), false);
    let mut byte_range: Option<String> = None;
    let (mut duration, mut title, mut date): (Option<f64>, String, Option<f64>) =
        (None, String::new(), None);
    let (mut key_tag, mut map_tag): (Option<String>, Option<String>) = (None, None);
    let mut previous_date: Option<f64> = None;

    for line in text.lines().map(str::trim).filter(|l| !l.is_empty()) {
        if line == "#EXT-X-DISCONTINUITY" {
            discontinuity = true;
        } else if line == "#EXT-X-GAP" {
            tags.push(line.to_owned());
        } else if line.starts_with("#EXT-X-BYTERANGE:") {
            byte_range = Some(line.to_owned());
            tags.push(line.to_owned());
        } else if line == "#EXT-X-ENDLIST" {
            parsed.ended = true;
        } else if let Some(v) = line.strip_prefix("#EXT-X-VERSION:") {
            parsed.version = v.trim().parse().unwrap_or(3);
        } else if let Some(v) = line.strip_prefix("#EXT-X-MEDIA-SEQUENCE:") {
            parsed.media_sequence = v.trim().parse().ok();
        } else if let Some(v) = line.strip_prefix("#EXT-X-PROGRAM-DATE-TIME:") {
            date = date_ms(v);
            tags.push(line.to_owned());
        } else if let Some(v) = line.strip_prefix("#EXTINF:") {
            let (len, name) = v.split_once(',').unwrap_or((v, ""));
            duration = len.trim().parse().ok();
            title = name.to_owned();
            tags.push(line.to_owned());
        } else if line.starts_with("#EXT-X-KEY:") {
            key_tag = Some(absolutize_tag_uri(line, base));
        } else if line.starts_with("#EXT-X-MAP:") {
            map_tag = Some(absolutize_tag_uri(line, base));
        } else if let Some(hint) = line
            .strip_prefix("#EXT-X-TWITCH-PREFETCH:")
            .or_else(|| line.strip_prefix("#EXT-X-PREFETCH:"))
        {
            if !low_latency {
                continue;
            }
            let Some(prev) = parsed.segments.last() else {
                continue;
            };
            let uri = absolute(hint.trim(), base);
            let length = prev.duration;
            let inferred = previous_date.map(|d| d + length * 1000.);
            let key = match (parsed.media_sequence, inferred) {
                (Some(first), _) => format!("seq:{}", first + parsed.segments.len() as u64),
                (None, Some(d)) => format!("pdt:{d}"),
                (None, None) => uri_key(&uri),
            };
            let ad = prev.ad
                || inferred.is_some_and(|d| ads.iter().any(|(s, e)| d >= *s && d < *e));
            previous_date = inferred;
            let mut seg_tags: Vec<String> = key_tag.iter().chain(map_tag.iter()).cloned().collect();
            seg_tags.push(format!("#EXTINF:{length:.3},live"));
            parsed.segments.push(ParsedSegment {
                key,
                discontinuity: false,
                tags: seg_tags,
                uri_key: uri_key(&uri),
                uri,
                duration: length,
                ad,
                prefetch: true,
            });
        } else if !line.starts_with('#')
            && let Some(length) = duration.filter(|l| l.is_finite())
        {
            let uri = absolute(line, base);
            let key = match (parsed.media_sequence, date) {
                (Some(first), _) => format!("seq:{}", first + parsed.segments.len() as u64),
                (None, Some(d)) => format!("pdt:{d}"),
                // Ranges of one file share an address.
                (None, None) => format!("{}|{}", uri_key(&uri), byte_range.as_deref().unwrap_or("")),
            };
            let ad = title.contains("Amazon")
                || date.is_some_and(|d| ads.iter().any(|(s, e)| d >= *s && d < *e));
            let mut seg_tags: Vec<String> = key_tag.iter().chain(map_tag.iter()).cloned().collect();
            seg_tags.append(&mut tags);
            previous_date = date;
            parsed.segments.push(ParsedSegment {
                key,
                discontinuity,
                tags: seg_tags,
                uri_key: uri_key(&uri),
                uri,
                duration: length,
                ad,
                prefetch: false,
            });
            (discontinuity, duration, date, byte_range) = (false, None, None, None);
            title.clear();
        }
    }
    parsed
}

impl Playlist {
    fn begin(&mut self, parsed: Parsed, ads_skipped: &AtomicU32) -> bool {
        if parsed.segments.is_empty() || parsed.segments.last().is_some_and(|s| s.ad) {
            return false;
        }
        let first_live = parsed
            .segments
            .iter()
            .rposition(|s| s.ad)
            .map_or(0, |idx| idx + 1);
        let mut start = parsed.segments.len();
        let mut kept = 0.0;
        while start > first_live && kept < 5.0 {
            start -= 1;
            kept += parsed.segments[start].duration.max(0.0);
        }
        self.version = parsed.version.max(3);
        self.ended = parsed.ended;
        self.next_sequence = parsed.media_sequence.unwrap_or(0) + start as u64;
        for (idx, seg) in parsed.segments.into_iter().enumerate() {
            if idx < start || seg.ad {
                self.remember(seg.key, u64::MAX);
                if seg.ad && idx >= start {
                    ads_skipped.fetch_add(1, Ordering::AcqRel);
                }
                continue;
            }
            self.push(seg);
        }
        self.started = true;
        true
    }

    fn merge(&mut self, parsed: Parsed, ads_skipped: &AtomicU32) {
        self.ended = parsed.ended;
        for seg in parsed.segments {
            if seg.ad {
                match self.seen.get(&seg.key).copied() {
                    Some(u64::MAX) => {}
                    Some(seq) => {
                        self.segments.retain(|s| s.sequence != seq);
                        self.seen.insert(seg.key, u64::MAX);
                        self.pending_discontinuity = true;
                    }
                    None => {
                        self.remember(seg.key, u64::MAX);
                        ads_skipped.fetch_add(1, Ordering::AcqRel);
                        self.pending_discontinuity = true;
                    }
                }
                continue;
            }
            if let Some(&seq) = self.seen.get(&seg.key) {
                if let Some(kept) = self.segments.iter_mut().find(|s| s.sequence == seq) {
                    kept.uri = seg.uri;
                    kept.uri_key = seg.uri_key;
                    if kept.prefetch && !seg.prefetch {
                        kept.prefetch = false;
                        kept.tags = seg.tags;
                        kept.duration = seg.duration;
                    }
                }
                continue;
            }
            if let Some(kept) = self
                .segments
                .iter_mut()
                .find(|s| s.prefetch && s.uri_key == seg.uri_key)
            {
                let seq = kept.sequence;
                kept.prefetch = seg.prefetch;
                kept.tags = seg.tags;
                kept.duration = seg.duration;
                kept.uri = seg.uri;
                self.remember(seg.key, seq);
                continue;
            }
            self.push(seg);
        }
        while self.segments.len() > MAX_SEGMENTS {
            if self
                .segments
                .pop_front()
                .is_some_and(|seg| seg.discontinuity)
            {
                self.discontinuity_sequence += 1;
            }
        }
    }

    fn push(&mut self, seg: ParsedSegment) {
        let sequence = self.next_sequence;
        self.next_sequence += 1;
        self.remember(seg.key, sequence);
        let discontinuity =
            (seg.discontinuity || self.pending_discontinuity) && !self.segments.is_empty();
        self.pending_discontinuity = false;
        self.segments.push_back(Segment {
            sequence,
            discontinuity,
            tags: seg.tags,
            uri: seg.uri,
            uri_key: seg.uri_key,
            duration: seg.duration,
            prefetch: seg.prefetch,
        });
    }

    fn remember(&mut self, key: String, seq: u64) {
        if self.seen.insert(key.clone(), seq).is_none() {
            self.seen_order.push_back(key);
        }
        while self.seen_order.len() > MAX_SEEN {
            if let Some(oldest) = self.seen_order.pop_front() {
                self.seen.remove(&oldest);
            }
        }
    }

    fn render(&self) -> Option<String> {
        let first = self.segments.front()?;
        let target = self
            .segments
            .iter()
            .map(|s| s.duration.ceil() as u64)
            .max()
            .unwrap_or(2)
            .max(1);
        let mut out = format!(
            "#EXTM3U\n#EXT-X-VERSION:{}\n#EXT-X-TARGETDURATION:{target}\n#EXT-X-MEDIA-SEQUENCE:{}\n",
            self.version, first.sequence
        );
        if self.discontinuity_sequence > 0 {
            out.push_str(&format!(
                "#EXT-X-DISCONTINUITY-SEQUENCE:{}\n",
                self.discontinuity_sequence
            ));
        }
        for seg in &self.segments {
            if seg.discontinuity {
                out.push_str("#EXT-X-DISCONTINUITY\n");
            }
            for tag in &seg.tags {
                out.push_str(tag);
                out.push('\n');
            }
            out.push_str(&seg.uri);
            out.push('\n');
        }
        if self.ended {
            out.push_str("#EXT-X-ENDLIST\n");
        }
        Some(out)
    }
}

fn read_path(stream: &TcpStream) -> Option<String> {
    let mut reader = BufReader::new(stream.take(MAX_REQUEST_BYTES));
    let mut line = String::new();
    reader.read_line(&mut line).ok()?;
    let mut parts = line.split_whitespace();
    if parts.next()? != "GET" {
        return None;
    }
    let path = parts.next()?.to_owned();
    loop {
        let mut header = String::new();
        match reader.read_line(&mut header) {
            Ok(0) | Err(_) => break,
            Ok(_) if header.trim().is_empty() => break,
            Ok(_) => {}
        }
    }
    Some(path)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn filters_stitched_ads_and_keeps_sequence_contiguous() {
        let ads = AtomicU32::new(0);
        let mut list = Playlist::default();
        let initial = "#EXTM3U\n#EXT-X-MEDIA-SEQUENCE:10\n#EXTINF:2.0,live\nhttps://cdn.example/10.ts\n#EXTINF:2.0,live\nhttps://cdn.example/11.ts\n#EXTINF:2.0,live\nhttps://cdn.example/12.ts\n";
        assert!(list.begin(parse(initial, "https://up/a.m3u8", true), &ads));
        let next = "#EXTM3U\n#EXT-X-MEDIA-SEQUENCE:11\n#EXTINF:2.0,live\nhttps://cdn.example/11.ts\n#EXTINF:2.0,live\nhttps://cdn.example/12.ts\n#EXTINF:2.0,Amazon|ad\nhttps://cdn.example/ad1.ts\n#EXTINF:2.0,live\nhttps://cdn.example/14.ts\n";
        list.merge(parse(next, "https://up/a.m3u8", true), &ads);
        let rendered = list.render().unwrap();
        assert!(!rendered.contains("ad1.ts"));
        assert!(rendered.contains("#EXT-X-DISCONTINUITY\n"));
        assert!(rendered.contains("14.ts"));
        assert_eq!(ads.load(Ordering::Acquire), 1);
    }

    #[test]
    fn keeps_the_streams_own_discontinuities() {
        let ads = AtomicU32::new(0);
        let mut list = Playlist::default();
        let initial = "#EXTM3U\n#EXT-X-MEDIA-SEQUENCE:10\n#EXTINF:2.0,live\n10.ts\n#EXTINF:2.0,live\n11.ts\n#EXTINF:2.0,live\n12.ts\n";
        assert!(list.begin(parse(initial, "https://up/a.m3u8", true), &ads));
        let next = "#EXTM3U\n#EXT-X-MEDIA-SEQUENCE:11\n#EXTINF:2.0,live\n11.ts\n#EXTINF:2.0,live\n12.ts\n#EXT-X-DISCONTINUITY\n#EXTINF:2.0,live\n13.ts\n#EXTINF:2.0,live\n14.ts\n";
        list.merge(parse(next, "https://up/a.m3u8", true), &ads);
        let rendered = list.render().unwrap();
        assert_eq!(rendered.matches("#EXT-X-DISCONTINUITY\n").count(), 1);
        assert!(rendered.contains("#EXT-X-DISCONTINUITY\n#EXTINF:2.0,live\nhttps://up/13.ts"));
    }

    #[test]
    fn keeps_byte_ranges_of_one_file_apart() {
        let text = "#EXTM3U\n#EXTINF:2.0,live\n#EXT-X-BYTERANGE:100@0\na.mp4\n#EXTINF:2.0,live\n#EXT-X-BYTERANGE:100@100\na.mp4\n";
        let parsed = parse(text, "https://up/a.m3u8", true);
        assert_ne!(parsed.segments[0].key, parsed.segments[1].key);
        assert!(parsed.segments[1].tags.iter().any(|t| t == "#EXT-X-BYTERANGE:100@100"));
    }
}
