//! Android JNI bridge exposing `violetwire-core` to Kotlin (`com.violetwire.app.core.NativeCore`).

use jni::JNIEnv;
use jni::objects::{JClass, JString};
use jni::sys::{jboolean, jlong, jstring};
use serde::Serialize;

use crate::{auth, channel_points, chat, emotes, helix, http_agent, kick, relay, twitch_playback, twitch_public};

fn get_str(env: &mut JNIEnv, s: JString) -> String {
    env.get_string(&s).map(|v| v.into()).unwrap_or_default()
}

fn json_ok<T: Serialize>(env: &mut JNIEnv, value: &T) -> jstring {
    let payload = serde_json::json!({ "ok": value }).to_string();
    env.new_string(payload)
        .map(|s| s.into_raw())
        .unwrap_or(std::ptr::null_mut())
}

fn json_err(env: &mut JNIEnv, err: impl std::fmt::Display) -> jstring {
    let payload = serde_json::json!({ "error": err.to_string() }).to_string();
    env.new_string(payload)
        .map(|s| s.into_raw())
        .unwrap_or(std::ptr::null_mut())
}

fn respond<T: Serialize>(env: &mut JNIEnv, result: anyhow::Result<T>) -> jstring {
    match result {
        Ok(val) => json_ok(env, &val),
        Err(err) => json_err(env, err),
    }
}

// ----- Twitch OAuth Device Code --------------------------------------------

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_violetwire_app_core_NativeCore_startDeviceFlow(
    mut env: JNIEnv,
    _class: JClass,
) -> jstring {
    let agent = http_agent();
    respond(&mut env, auth::start_device_flow(&agent))
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_violetwire_app_core_NativeCore_pollDeviceFlow(
    mut env: JNIEnv,
    _class: JClass,
    device_code: JString,
) -> jstring {
    let code = get_str(&mut env, device_code);
    let agent = http_agent();
    respond(&mut env, auth::poll_device_flow(&agent, &code))
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_violetwire_app_core_NativeCore_validateToken(
    mut env: JNIEnv,
    _class: JClass,
    access_token: JString,
) -> jstring {
    let token = get_str(&mut env, access_token);
    let agent = http_agent();
    respond(&mut env, auth::validate(&agent, &token))
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_violetwire_app_core_NativeCore_refreshToken(
    mut env: JNIEnv,
    _class: JClass,
    refresh_token: JString,
) -> jstring {
    let token = get_str(&mut env, refresh_token);
    let agent = http_agent();
    respond(&mut env, auth::refresh(&agent, &token))
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_violetwire_app_core_NativeCore_revokeToken(
    mut env: JNIEnv,
    _class: JClass,
    access_token: JString,
) {
    let token = get_str(&mut env, access_token);
    let agent = http_agent();
    auth::revoke(&agent, &token);
}

// ----- Twitch Helix & Kick Browse/Search -----------------------------------

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_violetwire_app_core_NativeCore_followedLive(
    mut env: JNIEnv,
    _class: JClass,
    access_token: JString,
    user_id: JString,
) -> jstring {
    let token = get_str(&mut env, access_token);
    let uid = get_str(&mut env, user_id);
    let agent = http_agent();
    respond(&mut env, helix::followed_live(&agent, &token, &uid))
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_violetwire_app_core_NativeCore_topCategories(
    mut env: JNIEnv,
    _class: JClass,
    platform: JString,
    access_token: JString,
    cursor: JString,
) -> jstring {
    let plat = get_str(&mut env, platform);
    let token = get_str(&mut env, access_token);
    let cur = get_str(&mut env, cursor);
    let result = if plat.eq_ignore_ascii_case("kick") {
        let page = cur.parse::<u32>().unwrap_or(1);
        kick::top_categories(&kick::agent(), page)
    } else if token.is_empty() {
        twitch_public::top_categories(&http_agent(), (!cur.is_empty()).then_some(cur.as_str()))
    } else {
        helix::top_categories(&http_agent(), &token, (!cur.is_empty()).then_some(cur.as_str()))
    };
    respond(&mut env, result)
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_violetwire_app_core_NativeCore_categoryStreams(
    mut env: JNIEnv,
    _class: JClass,
    platform: JString,
    access_token: JString,
    category_id: JString,
    cursor: JString,
) -> jstring {
    let plat = get_str(&mut env, platform);
    let token = get_str(&mut env, access_token);
    let cat = get_str(&mut env, category_id);
    let cur = get_str(&mut env, cursor);
    let result = if plat.eq_ignore_ascii_case("kick") {
        kick::category_streams(&cat, (!cur.is_empty()).then_some(cur.as_str()))
    } else if token.is_empty() || cat.starts_with("name:") {
        twitch_public::category_streams(
            &http_agent(),
            &cat,
            (!cur.is_empty()).then_some(cur.as_str()),
        )
    } else {
        helix::category_streams(
            &http_agent(),
            &token,
            &cat,
            (!cur.is_empty()).then_some(cur.as_str()),
        )
    };
    respond(&mut env, result)
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_violetwire_app_core_NativeCore_search(
    mut env: JNIEnv,
    _class: JClass,
    platform: JString,
    access_token: JString,
    query: JString,
) -> jstring {
    let plat = get_str(&mut env, platform);
    let token = get_str(&mut env, access_token);
    let q = get_str(&mut env, query);
    let result = if plat.eq_ignore_ascii_case("kick") {
        kick::search(&kick::agent(), &q)
    } else if token.is_empty() {
        twitch_public::search(&http_agent(), &q)
    } else {
        helix::search(&http_agent(), &token, &q)
    };
    respond(&mut env, result)
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_violetwire_app_core_NativeCore_sendChatMessage(
    mut env: JNIEnv,
    _class: JClass,
    access_token: JString,
    broadcaster_id: JString,
    sender_id: JString,
    message: JString,
    reply_id: JString,
) -> jstring {
    let token = get_str(&mut env, access_token);
    let bid = get_str(&mut env, broadcaster_id);
    let sid = get_str(&mut env, sender_id);
    let msg = get_str(&mut env, message);
    let rid = get_str(&mut env, reply_id);
    let res = helix::send_chat_message(
        &http_agent(),
        &token,
        &bid,
        &sid,
        &msg,
        (!rid.is_empty()).then_some(rid.as_str()),
    )
    .map(|()| true);
    respond(&mut env, res)
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_violetwire_app_core_NativeCore_lookupTwitchUserId(
    mut env: JNIEnv,
    _class: JClass,
    access_token: JString,
    login: JString,
) -> jstring {
    let token = get_str(&mut env, access_token);
    let login = get_str(&mut env, login);
    respond(&mut env, helix::lookup_user_id(&http_agent(), &token, &login))
}

// ----- Playback Resolution & Loopback Ad-Filtering Relay -------------------

#[derive(Serialize)]
struct ResolvedPlayback {
    qualities: Vec<String>,
    selected_quality: String,
    relay_session_id: u64,
    relay_url: String,
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_violetwire_app_core_NativeCore_openStream(
    mut env: JNIEnv,
    _class: JClass,
    platform: JString,
    channel: JString,
    quality: JString,
    low_latency: jboolean,
) -> jstring {
    let plat = get_str(&mut env, platform);
    let ch = get_str(&mut env, channel);
    let q = get_str(&mut env, quality);
    let ll = low_latency != 0;

    let result = (|| -> anyhow::Result<ResolvedPlayback> {
        let variants = if plat.eq_ignore_ascii_case("kick") {
            kick::resolve_stream(&kick::agent(), &ch)?
        } else {
            twitch_playback::resolve(&twitch_playback::agent(), &ch)?
        };
        let chosen = twitch_playback::choose(&variants, &q)
            .ok_or_else(|| anyhow::anyhow!("No playable stream quality found."))?;
        let handle = relay::register(&chosen.url, ll)?;
        Ok(ResolvedPlayback {
            qualities: variants.iter().map(|v| v.name.clone()).collect(),
            selected_quality: chosen.name.clone(),
            relay_session_id: handle.session_id,
            relay_url: handle.url,
        })
    })();
    respond(&mut env, result)
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_violetwire_app_core_NativeCore_stopRelay(
    _env: JNIEnv,
    _class: JClass,
    session_id: jlong,
) {
    if session_id > 0 {
        relay::stop(session_id as u64);
    }
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_violetwire_app_core_NativeCore_relayStatus(
    mut env: JNIEnv,
    _class: JClass,
    session_id: jlong,
) -> jstring {
    let status = relay::status(session_id.max(0) as u64);
    json_ok(&mut env, &status)
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_violetwire_app_core_NativeCore_channelViewers(
    mut env: JNIEnv,
    _class: JClass,
    platform: JString,
    channel: JString,
) -> jstring {
    let plat = get_str(&mut env, platform);
    let ch = get_str(&mut env, channel);
    let result = if plat.eq_ignore_ascii_case("kick") {
        kick::channel(&kick::agent(), &ch).map(|info| info.live.then_some(info.viewer_count))
    } else {
        twitch_public::channel_viewers(&http_agent(), &ch)
    };
    respond(&mut env, result)
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_violetwire_app_core_NativeCore_channelMeta(
    mut env: JNIEnv,
    _class: JClass,
    platform: JString,
    channel: JString,
) -> jstring {
    let plat = get_str(&mut env, platform);
    let ch = get_str(&mut env, channel);
    let result = if plat.eq_ignore_ascii_case("kick") {
        kick::channel(&kick::agent(), &ch).map(|info| twitch_public::ChannelLiveMeta {
            live: info.live,
            title: info.title,
            game_name: info.game_name,
            viewer_count: info.live.then_some(info.viewer_count),
            started_at: info.started_at,
        })
    } else {
        twitch_public::channel_meta(&http_agent(), &ch)
    };
    respond(&mut env, result)
}

// ----- Live Chat & Third-Party Emotes --------------------------------------

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_violetwire_app_core_NativeCore_startChat(
    mut env: JNIEnv,
    _class: JClass,
    platform: JString,
    channel: JString,
) -> jlong {
    let plat = get_str(&mut env, platform);
    let ch = get_str(&mut env, channel);
    chat::start(&plat, &ch) as jlong
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_violetwire_app_core_NativeCore_pollChat(
    mut env: JNIEnv,
    _class: JClass,
    session_id: jlong,
) -> jstring {
    let events = chat::poll(session_id.max(0) as u64);
    json_ok(&mut env, &events)
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_violetwire_app_core_NativeCore_stopChat(
    _env: JNIEnv,
    _class: JClass,
    session_id: jlong,
) {
    if session_id > 0 {
        chat::stop(session_id as u64);
    }
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_violetwire_app_core_NativeCore_loadChatAssets(
    mut env: JNIEnv,
    _class: JClass,
    platform: JString,
    room_id: JString,
    channel: JString,
    access_token: JString,
    user_id: JString,
    third_party: jboolean,
) -> jstring {
    let plat = get_str(&mut env, platform);
    let room = get_str(&mut env, room_id);
    let slug = get_str(&mut env, channel);
    let token = get_str(&mut env, access_token);
    let uid = get_str(&mut env, user_id);
    let tp = third_party != 0;
    let agent = http_agent();
    let assets = if plat.eq_ignore_ascii_case("kick") {
        emotes::load_kick_assets(&agent, &slug, (!room.is_empty()).then_some(room.as_str()), tp)
    } else {
        emotes::load_twitch_assets(
            &agent,
            (!room.is_empty()).then_some(room.as_str()),
            (!token.is_empty()).then_some(token.as_str()),
            (!uid.is_empty()).then_some(uid.as_str()),
            tp,
        )
    };
    json_ok(&mut env, &assets)
}

// ----- Twitch channel points -----------------------------------------------

/// `ok` is null when Twitch no longer accepts the website session.
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_violetwire_app_core_NativeCore_refreshPoints(
    mut env: JNIEnv,
    _class: JClass,
    website_token: JString,
    channel: JString,
    viewer: jlong,
    report: jboolean,
    claim: jboolean,
    refused_claim: JString,
) -> jstring {
    let token = get_str(&mut env, website_token);
    let login = get_str(&mut env, channel);
    let refused = get_str(&mut env, refused_claim);
    let round = channel_points::Round {
        viewer: u64::try_from(viewer).ok().filter(|id| *id > 0),
        report: report != 0,
        claim: claim != 0,
        refused_claim: (!refused.is_empty()).then_some(refused),
    };
    match channel_points::refresh(&http_agent(), &token, &login, round) {
        Err(error) if error.is::<channel_points::Unauthorized>() => json_ok(&mut env, &serde_json::Value::Null),
        result => respond(&mut env, result),
    }
}

/// `ok` holds `status` (`redeemed`, `refused` or `unknown`) and `message`.
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_violetwire_app_core_NativeCore_redeemReward(
    mut env: JNIEnv,
    _class: JClass,
    website_token: JString,
    channel: JString,
    reward: JString,
    text: JString,
    transaction: JString,
) -> jstring {
    use channel_points::RedeemError;
    let token = get_str(&mut env, website_token);
    let login = get_str(&mut env, channel);
    let reward = get_str(&mut env, reward);
    let text = get_str(&mut env, text);
    let transaction = get_str(&mut env, transaction);
    let Ok(reward) = serde_json::from_str::<channel_points::Reward>(&reward) else {
        return json_err(&mut env, "Invalid reward.");
    };
    let (status, message) =
        match channel_points::redeem(&http_agent(), &token, &login, &reward, &text, &transaction) {
            Ok(()) => ("redeemed", String::new()),
            Err(RedeemError::Refused(error)) => ("refused", error.to_string()),
            Err(RedeemError::Unknown) => ("unknown", String::new()),
        };
    json_ok(&mut env, &serde_json::json!({ "status": status, "message": message }))
}
