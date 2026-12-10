//! Third-party emote (7TV, BetterTTV, FrankerFaceZ), Twitch emote, and badge loader.

use std::collections::HashMap;

use serde::{Deserialize, Serialize};
use serde_json::Value;

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct EmoteEntry {
    pub code: String,
    pub url: String,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct EmoteCategory {
    /// `"7TV"`, `"Twitch"`, `"BTTV"`, `"FFZ"`, or `"Kick"`.
    pub provider: String,
    /// `"Channel"` or `"Global"`.
    pub label: String,
    pub emotes: Vec<EmoteEntry>,
}

#[derive(Debug, Clone, Default, Serialize, Deserialize)]
pub struct ChatAssets {
    /// Emote code -> image URL (all providers merged for fast inline lookup).
    pub emotes: HashMap<String, String>,
    /// Badge key (`set/version`) -> image URL.
    pub badges: HashMap<String, String>,
    /// Categorized emotes for the emote picker (grouped by provider and Channel/Global).
    #[serde(default)]
    pub categories: Vec<EmoteCategory>,
}

fn fetch_json(agent: &ureq::Agent, url: &str) -> Option<Value> {
    let mut resp = agent.get(url).call().ok()?;
    if !resp.status().is_success() {
        return None;
    }
    resp.body_mut()
        .with_config()
        .limit(4 * 1024 * 1024)
        .read_json()
        .ok()
}

fn fetch_helix_json(agent: &ureq::Agent, token: &str, url: &str) -> Option<Value> {
    let mut resp = agent
        .get(url)
        .header("Client-ID", crate::auth::CLIENT_ID)
        .header("Authorization", format!("Bearer {token}"))
        .call()
        .ok()?;
    if !resp.status().is_success() {
        return None;
    }
    resp.body_mut()
        .with_config()
        .limit(4 * 1024 * 1024)
        .read_json()
        .ok()
}

fn push_category(
    assets: &mut ChatAssets,
    provider: &str,
    label: &str,
    mut list: Vec<EmoteEntry>,
) {
    if list.is_empty() {
        return;
    }
    list.sort_by_key(|a| a.code.to_ascii_lowercase());
    list.dedup_by(|a, b| a.code == b.code);
    for e in &list {
        assets.emotes.insert(e.code.clone(), e.url.clone());
    }
    assets.categories.push(EmoteCategory {
        provider: provider.to_owned(),
        label: label.to_owned(),
        emotes: list,
    });
}

pub fn load_twitch_assets(
    agent: &ureq::Agent,
    room_id: Option<&str>,
    token: Option<&str>,
    third_party: bool,
) -> ChatAssets {
    let mut assets = ChatAssets::default();

    // 1. Twitch badges + Twitch channel & global emotes (when signed in).
    if let Some(token) = token.filter(|t| !t.is_empty()) {
        load_twitch_badges(
            agent,
            token,
            "https://api.twitch.tv/helix/chat/badges/global",
            &mut assets.badges,
        );
        if let Some(room) = room_id.filter(|r| !r.is_empty()) {
            load_twitch_badges(
                agent,
                token,
                &format!("https://api.twitch.tv/helix/chat/badges?broadcaster_id={room}"),
                &mut assets.badges,
            );
            if let Some(val) = fetch_helix_json(
                agent,
                token,
                &format!("https://api.twitch.tv/helix/chat/emotes?broadcaster_id={room}"),
            ) {
                push_category(&mut assets, "Twitch", "Channel", parse_twitch_emotes(&val));
            }
        }
        if let Some(val) = fetch_helix_json(agent, token, "https://api.twitch.tv/helix/chat/emotes/global") {
            push_category(&mut assets, "Twitch", "Global", parse_twitch_emotes(&val));
        }
    }

    if !third_party {
        return assets;
    }

    // 2. BetterTTV channel & global emotes.
    if let Some(room) = room_id.filter(|r| !r.is_empty())
        && let Some(val) = fetch_json(agent, &format!("https://api.betterttv.net/3/cached/users/twitch/{room}"))
    {
        let mut list = parse_bttv_list(&val["channelEmotes"]);
        list.extend(parse_bttv_list(&val["sharedEmotes"]));
        push_category(&mut assets, "BTTV", "Channel", list);
    }
    if let Some(val) = fetch_json(agent, "https://api.betterttv.net/3/cached/emotes/global") {
        push_category(&mut assets, "BTTV", "Global", parse_bttv_list(&val));
    }

    // 3. FrankerFaceZ channel & global emotes.
    if let Some(room) = room_id.filter(|r| !r.is_empty())
        && let Some(val) = fetch_json(agent, &format!("https://api.frankerfacez.com/v1/room/id/{room}"))
    {
        push_category(&mut assets, "FFZ", "Channel", parse_ffz_sets(&val["sets"]));
    }
    if let Some(val) = fetch_json(agent, "https://api.frankerfacez.com/v1/set/global") {
        push_category(&mut assets, "FFZ", "Global", parse_ffz_sets(&val["sets"]));
    }

    // 4. 7TV channel & global emotes (inserted last so 7TV takes inline priority).
    if let Some(room) = room_id.filter(|r| !r.is_empty())
        && let Some(val) = fetch_json(agent, &format!("https://7tv.io/v3/users/twitch/{room}"))
    {
        push_category(&mut assets, "7TV", "Channel", parse_7tv_emotes(&val["emote_set"]["emotes"]));
    }
    if let Some(val) = fetch_json(agent, "https://7tv.io/v3/emote-sets/global") {
        push_category(&mut assets, "7TV", "Global", parse_7tv_emotes(&val["emotes"]));
    }

    assets
}

pub fn load_kick_assets(agent: &ureq::Agent, kick_user_id: Option<&str>, third_party: bool) -> ChatAssets {
    let mut assets = ChatAssets::default();
    if !third_party {
        return assets;
    }
    if let Some(uid) = kick_user_id.filter(|u| !u.is_empty())
        && let Some(val) = fetch_json(agent, &format!("https://7tv.io/v3/users/kick/{uid}"))
    {
        push_category(&mut assets, "7TV", "Channel", parse_7tv_emotes(&val["emote_set"]["emotes"]));
    }
    if let Some(val) = fetch_json(agent, "https://7tv.io/v3/emote-sets/global") {
        push_category(&mut assets, "7TV", "Global", parse_7tv_emotes(&val["emotes"]));
    }
    assets
}

fn load_twitch_badges(
    agent: &ureq::Agent,
    token: &str,
    url: &str,
    out: &mut HashMap<String, String>,
) {
    let Some(val) = fetch_helix_json(agent, token, url) else {
        return;
    };
    for set in val["data"].as_array().into_iter().flatten() {
        let Some(set_id) = set["set_id"].as_str() else {
            continue;
        };
        for ver in set["versions"].as_array().into_iter().flatten() {
            let Some(ver_id) = ver["id"].as_str() else {
                continue;
            };
            let url = ver["image_url_2x"]
                .as_str()
                .or_else(|| ver["image_url_1x"].as_str());
            if let Some(url) = url.filter(|u| u.starts_with("https://")) {
                out.insert(format!("{set_id}/{ver_id}"), url.to_owned());
            }
        }
    }
}

fn parse_twitch_emotes(val: &Value) -> Vec<EmoteEntry> {
    val["data"]
        .as_array()
        .into_iter()
        .flatten()
        .filter_map(|item| {
            let code = item["name"].as_str()?.to_owned();
            let id = item["id"].as_str()?;
            Some(EmoteEntry {
                code,
                url: format!("https://static-cdn.jtvnw.net/emoticons/v2/{id}/default/dark/2.0"),
            })
        })
        .collect()
}

fn parse_bttv_list(val: &Value) -> Vec<EmoteEntry> {
    val.as_array()
        .into_iter()
        .flatten()
        .filter_map(|item| {
            let code = item["code"].as_str()?.to_owned();
            let id = item["id"].as_str()?;
            Some(EmoteEntry {
                code,
                url: format!("https://cdn.betterttv.net/emote/{id}/2x"),
            })
        })
        .collect()
}

fn parse_ffz_sets(sets: &Value) -> Vec<EmoteEntry> {
    let mut out = Vec::new();
    for set in sets.as_object().into_iter().flatten().map(|(_, v)| v) {
        for emote in set["emoticons"].as_array().into_iter().flatten() {
            let Some(name) = emote["name"].as_str() else {
                continue;
            };
            let urls = &emote["urls"];
            let raw = urls["2"]
                .as_str()
                .or_else(|| urls["1"].as_str())
                .or_else(|| urls["4"].as_str());
            if let Some(u) = raw {
                let full = if u.starts_with("https://") {
                    u.to_owned()
                } else if u.starts_with("//") {
                    format!("https:{u}")
                } else {
                    continue;
                };
                out.push(EmoteEntry {
                    code: name.to_owned(),
                    url: full,
                });
            }
        }
    }
    out
}

fn parse_7tv_emotes(list: &Value) -> Vec<EmoteEntry> {
    let mut out = Vec::new();
    for emote in list.as_array().into_iter().flatten() {
        let Some(name) = emote["name"].as_str() else {
            continue;
        };
        let host = &emote["data"]["host"];
        let Some(base) = host["url"].as_str() else {
            continue;
        };
        let prefix = if base.starts_with("https://") {
            base.to_owned()
        } else if base.starts_with("//") {
            format!("https:{base}")
        } else {
            continue;
        };
        let files = host["files"].as_array();
        let chosen = files
            .into_iter()
            .flatten()
            .filter_map(|f| f["name"].as_str())
            .find(|n| *n == "2x.webp" || *n == "2x.avif" || *n == "2x.gif")
            .or_else(|| {
                files
                    .into_iter()
                    .flatten()
                    .filter_map(|f| f["name"].as_str())
                    .next()
            });
        if let Some(file) = chosen {
            out.push(EmoteEntry {
                code: name.to_owned(),
                url: format!("{prefix}/{file}"),
            });
        }
    }
    out
}
