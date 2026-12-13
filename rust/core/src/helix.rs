//! Twitch Helix API client (followed live channels, browse, search, send chat).

use std::collections::HashMap;

use anyhow::{Context as _, Result, bail};
use serde::{Deserialize, Serialize};
use serde::de::DeserializeOwned;

use crate::auth::CLIENT_ID;
use crate::short_message;

const HELIX: &str = "https://api.twitch.tv/helix";

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct ChannelItem {
    pub platform: String,
    pub id: String,
    pub login: String,
    pub display_name: String,
    pub profile_image_url: Option<String>,
    pub live: bool,
    pub title: String,
    pub game_name: String,
    pub viewer_count: u64,
    pub started_at: String,
    pub thumbnail_url: Option<String>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct CategoryItem {
    pub platform: String,
    pub id: String,
    pub name: String,
    pub box_art_url: Option<String>,
    pub viewers: Option<u64>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct CategoryPage {
    pub categories: Vec<CategoryItem>,
    pub cursor: Option<String>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct StreamPage {
    pub streams: Vec<ChannelItem>,
    pub cursor: Option<String>,
}

#[derive(Debug, Clone, Default, Serialize, Deserialize)]
pub struct SearchResults {
    pub channels: Vec<ChannelItem>,
    pub categories: Vec<CategoryItem>,
}

#[derive(Deserialize)]
struct Page<T> {
    data: Vec<T>,
    #[serde(default)]
    pagination: Pagination,
}

#[derive(Deserialize, Default)]
struct Pagination {
    cursor: Option<String>,
}

#[derive(Deserialize)]
struct StreamDto {
    user_id: String,
    user_login: String,
    user_name: String,
    #[serde(default)]
    game_name: String,
    #[serde(default)]
    title: String,
    #[serde(default)]
    viewer_count: u64,
    #[serde(default)]
    started_at: String,
    #[serde(default)]
    thumbnail_url: String,
}

#[derive(Deserialize)]
struct UserDto {
    id: String,
    #[serde(default)]
    profile_image_url: String,
}

#[derive(Deserialize)]
struct GameDto {
    id: String,
    name: String,
    #[serde(default)]
    box_art_url: String,
}

#[derive(Deserialize)]
struct SearchChannelDto {
    id: String,
    broadcaster_login: String,
    display_name: String,
    #[serde(default)]
    game_name: String,
    #[serde(default)]
    title: String,
    #[serde(default)]
    is_live: bool,
    #[serde(default)]
    thumbnail_url: String,
    #[serde(default)]
    started_at: String,
}

#[derive(Deserialize)]
struct ErrorDto {
    #[serde(default)]
    message: String,
}

fn get<T: DeserializeOwned>(
    agent: &ureq::Agent,
    token: &str,
    path: &str,
    query: &[(&str, &str)],
) -> Result<T> {
    let mut req = agent
        .get(&format!("{HELIX}{path}"))
        .header("Client-ID", CLIENT_ID)
        .header("Authorization", format!("Bearer {token}"));
    for (k, v) in query {
        req = req.query(k, v);
    }
    let mut response = req.call().context("Could not reach Twitch.")?;
    if response.status().as_u16() == 401 {
        bail!("UNAUTHORIZED");
    }
    if !response.status().is_success() {
        let msg = response
            .body_mut()
            .read_json::<ErrorDto>()
            .ok()
            .map(|e| short_message(&e.message))
            .filter(|m| !m.is_empty())
            .unwrap_or_else(|| format!("Twitch answered {}.", response.status().as_u16()));
        bail!(msg);
    }
    response
        .body_mut()
        .read_json()
        .context("Unexpected Twitch API reply.")
}

fn size_thumbnail(url: &str, width: u32, height: u32) -> Option<String> {
    if !url.starts_with("https://") {
        return None;
    }
    let sized = url
        .replace("{width}", &width.to_string())
        .replace("{height}", &height.to_string())
        .replace("-52x72.", &format!("-{width}x{height}."));
    Some(sized)
}

fn fetch_avatars(agent: &ureq::Agent, token: &str, ids: &[String]) -> HashMap<String, String> {
    let mut avatars = HashMap::new();
    for chunk in ids.chunks(100) {
        let query: Vec<(&str, &str)> = chunk.iter().map(|id| ("id", id.as_str())).collect();
        if let Ok(page) = get::<Page<UserDto>>(agent, token, "/users", &query) {
            for u in page.data {
                if u.profile_image_url.starts_with("https://") {
                    avatars.insert(u.id, u.profile_image_url);
                }
            }
        }
    }
    avatars
}

fn streams_to_items(
    agent: &ureq::Agent,
    token: &str,
    streams: Vec<StreamDto>,
) -> Vec<ChannelItem> {
    let ids: Vec<String> = streams.iter().map(|s| s.user_id.clone()).collect();
    let avatars = fetch_avatars(agent, token, &ids);
    streams
        .into_iter()
        .map(|s| ChannelItem {
            platform: "twitch".into(),
            profile_image_url: avatars.get(&s.user_id).cloned(),
            id: s.user_id,
            login: s.user_login,
            display_name: s.user_name,
            live: true,
            title: s.title,
            game_name: s.game_name,
            viewer_count: s.viewer_count,
            started_at: s.started_at,
            thumbnail_url: size_thumbnail(&s.thumbnail_url, 640, 360),
        })
        .collect()
}

pub fn followed_live(agent: &ureq::Agent, token: &str, user_id: &str) -> Result<Vec<ChannelItem>> {
    let page: Page<StreamDto> = get(
        agent,
        token,
        "/streams/followed",
        &[("user_id", user_id), ("first", "100")],
    )?;
    Ok(streams_to_items(agent, token, page.data))
}

pub fn top_categories(
    agent: &ureq::Agent,
    token: &str,
    cursor: Option<&str>,
) -> Result<CategoryPage> {
    let mut query = vec![("first", "30")];
    if let Some(after) = cursor.filter(|c| !c.is_empty()) {
        query.push(("after", after));
    }
    let page: Page<GameDto> = get(agent, token, "/games/top", &query)?;
    Ok(CategoryPage {
        categories: page
            .data
            .into_iter()
            .map(|g| CategoryItem {
                platform: "twitch".into(),
                id: g.id,
                name: g.name,
                box_art_url: size_thumbnail(&g.box_art_url, 285, 380),
                viewers: None,
            })
            .collect(),
        cursor: page.pagination.cursor,
    })
}

pub fn category_streams(
    agent: &ureq::Agent,
    token: &str,
    game_id: &str,
    cursor: Option<&str>,
) -> Result<StreamPage> {
    let mut query = vec![("game_id", game_id), ("first", "30")];
    if let Some(after) = cursor.filter(|c| !c.is_empty()) {
        query.push(("after", after));
    }
    let page: Page<StreamDto> = get(agent, token, "/streams", &query)?;
    Ok(StreamPage {
        streams: streams_to_items(agent, token, page.data),
        cursor: page.pagination.cursor,
    })
}

pub fn search(agent: &ureq::Agent, token: &str, query_text: &str) -> Result<SearchResults> {
    let q = query_text.trim();
    if q.is_empty() {
        return Ok(SearchResults::default());
    }
    let channels_page: Page<SearchChannelDto> =
        get(agent, token, "/search/channels", &[("query", q), ("first", "20")])?;
    let categories_page: Page<GameDto> =
        get(agent, token, "/search/categories", &[("query", q), ("first", "12")])?;
    let live_ids: Vec<String> = channels_page
        .data
        .iter()
        .filter(|c| c.is_live)
        .map(|c| c.id.clone())
        .collect();
    let mut live_map: HashMap<String, StreamDto> = HashMap::new();
    if !live_ids.is_empty() {
        let query: Vec<(&str, &str)> = live_ids.iter().map(|id| ("user_id", id.as_str())).collect();
        if let Ok(live_page) = get::<Page<StreamDto>>(agent, token, "/streams", &query) {
            for s in live_page.data {
                live_map.insert(s.user_id.clone(), s);
            }
        }
    }
    let mut channels: Vec<ChannelItem> = channels_page
        .data
        .into_iter()
        .map(|c| {
            let live_stream = live_map.remove(&c.id);
            ChannelItem {
                platform: "twitch".into(),
                id: c.id,
                login: c.broadcaster_login,
                display_name: c.display_name,
                profile_image_url: c.thumbnail_url.starts_with("https://").then_some(c.thumbnail_url),
                live: c.is_live || live_stream.is_some(),
                title: live_stream.as_ref().map(|s| s.title.clone()).unwrap_or(c.title),
                game_name: live_stream.as_ref().map(|s| s.game_name.clone()).unwrap_or(c.game_name),
                viewer_count: live_stream.as_ref().map_or(0, |s| s.viewer_count),
                started_at: live_stream
                    .as_ref()
                    .map(|s| s.started_at.clone())
                    .unwrap_or(c.started_at),
                thumbnail_url: live_stream
                    .as_ref()
                    .and_then(|s| size_thumbnail(&s.thumbnail_url, 640, 360)),
            }
        })
        .collect();
    channels.sort_by(|a, b| b.live.cmp(&a.live).then_with(|| b.viewer_count.cmp(&a.viewer_count)));
    let categories = categories_page
        .data
        .into_iter()
        .map(|g| CategoryItem {
            platform: "twitch".into(),
            id: g.id,
            name: g.name,
            box_art_url: size_thumbnail(&g.box_art_url, 285, 380),
            viewers: None,
        })
        .collect();
    Ok(SearchResults { channels, categories })
}

pub fn lookup_user_id(agent: &ureq::Agent, token: &str, login: &str) -> Result<Option<String>> {
    if !crate::is_login(login) {
        return Ok(None);
    }
    let page: Page<UserDto> = get(agent, token, "/users", &[("login", login)])?;
    Ok(page.data.into_iter().next().map(|u| u.id))
}

pub fn send_chat_message(
    agent: &ureq::Agent,
    token: &str,
    broadcaster_id: &str,
    sender_id: &str,
    message: &str,
    reply_parent_message_id: Option<&str>,
) -> Result<()> {
    let text = message.trim();
    if text.is_empty() || text.chars().count() > 500 {
        bail!("Message must be 1 to 500 characters.");
    }
    let mut body = serde_json::json!({
        "broadcaster_id": broadcaster_id,
        "sender_id": sender_id,
        "message": text,
    });
    if let Some(reply_id) = reply_parent_message_id.filter(|s| !s.is_empty()) {
        body["reply_parent_message_id"] = serde_json::Value::String(reply_id.to_owned());
    }
    let mut response = agent
        .post(&format!("{HELIX}/chat/messages"))
        .header("Client-ID", CLIENT_ID)
        .header("Authorization", format!("Bearer {token}"))
        .send_json(&body)
        .context("Could not send chat message.")?;
    if response.status().as_u16() == 401 {
        bail!("UNAUTHORIZED");
    }
    if !response.status().is_success() {
        let msg = response
            .body_mut()
            .read_json::<ErrorDto>()
            .ok()
            .map(|e| short_message(&e.message))
            .filter(|m| !m.is_empty())
            .unwrap_or_else(|| format!("Twitch refused the message ({}).", response.status().as_u16()));
        bail!(msg);
    }
    Ok(())
}
