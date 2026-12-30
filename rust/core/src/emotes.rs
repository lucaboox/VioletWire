//! Third-party emote (7TV, BetterTTV, FrankerFaceZ), Twitch emote, and badge loader.

use std::collections::{HashMap, HashSet};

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
    /// Section title (e.g. broadcaster name, `"Channel"`, `"Global"`).
    pub label: String,
    /// Optional broadcaster profile image URL for the side rail.
    #[serde(default)]
    pub avatar_url: Option<String>,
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

/// Every page of a Helix list; someone with many subscriptions has several
/// pages of emotes. `url` already has a query.
fn fetch_helix_pages(agent: &ureq::Agent, token: &str, url: &str) -> Vec<Value> {
    let mut items = Vec::new();
    let mut cursor = String::new();
    for _ in 0..20 {
        let page = if cursor.is_empty() { url.to_owned() } else { format!("{url}&after={cursor}") };
        let Some(mut value) = fetch_helix_json(agent, token, &page) else { break };
        if let Some(data) = value["data"].as_array_mut() {
            items.append(data);
        }
        match next_cursor(&value) {
            Some(next) if next != cursor => cursor = next,
            _ => break,
        }
    }
    items
}

/// The next page's cursor, escaped for a query.
fn next_cursor(value: &Value) -> Option<String> {
    let next = value["pagination"]["cursor"].as_str()?;
    (!next.is_empty() && next.len() <= 2048).then(|| crate::twitch_playback::percent_encode(next))
}

fn push_category(
    assets: &mut ChatAssets,
    provider: &str,
    label: &str,
    avatar_url: Option<String>,
    mut list: Vec<EmoteEntry>,
) {
    if list.is_empty() {
        return;
    }
    list.sort_by(|a, b| {
        a.code
            .to_ascii_lowercase()
            .cmp(&b.code.to_ascii_lowercase())
            .then_with(|| a.code.cmp(&b.code))
    });
    list.dedup_by(|a, b| a.code == b.code);
    // Later providers replace earlier ones, but within a provider the first
    // list wins: the channel's own emote over a global one of the same name.
    let taken: HashSet<&str> = assets
        .categories
        .iter()
        .filter(|category| category.provider == provider)
        .flat_map(|category| category.emotes.iter().map(|e| e.code.as_str()))
        .collect();
    for e in list.iter().filter(|e| !taken.contains(e.code.as_str())) {
        assets.emotes.insert(e.code.clone(), e.url.clone());
    }
    assets.categories.push(EmoteCategory {
        provider: provider.to_owned(),
        label: label.to_owned(),
        avatar_url,
        emotes: list,
    });
}

fn fetch_twitch_users(
    agent: &ureq::Agent,
    token: &str,
    ids: &[String],
) -> HashMap<String, (String, Option<String>)> {
    let mut map = HashMap::new();
    for chunk in ids.chunks(100) {
        let query = chunk
            .iter()
            .map(|id| format!("id={id}"))
            .collect::<Vec<_>>()
            .join("&");
        let url = format!("https://api.twitch.tv/helix/users?{query}");
        if let Some(val) = fetch_helix_json(agent, token, &url)
            && let Some(arr) = val["data"].as_array()
        {
            for u in arr {
                let Some(id) = u["id"].as_str() else { continue };
                let name = u["display_name"]
                    .as_str()
                    .or_else(|| u["login"].as_str())
                    .unwrap_or("Channel")
                    .to_owned();
                let avatar = u["profile_image_url"]
                    .as_str()
                    .filter(|s| s.starts_with("https://"))
                    .map(|s| s.replace("-300x300.", "-70x70."));
                map.insert(id.to_owned(), (name, avatar));
            }
        }
    }
    map
}

pub fn load_twitch_assets(
    agent: &ureq::Agent,
    room_id: Option<&str>,
    token: Option<&str>,
    user_id: Option<&str>,
    third_party: bool,
) -> ChatAssets {
    let mut assets = ChatAssets::default();
    let mut room_avatar: Option<String> = None;
    let mut room_name: Option<String> = None;

    // 1. Twitch badges + Twitch channel, user-subscribed, & global emotes (when signed in).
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
            let users = fetch_twitch_users(agent, token, &[room.to_owned()]);
            if let Some((name, avatar)) = users.get(room) {
                room_name = Some(name.clone());
                room_avatar = avatar.clone();
            }
        }

        // Prefer `/helix/chat/emotes/user` when we have user_id so all subscribed/unlocked
        // channel emote sets show up grouped by broadcaster (matching desktop).
        let mut loaded_user_sets = false;
        if let Some(uid) = user_id.filter(|u| !u.is_empty()) {
            let mut url = format!("https://api.twitch.tv/helix/chat/emotes/user?user_id={uid}");
            if let Some(room) = room_id.filter(|r| !r.is_empty()) {
                url.push_str(&format!("&broadcaster_id={room}"));
            }
            let items = fetch_helix_pages(agent, token, &url);
            if !items.is_empty() {
                let mut by_owner: HashMap<String, Vec<EmoteEntry>> = HashMap::new();
                for item in &items {
                    let Some(code) = item["name"].as_str() else { continue };
                    let Some(id) = item["id"].as_str() else { continue };
                    let owner = item["owner_id"].as_str().unwrap_or("").to_owned();
                    let owner_key = if owner == "0" || owner == "twitch" {
                        String::new()
                    } else {
                        owner
                    };
                    let url = format!("https://static-cdn.jtvnw.net/emoticons/v2/{id}/default/dark/2.0");
                    by_owner.entry(owner_key).or_default().push(EmoteEntry {
                        code: code.to_owned(),
                        url,
                    });
                }
                if !by_owner.is_empty() {
                    loaded_user_sets = true;
                    let owner_ids: Vec<String> = by_owner
                        .keys()
                        .filter(|k| !k.is_empty())
                        .cloned()
                        .collect();
                    let owner_meta = fetch_twitch_users(agent, token, &owner_ids);
                    let current_room = room_id.unwrap_or("");
                    let mut owners: Vec<String> = by_owner.keys().cloned().collect();
                    owners.sort_by_key(|o| {
                        (
                            o.is_empty(),
                            o.as_str() != current_room,
                            owner_meta
                                .get(o)
                                .map(|(n, _)| n.to_ascii_lowercase())
                                .unwrap_or_default(),
                        )
                    });
                    for owner in owners {
                        let list = by_owner.remove(&owner).unwrap_or_default();
                        if owner.is_empty() {
                            push_category(&mut assets, "Twitch", "Global", None, list);
                        } else {
                            let (label, avatar) = owner_meta
                                .get(&owner)
                                .cloned()
                                .unwrap_or_else(|| ("Channel".to_owned(), None));
                            push_category(&mut assets, "Twitch", &label, avatar, list);
                        }
                    }
                }
            }
        }

        if !loaded_user_sets {
            if let Some(room) = room_id.filter(|r| !r.is_empty())
                && let Some(val) = fetch_helix_json(
                    agent,
                    token,
                    &format!("https://api.twitch.tv/helix/chat/emotes?broadcaster_id={room}"),
                )
            {
                let label = room_name.as_deref().unwrap_or("Channel");
                push_category(&mut assets, "Twitch", label, room_avatar.clone(), parse_twitch_emotes(&val));
            }
            if let Some(val) = fetch_helix_json(agent, token, "https://api.twitch.tv/helix/chat/emotes/global") {
                push_category(&mut assets, "Twitch", "Global", None, parse_twitch_emotes(&val));
            }
        }
    }

    if !third_party {
        return assets;
    }

    let chan_label = room_name.as_deref().unwrap_or("Channel");

    // 2. BetterTTV channel & global emotes.
    if let Some(room) = room_id.filter(|r| !r.is_empty())
        && let Some(val) = fetch_json(agent, &format!("https://api.betterttv.net/3/cached/users/twitch/{room}"))
    {
        let mut list = parse_bttv_list(&val["channelEmotes"]);
        list.extend(parse_bttv_list(&val["sharedEmotes"]));
        push_category(&mut assets, "BTTV", chan_label, room_avatar.clone(), list);
    }
    if let Some(val) = fetch_json(agent, "https://api.betterttv.net/3/cached/emotes/global") {
        push_category(&mut assets, "BTTV", "Global", None, parse_bttv_list(&val));
    }

    // 3. FrankerFaceZ channel & global emotes.
    if let Some(room) = room_id.filter(|r| !r.is_empty())
        && let Some(val) = fetch_json(agent, &format!("https://api.frankerfacez.com/v1/room/id/{room}"))
    {
        push_category(&mut assets, "FFZ", chan_label, room_avatar.clone(), parse_ffz_sets(&val["sets"]));
    }
    if let Some(val) = fetch_json(agent, "https://api.frankerfacez.com/v1/set/global") {
        push_category(&mut assets, "FFZ", "Global", None, parse_ffz_sets(&val["sets"]));
    }

    // 4. 7TV channel & global emotes (inserted last so 7TV takes inline priority).
    if let Some(room) = room_id.filter(|r| !r.is_empty())
        && let Some(val) = fetch_json(agent, &format!("https://7tv.io/v3/users/twitch/{room}"))
    {
        push_category(&mut assets, "7TV", chan_label, room_avatar.clone(), parse_7tv_emotes(&val["emote_set"]["emotes"]));
    }
    if let Some(val) = fetch_json(agent, "https://7tv.io/v3/emote-sets/global") {
        push_category(&mut assets, "7TV", "Global", None, parse_7tv_emotes(&val["emotes"]));
    }

    assets
}

fn add_kick_emotes(assets: &mut ChatAssets, sets: &Value) {
    for set in sets.as_array().into_iter().flatten().take(32) {
        let label = crate::short_message(set["name"].as_str().unwrap_or("Kick"));
        let emotes = set["emotes"].as_array().into_iter().flatten().take(2000)
            .filter_map(|emote| {
                let id = emote["id"].as_u64()?;
                let name = emote["name"].as_str()?;
                if name.is_empty() || name.len() > 64 || name.chars().any(|c| c.is_control() || c.is_whitespace()) {
                    return None;
                }
                Some(EmoteEntry { code: name.to_owned(), url: format!("https://files.kick.com/emotes/{id}/fullsize") })
            }).collect();
        push_category(assets, "Kick", &label, crate::kick_public::image(&set["user"]["profile_pic"]), emotes);
    }
}

pub fn load_kick_assets(agent: &ureq::Agent, channel: &str, kick_user_id: Option<&str>, third_party: bool) -> ChatAssets {
    let mut assets = ChatAssets::default();
    if crate::is_kick_slug(channel)
        && let Ok(sets) = crate::kick_public::public(&format!("https://kick.com/emotes/{channel}"))
    {
        add_kick_emotes(&mut assets, &sets);
    }
    if !third_party {
        return assets;
    }
    if let Some(uid) = kick_user_id.filter(|u| !u.is_empty())
        && let Some(val) = fetch_json(agent, &format!("https://7tv.io/v3/users/kick/{uid}"))
    {
        push_category(&mut assets, "7TV", "Channel", None, parse_7tv_emotes(&val["emote_set"]["emotes"]));
    }
    if let Some(val) = fetch_json(agent, "https://7tv.io/v3/emote-sets/global") {
        push_category(&mut assets, "7TV", "Global", None, parse_7tv_emotes(&val["emotes"]));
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
            let animated = &emote["animated"];
            let urls = &emote["urls"];
            let raw = animated["2"]
                .as_str()
                .or_else(|| animated["1"].as_str())
                .or_else(|| animated["4"].as_str())
                .or_else(|| urls["2"].as_str())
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
        let file_names: Vec<&str> = host["files"]
            .as_array()
            .into_iter()
            .flatten()
            .filter_map(|f| f["name"].as_str())
            .collect();
        let chosen = ["2x.webp", "1x.webp", "2x.gif", "1x.gif", "2x.png", "1x.png", "2x.avif", "1x.avif"]
            .into_iter()
            .find(|preferred| file_names.contains(preferred))
            .or_else(|| file_names.first().copied());
        if let Some(file) = chosen {
            out.push(EmoteEntry {
                code: name.to_owned(),
                url: format!("{prefix}/{file}"),
            });
        }
    }
    out
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn parse_ffz_sets_prefers_animated_urls() {
        let sets = serde_json::json!({
            "1": {
                "emoticons": [
                    {
                        "name": "catJAM",
                        "urls": {
                            "1": "//cdn.frankerfacez.com/emote/123/1",
                            "2": "//cdn.frankerfacez.com/emote/123/2"
                        },
                        "animated": {
                            "1": "//cdn.frankerfacez.com/emote/123/animated/1.webp",
                            "2": "//cdn.frankerfacez.com/emote/123/animated/2.webp"
                        }
                    },
                    {
                        "name": "StaticEmote",
                        "urls": {
                            "2": "https://cdn.frankerfacez.com/emote/456/2"
                        }
                    }
                ]
            }
        });
        let emotes = parse_ffz_sets(&sets);
        assert_eq!(emotes.len(), 2);
        assert_eq!(
            emotes[0].url,
            "https://cdn.frankerfacez.com/emote/123/animated/2.webp"
        );
        assert_eq!(
            emotes[1].url,
            "https://cdn.frankerfacez.com/emote/456/2"
        );
    }

    #[test]
    fn channel_emotes_win_over_globals_but_not_over_later_providers() {
        let entry = |url: &str| vec![EmoteEntry { code: "Wave".into(), url: url.into() }];
        let mut assets = ChatAssets::default();
        push_category(&mut assets, "BTTV", "Streamer", None, entry("bttv-channel"));
        push_category(&mut assets, "BTTV", "Global", None, entry("bttv-global"));
        assert_eq!(assets.emotes["Wave"], "bttv-channel");
        push_category(&mut assets, "7TV", "Streamer", None, entry("7tv-channel"));
        push_category(&mut assets, "7TV", "Global", None, entry("7tv-global"));
        assert_eq!(assets.emotes["Wave"], "7tv-channel");
    }

    #[test]
    fn page_cursors_are_escaped() {
        let page = |cursor: &str| serde_json::json!({"pagination": {"cursor": cursor}});
        assert_eq!(next_cursor(&page("ab+/=")).as_deref(), Some("ab%2B%2F%3D"));
        assert_eq!(next_cursor(&page("")), None);
        assert_eq!(next_cursor(&serde_json::json!({})), None);
    }
}
