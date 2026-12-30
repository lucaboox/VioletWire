//! Shared platform-independent core for VioletWire (Android & future targets).
//!
//! Provides Twitch OAuth Device Code auth, Twitch Helix & Kick public APIs,
//! native HLS stream resolution, a secret-protected loopback HLS ad-filtering
//! relay, live Twitch IRC / Kick Pusher chat, and 7TV/BTTV/FFZ emote loading.

pub mod auth;
pub mod channel_points;
pub mod chat;
pub mod emotes;
pub mod helix;
pub mod kick;
mod kick_public;
pub mod relay;
pub mod twitch_playback;
pub mod twitch_public;

#[cfg(target_os = "android")]
mod jni_bridge;

use std::time::Duration;

/// Shared HTTP agent with pure-Rust TLS (rustls + webpki-roots).
pub fn http_agent() -> ureq::Agent {
    ureq::Agent::config_builder()
        .timeout_global(Some(Duration::from_secs(12)))
        .max_idle_age(Duration::from_secs(90))
        .http_status_as_error(false)
        .user_agent(concat!("VioletWire/", env!("CARGO_PKG_VERSION")))
        .build()
        .into()
}

pub fn is_login(value: &str) -> bool {
    (1..=25).contains(&value.len())
        && value
            .bytes()
            .all(|b| b.is_ascii_alphanumeric() || b == b'_')
}

pub fn is_kick_slug(value: &str) -> bool {
    (1..=40).contains(&value.len())
        && value
            .bytes()
            .all(|b| b.is_ascii_alphanumeric() || b == b'_' || b == b'-')
}

pub fn short_message(text: &str) -> String {
    text.chars()
        .filter(|c| !c.is_control())
        .take(240)
        .collect::<String>()
        .trim()
        .to_owned()
}

/// Parses an RFC 3339 timestamp (`2026-11-12T10:00:00Z` or `.123Z`) to Unix seconds.
pub fn unix_from_rfc3339(text: &str) -> Option<i64> {
    let b = text.as_bytes();
    if b.len() < 19 || b[4] != b'-' || b[7] != b'-' || (b[10] != b'T' && b[10] != b't') {
        return None;
    }
    let num = |range: std::ops::Range<usize>| text.get(range)?.parse::<i64>().ok();
    let (year, month, day) = (num(0..4)?, num(5..7)?, num(8..10)?);
    let (hour, min, sec) = (num(11..13)?, num(14..16)?, num(17..19)?);
    if !(1..=12).contains(&month)
        || !(1..=31).contains(&day)
        || !(0..=23).contains(&hour)
        || !(0..=59).contains(&min)
        || !(0..=60).contains(&sec)
    {
        return None;
    }
    // Howard Hinnant's civil-from-days inverse.
    let y = year - i64::from(month <= 2);
    let era = y.div_euclid(400);
    let yoe = y - era * 400;
    let doy = (153 * (month + if month > 2 { -3 } else { 9 }) + 2) / 5 + day - 1;
    let doe = yoe * 365 + yoe / 4 - yoe / 100 + doy;
    let days = era * 146_097 + doe - 719_468;
    Some(days * 86_400 + hour * 3_600 + min * 60 + sec)
}
