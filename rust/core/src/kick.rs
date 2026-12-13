//! Kick public API: channel metadata, browse, search, and HLS stream resolution.

use anyhow::{Context as _, Result, bail};
use serde::{Deserialize, Serialize};
use serde_json::Value;

use crate::helix::{CategoryItem, CategoryPage, ChannelItem, SearchResults, StreamPage};
use crate::twitch_playback::{Variant, parse_master_with_base};

const USER_AGENT: &str = "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36";

#[derive(Debug, Clone, Serialize, Deserialize)]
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
        .user_agent(USER_AGENT)
        .build()
        .into()
}

fn get_json(agent: &ureq::Agent, url: &str) -> Result<Value> {
    let mut resp = agent
        .get(url)
        .header("Accept", "application/json")
        .call()
        .context("Could not reach Kick.")?;
    let status = resp.status().as_u16();
    if status == 403 {
        bail!("Kick's anti-bot check blocked this request. Try again shortly.");
    }
    if !resp.status().is_success() {
        bail!("Kick answered {status}.");
    }
    resp.body_mut()
        .with_config()
        .limit(2 * 1024 * 1024)
        .read_json()
        .context("Unexpected Kick API reply.")
}

pub fn channel(agent: &ureq::Agent, slug: &str) -> Result<KickChannelInfo> {
    let slug = slug.trim().to_ascii_lowercase();
    if !crate::is_kick_slug(&slug) {
        bail!("Invalid Kick channel.");
    }
    let data = get_json(agent, &format!("https://kick.com/api/v2/channels/{slug}"))?;
    let id = data["id"].as_u64().context("Kick channel not found.")?;
    let user_id = data["user_id"].as_u64().unwrap_or(0);
    let chatroom_id = data["chatroom"]["id"].as_u64().unwrap_or(0);
    let display_name = data["user"]["username"]
        .as_str()
        .unwrap_or(&slug)
        .to_owned();
    let profile_image_url = data["user"]["profile_pic"]
        .as_str()
        .filter(|u| u.starts_with("https://"))
        .map(str::to_owned);
    let livestream = &data["livestream"];
    let live = !livestream.is_null() && livestream["is_live"].as_bool().unwrap_or(true);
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
    let started_at = livestream["created_at"]
        .as_str()
        .unwrap_or_default()
        .to_owned();
    let playback_url = data["playback_url"]
        .as_str()
        .filter(|u| u.starts_with("https://"))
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
        .context("This channel is offline.")?;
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
    if variants.is_empty() {
        // Fallback: pass master playlist directly to ExoPlayer.
        variants.push(Variant {
            name: "best".into(),
            url: master_url,
            bandwidth: 0,
        });
    }
    Ok(variants)
}

fn first_banner_url(banner: &Value) -> Option<String> {
    let extract = |raw: &str| -> Option<String> {
        let trimmed = raw.trim();
        // Extract the first https:// URL token without corrupting commas inside
        // Cloudflare image transform paths (`/cdn-cgi/image/width=300,quality=80/...`).
        let token = trimmed
            .split_whitespace()
            .find(|part| part.starts_with("https://"))?
            .trim_end_matches(',');
        token.starts_with("https://").then(|| token.to_owned())
    };
    if let Some(raw) = banner.as_str()
        && let Some(url) = extract(raw)
    {
        return Some(url);
    }
    for key in ["url", "src", "responsive", "srcset"] {
        if let Some(raw) = banner[key].as_str()
            && let Some(url) = extract(raw)
        {
            return Some(url);
        }
    }
    None
}

pub fn top_categories(agent: &ureq::Agent, page: u32) -> Result<CategoryPage> {
    let p = page.max(1);
    let data = get_json(
        agent,
        &format!("https://kick.com/api/v1/subcategories?limit=30&page={p}"),
    )?;
    let list = data["data"]
        .as_array()
        .or_else(|| data.as_array())
        .cloned()
        .unwrap_or_default();
    let categories: Vec<CategoryItem> = list
        .into_iter()
        .filter_map(|item| {
            let id = item["slug"]
                .as_str()
                .map(str::to_owned)
                .or_else(|| item["id"].as_u64().map(|n| n.to_string()))?;
            let name = item["name"].as_str()?.to_owned();
            let box_art_url = first_banner_url(&item["banner"]);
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
    let next = (categories.len() >= 25).then(|| (p + 1).to_string());
    Ok(CategoryPage {
        categories,
        cursor: next,
    })
}

pub fn category_streams(agent: &ureq::Agent, slug: &str, page: u32) -> Result<StreamPage> {
    let p = page.max(1);
    let data = get_json(
        agent,
        &format!("https://kick.com/stream/livestreams/en?page={p}&limit=24&subcategory={slug}&sort=desc"),
    )?;
    let list = data["data"].as_array().cloned().unwrap_or_default();
    let streams: Vec<ChannelItem> = list
        .into_iter()
        .filter_map(|item| {
            let ch = &item["channel"];
            let login = ch["slug"].as_str()?.to_owned();
            let display_name = ch["user"]["username"]
                .as_str()
                .unwrap_or(&login)
                .to_owned();
            let user_id = ch["user_id"]
                .as_u64()
                .or_else(|| ch["user"]["id"].as_u64())
                .filter(|&id| id > 0)
                .map(|id| id.to_string())
                .unwrap_or_default();
            Some(ChannelItem {
                platform: "kick".into(),
                id: user_id,
                login,
                display_name,
                profile_image_url: ch["user"]["profilepic"]
                    .as_str()
                    .or_else(|| ch["user"]["profile_pic"].as_str())
                    .filter(|u| u.starts_with("https://"))
                    .map(str::to_owned),
                live: true,
                title: item["session_title"]
                    .as_str()
                    .unwrap_or_default()
                    .to_owned(),
                game_name: item["categories"]
                    .as_array()
                    .and_then(|a| a.first())
                    .and_then(|c| c["name"].as_str())
                    .unwrap_or_default()
                    .to_owned(),
                viewer_count: item["viewer_count"].as_u64().unwrap_or(0),
                started_at: item["created_at"].as_str().unwrap_or_default().to_owned(),
                thumbnail_url: first_banner_url(&item["thumbnail"]),
            })
        })
        .collect();
    let next = (streams.len() >= 20).then(|| (p + 1).to_string());
    Ok(StreamPage {
        streams,
        cursor: next,
    })
}

pub fn search(agent: &ureq::Agent, query: &str) -> Result<SearchResults> {
    let q = query.trim();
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
    let data = get_json(agent, &format!("https://kick.com/api/search?searched_word={encoded}"))?;
    let channels = data["channels"]
        .as_array()
        .into_iter()
        .flatten()
        .filter_map(|c| {
            let login = c["slug"].as_str()?.to_owned();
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
                    .filter(|u| u.starts_with("https://"))
                    .map(str::to_owned),
                live,
                title: String::new(),
                game_name,
                viewer_count: 0,
                started_at: String::new(),
                thumbnail_url: (live && ch_id > 0).then(|| {
                    format!("https://web.kick.com/api/v1/channels/{ch_id}/thumbnail.jpeg?height=720")
                }),
            })
        })
        .collect();
    let categories = data["categories"]
        .as_array()
        .into_iter()
        .flatten()
        .filter_map(|c| {
            let id = c["slug"].as_str()?.to_owned();
            let name = c["name"].as_str()?.to_owned();
            Some(CategoryItem {
                platform: "kick".into(),
                id,
                name,
                box_art_url: first_banner_url(&c["banner"]),
                viewers: c["viewers"].as_u64(),
            })
        })
        .collect();
    Ok(SearchResults { channels, categories })
}
