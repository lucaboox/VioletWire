//! Public (anonymous) Twitch GraphQL queries for Browse and Search when signed out.

use anyhow::{Context as _, Result, bail};
use serde::{Deserialize, Serialize};
use serde_json::Value;

use crate::helix::{CategoryItem, CategoryPage, ChannelItem, SearchResults, StreamPage};

#[derive(Debug, Clone, Default, Serialize, Deserialize)]
pub struct ChannelLiveMeta {
    pub live: bool,
    pub title: String,
    pub game_name: String,
    pub viewer_count: Option<u64>,
    pub started_at: String,
}

const WEB_CLIENT_ID: &str = "kimne78kx3ncx6brgo4mv6wki5h1ko";
const USER_AGENT: &str = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/142.0.0.0 Safari/537.36";

pub(crate) fn gql_post(agent: &ureq::Agent, body: &Value) -> Result<Value> {
    let mut resp = agent
        .post("https://gql.twitch.tv/gql")
        .header("Client-ID", WEB_CLIENT_ID)
        .header("User-Agent", USER_AGENT)
        .send_json(body)
        .context("Could not reach Twitch.")?;
    if !resp.status().is_success() {
        bail!("Twitch answered {}.", resp.status().as_u16());
    }
    resp.body_mut()
        .with_config()
        .limit(2 * 1024 * 1024)
        .read_json()
        .context("Unexpected Twitch GraphQL reply.")
}

pub(crate) fn size_art(url: Option<&str>, w: u32, h: u32) -> Option<String> {
    let u = url?;
    if !u.starts_with("https://") {
        return None;
    }
    Some(
        u.replace("{width}", &w.to_string())
            .replace("{height}", &h.to_string()),
    )
}

pub fn top_categories(agent: &ureq::Agent, cursor: Option<&str>) -> Result<CategoryPage> {
    let query = r#"
        query ($first: Int!, $after: Cursor) {
            games(first: $first, after: $after) {
                edges {
                    cursor
                    node {
                        id
                        name
                        displayName
                        viewersCount
                        avatarURL(width: 285, height: 380)
                    }
                }
                pageInfo { hasNextPage }
            }
        }
    "#;
    let mut vars = serde_json::json!({ "first": 30 });
    if let Some(after) = cursor.filter(|c| !c.is_empty()) {
        vars["after"] = Value::String(after.to_owned());
    }
    let reply = gql_post(agent, &serde_json::json!({ "query": query, "variables": vars }))?;
    let edges = reply["data"]["games"]["edges"]
        .as_array()
        .cloned()
        .unwrap_or_default();
    let mut last_cursor = None;
    let categories: Vec<CategoryItem> = edges
        .into_iter()
        .filter_map(|edge| {
            last_cursor = edge["cursor"].as_str().map(str::to_owned);
            let node = &edge["node"];
            let name = node["displayName"]
                .as_str()
                .or_else(|| node["name"].as_str())?
                .to_owned();
            // Store game name as id for anonymous GQL category_streams lookup (`name:<game>`).
            let raw_name = node["name"].as_str().unwrap_or(&name);
            Some(CategoryItem {
                platform: "twitch".into(),
                id: format!("name:{raw_name}"),
                name,
                box_art_url: size_art(node["avatarURL"].as_str(), 285, 380),
                viewers: node["viewersCount"].as_u64(),
            })
        })
        .collect();
    let has_next = reply["data"]["games"]["pageInfo"]["hasNextPage"]
        .as_bool()
        .unwrap_or(false);
    Ok(CategoryPage {
        categories,
        cursor: if has_next { last_cursor } else { None },
    })
}

pub fn category_streams(
    agent: &ureq::Agent,
    category_id: &str,
    cursor: Option<&str>,
) -> Result<StreamPage> {
    let game_name = category_id.strip_prefix("name:").unwrap_or(category_id);
    let query = r#"
        query ($name: String!, $first: Int!, $after: Cursor) {
            game(name: $name) {
                streams(first: $first, after: $after) {
                    edges {
                        cursor
                        node {
                            id
                            title
                            viewersCount
                            createdAt
                            previewImageURL(width: 640, height: 360)
                            broadcaster {
                                id
                                login
                                displayName
                                profileImageURL(width: 70)
                            }
                            game { name }
                        }
                    }
                    pageInfo { hasNextPage }
                }
            }
        }
    "#;
    let mut vars = serde_json::json!({ "name": game_name, "first": 30 });
    if let Some(after) = cursor.filter(|c| !c.is_empty()) {
        vars["after"] = Value::String(after.to_owned());
    }
    let reply = gql_post(agent, &serde_json::json!({ "query": query, "variables": vars }))?;
    let edges = reply["data"]["game"]["streams"]["edges"]
        .as_array()
        .cloned()
        .unwrap_or_default();
    let mut last_cursor = None;
    let streams: Vec<ChannelItem> = edges
        .into_iter()
        .filter_map(|edge| {
            last_cursor = edge["cursor"].as_str().map(str::to_owned);
            let node = &edge["node"];
            let b = &node["broadcaster"];
            let login = b["login"].as_str()?.to_owned();
            Some(ChannelItem {
                platform: "twitch".into(),
                id: b["id"].as_str().unwrap_or_default().to_owned(),
                display_name: b["displayName"].as_str().unwrap_or(&login).to_owned(),
                login,
                profile_image_url: b["profileImageURL"]
                    .as_str()
                    .filter(|u| u.starts_with("https://"))
                    .map(str::to_owned),
                live: true,
                title: node["title"].as_str().unwrap_or_default().to_owned(),
                game_name: node["game"]["name"]
                    .as_str()
                    .unwrap_or(game_name)
                    .to_owned(),
                viewer_count: node["viewersCount"].as_u64().unwrap_or(0),
                started_at: node["createdAt"].as_str().unwrap_or_default().to_owned(),
                thumbnail_url: size_art(node["previewImageURL"].as_str(), 640, 360),
            })
        })
        .collect();
    let has_next = reply["data"]["game"]["streams"]["pageInfo"]["hasNextPage"]
        .as_bool()
        .unwrap_or(false);
    Ok(StreamPage {
        streams,
        cursor: if has_next { last_cursor } else { None },
    })
}

pub fn search(agent: &ureq::Agent, query_text: &str) -> Result<SearchResults> {
    let q = query_text.trim();
    if q.is_empty() {
        return Ok(SearchResults::default());
    }
    let query = r#"
        query ($query: String!) {
            searchFor(userQuery: $query, platform: "web") {
                channels {
                    items {
                        id
                        login
                        displayName
                        profileImageURL(width: 70)
                        stream {
                            title
                            viewersCount
                            createdAt
                            previewImageURL(width: 640, height: 360)
                            game { name }
                        }
                    }
                }
                games {
                    items {
                        id
                        name
                        displayName
                        viewersCount
                        avatarURL(width: 285, height: 380)
                    }
                }
            }
        }
    "#;
    let reply = gql_post(
        agent,
        &serde_json::json!({ "query": query, "variables": { "query": q } }),
    )?;
    let root = &reply["data"]["searchFor"];
    let channels: Vec<ChannelItem> = root["channels"]["items"]
        .as_array()
        .into_iter()
        .flatten()
        .filter_map(|item| {
            let login = item["login"].as_str()?.to_owned();
            let stream = &item["stream"];
            let live = !stream.is_null();
            Some(ChannelItem {
                platform: "twitch".into(),
                id: item["id"].as_str().unwrap_or_default().to_owned(),
                display_name: item["displayName"].as_str().unwrap_or(&login).to_owned(),
                login,
                profile_image_url: item["profileImageURL"]
                    .as_str()
                    .filter(|u| u.starts_with("https://"))
                    .map(str::to_owned),
                live,
                title: stream["title"].as_str().unwrap_or_default().to_owned(),
                game_name: stream["game"]["name"].as_str().unwrap_or_default().to_owned(),
                viewer_count: stream["viewersCount"].as_u64().unwrap_or(0),
                started_at: stream["createdAt"].as_str().unwrap_or_default().to_owned(),
                thumbnail_url: size_art(stream["previewImageURL"].as_str(), 640, 360),
            })
        })
        .collect();
    let categories: Vec<CategoryItem> = root["games"]["items"]
        .as_array()
        .into_iter()
        .flatten()
        .filter_map(|g| {
            let name = g["displayName"]
                .as_str()
                .or_else(|| g["name"].as_str())?
                .to_owned();
            let raw_name = g["name"].as_str().unwrap_or(&name);
            Some(CategoryItem {
                platform: "twitch".into(),
                id: format!("name:{raw_name}"),
                name,
                box_art_url: size_art(g["avatarURL"].as_str(), 285, 380),
                viewers: g["viewersCount"].as_u64(),
            })
        })
        .collect();
    Ok(SearchResults { channels, categories })
}

/// Returns the live viewer count for a Twitch channel, or `None` if offline.
pub fn channel_viewers(agent: &ureq::Agent, login: &str) -> Result<Option<u64>> {
    Ok(channel_meta(agent, login)?.viewer_count)
}

/// Returns live stream metadata (title, game, viewers, start time) for a Twitch channel.
pub fn channel_meta(agent: &ureq::Agent, login: &str) -> Result<ChannelLiveMeta> {
    let login = login.trim().to_ascii_lowercase();
    if !crate::is_login(&login) {
        return Ok(ChannelLiveMeta::default());
    }
    let query = r#"
        query ($login: String!) {
            user(login: $login) {
                stream {
                    title
                    viewersCount
                    createdAt
                    game { name }
                }
            }
        }
    "#;
    let reply = gql_post(
        agent,
        &serde_json::json!({ "query": query, "variables": { "login": login } }),
    )?;
    let stream = &reply["data"]["user"]["stream"];
    if stream.is_null() {
        return Ok(ChannelLiveMeta::default());
    }
    Ok(ChannelLiveMeta {
        live: true,
        title: stream["title"].as_str().unwrap_or_default().to_owned(),
        game_name: stream["game"]["name"].as_str().unwrap_or_default().to_owned(),
        viewer_count: stream["viewersCount"].as_u64(),
        started_at: stream["createdAt"].as_str().unwrap_or_default().to_owned(),
    })
}
