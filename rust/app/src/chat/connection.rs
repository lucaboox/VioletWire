//! Anonymous, TLS-verified IRC reads. No account token is sent to IRC.
use super::model::{self, Event};
use std::{
    io::{Read, Write},
    net::{TcpStream, ToSocketAddrs},
    sync::{
        Arc,
        atomic::{AtomicBool, Ordering},
        mpsc::{self, Receiver, SyncSender},
    },
    thread,
    time::{Duration, Instant},
};
/// A quiet channel sends nothing for minutes, so ask the server whether the
/// connection is alive before giving up on it.
const PING_AFTER: Duration = Duration::from_secs(60);
const DEAD_AFTER: Duration = Duration::from_secs(100);

/// The first address that answers: with broken IPv6 the first one often does not.
pub(super) fn connect(host: &str, port: u16) -> anyhow::Result<TcpStream> {
    let mut failure = anyhow::anyhow!("No chat address");
    for address in (host, port).to_socket_addrs()? {
        match TcpStream::connect_timeout(&address, Duration::from_secs(5)) {
            Ok(socket) => return Ok(socket),
            Err(error) => failure = error.into(),
        }
    }
    Err(failure)
}

pub struct Connection {
    pub events: Receiver<Event>,
    stop: Arc<AtomicBool>,
}
impl Connection {
    /// `history` is how many recent Kick messages to show first; Twitch's
    /// history loads separately (`history.rs`).
    pub fn new(login: &str, history: usize) -> Self {
        let (stop, channel) = (Arc::new(AtomicBool::new(false)), login.to_owned());
        let (tx, events) = mpsc::sync_channel(1000);
        let cancelled = stop.clone();
        if let Some(slug) = crate::kick::slug(login) {
            super::kick::spawn(slug.to_owned(), history, cancelled, tx);
            return Self { events, stop };
        }
        thread::spawn(move || {
            let mut attempt = 0;
            while !cancelled.load(Ordering::Acquire) {
                let _ = tx.try_send(Event::State(if attempt == 0 {
                    "Connecting"
                } else {
                    "Reconnecting"
                }));
                let _ = run(&channel, &cancelled, &tx, &mut attempt);
                if cancelled.load(Ordering::Acquire) {
                    break;
                }
                attempt = (attempt + 1).min(5);
                let deadline = Instant::now() + Duration::from_secs(1 << attempt);
                while Instant::now() < deadline && !cancelled.load(Ordering::Acquire) {
                    thread::sleep(Duration::from_millis(100));
                }
            }
        });
        Self { events, stop }
    }
}
impl Drop for Connection {
    fn drop(&mut self) {
        self.stop.store(true, Ordering::Release);
    }
}
/// `attempt` returns to zero once joined, so a later drop reconnects quickly.
fn run(channel: &str, stop: &AtomicBool, tx: &SyncSender<Event>, attempt: &mut u32) -> anyhow::Result<()> {
    if !crate::format::is_login(channel) {
        anyhow::bail!("Invalid channel");
    }
    let socket = connect("irc.chat.twitch.tv", 6697)?;
    socket.set_read_timeout(Some(Duration::from_secs(5)))?;
    socket.set_write_timeout(Some(Duration::from_secs(5)))?;
    let mut stream = native_tls::TlsConnector::new()?.connect("irc.chat.twitch.tv", socket)?;
    stream
        .get_ref()
        .set_read_timeout(Some(Duration::from_millis(500)))?;
    let nick = format!("justinfan{}", crate::twitch::auth::now() % 90000 + 10000);
    write!(
        stream,
        "CAP REQ :twitch.tv/tags twitch.tv/commands\r\nPASS SCHMOOPIIE\r\nNICK {nick}\r\nJOIN #{channel}\r\n"
    )?;
    stream.flush()?;
    let (mut pending, mut bytes) = (Vec::<u8>::new(), [0u8; 8192]);
    let mut last = Instant::now();
    let mut pinged = false;
    while !stop.load(Ordering::Acquire) {
        match stream.read(&mut bytes) {
            Ok(0) => break,
            Ok(n) => {
                last = Instant::now();
                pinged = false;
                pending.extend_from_slice(&bytes[..n]);
            }
            Err(e)
                if matches!(
                    e.kind(),
                    std::io::ErrorKind::WouldBlock | std::io::ErrorKind::TimedOut
                ) =>
            {
                if last.elapsed() > DEAD_AFTER {
                    break;
                }
                if last.elapsed() > PING_AFTER && !pinged {
                    stream.write_all(b"PING :violetwire\r\n")?;
                    stream.flush()?;
                    pinged = true;
                }
                continue;
            }
            Err(e) => return Err(e.into()),
        }
        if pending.len() > 65_536 {
            anyhow::bail!("Chat frame too large");
        }
        while let Some(end) = pending.windows(2).position(|pair| pair == b"\r\n") {
            let line = String::from_utf8(pending[..end].to_vec());
            pending.drain(..end + 2);
            let Ok(line) = line else { continue };
            if let Some(payload) = line.strip_prefix("PING ") {
                write!(stream, "PONG {payload}\r\n")?;
                stream.flush()?;
                continue;
            }
            if command(&line) == "366" {
                *attempt = 0;
                let _ = tx.try_send(Event::State("Connected"));
            }
            if command(&line) == "RECONNECT" {
                return Ok(());
            }
            if let Some(modes) = model::room_modes(&line, channel) {
                let _ = tx.try_send(Event::Modes(modes));
            }
            if let Some(event) = model::parse(&line, channel) {
                let _ = tx.try_send(event);
            }
        }
    }
    Ok(())
}

// Match only the IRC header, never words in a viewer's message.
fn command(line: &str) -> &str {
    let line = if line.starts_with('@') {
        line.split_once(' ').map_or("", |(_, rest)| rest)
    } else {
        line
    };
    let line = if line.starts_with(':') {
        line.split_once(' ').map_or("", |(_, rest)| rest)
    } else {
        line
    };
    line.split(' ').next().unwrap_or("")
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn connects_to_whichever_address_answers() {
        let listener = std::net::TcpListener::bind(("127.0.0.1", 0)).unwrap();
        // `localhost` usually lists ::1 first, where nothing listens.
        assert!(connect("localhost", listener.local_addr().unwrap().port()).is_ok());
    }
    #[test]
    fn viewer_text_cannot_spoof_connection_commands() {
        assert_eq!(
            command("@id=x :viewer!v@h PRIVMSG #room : RECONNECT 366 hello"),
            "PRIVMSG"
        );
        assert_eq!(command(":tmi.twitch.tv RECONNECT"), "RECONNECT");
        assert_eq!(command(":tmi.twitch.tv 366 justinfan #room :End"), "366");
    }
}
