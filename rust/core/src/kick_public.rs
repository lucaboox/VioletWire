//! Anonymous Kick reads shared by the desktop client and Android core.
//! No account headers, cookies or browser startup. Each URL has its own
//! lock, so opening a stream can share one lookup with chat and the header
//! without waiting for unrelated browse or search requests.

use anyhow::{Context as _, Result, bail, ensure};
use serde_json::{Value, json};
use std::collections::{HashSet, VecDeque};
use std::sync::{Arc, LazyLock, Mutex, PoisonError};
use std::time::{Duration, Instant};

static CLIENT: LazyLock<ureq::Agent> = LazyLock::new(|| {
    ureq::Agent::config_builder()
        .http_status_as_error(false)
        .max_redirects(0)
        .timeout_global(Some(Duration::from_secs(6)))
        .user_agent(concat!("VioletWire/", env!("CARGO_PKG_VERSION")))
        .build()
        .into()
});

type Entry = Arc<Mutex<Option<(Instant, Arc<Value>)>>>;
type Cache = VecDeque<(String, Entry)>;
static CACHE: Mutex<Cache> = Mutex::new(VecDeque::new());

fn cached(
    url: &str,
    lifetime: Duration,
    load: impl FnOnce() -> Result<Value>,
) -> Result<Arc<Value>> {
    let entry = {
        let mut cache = CACHE.lock().unwrap_or_else(PoisonError::into_inner);
        if let Some((_, entry)) = cache.iter().find(|(key, _)| key == url) {
            entry.clone()
        } else {
            let entry = Entry::default();
            if cache.len() >= 24 {
                cache.pop_front();
            }
            cache.push_back((url.to_owned(), entry.clone()));
            entry
        }
    };
    let mut slot = entry.lock().unwrap_or_else(PoisonError::into_inner);
    if let Some((when, value)) = &*slot
        && when.elapsed() < lifetime
    {
        return Ok(value.clone());
    }
    let value = Arc::new(load()?);
    *slot = Some((Instant::now(), value.clone()));
    Ok(value)
}

fn get(url: &str) -> Result<Value> {
    ensure!(
        url.starts_with("https://kick.com/api/")
            || url.starts_with("https://web.kick.com/api/")
            || url.starts_with("https://kick.com/emotes/"),
        "Invalid Kick address."
    );
    let mut response = CLIENT
        .get(url)
        .header("Accept", "application/json")
        .header("Referer", "https://kick.com/")
        .call()
        .context("Could not reach Kick.")?;
    match response.status().as_u16() {
        200 => (),
        403 => bail!("Kick refused this request. Try again shortly."),
        429 => bail!("Kick is rate limiting requests. Please wait a moment."),
        status => bail!("Kick answered {status}."),
    }
    response
        .body_mut()
        .with_config()
        .limit(2 * 1024 * 1024)
        .read_json()
        .context("Kick returned an unexpected response.")
}

pub fn public(url: &str) -> Result<Arc<Value>> {
    let lifetime = if url.starts_with("https://kick.com/api/v2/channels/") {
        if url.ends_with("/messages") { 1 } else { 5 }
    } else {
        20
    };
    cached(url, Duration::from_secs(lifetime), || get(url))
}

/// Asks for a recording's playlist the way Kick's own site does. `id` must be a video UUID.
pub fn vod_playback(id: &str) -> Result<Value> {
    let mut response = CLIENT
        .post(format!("https://web.kick.com/api/v1/stream/{id}/playback"))
        .header("Accept", "application/json")
        .header("Referer", "https://kick.com/")
        .send_json(json!({
            "video_player": {"player": {}},
            "video_session": {},
            "user_session": {"non_personalised_ads": true},
        }))
        .context("Could not reach Kick.")?;
    match response.status().as_u16() {
        200 => (),
        401 | 403 => bail!("Kick refused this video. It may be for subscribers only."),
        404 | 410 => bail!("This video is no longer available."),
        429 => bail!("Kick is rate limiting requests. Please wait a moment."),
        status => bail!("Kick answered {status}."),
    }
    response
        .body_mut()
        .with_config()
        .limit(256 * 1024)
        .read_json()
        .context("Kick returned an unexpected response.")
}

fn encode(s: &str) -> String {
    s.bytes()
        .map(|b| {
            if b.is_ascii_alphanumeric() {
                (b as char).to_string()
            } else {
                format!("%{b:02X}")
            }
        })
        .collect()
}

pub fn streams(id: &str, after: Option<&str>) -> Result<Arc<Value>> {
    ensure!(
        id.len() <= 12
            && id.parse::<u64>().is_ok_and(|n| n > 0)
            && id.bytes().all(|b| b.is_ascii_digit()),
        "Invalid Kick category."
    );
    let mut url = format!(
        "https://web.kick.com/api/v1/livestreams?language=en&limit=24&sort=viewer_count_desc&category_id={id}"
    );
    if let Some(cursor) = after.filter(|v| !v.is_empty()) {
        ensure!(cursor.len() <= 256, "Invalid Kick cursor.");
        url.push_str("&after=");
        url.push_str(&encode(cursor));
    }
    let data = public(&url)?;
    ensure!(
        data["data"]["livestreams"].is_array(),
        "Kick did not return a channel list."
    );
    Ok(data)
}

// The live directory is also a useful list of currently active categories
// when the older category endpoint is unavailable. A sample of streams
// cannot establish total viewers, so omit that field and pagination.
fn from_live_directory(page: &Value) -> Result<Value> {
    let mut seen = HashSet::new();
    let categories: Vec<_> = page["data"]["livestreams"]
        .as_array()
        .into_iter()
        .flatten()
        .filter_map(|stream| {
            let category = &stream["category"];
            let id = category["id"].as_u64()?;
            let name = category["name"].as_str()?.trim();
            (id > 0 && !name.is_empty() && seen.insert(id))
                .then(|| json!({"id":id, "name":name, "banner":category["banner"]}))
        })
        .collect();
    ensure!(!categories.is_empty(), "Kick returned no categories.");
    Ok(json!({"data":categories}))
}

pub fn categories(page: u32) -> Result<Arc<Value>> {
    ensure!((1..=500).contains(&page), "Invalid Kick category page.");
    let url = format!("https://kick.com/api/v1/subcategories?limit=30&page={page}");
    cached(&url, Duration::from_secs(90), || {
        let directory = get(&url).and_then(|data| {
            ensure!(
                data["data"]
                    .as_array()
                    .is_some_and(|items| page > 1 || !items.is_empty()),
                "Kick returned no categories."
            );
            Ok(data)
        });
        if page == 1 && directory.is_err() {
            let live =
                get("https://web.kick.com/api/v1/livestreams?limit=96&sort=viewer_count_desc")?;
            return from_live_directory(&live);
        }
        directory
    })
}

pub fn is_image_url(url: &str) -> bool {
    url.len() <= 2048
        && !url.contains(['\\', '\r', '\n'])
        && url
            .strip_prefix("https://")
            .and_then(|rest| rest.split(['/', '?', '#']).next())
            .is_some_and(|host| {
                matches!(
                    host,
                    "files.kick.com"
                        | "stream.kick.com"
                        | "images.kick.com"
                        | "ext.cdn.kick.com"
                        | "web.kick.com"
                )
            })
}

pub fn image(value: &Value) -> Option<String> {
    std::iter::once(value)
        .chain(["src", "url", "responsive", "srcset"].map(|key| &value[key]))
        .filter_map(Value::as_str)
        .flat_map(str::split_whitespace)
        .map(|token| token.trim_end_matches(','))
        .find(|url| is_image_url(url))
        .map(str::to_owned)
}

pub fn thumbnail(value: &Value, channel_id: Option<u64>) -> Option<String> {
    image(value).or_else(|| {
        channel_id.filter(|id| *id > 0).map(|id| {
            format!("https://web.kick.com/api/v1/channels/{id}/thumbnail.jpeg?height=720")
        })
    })
}

pub fn media(url: &str) -> bool {
    url.strip_prefix("https://")
        .and_then(|s| s.split_once('/'))
        .is_some_and(|(host, _)| {
            host.ends_with(".live-video.net")
                && host
                    .bytes()
                    .all(|b| b.is_ascii_alphanumeric() || matches!(b, b'.' | b'-'))
        })
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn fallback_has_unique_real_categories_and_no_fake_totals() {
        let page = json!({"data":{"livestreams":[{"category":{"id":15,"name":"Chat"}},{"category":{"id":15,"name":"Chat"}},{"category":{}},{"category":{"id":7,"name":"Music"}}]}});
        let list = from_live_directory(&page).unwrap();
        assert_eq!(list["data"].as_array().unwrap().len(), 2);
        assert_eq!(list["data"][0]["id"], 15);
        assert!(list["data"][0]["viewers"].is_null());
        assert!(from_live_directory(&Value::Null).is_err());
    }

    #[test]
    fn preserves_image_transform_and_uses_channel_id_for_missing_thumbnails() {
        let url = "https://files.kick.com/cdn-cgi/image/width=300,quality=80/p.webp";
        assert_eq!(
            image(&json!({"srcset":format!("{url} 300w, https://files.kick.com/x 100w")}))
                .as_deref(),
            Some(url)
        );
        assert_eq!(
            thumbnail(&json!("https://web.kick.com.evil/x"), Some(2)).unwrap(),
            "https://web.kick.com/api/v1/channels/2/thumbnail.jpeg?height=720"
        );
        assert!(thumbnail(&Value::Null, Some(0)).is_none());
        assert!(media("https://test.live-video.net/path"));
        assert!(!media("https://test.live-video.net.example.org/path"));
        assert!(!media("https://test.live-video.net@bad.host/path"));
    }

    #[test]
    fn cache_reuses_reads_but_never_caches_failures() {
        let load = |url, value| cached(url, Duration::from_secs(60), || value);
        assert!(load("fixture-a", Err(anyhow::anyhow!("offline"))).is_err());
        assert_eq!(*load("fixture-a", Ok(json!(7))).unwrap(), 7);
        assert_eq!(*load("fixture-a", Ok(json!(2))).unwrap(), 7);
        assert_eq!(*load("fixture-b", Ok(json!(2))).unwrap(), 2);
    }

    #[test]
    #[ignore = "live Kick directory timings"]
    fn live_directory() {
        let start = Instant::now();
        let page = categories(1).unwrap();
        let id = page["data"][0]["id"].as_u64().unwrap().to_string();
        eprintln!(
            "categories={} elapsed={:?}",
            page["data"].as_array().unwrap().len(),
            start.elapsed()
        );
        let start = Instant::now();
        let live = streams(&id, None).unwrap();
        eprintln!(
            "channels={} elapsed={:?}",
            live["data"]["livestreams"].as_array().unwrap().len(),
            start.elapsed()
        );
        let start = Instant::now();
        assert!(Arc::ptr_eq(&page, &categories(1).unwrap()));
        assert!(Arc::ptr_eq(&live, &streams(&id, None).unwrap()));
        eprintln!("repeat={:?}", start.elapsed());
    }
}
