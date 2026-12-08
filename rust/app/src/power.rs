//! Keeps the display on while a stream plays, as Chromium does for video.
//!
//! One request is shared by every playing player: it is made when the first
//! starts and released when the last stops.
//!
//! Windows: a power request (a handle, unlike `SetThreadExecutionState`,
//! which belongs to the calling thread).
//!
//! Linux: `systemd-inhibit` holds an idle inhibitor with the login manager,
//! which Plasma, GNOME and the others honour. It runs `cat` reading a pipe
//! from VioletWire, so the inhibitor goes when that pipe closes: on release,
//! and also if VioletWire exits or crashes.

use std::sync::Mutex;

/// How many guards are alive; the request follows zero and non-zero.
#[derive(Default)]
struct Users(usize);
impl Users {
    /// Whether this was the first user.
    fn enter(&mut self) -> bool {
        self.0 += 1;
        self.0 == 1
    }
    /// Whether this was the last user.
    fn leave(&mut self) -> bool {
        self.0 = self.0.saturating_sub(1);
        self.0 == 0
    }
}

struct State {
    users: Users,
    request: Option<system::Request>,
}
static STATE: Mutex<State> = Mutex::new(State { users: Users(0), request: None });

/// Held while a player has video running and not paused.
pub struct KeepAwake(());
impl KeepAwake {
    pub fn new() -> Self {
        let mut state = STATE.lock().unwrap_or_else(|poison| poison.into_inner());
        if state.users.enter() {
            // Failing to keep the screen on must never stop playback.
            state.request = system::Request::new();
        }
        Self(())
    }
}
impl Drop for KeepAwake {
    fn drop(&mut self) {
        let mut state = STATE.lock().unwrap_or_else(|poison| poison.into_inner());
        if state.users.leave() {
            state.request = None;
        }
    }
}

#[cfg(windows)]
mod system {
    use windows::Win32::Foundation::{CloseHandle, HANDLE};
    use windows::Win32::System::Power::{
        POWER_REQUEST_TYPE, PowerClearRequest, PowerCreateRequest, PowerRequestDisplayRequired,
        PowerRequestSystemRequired, PowerSetRequest,
    };
    use windows::Win32::System::Threading::{
        POWER_REQUEST_CONTEXT_SIMPLE_STRING, REASON_CONTEXT, REASON_CONTEXT_0,
    };
    use windows::core::PWSTR;

    /// `POWER_REQUEST_CONTEXT_VERSION` (in a feature this crate does not need).
    const CONTEXT_VERSION: u32 = 0;
    const REQUESTS: [POWER_REQUEST_TYPE; 2] = [PowerRequestDisplayRequired, PowerRequestSystemRequired];

    /// The request's handle as an integer, so it can live in a static.
    pub struct Request(isize);

    impl Request {
        pub fn new() -> Option<Self> {
            let mut reason: Vec<u16> = "VioletWire is playing a stream".encode_utf16().chain([0]).collect();
            let context = REASON_CONTEXT {
                Version: CONTEXT_VERSION,
                Flags: POWER_REQUEST_CONTEXT_SIMPLE_STRING,
                Reason: REASON_CONTEXT_0 { SimpleReasonString: PWSTR(reason.as_mut_ptr()) },
            };
            // SAFETY: `context` and the string it points at outlive the call;
            // the handle is closed on every path that does not return it.
            unsafe {
                let handle = PowerCreateRequest(&context).ok()?;
                for kind in REQUESTS {
                    if PowerSetRequest(handle, kind).is_err() {
                        let _ = CloseHandle(handle);
                        return None;
                    }
                }
                Some(Self(handle.0 as isize))
            }
        }
    }

    impl Drop for Request {
        fn drop(&mut self) {
            let handle = HANDLE(self.0 as *mut _);
            // SAFETY: the handle is owned and closed exactly once.
            unsafe {
                for kind in REQUESTS {
                    let _ = PowerClearRequest(handle, kind);
                }
                let _ = CloseHandle(handle);
            }
        }
    }
}

#[cfg(not(windows))]
mod system {
    use std::process::{Child, Command, Stdio};

    pub struct Request(Child);

    impl Request {
        pub fn new() -> Option<Self> {
            Command::new("systemd-inhibit")
                .args([
                    "--what=idle",
                    "--who=VioletWire",
                    "--why=Playing a stream",
                    "--mode=block",
                    "cat",
                ])
                // `cat` waits on this pipe, whose only writer is VioletWire.
                .stdin(Stdio::piped())
                .stdout(Stdio::null())
                .stderr(Stdio::null())
                .spawn()
                .ok()
                .map(Self)
        }
    }

    impl Drop for Request {
        fn drop(&mut self) {
            // Closing the pipe ends `cat`, and with it the inhibitor.
            drop(self.0.stdin.take());
            let _ = self.0.wait();
        }
    }
}

#[cfg(test)]
mod tests {
    use super::Users;

    #[test]
    fn the_request_follows_the_first_and_last_user() {
        let mut users = Users::default();
        assert!(users.enter());
        assert!(!users.enter());
        assert!(!users.leave());
        assert!(users.leave());
        assert!(users.enter());
    }
}
