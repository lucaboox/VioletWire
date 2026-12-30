//! Live Twitch IRC (pure-Rust rustls TLS) and Kick Pusher WebSocket chat engine.

use std::collections::{HashMap, VecDeque};
use std::io::{ErrorKind, Read, Write};
use std::net::{TcpStream, ToSocketAddrs};
use std::sync::{
    Arc, Mutex, OnceLock, PoisonError,
    atomic::{AtomicBool, AtomicU64, Ordering},
};
use std::time::{Duration, Instant};

use serde::Serialize;
use serde_json::Value;
use tungstenite::Message as WsFrame;

const MAX_QUEUED_EVENTS: usize = 600;
/// A quiet channel sends nothing for minutes, so ask the server whether the
/// connection is alive before giving up on it.
const IRC_PING_AFTER: Duration = Duration::from_secs(60);
const IRC_DEAD_AFTER: Duration = Duration::from_secs(100);
const KICK_PUSHER_FALLBACK: (&str, &str) = ("34bf7a0ff419a2a775b9", "us2");

#[derive(Debug, Clone, Serialize)]
pub struct EmoteSpan {
    pub start: usize,
    pub end: usize,
    pub url: String,
}

#[derive(Debug, Clone, Serialize)]
pub struct ChatMessage {
    pub id: String,
    pub login: String,
    pub display_name: String,
    pub color: String,
    pub badges: Vec<String>,
    pub text: String,
    pub emotes: Vec<EmoteSpan>,
    pub reply_to_user: Option<String>,
    pub reply_to_text: Option<String>,
    pub action: bool,
    pub timestamp_ms: u64,
}

#[derive(Debug, Clone, Serialize)]
#[serde(tag = "kind", rename_all = "snake_case")]
#[allow(clippy::large_enum_variant)]
pub enum ChatEvent {
    State { state: String },
    Room { room_id: String, kick_chatroom_id: Option<u64> },
    Message { message: ChatMessage },
    Delete { message_id: String },
    ClearUser { login: String },
    Clear,
}

struct ChatSession {
    stop: Arc<AtomicBool>,
    events: Arc<Mutex<VecDeque<ChatEvent>>>,
}

struct Registry {
    next: AtomicU64,
    sessions: Mutex<HashMap<u64, ChatSession>>,
}

static REGISTRY: OnceLock<Registry> = OnceLock::new();

fn registry() -> &'static Registry {
    REGISTRY.get_or_init(|| Registry {
        next: AtomicU64::new(1),
        sessions: Mutex::new(HashMap::new()),
    })
}

fn lock<T>(m: &Mutex<T>) -> std::sync::MutexGuard<'_, T> {
    m.lock().unwrap_or_else(PoisonError::into_inner)
}

fn push_event(queue: &Mutex<VecDeque<ChatEvent>>, event: ChatEvent) {
    let mut q = lock(queue);
    if q.len() >= MAX_QUEUED_EVENTS {
        q.pop_front();
    }
    q.push_back(event);
}

pub fn start(platform: &str, channel: &str) -> u64 {
    let id = registry().next.fetch_add(1, Ordering::Relaxed);
    let stop = Arc::new(AtomicBool::new(false));
    let events = Arc::new(Mutex::new(VecDeque::new()));
    let session = ChatSession {
        stop: stop.clone(),
        events: events.clone(),
    };
    lock(&registry().sessions).insert(id, session);

    let channel = channel.trim().to_ascii_lowercase();
    let is_kick = platform.eq_ignore_ascii_case("kick");
    let _ = std::thread::Builder::new()
        .name(format!("vw-chat-{id}"))
        .spawn(move || {
            if is_kick {
                run_kick_loop(channel, stop, events);
            } else {
                run_twitch_loop(channel, stop, events);
            }
        });
    id
}

pub fn poll(session_id: u64) -> Vec<ChatEvent> {
    let sessions = lock(&registry().sessions);
    let Some(session) = sessions.get(&session_id) else {
        return Vec::new();
    };
    let mut q = lock(&session.events);
    q.drain(..).collect()
}

pub fn stop(session_id: u64) {
    if let Some(session) = lock(&registry().sessions).remove(&session_id) {
        session.stop.store(true, Ordering::Release);
    }
}

fn tls_config() -> Arc<rustls::ClientConfig> {
    static CONFIG: OnceLock<Arc<rustls::ClientConfig>> = OnceLock::new();
    CONFIG
        .get_or_init(|| {
            let roots = rustls::RootCertStore {
                roots: webpki_roots::TLS_SERVER_ROOTS.to_vec(),
            };
            Arc::new(
                rustls::ClientConfig::builder_with_provider(Arc::new(
                    rustls::crypto::ring::default_provider(),
                ))
                .with_safe_default_protocol_versions()
                .expect("TLS versions")
                .with_root_certificates(roots)
                .with_no_client_auth(),
            )
        })
        .clone()
}

// ----- Twitch IRC -----------------------------------------------------------

fn load_twitch_history(channel: &str, limit: usize) -> Vec<ChatMessage> {
    if !crate::is_login(channel) || limit == 0 {
        return Vec::new();
    }
    let agent = crate::http_agent();
    let limit = limit.min(200);
    for url in [
        format!(
            "https://logs.zonian.dev/rm/{channel}?limit={limit}&hide_moderation_messages=false&hide_moderated_messages=false"
        ),
        format!(
            "https://recent-messages.robotty.de/api/v2/recent-messages/{channel}?limit={limit}"
        ),
    ] {
        let Ok(mut response) = agent
            .get(&url)
            .config()
            .max_redirects(0)
            .timeout_global(Some(Duration::from_secs(5)))
            .build()
            .call()
        else {
            continue;
        };
        if !response.status().is_success() {
            continue;
        }
        let Ok(bytes) = response
            .body_mut()
            .with_config()
            .limit(1024 * 1024)
            .read_to_vec()
        else {
            continue;
        };
        let Ok(value) = serde_json::from_slice::<Value>(&bytes) else {
            continue;
        };
        let Some(lines) = value["messages"].as_array() else {
            continue;
        };
        let mut messages: Vec<ChatMessage> = Vec::new();
        let mut seen = std::collections::HashSet::new();
        for line in lines.iter().filter_map(|v| v.as_str()).take(500) {
            match parse_twitch_line(line) {
                Some(ChatEvent::Message { message }) => {
                    if message.id.is_empty() || seen.insert(message.id.clone()) {
                        messages.push(message);
                    }
                }
                Some(ChatEvent::Delete { message_id }) => {
                    messages.retain(|m| m.id != message_id);
                }
                Some(ChatEvent::ClearUser { login }) => {
                    messages.retain(|m| m.login != login);
                }
                Some(ChatEvent::Clear) => {
                    messages.clear();
                    seen.clear();
                }
                _ => {}
            }
        }
        messages.sort_by_key(|m| m.timestamp_ms);
        if messages.len() > limit {
            messages.drain(..messages.len() - limit);
        }
        return messages;
    }
    Vec::new()
}

fn run_twitch_loop(channel: String, stop: Arc<AtomicBool>, events: Arc<Mutex<VecDeque<ChatEvent>>>) {
    let history = load_twitch_history(&channel, 100);
    if !stop.load(Ordering::Acquire) {
        for message in history {
            push_event(&events, ChatEvent::Message { message });
        }
    }
    let mut attempt = 0u32;
    while !stop.load(Ordering::Acquire) {
        push_event(
            &events,
            ChatEvent::State {
                state: if attempt == 0 {
                    "Connecting".into()
                } else {
                    "Reconnecting".into()
                },
            },
        );
        if let Err(err) = run_twitch_once(&channel, &stop, &events, &mut attempt)
            && !stop.load(Ordering::Acquire)
        {
            push_event(
                &events,
                ChatEvent::State {
                    state: format!("Reconnecting ({err})"),
                },
            );
        }
        if stop.load(Ordering::Acquire) {
            break;
        }
        attempt = (attempt + 1).min(5);
        let deadline = Instant::now() + Duration::from_secs(1 << attempt);
        while Instant::now() < deadline && !stop.load(Ordering::Acquire) {
            std::thread::sleep(Duration::from_millis(100));
        }
    }
}

/// `attempt` returns to zero once joined, so a later drop reconnects quickly.
fn run_twitch_once(
    channel: &str,
    stop: &AtomicBool,
    events: &Mutex<VecDeque<ChatEvent>>,
    attempt: &mut u32,
) -> anyhow::Result<()> {
    if !crate::is_login(channel) {
        anyhow::bail!("Invalid Twitch channel.");
    }
    let addrs: Vec<_> = ("irc.chat.twitch.tv", 6697).to_socket_addrs()?.collect();
    if addrs.is_empty() {
        anyhow::bail!("No Twitch IRC address.");
    }
    let mut socket = None;
    let mut last_err = None;
    for addr in addrs {
        match TcpStream::connect_timeout(&addr, Duration::from_secs(5)) {
            Ok(s) => {
                socket = Some(s);
                break;
            }
            Err(e) => last_err = Some(e),
        }
    }
    let socket = match socket {
        Some(s) => s,
        None => anyhow::bail!(
            "Connect failed: {}",
            last_err.map_or_else(|| "unknown".into(), |e| e.to_string())
        ),
    };
    socket.set_read_timeout(Some(Duration::from_secs(6)))?;
    socket.set_write_timeout(Some(Duration::from_secs(6)))?;

    let server_name = rustls::pki_types::ServerName::try_from("irc.chat.twitch.tv")
        .map_err(|_| anyhow::anyhow!("Invalid IRC hostname"))?;
    let conn = rustls::ClientConnection::new(tls_config(), server_name)?;
    let mut stream = rustls::StreamOwned::new(conn, socket);

    let nick = format!("justinfan{}", crate::auth::now() % 90_000 + 10_000);
    write!(
        stream,
        "CAP REQ :twitch.tv/tags twitch.tv/commands\r\nPASS SCHMOOPIIE\r\nNICK {nick}\r\nJOIN #{channel}\r\n"
    )?;
    stream.flush()?;
    stream
        .get_ref()
        .set_read_timeout(Some(Duration::from_millis(400)))?;

    let mut pending = Vec::<u8>::new();
    let mut buf = [0u8; 8192];
    let mut last = Instant::now();
    let mut pinged = false;
    while !stop.load(Ordering::Acquire) {
        match stream.read(&mut buf) {
            Ok(0) => break,
            Ok(n) => {
                last = Instant::now();
                pinged = false;
                pending.extend_from_slice(&buf[..n]);
            }
            Err(e) if matches!(e.kind(), ErrorKind::WouldBlock | ErrorKind::TimedOut) => {
                if last.elapsed() > IRC_DEAD_AFTER {
                    break;
                }
                if last.elapsed() > IRC_PING_AFTER && !pinged {
                    stream.write_all(b"PING :violetwire\r\n")?;
                    stream.flush()?;
                    pinged = true;
                }
                continue;
            }
            Err(e) => return Err(e.into()),
        }
        if pending.len() > 65_536 {
            anyhow::bail!("Chat line too large.");
        }
        while let Some(end) = pending.windows(2).position(|p| p == b"\r\n") {
            let line = String::from_utf8(pending[..end].to_vec());
            pending.drain(..end + 2);
            let Ok(line) = line else { continue };
            if let Some(payload) = line.strip_prefix("PING ") {
                write!(stream, "PONG {payload}\r\n")?;
                stream.flush()?;
                continue;
            }
            if let Some(ev) = parse_twitch_line(&line) {
                let reconnect = matches!(&ev, ChatEvent::State { state } if state == "Reconnecting");
                if matches!(&ev, ChatEvent::State { state } if state == "Connected") {
                    *attempt = 0;
                }
                push_event(events, ev);
                if reconnect {
                    return Ok(());
                }
            }
        }
    }
    Ok(())
}

/// Reads escapes left to right, so an escaped backslash before an `s` stays one.
fn unescape_tag(raw: &str) -> String {
    let mut text = String::with_capacity(raw.len());
    let mut chars = raw.chars();
    while let Some(c) = chars.next() {
        if c != '\\' {
            text.push(c);
            continue;
        }
        match chars.next() {
            Some('s') => text.push(' '),
            Some(':') => text.push(';'),
            Some('r' | 'n') | None => {}
            Some(other) => text.push(other),
        }
    }
    text
}

fn parse_irc_tags(raw: &str) -> HashMap<String, String> {
    let mut map = HashMap::new();
    for pair in raw.split(';') {
        if let Some((k, v)) = pair.split_once('=') {
            map.insert(k.to_owned(), unescape_tag(v));
        }
    }
    map
}

fn parse_twitch_line(line: &str) -> Option<ChatEvent> {
    let (tags, rest) = if let Some(after) = line.strip_prefix('@') {
        let (raw_tags, rest) = after.split_once(' ')?;
        (parse_irc_tags(raw_tags), rest)
    } else {
        (HashMap::new(), line)
    };
    let (prefix, rest) = if let Some(after) = rest.strip_prefix(':') {
        let (p, r) = after.split_once(' ')?;
        (p, r)
    } else {
        ("", rest)
    };
    let (cmd, params) = rest.split_once(' ').unwrap_or((rest, ""));
    match cmd {
        "366" => Some(ChatEvent::State {
            state: "Connected".into(),
        }),
        "RECONNECT" => Some(ChatEvent::State {
            state: "Reconnecting".into(),
        }),
        "ROOMSTATE" => tags
            .get("room-id")
            .filter(|r| !r.is_empty())
            .map(|r| ChatEvent::Room { room_id: r.clone(), kick_chatroom_id: None }),
        "CLEARMSG" => tags
            .get("target-msg-id")
            .filter(|id| !id.is_empty())
            .map(|id| ChatEvent::Delete {
                message_id: id.clone(),
            }),
        "CLEARCHAT" => {
            let target = params.split_once(" :").map(|(_, u)| u.trim());
            match target {
                Some(login) if !login.is_empty() => Some(ChatEvent::ClearUser {
                    login: login.to_ascii_lowercase(),
                }),
                _ => Some(ChatEvent::Clear),
            }
        }
        "PRIVMSG" => {
            let (_, raw_text) = params.split_once(" :")?;
            let login = prefix.split('!').next().unwrap_or_default().to_ascii_lowercase();
            let display_name = tags
                .get("display-name")
                .filter(|s| !s.is_empty())
                .cloned()
                .unwrap_or_else(|| login.clone());
            let color = tags
                .get("color")
                .filter(|c| c.starts_with('#') && c.len() == 7)
                .cloned()
                .unwrap_or_else(|| default_color(&login));
            let badges: Vec<String> = tags
                .get("badges")
                .map(|b| {
                    b.split(',')
                        .filter(|s| s.contains('/'))
                        .map(str::to_owned)
                        .collect()
                })
                .unwrap_or_default();
            let (action, text) = if let Some(inner) = raw_text
                .strip_prefix("\x01ACTION ")
                .and_then(|s| s.strip_suffix('\x01'))
            {
                (true, inner.to_owned())
            } else {
                (false, raw_text.to_owned())
            };
            let emotes = parse_twitch_emotes(tags.get("emotes").map(String::as_str).unwrap_or_default(), &text);
            let id = tags
                .get("id")
                .cloned()
                .unwrap_or_else(|| format!("t-{}", crate::auth::now()));
            let timestamp_ms = tags
                .get("tmi-sent-ts")
                .and_then(|t| t.parse::<u64>().ok())
                .unwrap_or_else(|| crate::auth::now() * 1000);
            let reply_to_user = tags
                .get("reply-parent-display-name")
                .filter(|s| !s.is_empty())
                .cloned();
            let reply_to_text = tags
                .get("reply-parent-msg-body")
                .filter(|s| !s.is_empty())
                .cloned();
            Some(ChatEvent::Message {
                message: ChatMessage {
                    id,
                    login,
                    display_name,
                    color,
                    badges,
                    text,
                    emotes,
                    reply_to_user,
                    reply_to_text,
                    action,
                    timestamp_ms,
                },
            })
        }
        _ => None,
    }
}

fn parse_twitch_emotes(spec: &str, text: &str) -> Vec<EmoteSpan> {
    if spec.is_empty() {
        return Vec::new();
    }
    let char_len = text.chars().count();
    let mut out = Vec::new();
    for entry in spec.split('/') {
        let Some((id, ranges)) = entry.split_once(':') else {
            continue;
        };
        if id.is_empty() {
            continue;
        }
        let url = format!("https://static-cdn.jtvnw.net/emoticons/v2/{id}/default/dark/2.0");
        for pair in ranges.split(',') {
            let Some((s, e)) = pair.split_once('-') else {
                continue;
            };
            let (Ok(start), Ok(end_inc)) = (s.parse::<usize>(), e.parse::<usize>()) else {
                continue;
            };
            let end = end_inc + 1;
            if start < end && end <= char_len {
                out.push(EmoteSpan {
                    start,
                    end,
                    url: url.clone(),
                });
            }
        }
    }
    out.sort_by_key(|e| e.start);
    out
}

fn default_color(login: &str) -> String {
    const PALETTE: [&str; 10] = [
        "#a78bfa", "#60a5fa", "#34d399", "#f472b6", "#fbbf24",
        "#fb7185", "#38bdf8", "#4ade80", "#c084fc", "#f97316",
    ];
    let hash = login
        .bytes()
        .fold(0usize, |acc, b| acc.wrapping_mul(31).wrapping_add(b as usize));
    PALETTE[hash % PALETTE.len()].to_owned()
}

// ----- Kick Pusher WebSocket ------------------------------------------------

fn fetch_kick_pusher_credentials(agent: &ureq::Agent, channel_id: u64) -> Option<(String, String)> {
    let mut resp = agent
        .post(&format!(
            "https://web.kick.com/api/v1/realtime/channels/{channel_id}/chat/connection"
        ))
        .header("Accept", "application/json")
        .header("Referer", "https://kick.com/")
        .send_json(serde_json::json!({
            "client": {"id": "00000000-0000-4000-8000-000000000001", "type": "web"},
            "capabilities": {"accepted_providers": [{"provider": "pusher"}]},
        }))
        .ok()?;
    if !resp.status().is_success() {
        return None;
    }
    let value: Value = resp.body_mut().with_config().limit(64 * 1024).read_json().ok()?;
    let creds = value["data"]["connections"]
        .as_array()?
        .iter()
        .find(|c| c["provider"] == "pusher")
        .map(|c| &c["credentials"])?;
    let key = creds["app_key"].as_str()?;
    let cluster = creds["cluster"].as_str()?;
    let valid = |s: &str| !s.is_empty() && s.len() <= 64 && s.bytes().all(|b| b.is_ascii_alphanumeric() || b == b'-');
    (valid(key) && valid(cluster)).then(|| (key.to_owned(), cluster.to_owned()))
}

fn run_kick_loop(slug: String, stop: Arc<AtomicBool>, events: Arc<Mutex<VecDeque<ChatEvent>>>) {
    let agent = crate::kick::agent();
    let mut attempt = 0u32;
    let mut channel_id = 0u64;
    let mut chatroom_id = 0u64;
    while !stop.load(Ordering::Acquire) {
        push_event(
            &events,
            ChatEvent::State {
                state: if attempt == 0 {
                    "Connecting".into()
                } else {
                    "Reconnecting".into()
                },
            },
        );
        if chatroom_id == 0
            && let Ok(info) = crate::kick::channel(&agent, &slug)
        {
            channel_id = info.id;
            chatroom_id = info.chatroom_id;
            push_event(
                &events,
                ChatEvent::Room {
                    room_id: info.user_id.to_string(),
                    kick_chatroom_id: (info.chatroom_id > 0).then_some(info.chatroom_id),
                },
            );
        }
        if chatroom_id > 0 {
            let _ = run_kick_ws(&agent, channel_id, chatroom_id, &stop, &events, &mut attempt);
        }
        if stop.load(Ordering::Acquire) {
            break;
        }
        attempt = (attempt + 1).min(5);
        let deadline = Instant::now() + Duration::from_secs(1 << attempt);
        while Instant::now() < deadline && !stop.load(Ordering::Acquire) {
            std::thread::sleep(Duration::from_millis(100));
        }
    }
}

/// `attempt` returns to zero once subscribed, however the connection ends.
fn run_kick_ws(
    agent: &ureq::Agent,
    channel_id: u64,
    chatroom_id: u64,
    stop: &AtomicBool,
    events: &Mutex<VecDeque<ChatEvent>>,
    attempt: &mut u32,
) -> anyhow::Result<()> {
    let (key, cluster) = (channel_id > 0)
        .then(|| fetch_kick_pusher_credentials(agent, channel_id))
        .flatten()
        .unwrap_or_else(|| (KICK_PUSHER_FALLBACK.0.to_owned(), KICK_PUSHER_FALLBACK.1.to_owned()));
    let url = format!("wss://ws-{cluster}.pusher.com/app/{key}?protocol=7&client=js&version=8.4.0&flash=false");
    let (mut socket, _) = tungstenite::connect(url.as_str())?;
    // Ensure socket.read() wakes regularly so stop flags and heartbeat pings run.
    match socket.get_ref() {
        tungstenite::stream::MaybeTlsStream::Plain(tcp) => {
            let _ = tcp.set_read_timeout(Some(Duration::from_millis(400)));
            let _ = tcp.set_write_timeout(Some(Duration::from_secs(6)));
        }
        tungstenite::stream::MaybeTlsStream::Rustls(tls) => {
            let _ = tls.get_ref().set_read_timeout(Some(Duration::from_millis(400)));
            let _ = tls.get_ref().set_write_timeout(Some(Duration::from_secs(6)));
        }
        _ => {}
    }

    let mut subscribed = false;
    let mut last = Instant::now();
    let mut pinged = false;
    while !stop.load(Ordering::Acquire) {
        match socket.read() {
            Ok(WsFrame::Text(text)) => {
                last = Instant::now();
                pinged = false;
                let Ok(env) = serde_json::from_str::<Value>(text.as_str()) else {
                    continue;
                };
                let event = env["event"].as_str().unwrap_or_default();
                let data: Value = match &env["data"] {
                    Value::String(inner) => serde_json::from_str(inner).unwrap_or(Value::Null),
                    other => other.clone(),
                };
                match event {
                    "pusher:connection_established" if !subscribed => {
                        subscribed = true;
                        let subscribe = serde_json::json!({
                            "event": "pusher:subscribe",
                            "data": {"auth": "", "channel": format!("chatrooms.{chatroom_id}.v2")},
                        });
                        socket.send(WsFrame::text(subscribe.to_string()))?;
                    }
                    "pusher:error" | "pusher:subscription_error" => break,
                    "pusher:ping" => {
                        let _ = socket.send(WsFrame::text(r#"{"event":"pusher:pong","data":{}}"#));
                    }
                    "pusher_internal:subscription_succeeded" => {
                        *attempt = 0;
                        push_event(
                            events,
                            ChatEvent::State {
                                state: "Connected".into(),
                            },
                        );
                    }
                    "App\\Events\\ChatMessageEvent" => {
                        if let Some(msg) = parse_kick_message(&data) {
                            push_event(events, ChatEvent::Message { message: msg });
                        }
                    }
                    "App\\Events\\MessageDeletedEvent" => {
                        if let Some(id) = data["message"]["id"].as_str() {
                            push_event(
                                events,
                                ChatEvent::Delete {
                                    message_id: id.to_owned(),
                                },
                            );
                        }
                    }
                    // Bans and timeouts hide that viewer's messages.
                    "App\\Events\\UserBannedEvent" => {
                        if let Some(login) = data["user"]["slug"].as_str().filter(|s| !s.is_empty()) {
                            push_event(
                                events,
                                ChatEvent::ClearUser {
                                    login: login.to_ascii_lowercase(),
                                },
                            );
                        }
                    }
                    "App\\Events\\ChatroomClearEvent" => push_event(events, ChatEvent::Clear),
                    _ => {}
                }
            }
            Ok(WsFrame::Close(_)) => break,
            Ok(_) => {}
            Err(tungstenite::Error::Io(e))
                if matches!(e.kind(), ErrorKind::WouldBlock | ErrorKind::TimedOut) =>
            {
                if last.elapsed() > Duration::from_secs(60) && !pinged {
                    let _ = socket.send(WsFrame::text(r#"{"event":"pusher:ping","data":{}}"#));
                    pinged = true;
                }
                if last.elapsed() > Duration::from_secs(150) {
                    break;
                }
            }
            Err(e) => return Err(e.into()),
        }
    }
    let _ = socket.close(None);
    Ok(())
}

fn parse_kick_message(data: &Value) -> Option<ChatMessage> {
    let raw = data["content"].as_str()?;
    let (text, emotes) = parse_kick_emotes(raw);
    let sender = &data["sender"];
    let display_name = sender["username"].as_str()?.to_owned();
    let login = sender["slug"]
        .as_str()
        .unwrap_or(&display_name)
        .to_ascii_lowercase();
    let color = sender["identity"]["color"]
        .as_str()
        .filter(|c| c.starts_with('#') && c.len() == 7)
        .map(str::to_owned)
        .unwrap_or_else(|| default_color(&login));
    let id = data["id"]
        .as_str()
        .map(str::to_owned)
        .unwrap_or_else(|| format!("k-{}", crate::auth::now()));
    Some(ChatMessage {
        id,
        login,
        display_name,
        color,
        badges: Vec::new(),
        text,
        emotes,
        reply_to_user: data["metadata"]["original_sender"]["username"]
            .as_str()
            .map(str::to_owned),
        reply_to_text: data["metadata"]["original_message"]["content"]
            .as_str()
            .map(|content| parse_kick_emotes(content).0),
        action: false,
        timestamp_ms: crate::auth::now() * 1000,
    })
}

fn parse_kick_emotes(content: &str) -> (String, Vec<EmoteSpan>) {
    let mut text = String::with_capacity(content.len());
    let mut emotes = Vec::new();
    let mut rest = content;
    while let Some(start) = rest.find("[emote:") {
        text.push_str(&rest[..start]);
        let after = &rest[start + 7..];
        let parsed = after.find(']').and_then(|end| {
            let (id, name) = after[..end].split_once(':')?;
            (!id.is_empty() && id.bytes().all(|b| b.is_ascii_digit()) && !name.is_empty())
                .then_some((id, name, end))
        });
        match parsed {
            Some((id, name, end)) => {
                let char_start = text.chars().count();
                text.push_str(name);
                let char_end = text.chars().count();
                emotes.push(EmoteSpan {
                    start: char_start,
                    end: char_end,
                    url: format!("https://files.kick.com/emotes/{id}/fullsize"),
                });
                rest = &after[end + 1..];
            }
            None => {
                text.push_str("[emote:");
                rest = after;
            }
        }
    }
    text.push_str(rest);
    (text, emotes)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn unescapes_tags_left_to_right() {
        assert_eq!(unescape_tag(r"hi\sthere\:"), "hi there;");
        // An escaped backslash followed by an `s` is not a space.
        assert_eq!(unescape_tag(r"C:\\stuff\\new"), r"C:\stuff\new");
        assert_eq!(unescape_tag(r"end\"), "end");
    }

    #[test]
    fn kick_replies_show_emote_names() {
        let data = serde_json::json!({
            "id": "m1",
            "content": "yes [emote:5:Wave]",
            "sender": {"username": "Viewer", "slug": "viewer"},
            "metadata": {
                "original_sender": {"username": "Other"},
                "original_message": {"content": "hello [emote:37226:KEKW]"},
            },
        });
        let message = parse_kick_message(&data).unwrap();
        assert_eq!(message.text, "yes Wave");
        assert_eq!(message.reply_to_text.as_deref(), Some("hello KEKW"));
    }
}
