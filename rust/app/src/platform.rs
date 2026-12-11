//! The few things Windows and Linux do differently that are too small for a
//! module of their own: where files live, how a helper process is started,
//! random bytes, and clock conversions.

use std::path::PathBuf;
use std::process::Command;

/// Keeps Windows Explorer's taskbar in sync with true fullscreen vs. maximized
/// state. While windowed/maximized we mark the HWND with `NonRudeHWND` so an
/// auto-hidden taskbar can still slide up; when entering true fullscreen we
/// remove `NonRudeHWND`, notify `ITaskbarList2::MarkFullscreenWindow`, and
/// raise the window z-order so the taskbar stays hidden behind the video.
#[cfg(windows)]
pub fn sync_fullscreen_window(hwnd: isize, fullscreen: bool) {
    use windows::Win32::Foundation::{HANDLE, HWND};
    use windows::Win32::System::Com::{CLSCTX_INPROC_SERVER, CoCreateInstance};
    use windows::Win32::UI::Shell::{ITaskbarList2, TaskbarList};
    use windows::Win32::UI::WindowsAndMessaging::{
        HWND_TOP, RemovePropW, SWP_FRAMECHANGED, SWP_NOMOVE, SWP_NOSIZE, SetPropW, SetWindowPos,
    };
    use windows::core::w;

    let hwnd = HWND(hwnd as _);
    // SAFETY: `hwnd` is this app's own top-level window handle; COM is already
    // initialized on GPUI's UI thread.
    unsafe {
        if fullscreen {
            let _ = RemovePropW(hwnd, w!("NonRudeHWND"));
        } else {
            let _ = SetPropW(hwnd, w!("NonRudeHWND"), Some(HANDLE(1 as _)));
        }
        if let Ok(taskbar) = CoCreateInstance::<_, ITaskbarList2>(&TaskbarList, None, CLSCTX_INPROC_SERVER) {
            let _ = taskbar.HrInit();
            let _ = taskbar.MarkFullscreenWindow(hwnd, fullscreen);
        }
        if fullscreen {
            let _ = SetWindowPos(
                hwnd,
                Some(HWND_TOP),
                0,
                0,
                0,
                0,
                SWP_NOMOVE | SWP_NOSIZE | SWP_FRAMECHANGED,
            );
        }
    }
}

/// Where preferences are kept: `%APPDATA%\VioletWireRust`, or
/// `$XDG_CONFIG_HOME/violetwire` (`~/.config/violetwire`).
pub fn config_dir() -> Option<PathBuf> {
    #[cfg(windows)]
    {
        std::env::var_os("APPDATA").map(|path| PathBuf::from(path).join("VioletWireRust"))
    }
    #[cfg(not(windows))]
    {
        xdg("XDG_CONFIG_HOME", ".config").map(|path| path.join("violetwire"))
    }
}

/// Where downloaded images and emote sets are cached:
/// `%LOCALAPPDATA%\VioletWireRust\cache`, or `$XDG_CACHE_HOME/violetwire`.
pub fn cache_dir() -> Option<PathBuf> {
    #[cfg(windows)]
    {
        std::env::var_os("LOCALAPPDATA").map(|path| PathBuf::from(path).join("VioletWireRust").join("cache"))
    }
    #[cfg(not(windows))]
    {
        xdg("XDG_CACHE_HOME", ".cache").map(|path| path.join("violetwire"))
    }
}

/// An XDG base directory: the variable when it holds an absolute path (the
/// specification says to ignore anything else), otherwise its default under
/// the home directory.
#[cfg(not(windows))]
fn xdg(variable: &str, fallback: &str) -> Option<PathBuf> {
    std::env::var_os(variable)
        .map(PathBuf::from)
        .filter(|path| path.is_absolute())
        .or_else(|| {
            std::env::var_os("HOME")
                .map(PathBuf::from)
                .filter(|path| path.is_absolute())
                .map(|home| home.join(fallback))
        })
}

/// Gives an AppImage what a package would install: an entry in the
/// application menu and the icon, both under the user's own data folder. The
/// desktop finds a window's icon through the entry named after its app ID,
/// so without this the taskbar shows a blank one. The entry points at
/// wherever the AppImage is now, and is rewritten if the file moves.
#[cfg(not(windows))]
pub fn register_appimage() {
    let (Some(image), Some(data)) = (crate::updates::appimage(), xdg("XDG_DATA_HOME", ".local/share")) else {
        return;
    };
    let Some(entry) = desktop_entry(&image) else { return };
    let write = |path: PathBuf, bytes: &[u8]| {
        if std::fs::read(&path).is_ok_and(|current| current == bytes) {
            return;
        }
        if let Some(folder) = path.parent() {
            let _ = std::fs::create_dir_all(folder);
        }
        let _ = std::fs::write(path, bytes);
    };
    write(
        data.join("icons/hicolor/256x256/apps/violetwire.png"),
        include_bytes!("../assets/violetwire-256.png"),
    );
    write(data.join("applications/violetwire.desktop"), entry.as_bytes());
}

/// The menu entry for an AppImage at `image`. `None` when the path cannot
/// be written in one: a desktop entry is UTF-8 text on single lines.
#[cfg(not(windows))]
fn desktop_entry(image: &std::path::Path) -> Option<String> {
    let path = image.to_str().filter(|path| !path.chars().any(char::is_control))?;
    // Exec is quoted, with the characters a quoted argument must escape and
    // the percent sign that would otherwise start a field code; string
    // values then escape their backslashes once more.
    let mut exec = String::from("\"");
    for character in path.chars() {
        match character {
            '"' | '`' | '$' | '\\' => exec.extend(['\\', character]),
            '%' => exec.push_str("%%"),
            _ => exec.push(character),
        }
    }
    exec.push('"');
    let escaped = |text: &str| text.replace('\\', "\\\\");
    let lines = [
        "[Desktop Entry]".to_owned(),
        "Type=Application".to_owned(),
        "Name=VioletWire".to_owned(),
        "GenericName=Twitch and Kick viewer".to_owned(),
        "Comment=Watch Twitch and Kick streams with chat".to_owned(),
        format!("TryExec={}", escaped(path)),
        format!("Exec={}", escaped(&exec)),
        "Icon=violetwire".to_owned(),
        "Terminal=false".to_owned(),
        "Categories=AudioVideo;Video;Player;Network;".to_owned(),
        "Keywords=twitch;kick;stream;chat;".to_owned(),
        "StartupNotify=true".to_owned(),
        "StartupWMClass=violetwire".to_owned(),
    ];
    Some(lines.join("\n") + "\n")
}

#[cfg(all(test, not(windows)))]
mod appimage_tests {
    #[test]
    fn desktop_entry_quotes_the_appimage_path() {
        let entry = super::desktop_entry(std::path::Path::new("/home/a b/Apps/Violet$Wire 100%.AppImage")).unwrap();
        assert!(entry.contains("\nTryExec=/home/a b/Apps/Violet$Wire 100%.AppImage\n"));
        assert!(entry.contains("\nExec=\"/home/a b/Apps/Violet\\\\$Wire 100%%.AppImage\"\n"));
        assert!(super::desktop_entry(std::path::Path::new("/tmp/a\nExec=evil")).is_none());
    }
}

/// Prepares a helper process (Streamlink, FFmpeg) to run unseen. Windows
/// would otherwise open a console window for each; Linux needs nothing.
pub trait Background {
    fn background(&mut self) -> &mut Self;
}
impl Background for Command {
    fn background(&mut self) -> &mut Self {
        #[cfg(windows)]
        {
            use std::os::windows::process::CommandExt as _;
            const CREATE_NO_WINDOW: u32 = 0x0800_0000;
            self.creation_flags(CREATE_NO_WINDOW);
        }
        self
    }
}

/// Random bytes from the operating system.
#[cfg_attr(not(windows), allow(dead_code))]
pub fn random_bytes<const N: usize>() -> anyhow::Result<[u8; N]> {
    let mut bytes = [0u8; N];
    #[cfg(windows)]
    {
        use windows::Win32::Security::Cryptography::{BCRYPT_USE_SYSTEM_PREFERRED_RNG, BCryptGenRandom};
        // SAFETY: fills a stack buffer of the stated length.
        unsafe { BCryptGenRandom(None, &mut bytes, BCRYPT_USE_SYSTEM_PREFERRED_RNG) }
            .ok()
            .map_err(|_| anyhow::anyhow!("The system has no random numbers to give."))?;
    }
    #[cfg(not(windows))]
    {
        use std::io::Read as _;
        std::fs::File::open("/dev/urandom")
            .and_then(|mut source| source.read_exact(&mut bytes))
            .map_err(|_| anyhow::anyhow!("The system has no random numbers to give."))?;
    }
    Ok(bytes)
}

/// A moment as calendar fields.
#[cfg_attr(not(windows), allow(dead_code))]
pub struct Moment {
    pub year: i32,
    pub month: u32,
    pub day: u32,
    pub hour: u32,
    pub minute: u32,
    pub second: u32,
}

/// Milliseconds since 1970 as UTC calendar fields.
#[cfg_attr(not(windows), allow(dead_code))]
pub fn utc(milliseconds: u64) -> Option<Moment> {
    moment(milliseconds, false)
}

/// Milliseconds since 1970 as calendar fields in the user's time zone.
pub fn local(milliseconds: u64) -> Option<Moment> {
    moment(milliseconds, true)
}

#[cfg(windows)]
fn moment(milliseconds: u64, local: bool) -> Option<Moment> {
    use windows::Win32::{
        Foundation::{FILETIME, SYSTEMTIME},
        System::Time::{FileTimeToSystemTime, SystemTimeToTzSpecificLocalTime},
    };
    let ticks = milliseconds.checked_mul(10_000)?.checked_add(116_444_736_000_000_000)?;
    let file = FILETIME { dwLowDateTime: ticks as u32, dwHighDateTime: (ticks >> 32) as u32 };
    let mut time = SYSTEMTIME::default();
    // SAFETY: every pointer refers to an initialized stack value.
    unsafe {
        FileTimeToSystemTime(&file, &mut time).ok()?;
        if local {
            let utc = time;
            SystemTimeToTzSpecificLocalTime(None, &utc, &mut time).ok()?;
        }
    }
    Some(Moment {
        year: i32::from(time.wYear),
        month: u32::from(time.wMonth),
        day: u32::from(time.wDay),
        hour: u32::from(time.wHour),
        minute: u32::from(time.wMinute),
        second: u32::from(time.wSecond),
    })
}

#[cfg(not(windows))]
fn moment(milliseconds: u64, local: bool) -> Option<Moment> {
    // Up to the end of the year 9999: past that the C library's answers stop
    // being calendar dates anyone can show.
    if milliseconds > 253_402_300_799_999 {
        return None;
    }
    let seconds = libc::time_t::try_from(milliseconds / 1000).ok()?;
    // SAFETY: `tm` is plain data, and both functions only write to the one
    // passed in (the `_r` forms keep no shared state).
    let time = unsafe {
        let mut time: libc::tm = std::mem::zeroed();
        let filled = if local {
            libc::localtime_r(&seconds, &mut time)
        } else {
            libc::gmtime_r(&seconds, &mut time)
        };
        if filled.is_null() {
            return None;
        }
        time
    };
    Some(Moment {
        year: time.tm_year.checked_add(1900)?,
        month: u32::try_from(time.tm_mon).ok()? + 1,
        day: u32::try_from(time.tm_mday).ok()?,
        hour: u32::try_from(time.tm_hour).ok()?,
        minute: u32::try_from(time.tm_min).ok()?,
        second: u32::try_from(time.tm_sec).ok()?,
    })
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn converts_milliseconds_to_utc_fields() {
        // 2026-12-07T08:09:10Z
        let moment = utc(1_796_630_950_000).unwrap();
        assert_eq!(
            (moment.year, moment.month, moment.day, moment.hour, moment.minute, moment.second),
            (2026, 12, 7, 8, 9, 10)
        );
        assert!(local(1_796_630_950_000).is_some());
    }

    #[test]
    fn random_bytes_differ() {
        let (a, b) = (random_bytes::<16>().unwrap(), random_bytes::<16>().unwrap());
        assert_ne!(a, b);
    }
}
