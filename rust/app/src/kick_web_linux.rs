//! The Kick account on Linux: not yet. On Windows (`kick_web.rs`) the viewer
//! signs in on Kick's own page in a WebView2 window, and account requests run
//! from a hidden kick.com page on that profile. The Linux equivalent
//! (WebKitGTK) is still to be written, so every entry point here says so and
//! nothing is ever signed in. Watching Kick and reading its chat need no
//! account and do not come through this module.

use anyhow::{Result, bail};
use gpui::{App, AsyncApp};
use serde_json::Value;

const UNAVAILABLE: &str = "Kick sign-in is not available on Linux yet.";

#[derive(Clone, Debug, PartialEq, serde::Serialize, serde::Deserialize)]
pub struct Account {
    pub username: String,
    pub avatar: Option<String>,
}

pub fn sign_in(_owner: Option<isize>, cx: &mut App, done: impl FnOnce(Result<Option<Account>>, &mut App) + 'static) {
    done(Err(anyhow::anyhow!(UNAVAILABLE)), cx);
}

pub fn open_page(_owner: Option<isize>, page: &str, cx: &mut App, closed: impl FnOnce(&mut App) + 'static) {
    // Without a signed-in page of its own, the channel opens in the browser.
    if page.bytes().all(|byte| byte.is_ascii_alphanumeric() || matches!(byte, b'_' | b'-' | b'/')) {
        cx.open_url(&format!("https://kick.com/{page}"));
    }
    closed(cx);
}

pub async fn request(_cx: &mut AsyncApp, _method: &str, _url: &str, _body: Option<&Value>) -> Result<(i64, Value)> {
    bail!(UNAVAILABLE)
}

pub async fn account(_cx: &mut AsyncApp) -> Result<Option<Account>> {
    bail!(UNAVAILABLE)
}

pub async fn sign_out(_cx: &mut AsyncApp) -> Result<()> {
    Ok(())
}
