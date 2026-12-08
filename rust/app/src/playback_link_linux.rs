//! Linking the twitch.tv playback session on Linux: not yet. On Windows
//! (`playback_link.rs`) the viewer signs in on twitch.tv in a WebView2 window.
//! The Linux equivalent (WebKitGTK) is still to be written; until then
//! streams play as a signed-out viewer would see them.

use anyhow::Result;
use gpui::App;

pub enum Outcome {
    // Built only by the Windows sign-in window.
    #[allow(dead_code)]
    Linked(Option<String>),
    #[allow(dead_code)]
    Cancelled,
}

pub fn open(_owner: Option<isize>, cx: &mut App, done: impl FnOnce(Result<Outcome>, &mut App) + 'static) {
    done(Err(anyhow::anyhow!("Linking twitch.tv playback is not available on Linux yet.")), cx);
}
