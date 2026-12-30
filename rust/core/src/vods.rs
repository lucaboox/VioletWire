//! Past broadcasts (VODs): channel listings and playable qualities for Twitch and Kick.

use anyhow::{Context as _, Result, bail, ensure};
use serde::{Deserialize, Serialize};
use serde_json::{Value, json};

use crate::kick_public;
use crate::twitch_playback::{Variant, parse_master_with_base, percent_encode};
use crate::twitch_public::{gql_post, size_art};

/// The most Twitch returns at once. It refuses signed-out requests for a second page.
const MAX_VODS: u32 = 100;
/// Kick's media playlists run to about 700 KB for a ten-hour broadcast.
const MAX_PLAYLIST_BYTES: u64 = 8 * 1024 * 1024;

#[derive(Debug, Clone, Default, Serialize, Deserialize)]
pub struct VodItem {
    pub platform: String,
    pub id: String,
    pub channel: String,
    pub display_name: String,
    pub title: String,
    pub game_name: String,
    pub thumbnail_url: Option<String>,
    pub duration_secs: u64,
    pub created_at: String,
    pub views: u64,
    /// The broadcast is still running, so the recording is incomplete.
    pub recording: bool,
}

pub fn twitch_vods(agent: &ureq::Agent, login: &str) -> Result<Vec<VodItem>> {
    let login = login.trim().to_ascii_lowercase();
    if !crate::is_login(&login) {
        bail!("Invalid Twitch channel.");
    }
    let query = r#"
        query ($login: String!, $first: Int!) {
            user(login: $login) {
                login
                displayName
                videos(first: $first, sort: TIME, types: [ARCHIVE, HIGHLIGHT, UPLOAD]) {
                    edges {
                        node {
                            id
                            title
                            previewThumbnailURL(width: 640, height: 360)
                            lengthSeconds
                            createdAt
                            viewCount
                            status
                            game { name }
                        }
                    }
                }
            }
        }
    "#;
    let vars = json!({ "login": login, "first": MAX_VODS });
    let reply = gql_post(agent, &json!({ "query": query, "variables": vars }))?;
    parse_twitch_vods(&reply)
}

fn parse_twitch_vods(reply: &Value) -> Result<Vec<VodItem>> {
    let user = &reply["data"]["user"];
    let login = user["login"]
        .as_str()
        .context("Twitch could not find this channel.")?;
    let display_name = user["displayName"].as_str().unwrap_or(login);
    let edges = user["videos"]["edges"]
        .as_array()
        .context("Twitch could not load this channel's past broadcasts.")?;
    Ok(edges
        .iter()
        .filter_map(|edge| {
            let node = &edge["node"];
            Some(VodItem {
                platform: "twitch".into(),
                id: node["id"].as_str().filter(|id| is_twitch_id(id))?.to_owned(),
                channel: login.to_owned(),
                display_name: display_name.to_owned(),
                title: node["title"].as_str().unwrap_or_default().trim().to_owned(),
                game_name: node["game"]["name"].as_str().unwrap_or_default().to_owned(),
                thumbnail_url: size_art(node["previewThumbnailURL"].as_str(), 640, 360),
                duration_secs: node["lengthSeconds"].as_u64().unwrap_or(0),
                created_at: node["createdAt"].as_str().unwrap_or_default().to_owned(),
                views: node["viewCount"].as_u64().unwrap_or(0),
                recording: node["status"].as_str() == Some("RECORDING"),
            })
        })
        .collect())
}

pub fn kick_vods(slug: &str) -> Result<Vec<VodItem>> {
    let channel = crate::kick::channel(&crate::kick::agent(), slug)?;
    let list = kick_public::public(&format!(
        "https://web.kick.com/api/v1/channels/{}/videos",
        channel.id
    ))?;
    parse_kick_vods(&list, &channel.slug, &channel.display_name)
}

fn parse_kick_vods(list: &Value, slug: &str, display_name: &str) -> Result<Vec<VodItem>> {
    Ok(list["data"]
        .as_array()
        .context("Kick could not load this channel's past broadcasts.")?
        .iter()
        .filter_map(|item| {
            let recording = item["is_live"].as_bool() == Some(true);
            let duration_secs = item["duration"].as_u64().unwrap_or(0);
            if item["status"].as_str() == Some("private") || (!recording && duration_secs == 0) {
                return None;
            }
            Some(VodItem {
                platform: "kick".into(),
                id: item["id"].as_str().filter(|id| is_kick_id(id))?.to_owned(),
                channel: slug.to_owned(),
                display_name: display_name.to_owned(),
                title: item["title"].as_str().unwrap_or_default().trim().to_owned(),
                game_name: item["category"]["name"].as_str().unwrap_or_default().to_owned(),
                thumbnail_url: kick_public::image(&item["thumbnail"]),
                duration_secs,
                created_at: item["start_time"].as_str().unwrap_or_default().to_owned(),
                views: item["viewer_count"].as_u64().unwrap_or(0),
                recording,
            })
        })
        .collect())
}

/// Lists the qualities a Twitch recording can be played or downloaded in, best first.
pub fn resolve_twitch(agent: &ureq::Agent, id: &str) -> Result<Vec<Variant>> {
    ensure!(is_twitch_id(id), "Invalid Twitch video.");
    let query = r#"
        query ($id: ID!) {
            videoPlaybackAccessToken(
                id: $id,
                params: { platform: "web", playerBackend: "mediaplayer", playerType: "site" }
            ) { value signature }
        }
    "#;
    let reply = gql_post(agent, &json!({ "query": query, "variables": { "id": id } }))?;
    let token = &reply["data"]["videoPlaybackAccessToken"];
    let (Some(value), Some(signature)) = (token["value"].as_str(), token["signature"].as_str())
    else {
        bail!("This video is no longer available.");
    };
    // H.264 only: a saved file has to play on every phone, with no fallback offline.
    let url = format!(
        "https://usher.ttvnw.net/vod/{id}.m3u8?allow_source=true&allow_audio_only=true&playlist_include_framerate=true&player_backend=mediaplayer&supported_codecs=h264&nauthsig={}&nauth={}",
        percent_encode(signature),
        percent_encode(value),
    );
    let text = playlist(agent, &url, "Twitch")?;
    let mut variants = parse_master_with_base(&text, &url);
    variants.retain(|v| v.url.starts_with("https://"));
    ensure!(!variants.is_empty(), "No playable video qualities were found.");
    Ok(variants)
}

/// Lists the qualities a Kick recording can be played or downloaded in, best first.
/// Kick refuses this request from an agent that claims to be a browser, so pass `http_agent()`.
pub fn resolve_kick(agent: &ureq::Agent, id: &str) -> Result<Vec<Variant>> {
    ensure!(is_kick_id(id), "Invalid Kick video.");
    let reply = kick_public::vod_playback(id)?;
    let Some(manifest) = reply["playback_url"]["vod"]
        .as_str()
        .filter(|u| u.starts_with("https://web.kick.com/"))
    else {
        bail!("Kick refused this video. It may be for subscribers only.");
    };
    let session = parse_master_with_base(&playlist(agent, manifest, "Kick")?, manifest);
    let first = session.first().context("Kick returned no playable video.")?;
    // These addresses belong to a short viewing session, but a download may wait hours for
    // Wi-Fi. The recording they point into has lasting ones.
    let recording = playlist(agent, &first.url, "Kick")
        .ok()
        .and_then(|media| recording_master(&media))
        .and_then(|url| Some(parse_master_with_base(&playlist(agent, &url, "Kick").ok()?, &url)))
        .filter(|variants| !variants.is_empty());
    let mut variants = recording.unwrap_or(session);
    variants.retain(|v| v.url.starts_with("https://"));
    ensure!(!variants.is_empty(), "Kick returned no playable video.");
    Ok(variants)
}

/// `…/media/hls/1080p60/0.ts` belongs to `…/media/hls/master.m3u8`.
fn recording_master(media_playlist: &str) -> Option<String> {
    let segment = media_playlist
        .lines()
        .map(str::trim)
        .find(|line| line.starts_with("https://stream.kick.com/"))?;
    let (root, _) = segment.split_once("/media/hls/")?;
    Some(format!("{root}/media/hls/master.m3u8"))
}

fn playlist(agent: &ureq::Agent, url: &str, site: &str) -> Result<String> {
    let mut reply = agent
        .get(url)
        .call()
        .with_context(|| format!("Could not reach {site}."))?;
    match reply.status().as_u16() {
        200 => (),
        401 | 403 => bail!("{site} refused this video. It may be for subscribers only."),
        404 | 410 => bail!("This video is no longer available."),
        status => bail!("{site} answered {status}."),
    }
    reply
        .body_mut()
        .with_config()
        .limit(MAX_PLAYLIST_BYTES)
        .read_to_string()
        .context("Could not read the video playlist.")
}

fn is_twitch_id(id: &str) -> bool {
    (1..=20).contains(&id.len()) && id.bytes().all(|b| b.is_ascii_digit())
}

fn is_kick_id(id: &str) -> bool {
    id.len() == 36 && id.bytes().all(|b| b.is_ascii_hexdigit() || b == b'-')
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn reads_twitch_recordings() {
        let reply = json!({"data":{"user":{"login":"xqc","displayName":"xQc","videos":{
            "edges":[
                {"node":{"id":"1","title":" Live now ","lengthSeconds":60,"createdAt":"2026-12-29T23:00:38Z","status":"RECORDING"}},
                {"node":{"id":"2","title":"Done","lengthSeconds":37666,"viewCount":12,"status":"RECORDED","game":{"name":"Just Chatting"},
                    "previewThumbnailURL":"https://static-cdn.jtvnw.net/x-640x360.jpg"}},
                {"node":{"id":"../3","title":"Bad id"}}
            ]}}}});
        let vods = parse_twitch_vods(&reply).unwrap();
        assert_eq!(vods.len(), 2);
        assert!(vods[0].recording);
        assert_eq!(vods[0].title, "Live now");
        assert!(!vods[1].recording);
        assert_eq!(vods[1].duration_secs, 37666);
        assert_eq!(vods[1].display_name, "xQc");
        assert!(parse_twitch_vods(&json!({"data":{"user":null}})).is_err());
    }

    #[test]
    fn reads_kick_recordings_and_skips_unplayable_ones() {
        let id = "01a2b92f-fe60-71f0-b530-fa732e241249";
        let vods = parse_kick_vods(
            &json!({"data":[
                {"id":id,"duration":37664,"is_live":false,"title":" Good ","start_time":"2026-12-27T20:27:40Z","status":"public",
                    "viewer_count":5,"category":{"name":"Just Chatting"},"thumbnail":{"src":"https://web.kick.com/api/v1/t.jpeg"}},
                {"id":id,"duration":10,"status":"private"},
                {"id":id,"duration":0,"is_live":false},
                {"id":"../nope","duration":10},
                {"id":id,"duration":0,"is_live":true}
            ]}),
            "someone",
            "Someone",
        )
        .unwrap();
        assert_eq!(vods.len(), 2);
        assert_eq!(vods[0].title, "Good");
        assert_eq!(vods[0].duration_secs, 37664);
        assert_eq!(vods[0].thumbnail_url.as_deref(), Some("https://web.kick.com/api/v1/t.jpeg"));
        assert!(vods[1].recording);
        assert!(parse_kick_vods(&json!({"message":"no"}), "a", "A").is_err());
    }

    #[test]
    fn finds_the_lasting_kick_address() {
        let media = "#EXTM3U\n#EXTINF:10.0,\nhttps://stream.kick.com/a/b/media/hls/1080p60/0.ts\n";
        assert_eq!(
            recording_master(media).as_deref(),
            Some("https://stream.kick.com/a/b/media/hls/master.m3u8")
        );
        assert!(recording_master("#EXTINF:10.0,\nhttps://ads.example/media/hls/0.ts").is_none());
    }

    #[test]
    #[ignore = "reads a live Twitch channel"]
    fn live_twitch_vods() {
        let agent = crate::twitch_playback::agent();
        let vods = twitch_vods(&agent, "xqc").unwrap();
        eprintln!("{} videos", vods.len());
        let vod = vods.iter().find(|v| !v.recording).unwrap();
        for v in resolve_twitch(&agent, &vod.id).unwrap() {
            eprintln!("{} {} {}", v.name, v.bandwidth, v.url);
        }
    }

    #[test]
    #[ignore = "reads a live Kick channel"]
    fn live_kick_vods() {
        let vods = kick_vods("xqc").unwrap();
        eprintln!("{} videos", vods.len());
        let vod = vods.iter().find(|v| !v.recording).unwrap();
        for v in resolve_kick(&crate::http_agent(), &vod.id).unwrap() {
            eprintln!("{} {} {}", v.name, v.bandwidth, v.url);
            assert!(v.url.starts_with("https://stream.kick.com/"));
        }
    }
}
