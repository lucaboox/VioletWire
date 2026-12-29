//! Native Twitch HLS stream resolver (GraphQL PlaybackAccessToken + Usher).

use std::collections::HashMap;
use std::time::Duration;

use anyhow::{Context as _, Result, bail};
use serde::{Deserialize, Serialize};

const WEB_CLIENT_ID: &str = "kimne78kx3ncx6brgo4mv6wki5h1ko";
const ACCESS_TOKEN_HASH: &str = "ed230aa1e33e07eebb8928504583da78a5173989fadfb1ac94be06a04f3cdbe9";
const USER_AGENT: &str = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/142.0.0.0 Safari/537.36";
const MAX_PLAYLIST_BYTES: u64 = 256 * 1024;

#[derive(Clone, Serialize, Deserialize)]
pub struct Variant {
    pub name: String,
    pub url: String,
    pub bandwidth: u64,
}

impl std::fmt::Debug for Variant {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        f.debug_struct("Variant")
            .field("name", &self.name)
            .field("bandwidth", &self.bandwidth)
            .finish_non_exhaustive()
    }
}

pub fn agent() -> ureq::Agent {
    ureq::Agent::config_builder()
        .timeout_global(Some(Duration::from_secs(10)))
        .max_idle_age(Duration::from_secs(90))
        .http_status_as_error(false)
        .user_agent(USER_AGENT)
        .build()
        .into()
}

#[derive(Deserialize)]
struct TokenResponse {
    data: Option<TokenData>,
}

#[derive(Deserialize)]
struct TokenData {
    #[serde(rename = "streamPlaybackAccessToken")]
    token: Option<PlaybackToken>,
}

#[derive(Deserialize)]
struct PlaybackToken {
    value: String,
    signature: String,
}

/// Resolves a live Twitch channel into its available HLS quality variants.
pub fn resolve(agent: &ureq::Agent, login: &str) -> Result<Vec<Variant>> {
    let login = login.trim().to_ascii_lowercase();
    if !crate::is_login(&login) {
        bail!("Invalid Twitch channel.");
    }
    let body = serde_json::json!({
        "operationName": "PlaybackAccessToken",
        "extensions": {"persistedQuery": {"version": 1, "sha256Hash": ACCESS_TOKEN_HASH}},
        "variables": {
            "isLive": true,
            "login": login,
            "isVod": false,
            "vodID": "",
            "playerType": "embed",
            "platform": "site",
        },
    });
    let mut response = agent
        .post("https://gql.twitch.tv/gql")
        .header("Client-ID", WEB_CLIENT_ID)
        .send_json(&body)
        .context("Could not reach Twitch.")?;
    if !response.status().is_success() {
        bail!("Twitch token request returned {}.", response.status().as_u16());
    }
    let reply: TokenResponse = response
        .body_mut()
        .read_json()
        .context("Unexpected Twitch playback token reply.")?;
    let token = reply
        .data
        .and_then(|d| d.token)
        .context("This channel is offline.")?;

    let mut rand_bytes = [0u8; 4];
    let _ = getrandom::fill(&mut rand_bytes);
    let p = u32::from_le_bytes(rand_bytes) % 9_000_000 + 1_000_000;
    let url = format!(
        "https://usher.ttvnw.net/api/channel/hls/{login}.m3u8?allow_source=true&allow_audio_only=true&fast_bread=true&p={p}&player_backend=mediaplayer&playlist_include_framerate=true&reassignments_supported=true&sig={}&supported_codecs=av1,h265,h264&token={}&cdm=wv&player_version=1.34.0",
        percent_encode(&token.signature),
        percent_encode(&token.value),
    );
    let mut usher = agent.get(&url).call().context("Could not load Twitch playlist.")?;
    if matches!(usher.status().as_u16(), 404 | 410) {
        bail!("This channel is offline.");
    }
    if !usher.status().is_success() {
        bail!("Twitch playlist returned {}.", usher.status().as_u16());
    }
    let text = usher
        .body_mut()
        .with_config()
        .limit(MAX_PLAYLIST_BYTES)
        .read_to_string()
        .context("Could not read Twitch playlist.")?;
    let variants = parse_master(&text);
    if variants.is_empty() {
        bail!("No playable stream qualities were found.");
    }
    Ok(variants)
}

/// `720p60` -> (720, 60); a name without a frame rate counts as 30.
fn height_and_rate(name: &str) -> Option<(u32, u32)> {
    let (height, rate) = name.split_once('p')?;
    let rate = if rate.is_empty() { 30 } else { rate.parse().ok()? };
    Some((height.parse().ok()?, rate))
}

/// The nearest quality to one the channel does not offer: the same height at
/// another frame rate, else the best below it, else the smallest. Falling back
/// to the best would spend far more mobile data than was asked for.
fn nearest<'a>(variants: &'a [Variant], quality: &str) -> Option<&'a Variant> {
    let (wanted, wanted_rate) = height_and_rate(quality)?;
    let sized = || variants.iter().filter_map(|v| Some((height_and_rate(&v.name)?, v)));
    sized()
        .filter(|((height, _), _)| *height <= wanted)
        .max_by_key(|((height, rate), _)| (*height, std::cmp::Reverse(rate.abs_diff(wanted_rate))))
        .or_else(|| sized().min_by_key(|(size, _)| *size))
        .map(|(_, v)| v)
}

pub fn choose<'a>(variants: &'a [Variant], quality: &str) -> Option<&'a Variant> {
    if quality == "best" || quality.is_empty() {
        return variants
            .iter()
            .find(|v| v.name != "audio_only")
            .or_else(|| variants.first());
    }
    variants
        .iter()
        .find(|v| v.name.eq_ignore_ascii_case(quality))
        .or_else(|| nearest(variants, quality))
        .or_else(|| {
            variants
                .iter()
                .find(|v| v.name != "audio_only")
                .or_else(|| variants.first())
        })
}

pub fn parse_master(text: &str) -> Vec<Variant> {
    parse_master_with_base(text, "")
}

pub fn parse_master_with_base(text: &str, base: &str) -> Vec<Variant> {
    let mut media_names: HashMap<String, String> = HashMap::new();
    let mut variants = Vec::new();
    let mut pending: Option<(String, u64)> = None;

    for line in text.lines().map(str::trim).filter(|l| !l.is_empty()) {
        if let Some(rest) = line.strip_prefix("#EXT-X-MEDIA:") {
            let attrs = parse_attrs(rest);
            if let (Some(group), Some(name)) = (attrs.get("GROUP-ID"), attrs.get("NAME")) {
                media_names.insert(group.clone(), name.clone());
            }
        } else if let Some(rest) = line.strip_prefix("#EXT-X-STREAM-INF:") {
            let attrs = parse_attrs(rest);
            let bandwidth = attrs
                .get("BANDWIDTH")
                .and_then(|v| v.parse::<u64>().ok())
                .unwrap_or(0);
            let group = attrs.get("VIDEO").cloned().unwrap_or_default();
            let raw_name = media_names.get(&group).cloned().unwrap_or(group);
            let name = normalize_quality(&raw_name, attrs.get("RESOLUTION").map(String::as_str), attrs.get("FRAME-RATE").map(String::as_str));
            pending = Some((name, bandwidth));
        } else if !line.starts_with('#')
            && let Some((name, bandwidth)) = pending.take()
        {
            let resolved = if line.starts_with("https://") || line.starts_with("http://") {
                line.to_owned()
            } else if !base.is_empty() {
                crate::relay::absolute(line, base)
            } else {
                continue;
            };
            if resolved.starts_with("https://") || resolved.starts_with("http://") {
                variants.push(Variant {
                    name,
                    url: resolved,
                    bandwidth,
                });
            }
        }
    }
    variants.sort_by(|a, b| {
        (a.name == "audio_only")
            .cmp(&(b.name == "audio_only"))
            .then_with(|| b.bandwidth.cmp(&a.bandwidth))
    });
    variants
}

fn normalize_quality(raw: &str, resolution: Option<&str>, fps: Option<&str>) -> String {
    let lower = raw.to_ascii_lowercase();
    if lower.contains("audio") {
        return "audio_only".into();
    }
    let cleaned = raw
        .replace("(source)", "")
        .replace("(Source)", "")
        .trim()
        .to_owned();
    if !cleaned.is_empty() && cleaned.contains('p') {
        return cleaned;
    }
    if let Some((_, height)) = resolution.and_then(|r| r.split_once('x')) {
        let rate = fps
            .and_then(|f| f.parse::<f64>().ok())
            .map(|f| f.round() as u32)
            .filter(|&f| f > 35);
        return match rate {
            Some(f) => format!("{height}p{f}"),
            None => format!("{height}p"),
        };
    }
    if cleaned.is_empty() {
        "best".into()
    } else {
        cleaned
    }
}

fn parse_attrs(list: &str) -> HashMap<String, String> {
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

pub(crate) fn percent_encode(input: &str) -> String {
    let mut out = String::with_capacity(input.len() * 2);
    for b in input.bytes() {
        if b.is_ascii_alphanumeric() || matches!(b, b'-' | b'_' | b'.' | b'~') {
            out.push(b as char);
        } else {
            out.push_str(&format!("%{b:02X}"));
        }
    }
    out
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn parses_master_playlist_variants() {
        let m3u8 = r#"#EXTM3U
#EXT-X-MEDIA:TYPE=VIDEO,GROUP-ID="chunked",NAME="1080p60 (source)",AUTOSELECT=YES,DEFAULT=YES
#EXT-X-STREAM-INF:BANDWIDTH=6500000,RESOLUTION=1920x1080,FRAME-RATE=60.000,VIDEO="chunked"
https://video-weaver.example/1080p60.m3u8
#EXT-X-MEDIA:TYPE=VIDEO,GROUP-ID="720p60",NAME="720p60",AUTOSELECT=YES,DEFAULT=YES
#EXT-X-STREAM-INF:BANDWIDTH=3200000,RESOLUTION=1280x720,FRAME-RATE=60.000,VIDEO="720p60"
https://video-weaver.example/720p60.m3u8
#EXT-X-MEDIA:TYPE=VIDEO,GROUP-ID="audio_only",NAME="audio_only"
#EXT-X-STREAM-INF:BANDWIDTH=160000,VIDEO="audio_only"
https://video-weaver.example/audio.m3u8
"#;
        let variants = parse_master(m3u8);
        assert_eq!(variants.len(), 3);
        assert_eq!(variants[0].name, "1080p60");
        assert_eq!(variants[1].name, "720p60");
        assert_eq!(variants[2].name, "audio_only");
        assert_eq!(choose(&variants, "720p60").unwrap().name, "720p60");
        assert_eq!(choose(&variants, "best").unwrap().name, "1080p60");
        assert_eq!(choose(&variants, "audio_only").unwrap().name, "audio_only");
    }

    #[test]
    fn a_missing_quality_falls_back_to_the_nearest_one() {
        let variants: Vec<Variant> = ["1080p60", "720p60", "720p", "360p", "audio_only"]
            .into_iter()
            .map(|name| Variant { name: name.into(), url: String::new(), bandwidth: 0 })
            .collect();
        let pick = |quality: &str| choose(&variants, quality).unwrap().name.as_str();
        assert_eq!(pick("480p"), "360p");
        assert_eq!(pick("1080p"), "1080p60");
        assert_eq!(pick("720p30"), "720p");
        assert_eq!(pick("160p"), "360p");
        assert_eq!(pick("unknown"), "1080p60");
    }
}
