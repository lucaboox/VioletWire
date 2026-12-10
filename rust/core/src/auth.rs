//! Official Twitch Device Code OAuth (no passwords, no browser cookies).

use std::fmt;
use std::time::{SystemTime, UNIX_EPOCH};

use anyhow::{Context as _, Result, bail};
use serde::{Deserialize, Serialize};

use crate::short_message;

pub const CLIENT_ID: &str = "muthgxeegar3t0hj2qwm0ozocqbt8o";

pub const SCOPES: &[&str] = &[
    "user:read:follows",
    "user:read:subscriptions",
    "clips:edit",
    "user:read:chat",
    "user:write:chat",
    "user:read:emotes",
    "user:manage:chat_color",
    "user:read:moderated_channels",
    "moderator:manage:banned_users",
    "moderator:manage:chat_messages",
    "moderator:manage:announcements",
    "moderator:manage:chat_settings",
    "moderator:manage:warnings",
    "moderator:manage:shield_mode",
];

#[derive(Clone, Serialize, Deserialize)]
pub struct Token {
    pub access_token: String,
    pub refresh_token: Option<String>,
    pub expires_at: u64,
    #[serde(default)]
    pub scopes: Vec<String>,
}

impl fmt::Debug for Token {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        f.debug_struct("Token")
            .field("expires_at", &self.expires_at)
            .field("scopes", &self.scopes.len())
            .finish_non_exhaustive()
    }
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct DeviceCode {
    pub device_code: String,
    pub user_code: String,
    pub verification_uri: String,
    pub expires_in: u64,
    pub interval: u64,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(tag = "status", rename_all = "snake_case")]
pub enum PollResult {
    Pending,
    SlowDown,
    Approved { token: Token, identity: Identity },
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct Identity {
    pub user_id: String,
    pub login: String,
}

#[derive(Deserialize)]
struct TokenResponse {
    access_token: String,
    refresh_token: Option<String>,
    expires_in: u64,
    #[serde(default)]
    scope: Vec<String>,
}

impl From<TokenResponse> for Token {
    fn from(value: TokenResponse) -> Self {
        Self {
            access_token: value.access_token,
            refresh_token: value.refresh_token,
            expires_at: now() + value.expires_in,
            scopes: value.scope,
        }
    }
}

#[derive(Deserialize)]
struct ErrorResponse {
    #[serde(default)]
    message: String,
}

#[derive(Deserialize)]
struct ValidateResponse {
    client_id: String,
    login: String,
    user_id: String,
}

pub fn now() -> u64 {
    SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .map(|elapsed| elapsed.as_secs())
        .unwrap_or_default()
}

pub fn start_device_flow(agent: &ureq::Agent) -> Result<DeviceCode> {
    let scopes = SCOPES.join(" ");
    let mut response = agent
        .post("https://id.twitch.tv/oauth2/device")
        .send_form([("client_id", CLIENT_ID), ("scopes", scopes.as_str())])
        .context("Could not reach Twitch.")?;
    if !response.status().is_success() {
        bail!(error_text(&mut response, "Twitch would not start sign-in."));
    }
    response
        .body_mut()
        .read_json()
        .context("Twitch sent an unexpected sign-in reply.")
}

pub fn poll_device_flow(agent: &ureq::Agent, device_code: &str) -> Result<PollResult> {
    let scopes = SCOPES.join(" ");
    let mut response = agent
        .post("https://id.twitch.tv/oauth2/token")
        .send_form([
            ("client_id", CLIENT_ID),
            ("scopes", scopes.as_str()),
            ("device_code", device_code),
            ("grant_type", "urn:ietf:params:oauth:grant-type:device_code"),
        ])
        .context("Could not reach Twitch.")?;
    if response.status().is_success() {
        let token: Token = response
            .body_mut()
            .read_json::<TokenResponse>()
            .context("Twitch sent an unexpected token.")?
            .into();
        let identity = validate(agent, &token.access_token)?
            .context("Twitch did not accept the new sign-in.")?;
        return Ok(PollResult::Approved { token, identity });
    }
    let message = error_text(&mut response, "Twitch sign-in failed.");
    let lower = message.to_ascii_lowercase();
    if lower.contains("authorization_pending") {
        Ok(PollResult::Pending)
    } else if lower.contains("slow_down") {
        Ok(PollResult::SlowDown)
    } else {
        bail!(message)
    }
}

pub fn refresh(agent: &ureq::Agent, refresh_token: &str) -> Result<Option<Token>> {
    let mut response = agent
        .post("https://id.twitch.tv/oauth2/token")
        .send_form([
            ("client_id", CLIENT_ID),
            ("grant_type", "refresh_token"),
            ("refresh_token", refresh_token),
        ])
        .context("Could not reach Twitch.")?;
    match response.status().as_u16() {
        200..=299 => Ok(Some(
            response
                .body_mut()
                .read_json::<TokenResponse>()
                .context("Twitch sent an unexpected token.")?
                .into(),
        )),
        400 | 401 => Ok(None),
        _ => bail!(error_text(&mut response, "Twitch could not renew the session.")),
    }
}

pub fn validate(agent: &ureq::Agent, access_token: &str) -> Result<Option<Identity>> {
    let mut response = agent
        .get("https://id.twitch.tv/oauth2/validate")
        .header("Authorization", format!("OAuth {access_token}"))
        .call()
        .context("Could not reach Twitch.")?;
    if response.status().as_u16() == 401 {
        return Ok(None);
    }
    if !response.status().is_success() {
        bail!(error_text(&mut response, "Twitch could not check the session."));
    }
    let reply: ValidateResponse = response
        .body_mut()
        .read_json()
        .context("Twitch sent an unexpected session check.")?;
    if reply.client_id != CLIENT_ID {
        return Ok(None);
    }
    Ok(Some(Identity {
        user_id: reply.user_id,
        login: reply.login,
    }))
}

pub fn revoke(agent: &ureq::Agent, access_token: &str) {
    let _ = agent
        .post("https://id.twitch.tv/oauth2/revoke")
        .send_form([("client_id", CLIENT_ID), ("token", access_token)]);
}

fn error_text(response: &mut ureq::http::Response<ureq::Body>, fallback: &str) -> String {
    response
        .body_mut()
        .read_json::<ErrorResponse>()
        .ok()
        .map(|error| short_message(&error.message))
        .filter(|message| !message.is_empty())
        .unwrap_or_else(|| fallback.to_string())
}
