//! Finds the external programs playback uses: Streamlink (run through its
//! Python, so there is no launcher process in between) and FFmpeg.

use std::path::{Path, PathBuf};
use std::process::Command;

use anyhow::Result;

pub struct Tools {
    /// The Python that has Streamlink: its bundled `python.exe` on Windows,
    /// the interpreter the `streamlink` command uses on Linux. Run with
    /// `-m streamlink_cli`.
    pub streamlink_python: PathBuf,
    pub ffmpeg: PathBuf,
}

#[cfg(windows)]
use bundled as system;

pub fn find() -> Result<Tools> {
    system::find()
}

pub fn streamlink_python() -> Result<PathBuf> {
    system::streamlink_python()
}

/// Builds a `Command` for Streamlink's Python with its sibling `pkgs` folder
/// on `PYTHONPATH` when present (Windows portable bundles keep `streamlink`
/// and `streamlink_cli` in `<root>\pkgs` rather than `site-packages`).
pub fn streamlink_command(python: &Path) -> Command {
    let mut command = Command::new(python);
    if let Some(pkgs) = python
        .parent()
        .and_then(Path::parent)
        .map(|root| root.join("pkgs"))
        .filter(|pkgs| pkgs.is_dir())
    {
        command.env("PYTHONPATH", pkgs);
    }
    command
}

#[cfg(windows)]
mod bundled {
    //! Windows: Streamlink's own folder, which carries its Python and FFmpeg.

    use std::env;
    use std::path::{Path, PathBuf};

    use anyhow::{Result, bail};

    use super::Tools;

    pub fn find() -> Result<Tools> {
        let roots = streamlink_roots();
        let Some(root) = roots.iter().find(|root| is_streamlink_root(root)) else {
            bail!(
                "Streamlink was not found. Install it from streamlink.github.io, \
                 or set VIOLETWIRE_STREAMLINK_ROOT to its folder."
            );
        };
        let ffmpeg = env::var_os("VIOLETWIRE_FFMPEG_PATH")
            .map(PathBuf::from)
            .into_iter()
            .chain(
                roots
                    .iter()
                    .map(|root| root.join("ffmpeg").join("ffmpeg.exe")),
            )
            .chain(search_path("ffmpeg.exe"))
            .find(|path| path.is_file());
        let Some(ffmpeg) = ffmpeg else {
            bail!(
                "FFmpeg was not found. Streamlink's Windows installer includes it, or set VIOLETWIRE_FFMPEG_PATH."
            );
        };
        Ok(Tools {
            streamlink_python: root.join("Python").join("python.exe"),
            ffmpeg,
        })
    }

    pub fn streamlink_python() -> Result<PathBuf> {
        streamlink_roots()
            .iter()
            .find(|root| is_streamlink_root(root))
            .map(|root| root.join("Python").join("python.exe"))
            .ok_or_else(|| anyhow::anyhow!("Streamlink was not found."))
    }

    fn streamlink_roots() -> Vec<PathBuf> {
        let mut roots = Vec::new();
        if let Some(root) = env::var_os("VIOLETWIRE_STREAMLINK_ROOT") {
            roots.push(PathBuf::from(root));
        }
        // The installer ships Streamlink beside the app (as Electron's does in
        // its resources), so nothing else needs installing.
        if let Some(directory) = env::current_exe().ok().and_then(|exe| exe.parent().map(Path::to_path_buf)) {
            roots.push(directory.join("streamlink"));
        }
        if let Some(local) = env::var_os("LOCALAPPDATA") {
            roots.push(Path::new(&local).join("Programs").join("Streamlink"));
        }
        for variable in ["ProgramFiles", "ProgramFiles(x86)"] {
            if let Some(programs) = env::var_os(variable) {
                roots.push(Path::new(&programs).join("Streamlink"));
            }
        }
        roots
    }

    fn is_streamlink_root(root: &Path) -> bool {
        root.join("Python").join("python.exe").is_file()
            && root
                .join("pkgs")
                .join("streamlink_cli")
                .join("__main__.py")
                .is_file()
    }

    fn search_path(program: &str) -> Option<PathBuf> {
        env::split_paths(&env::var_os("PATH")?)
            .map(|directory| directory.join(program))
            .find(|candidate| candidate.is_file())
    }
}

#[cfg(not(windows))]
mod system {
    //! Linux: Streamlink and FFmpeg come from the distribution's packages,
    //! or from inside the AppImage, which carries Streamlink's own build of
    //! both (`packaging/appimage/build.sh`).

    use std::env;
    use std::io::{BufRead as _, BufReader, Read as _};
    use std::path::{Path, PathBuf};

    use anyhow::{Result, bail};

    use super::Tools;

    pub fn find() -> Result<Tools> {
        let ffmpeg = env::var_os("VIOLETWIRE_FFMPEG_PATH")
            .map(PathBuf::from)
            .into_iter()
            // The system's FFmpeg first: it is the one built for this
            // machine's video drivers, so it can decode on the GPU.
            .chain(search_path("ffmpeg"))
            .chain(packed("usr/bin/ffmpeg"))
            .find(|path| path.is_file());
        let Some(ffmpeg) = ffmpeg else {
            bail!("FFmpeg was not found. Install the ffmpeg package, or set VIOLETWIRE_FFMPEG_PATH.");
        };
        Ok(Tools { streamlink_python: streamlink_python()?, ffmpeg })
    }

    /// The interpreter named on the first line of the `streamlink` command.
    /// A distribution package names the system Python; a pipx or virtualenv
    /// install names its own, which is the only one that can import it.
    pub fn streamlink_python() -> Result<PathBuf> {
        let chosen = env::var_os("VIOLETWIRE_STREAMLINK_PATH").map(PathBuf::from).filter(|path| path.is_file());
        // The AppImage's Streamlink before the system's: a distribution's
        // can be years old, without the Kick plugin.
        if chosen.is_none()
            && let Some(python) = packed("python")
        {
            return Ok(python);
        }
        let launcher = chosen.or_else(|| search_path("streamlink"));
        let Some(launcher) = launcher else {
            bail!("Streamlink was not found. Install the streamlink package, or set VIOLETWIRE_STREAMLINK_PATH.");
        };
        match interpreter(&launcher) {
            Some(python) => Ok(python),
            None => bail!("Streamlink's launcher does not name its Python interpreter."),
        }
    }

    /// A file of the Streamlink packed into the AppImage, which sits in
    /// `usr/lib/streamlink` beside this program's `usr/bin`. `python` there
    /// starts its Python with Streamlink importable.
    fn packed(file: &str) -> Option<PathBuf> {
        let program = env::current_exe().ok()?;
        let path = program.parent()?.parent()?.join("lib").join("streamlink").join(file);
        path.is_file().then_some(path)
    }

    fn interpreter(launcher: &Path) -> Option<PathBuf> {
        let mut line = String::new();
        BufReader::new(std::fs::File::open(launcher).ok()?)
            .take(512)
            .read_line(&mut line)
            .ok()?;
        parse_shebang(&line).filter(|python| python.is_file())
    }

    /// `#!/usr/bin/python3` or `#!/usr/bin/env python3` (looked up on PATH).
    fn parse_shebang(line: &str) -> Option<PathBuf> {
        let mut words = line.strip_prefix("#!")?.split_whitespace();
        let program = words.next()?;
        if Path::new(program).file_name()? != "env" {
            return Some(PathBuf::from(program));
        }
        let name = words.find(|word| !word.starts_with('-'))?;
        if name.contains('/') { Some(PathBuf::from(name)) } else { search_path(name) }
    }

    fn search_path(program: &str) -> Option<PathBuf> {
        env::split_paths(&env::var_os("PATH")?)
            .map(|directory| directory.join(program))
            .find(|candidate| candidate.is_file())
    }

    #[cfg(test)]
    mod tests {
        use super::parse_shebang;
        use std::path::{Path, PathBuf};
use std::process::Command;

        #[test]
        fn reads_the_interpreter_from_a_launcher() {
            assert_eq!(parse_shebang("#!/usr/bin/python3\n"), Some(PathBuf::from("/usr/bin/python3")));
            assert_eq!(parse_shebang("#! /opt/venv/bin/python -sE\n"), Some(PathBuf::from("/opt/venv/bin/python")));
            assert_eq!(parse_shebang("import sys\n"), None);
            assert_eq!(parse_shebang("#!\n"), None);
        }
    }
}
