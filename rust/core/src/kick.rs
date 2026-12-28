//! Kick public API: channel metadata, browse, search, and HLS stream resolution.

use anyhow::{Context as _, Result, bail};
use serde::{Deserialize, Serialize};

use crate::helix::{CategoryItem, CategoryPage, ChannelItem, SearchResults, StreamPage};
use crate::kick_public;
use crate::twitch_playback::{Variant, parse_master_with_base};

const USER_AGENT: &str = "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36";

#[derive(Clone, Serialize, Deserialize)]
pub struct KickChannelInfo {
    pub id: u64,
    pub user_id: u64,
    pub chatroom_id: u64,
    pub slug: String,
    pub display_name: String,
    pub profile_image_url: Option<String>,
    pub live: bool,
    pub title: String,
    pub game_name: String,
    pub viewer_count: u64,
    pub started_at: String,
    pub playback_url: Option<String>,
}

pub fn agent() -> ureq::Agent {
    ureq::Agent::config_builder()
        .timeout_global(Some(std::time::Duration::from_secs(10)))
        .http_status_as_error(false)
        .max_redirects(0)
        .user_agent(USER_AGENT)
        .build()
        .into()
}

pub fn channel(_agent: &ureq::Agent, slug: &str) -> Result<KickChannelInfo> {
    let slug = slug.trim().to_ascii_lowercase();
    if !crate::is_kick_slug(&slug) {
        bail!("Invalid Kick channel.");
    }
    let data = kick_public::public(&format!("https://kick.com/api/v2/channels/{slug}"))?;
    let id = data["id"].as_u64().context("Kick channel not found.")?;
    let user_id = data["user_id"].as_u64().unwrap_or(0);
    let chatroom_id = data["chatroom"]["id"].as_u64().unwrap_or(0);
    let display_name = data["user"]["username"]
        .as_str()
        .unwrap_or(&slug)
        .to_owned();
    let profile_image_url = data["user"]["profile_pic"]
        .as_str()
        .filter(|u| kick_public::is_image_url(u))
        .map(str::to_owned);
    let livestream = &data["livestream"];
    let live = livestream.is_object() && livestream["is_live"].as_bool().unwrap_or(true);
    let title = livestream["session_title"]
        .as_str()
        .unwrap_or_default()
        .to_owned();
    let game_name = livestream["categories"]
        .as_array()
        .and_then(|a| a.first())
        .and_then(|c| c["name"].as_str())
        .unwrap_or_default()
        .to_owned();
    let viewer_count = livestream["viewer_count"].as_u64().unwrap_or(0);
    let started_at = livestream["start_time"]
        .as_str()
        .or_else(|| livestream["created_at"].as_str())
        .unwrap_or_default()
        .to_owned();
    let playback_url = data["playback_url"]
        .as_str()
        .filter(|u| kick_public::media(u))
        .map(str::to_owned);

    Ok(KickChannelInfo {
        id,
        user_id,
        chatroom_id,
        slug,
        display_name,
        profile_image_url,
        live,
        title,
        game_name,
        viewer_count,
        started_at,
        playback_url,
    })
}

pub fn resolve_stream(agent: &ureq::Agent, slug: &str) -> Result<Vec<Variant>> {
    let info = channel(agent, slug)?;
    if !info.live {
        bail!("This channel is offline.");
    }
    let master_url = info
        .playback_url
        .context("Kick did not provide a playable stream address.")?;
    let mut resp = agent
        .get(&master_url)
        .call()
        .context("Could not fetch Kick playlist.")?;
    if matches!(resp.status().as_u16(), 404 | 410) {
        bail!("This channel is offline.");
    }
    if !resp.status().is_success() {
        bail!("Kick playlist returned {}.", resp.status().as_u16());
    }
    let text = resp
        .body_mut()
        .with_config()
        .limit(256 * 1024)
        .read_to_string()
        .context("Could not read Kick playlist.")?;
    let mut variants = parse_master_with_base(&text, &master_url);
    variants.retain(|v| kick_public::media(&v.url));
    if variants.is_empty() {
        anyhow::ensure!(
            text.starts_with("#EXTM3U") && text.contains("#EXTINF:"),
            "Kick returned no playable video."
        );
        // A media playlist can go straight to the relay.
        variants.push(Variant {
            name: "best".into(),
            url: master_url,
            bandwidth: 0,
        });
    }
    Ok(variants)
}

pub fn top_categories(_agent: &ureq::Agent, page: u32) -> Result<CategoryPage> {
    let p = page.max(1);
    let data = kick_public::categories(p)?;
    let list = data["data"].as_array().into_iter().flatten();
    let categories: Vec<CategoryItem> = list
        .filter_map(|item| {
            let id = item["id"].as_u64()?.to_string();
            let name = item["name"].as_str()?.to_owned();
            let box_art_url = kick_public::image(&item["banner"]);
            let viewers = item["viewers"].as_u64();
            Some(CategoryItem {
                platform: "kick".into(),
                id,
                name,
                box_art_url,
                viewers,
            })
        })
        .collect();
    let next =
        (data["next_page_url"].is_string() && !categories.is_empty()).then(|| (p + 1).to_string());
    Ok(CategoryPage {
        categories,
        cursor: next,
    })
}

pub fn category_streams(id: &str, cursor: Option<&str>) -> Result<StreamPage> {
    let data = kick_public::streams(id, cursor)?;
    let streams: Vec<_> = data["data"]["livestreams"]
        .as_array()
        .into_iter()
        .flatten()
        .filter_map(|item| {
            let ch = &item["channel"];
            let login = ch["slug"].as_str()?.to_ascii_lowercase();
            if !crate::is_kick_slug(&login) {
                return None;
            }
            Some(ChannelItem {
                platform: "kick".into(),
                // 7TV needs the user ID from the chat room lookup, never the channel ID.
                id: ch["user_id"]
                    .as_u64()
                    .map(|v| v.to_string())
                    .unwrap_or_default(),
                display_name: ch["username"].as_str().unwrap_or(&login).to_owned(),
                login,
                profile_image_url: kick_public::image(&ch["profile_pic"]),
                live: true,
                title: item["title"].as_str().unwrap_or_default().to_owned(),
                game_name: item["category"]["name"]
                    .as_str()
                    .unwrap_or_default()
                    .to_owned(),
                viewer_count: item["viewer_count"].as_u64().unwrap_or(0),
                started_at: item["start_time"].as_str().unwrap_or_default().to_owned(),
                thumbnail_url: kick_public::thumbnail(&item["thumbnail"], ch["id"].as_u64()),
            })
        })
        .collect();
    let cursor = data["data"]["pagination"]["next_cursor"]
        .as_str()
        .filter(|s| !s.is_empty() && s.len() <= 256 && !streams.is_empty())
        .map(str::to_owned);
    Ok(StreamPage { streams, cursor })
}

pub fn search(_agent: &ureq::Agent, query: &str) -> Result<SearchResults> {
    let q: String = query
        .trim()
        .chars()
        .filter(|c| !c.is_control())
        .take(60)
        .collect();
    if q.is_empty() {
        return Ok(SearchResults::default());
    }
    let encoded: String = q
        .bytes()
        .map(|b| {
            if b.is_ascii_alphanumeric() {
                (b as char).to_string()
            } else {
                format!("%{b:02X}")
            }
        })
        .collect();
    let data = kick_public::public(&format!(
        "https://kick.com/api/search?searched_word={encoded}"
    ))?;
    let channels = data["channels"]
        .as_array()
        .into_iter()
        .flatten()
        .filter_map(|c| {
            let login = c["slug"].as_str()?.to_ascii_lowercase();
            if !crate::is_kick_slug(&login) {
                return None;
            }
            let ch_id = c["id"].as_u64().unwrap_or(0);
            let user_id = c["user_id"]
                .as_u64()
                .or_else(|| c["userId"].as_u64())
                .or_else(|| c["user"]["id"].as_u64())
                .filter(|&id| id > 0)
                .map(|id| id.to_string())
                .unwrap_or_default();
            let display_name = c["user"]["username"]
                .as_str()
                .or_else(|| c["username"].as_str())
                .unwrap_or(&login)
                .to_owned();
            let live = c["isLive"].as_bool().unwrap_or(false);
            let game_name = c["recentCategories"]
                .as_array()
                .and_then(|a| a.first())
                .and_then(|cat| cat["name"].as_str())
                .unwrap_or_default()
                .to_owned();
            Some(ChannelItem {
                platform: "kick".into(),
                id: user_id,
                login,
                display_name,
                profile_image_url: c["user"]["profilePic"]
                    .as_str()
                    .or_else(|| c["user"]["profile_pic"].as_str())
                    .or_else(|| c["profilePic"].as_str())
                    .or_else(|| c["profile_pic"].as_str())
                    .filter(|u| kick_public::is_image_url(u))
                    .map(str::to_owned),
                live,
                title: String::new(),
                game_name,
                viewer_count: 0,
                started_at: String::new(),
                thumbnail_url: (live && ch_id > 0).then(|| {
                    format!(
                        "https://web.kick.com/api/v1/channels/{ch_id}/thumbnail.jpeg?height=720"
                    )
                }),
            })
        })
        .collect();
    let categories = data["categories"]
        .as_array()
        .into_iter()
        .flatten()
        .filter_map(|c| {
            let id = c["id"].as_u64()?.to_string();
            let name = c["name"].as_str()?.to_owned();
            Some(CategoryItem {
                platform: "kick".into(),
                id,
                name,
                box_art_url: kick_public::image(&c["banner"]),
                viewers: c["viewers"].as_u64(),
            })
        })
        .collect();
    Ok(SearchResults {
        channels,
        categories,
    })
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    #[ignore = "live Kick directory, chat and playback"]
    fn kick_mobile_playback() -> Result<()> {
        let agent = agent();
        let top = top_categories(&agent, 1)?;
        let first = top.categories.first().context("No categories")?;
        let streams = category_streams(&first.id, None)?;
        let channel = streams.streams.first().context("No streams")?;
        let start = std::time::Instant::now();
        let info = super::channel(&agent, &channel.login)?;
        anyhow::ensure!(info.live && info.chatroom_id > 0, "Missing live room");
        let variants = resolve_stream(&agent, &channel.login)?;
        eprintln!(
            "categories={} channels={} variants={} resolve={:?}",
            top.categories.len(),
            streams.streams.len(),
            variants.len(),
            start.elapsed()
        );
        let chosen = crate::twitch_playback::choose(&variants, "best").context("No quality")?;
        let handle = crate::relay::register(&chosen.url, true)?;
        let response = agent.get(&handle.url).call().ok();
        crate::relay::stop(handle.session_id);
        let mut response = response.context("Local relay failed")?;
        anyhow::ensure!(
            response.status().is_success(),
            "Relay status {}",
            response.status().as_u16()
        );
        let playlist = response
            .body_mut()
            .read_to_string()
            .ok()
            .context("No playlist")?;
        anyhow::ensure!(playlist.contains("#EXTINF:"), "Missing media segments");
        let id = crate::chat::start("kick", &channel.login);
        let mut connected = false;
        for _ in 0..80 {
            std::thread::sleep(std::time::Duration::from_millis(100));
            if crate::chat::poll(id).into_iter().any(|event| {
                matches!(event,
                crate::chat::ChatEvent::State { state } if state == "Connected")
            }) {
                connected = true;
                break;
            }
        }
        crate::chat::stop(id);
        anyhow::ensure!(connected, "Chat did not connect");
        Ok(())
    }
}
