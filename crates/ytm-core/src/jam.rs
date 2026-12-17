//! Listen together ("Jam"): a room on a small relay server (`server/`) that keeps
//! everyone on the same song at the same moment.
//!
//! No audio goes through the server: each member streams the song from YouTube like
//! any other. The host's app is the authority: it sends the queue and play state, and
//! guests follow it. Guests' requests (add a song, and pause/skip/seek/jump when the
//! host allows it) go to the host, which applies them and sends the new state.
//!
//! Shared between desktop (`tls-native`) and mobile/FFI (`tls-rustls` via `ring` +
//! `webpki-roots`).

use std::collections::HashMap;
use std::sync::Arc;
use std::sync::atomic::{AtomicI64, AtomicU64, Ordering};
use std::time::{Duration, Instant, SystemTime, UNIX_EPOCH};

use futures_util::{SinkExt, StreamExt};
use serde::{Deserialize, Serialize};
use tokio::sync::mpsc;
use tokio_tungstenite::tungstenite::Message;

use crate::model::Track;

/// Default relay server. `YTM_JAM_SERVER` or a custom URL overrides it
/// (e.g. `ws://127.0.0.1:8787` for local `wrangler dev`).
pub const DEFAULT_SERVER: &str = "wss://ytm-rs-jam.grapedjuice.workers.dev";

/// Room codes: no 0/O, 1/I/L, so they survive being read out loud.
pub const ALPHABET: &str = "ABCDEFGHJKMNPQRSTUVWXYZ23456789";
pub const CODE_LEN: usize = 6;

/// Link that opens the app (through the website) and joins the room.
pub fn share_link(code: &str) -> String {
    format!("https://grapedjuice.github.io/ytm-rs/jam/?c={code}")
}

/// A fresh random room code.
pub fn new_code() -> String {
    use std::hash::{BuildHasher, Hasher};
    // RandomState is seeded randomly per process; mix in the time and a counter for each call.
    static COUNTER: AtomicU64 = AtomicU64::new(0);
    let mut h = std::collections::hash_map::RandomState::new().build_hasher();
    h.write_u128(SystemTime::now().duration_since(UNIX_EPOCH).unwrap_or_default().as_nanos());
    h.write_u64(COUNTER.fetch_add(1, Ordering::Relaxed));
    let mut n = h.finish();
    let chars = ALPHABET.as_bytes();
    (0..CODE_LEN)
        .map(|_| {
            let c = chars[(n % chars.len() as u64) as usize] as char;
            n /= chars.len() as u64;
            c
        })
        .collect()
}

/// `code` cleaned up (case, spaces, dashes) if it's a valid room code: the 6 characters
/// themselves, or the 8-character `JM` form (`JMAB-C234`).
pub fn normalize_code(code: &str) -> Option<String> {
    let c: String = code.chars().filter(|c| !c.is_whitespace() && *c != '-').collect::<String>().to_ascii_uppercase();
    let key = if c.len() == CODE_LEN + 2 { c.strip_prefix("JM")? } else { &c };
    (key.len() == CODE_LEN && key.chars().all(|ch| ALPHABET.contains(ch))).then(|| key.to_owned())
}

/// Extracts a valid 6-character room code from a plain code, a share link
/// (`https://grapedjuice.github.io/ytm-rs/jam/?c=ABC234`), or a deep link
/// (`ytm-rs://jam/ABC234`).
pub fn extract_room_code(input: &str) -> Option<String> {
    let trimmed = input.trim();
    if trimmed.is_empty() {
        return None;
    }
    if let Some(code) = normalize_code(trimmed) {
        return Some(code);
    }
    for token in trimmed.split_whitespace() {
        let candidate = token.trim_matches(|c: char| matches!(c, '<' | '>' | '(' | ')' | '[' | ']' | '"' | '\'' | ',' | '.'));
        if let Some(code) = normalize_code(candidate) {
            return Some(code);
        }
        if let Ok(parsed) = url::Url::parse(candidate) {
            if let Some((_, val)) = parsed.query_pairs().find(|(k, _)| k.eq_ignore_ascii_case("c"))
                && let Some(code) = normalize_code(&val)
            {
                return Some(code);
            }
            if let Some(seg) = parsed.path_segments().and_then(|mut s| s.rfind(|p| !p.is_empty()))
                && let Some(code) = normalize_code(seg)
            {
                return Some(code);
            }
        }
    }
    None
}

/// Validates and normalizes a custom relay server URL.
/// Empty / `None` falls back to `YTM_JAM_SERVER` (if set) or [`DEFAULT_SERVER`].
/// Accepts `wss://`, `ws://`, `https://` (normalized to `wss://`), and `http://` (normalized to `ws://`).
pub fn normalize_server_url(raw: Option<&str>) -> anyhow::Result<String> {
    let input = raw.map(str::trim).filter(|s| !s.is_empty());
    let chosen = match input {
        Some(s) => s.to_owned(),
        None => match std::env::var("YTM_JAM_SERVER") {
            Ok(env) if !env.trim().is_empty() => env.trim().to_owned(),
            _ => return Ok(DEFAULT_SERVER.to_owned()),
        },
    };
    let rewritten = if let Some(rest) = chosen.strip_prefix("https://") {
        format!("wss://{rest}")
    } else if let Some(rest) = chosen.strip_prefix("http://") {
        format!("ws://{rest}")
    } else {
        chosen
    };
    let parsed = url::Url::parse(&rewritten).map_err(|_| anyhow::anyhow!("invalid relay server URL"))?;
    anyhow::ensure!(matches!(parsed.scheme(), "ws" | "wss"), "relay server URL must use ws:// or wss://");
    anyhow::ensure!(parsed.host_str().is_some_and(|h| !h.is_empty()), "relay server URL must include a host");
    anyhow::ensure!(parsed.query().is_none() && parsed.fragment().is_none(), "relay server URL must not include a query or fragment");
    Ok(parsed.as_str().trim_end_matches('/').to_owned())
}

#[derive(Clone, Debug, PartialEq, Eq, Deserialize)]
pub struct Member {
    pub id: String,
    pub name: String,
}

/// An added occurrence of a song in the room's queue.
#[derive(Clone, Debug, PartialEq, Eq, Hash, Serialize, Deserialize)]
pub struct QueueEntry {
    pub id: String,
    pub owner: String,
    pub by: Option<String>,
}

impl QueueEntry {
    pub fn new(owner: String, by: Option<String>) -> Self {
        Self { id: uuid::Uuid::new_v4().to_string(), owner, by }
    }
}

/// The host's queue and playback, as sent to guests.
#[derive(Clone, Debug, Default, Serialize, Deserialize)]
pub struct RoomState {
    pub queue: Vec<Track>,
    pub index: usize,
    /// Who added which song (by video ID), for songs guests added.
    #[serde(default)]
    pub by: HashMap<String, String>,
    /// Which member added which song (video ID → member ID), for the per-guest cap.
    #[serde(default)]
    pub owner: HashMap<String, String>,
    /// Occurrence metadata aligned with queue rows. The maps are for older clients.
    #[serde(default, skip_serializing_if = "Vec::is_empty")]
    pub entries: Vec<Option<QueueEntry>>,
    pub vid: String,
    /// Position in ms at `ts`.
    pub pos: u64,
    pub playing: bool,
    /// Songs guests play start right away instead of waiting their turn. Older hosts
    /// don't send it: no.
    #[serde(default, skip_serializing_if = "std::ops::Not::not")]
    pub play_now: bool,
    /// Set by the host. Missing (older hosts): the old fixed cap.
    #[serde(default)]
    pub guest_waiting: GuestCap,
}

/// Songs one guest may have waiting in the queue at once. Sent as a number, or `null`
/// for no limit. Defaults to 5, the cap before hosts could pick one (#775).
#[derive(Clone, Copy, Debug, PartialEq, Eq, Hash, Serialize, Deserialize)]
#[serde(transparent)]
pub struct GuestCap(Option<u32>);

impl GuestCap {
    pub const UNLIMITED: Self = Self(None);

    pub const fn songs(n: u32) -> Self {
        Self(Some(n))
    }

    /// The cap, or `None` when there's no limit.
    pub fn limit(self) -> Option<u32> {
        self.0
    }
}

impl Default for GuestCap {
    fn default() -> Self {
        Self::songs(5)
    }
}

/// Where playback is, without the queue (the host's periodic heartbeat).
#[derive(Clone, Debug, Serialize, Deserialize)]
pub struct Tick {
    pub vid: String,
    pub pos: u64,
    pub playing: bool,
}

impl Tick {
    /// Position now, given when (locally) it was at `pos`.
    pub fn position_at(&self, at: Instant) -> Duration {
        let pos = Duration::from_millis(self.pos);
        if self.playing { pos + at.elapsed() } else { pos }
    }
}

/// What a guest asks the host to do.
#[derive(Clone, Debug, Serialize, Deserialize)]
#[serde(tag = "k", rename_all = "lowercase")]
pub enum Cmd {
    Add { track: Track },
    /// Play next, or right away (`now`) if the host lets guests.
    Next {
        track: Track,
        #[serde(default, skip_serializing_if = "std::ops::Not::not")]
        now: bool,
    },
    Toggle,
    Skip,
    Prev,
    Seek { pos: u64 },
    Jump { index: usize },
}

impl Cmd {
    /// Only allowed while the host lets everyone control playback.
    pub fn is_control(&self) -> bool {
        !matches!(self, Cmd::Add { .. } | Cmd::Next { .. })
    }
}

/// Structured non-fatal notice returned by the relay while the room keeps going.
#[derive(Clone, Debug, PartialEq, Eq)]
pub enum NoticeCode {
    DeniedPlayback,
    DeniedQueue,
    DeniedHostOnly,
    RateLimited,
    Custom(String),
}

impl NoticeCode {
    pub fn localized_message(&self) -> String {
        match self {
            Self::DeniedPlayback => crate::tr!("jam-host-only-playback").to_owned(),
            Self::DeniedQueue => crate::tr!("jam-adding-off").to_owned(),
            Self::DeniedHostOnly => crate::tr!("jam-host-only").to_owned(),
            Self::RateLimited => crate::tr!("jam-slow-down").to_owned(),
            Self::Custom(m) => m.clone(),
        }
    }
}

/// Structured reason why a Jam session ended.
#[derive(Clone, Debug, PartialEq, Eq)]
pub enum CloseCode {
    NotFound,
    CodeTaken,
    RoomFull,
    HostEnded,
    ConnectionLost,
    BadRequest(String),
    Custom(String),
}

impl CloseCode {
    pub fn localized_message(&self) -> String {
        match self {
            Self::NotFound => crate::tr!("jam-not-found").to_owned(),
            Self::CodeTaken => crate::tr!("jam-code-taken").to_owned(),
            Self::RoomFull => crate::tr!("jam-full").to_owned(),
            Self::HostEnded => crate::tr!("jam-host-ended").to_owned(),
            Self::ConnectionLost => crate::tr!("jam-connection-lost").to_owned(),
            Self::BadRequest(m) | Self::Custom(m) => m.clone(),
        }
    }
}

/// Desktop-compatible event stream emitted by [`CoreEvent::into_desktop_event`].
#[derive(Debug)]
pub enum Event {
    /// Joined (or rejoined after a dropped connection).
    Welcome { you: String, host: String, control: bool, queue: bool, members: Vec<Member> },
    Members { host: String, members: Vec<Member> },
    /// What guests may do: control playback, add songs.
    Control { on: bool, queue: bool },
    /// The host's state; `Instant` is when (locally) playback was at `state.pos`.
    State(RoomState, Instant),
    Tick(Tick, Instant),
    /// For the host: a guest's request.
    Req { from: String, name: String, cmd: Cmd },
    /// A request the server turned down (`denied`, `rate`), the room keeps going.
    Notice(String),
    /// The connection is gone for good: a reason to show.
    Closed(String),
    Reconnecting,
}

/// Rich event emitted by [`JamClient`], carrying server timestamps, RTT, clock offset,
/// monotonic sequence numbers, and structured error codes for cross-platform UIs.
#[derive(Debug)]
pub enum CoreEvent {
    Connecting {
        code: String,
        server_url: String,
    },
    Welcome {
        code: String,
        you: String,
        host: String,
        control: bool,
        queue: bool,
        members: Vec<Member>,
        server_now_ms: i64,
        clock_offset_ms: i64,
        rtt_ms: Option<i64>,
    },
    Members {
        host: String,
        members: Vec<Member>,
    },
    Control {
        on: bool,
        queue: bool,
    },
    State {
        state: RoomState,
        server_ts_ms: i64,
        local_at: Instant,
        clock_offset_ms: i64,
        rtt_ms: Option<i64>,
        seq: u64,
    },
    Tick {
        tick: Tick,
        server_ts_ms: i64,
        local_at: Instant,
        clock_offset_ms: i64,
        rtt_ms: Option<i64>,
        seq: u64,
    },
    Req {
        from: String,
        name: String,
        cmd: Cmd,
    },
    ClockSync {
        clock_offset_ms: i64,
        rtt_ms: i64,
    },
    Notice(NoticeCode),
    Reconnecting {
        attempt: u32,
    },
    Closed(CloseCode),
}

impl CoreEvent {
    /// Converts into the desktop [`Event`] enum (`None` for mobile-only telemetry events).
    pub fn into_desktop_event(self) -> Option<Event> {
        Some(match self {
            Self::Connecting { .. } | Self::ClockSync { .. } => return None,
            Self::Welcome { you, host, control, queue, members, .. } => Event::Welcome { you, host, control, queue, members },
            Self::Members { host, members } => Event::Members { host, members },
            Self::Control { on, queue } => Event::Control { on, queue },
            Self::State { state, local_at, .. } => Event::State(state, local_at),
            Self::Tick { tick, local_at, .. } => Event::Tick(tick, local_at),
            Self::Req { from, name, cmd } => Event::Req { from, name, cmd },
            Self::Notice(code) => Event::Notice(code.localized_message()),
            Self::Reconnecting { .. } => Event::Reconnecting,
            Self::Closed(code) => Event::Closed(code.localized_message()),
        })
    }
}

/// Configuration for starting or joining a Jam session.
#[derive(Clone, Debug)]
pub struct JamConfig {
    pub code: String,
    pub create: bool,
    pub name: String,
    /// Optional custom relay URL (`ws://` or `wss://`). `None` uses `YTM_JAM_SERVER` or [`DEFAULT_SERVER`].
    pub server_url: Option<String>,
    /// When `create == true`, optional initial `(allow_guest_control, allow_guest_queue)`
    /// sent immediately upon receiving `welcome` as host.
    pub initial_permissions: Option<(bool, bool)>,
}

enum Out {
    Text(String),
    PingBurst,
    Reconnect,
    Leave { end_room: bool },
}

/// Boxed background future driving a [`JamClient`] connection.
pub type JamTask = std::pin::Pin<Box<dyn std::future::Future<Output = ()> + Send>>;

/// Active connection handle to a Listen Together room.
pub struct JamClient {
    pub code: String,
    server_url: String,
    out: mpsc::UnboundedSender<Out>,
    offset: Arc<AtomicI64>,
    rtt: Arc<AtomicI64>,
}

impl JamClient {
    /// Channel-backed test handle for checking outbound JSON frames without a live relay.
    pub fn test_channel(code: String) -> (Self, impl FnMut() -> Vec<serde_json::Value>) {
        let (out, mut commands) = mpsc::unbounded_channel();
        let conn = Self {
            code,
            server_url: DEFAULT_SERVER.to_owned(),
            out,
            offset: Arc::new(AtomicI64::new(0)),
            rtt: Arc::new(AtomicI64::new(-1)),
        };
        let read = move || {
            std::iter::from_fn(|| commands.try_recv().ok())
                .flat_map(|m| match m {
                    Out::Text(t) => vec![serde_json::from_str(&t).unwrap_or(serde_json::Value::Null)],
                    Out::PingBurst => vec![serde_json::json!({ "t": "ping" })],
                    Out::Reconnect => vec![serde_json::json!({ "t": "_reconnect" })],
                    Out::Leave { end_room: true } => vec![serde_json::json!({ "t": "end" }), serde_json::json!({ "t": "bye" })],
                    Out::Leave { end_room: false } => vec![serde_json::json!({ "t": "bye" })],
                })
                .collect()
        };
        (conn, read)
    }

    /// Prepare a Jam connection and its background task future without spawning it yet.
    pub fn prepare(config: JamConfig, on_event: Arc<dyn Fn(CoreEvent) + Send + Sync>) -> anyhow::Result<(Self, JamTask)> {
        let server_url = normalize_server_url(config.server_url.as_deref())?;
        let (out_tx, out_rx) = mpsc::unbounded_channel();
        let offset = Arc::new(AtomicI64::new(0));
        let rtt = Arc::new(AtomicI64::new(-1));
        let task = Conn {
            code: config.code.clone(),
            server_url: server_url.clone(),
            create: config.create,
            name: config.name,
            initial_permissions: config.initial_permissions,
            on_event,
            offset: offset.clone(),
            rtt: rtt.clone(),
            seq: 0,
        };
        let client = Self { code: config.code, server_url, out: out_tx, offset, rtt };
        Ok((client, Box::pin(task.run(out_rx))))
    }

    /// Connect to a Jam room on the given Tokio runtime handle, pushing [`CoreEvent`]s to `on_event`.
    pub fn connect(
        handle: &tokio::runtime::Handle,
        config: JamConfig,
        on_event: Arc<dyn Fn(CoreEvent) + Send + Sync>,
    ) -> anyhow::Result<Self> {
        let (client, fut) = Self::prepare(config, on_event)?;
        handle.spawn(fut);
        Ok(client)
    }

    pub fn server_url(&self) -> &str {
        &self.server_url
    }

    /// Estimated `server_utc_ms - local_utc_ms`.
    pub fn clock_offset_ms(&self) -> i64 {
        self.offset.load(Ordering::Relaxed)
    }

    /// Latest measured WebSocket round-trip time in ms, if at least one pong arrived.
    pub fn rtt_ms(&self) -> Option<i64> {
        let v = self.rtt.load(Ordering::Relaxed);
        (v >= 0).then_some(v)
    }

    fn send(&self, v: serde_json::Value) {
        let _ = self.out.send(Out::Text(v.to_string()));
    }

    pub fn send_state(&self, s: &RoomState) {
        let mut v = serde_json::to_value(s).unwrap_or_default();
        v["t"] = "state".into();
        self.send(v);
    }

    pub fn send_tick(&self, t: &Tick) {
        let mut v = serde_json::to_value(t).unwrap_or_default();
        v["t"] = "tick".into();
        self.send(v);
    }

    /// Host: let guests control playback (`on`) and add songs (`queue`).
    pub fn set_control(&self, on: bool, queue: bool) {
        self.send(serde_json::json!({ "t": "control", "on": on, "queue": queue }));
    }

    pub fn request(&self, cmd: Cmd) {
        self.send(serde_json::json!({ "t": "req", "cmd": cmd }));
    }

    /// Trigger an immediate short clock-sync ping burst to refresh RTT & clock offset.
    pub fn request_clock_sync(&self) {
        let _ = self.out.send(Out::PingBurst);
    }

    /// Drop the current socket and reconnect immediately (e.g. after Wi-Fi ↔ 4G/5G switch).
    pub fn reconnect_now(&self) {
        let _ = self.out.send(Out::Reconnect);
    }

    /// Host: close the room for everyone.
    pub fn end(&self) {
        self.send(serde_json::json!({ "t": "end" }));
    }

    /// Leave cleanly (`end_room = true` ends the room for everyone if host).
    pub fn leave_with(&self, end_room: bool) {
        let _ = self.out.send(Out::Leave { end_room });
    }

    pub fn leave(&self) {
        self.leave_with(false);
    }
}

impl Drop for JamClient {
    fn drop(&mut self) {
        self.leave();
    }
}

#[derive(Deserialize)]
#[serde(tag = "t", rename_all = "lowercase")]
enum In {
    Welcome {
        you: String,
        host: String,
        control: bool,
        #[serde(default = "yes")]
        queue: bool,
        members: Vec<Member>,
        state: Option<Stamped<RoomState>>,
        tick: Option<Stamped<Tick>>,
        now: i64,
    },
    Members {
        host: String,
        members: Vec<Member>,
    },
    Control {
        on: bool,
        #[serde(default = "yes")]
        queue: bool,
    },
    State(Stamped<RoomState>),
    Tick(Stamped<Tick>),
    Req {
        from: String,
        name: String,
        cmd: Cmd,
    },
    Pong {
        c: i64,
        s: i64,
    },
    Error {
        code: String,
        msg: Option<String>,
    },
    Ended,
}

impl In {
    /// The message with every song in it checked (see `peer_track`): `None` when one
    /// fails, since a queue missing a song would no longer match its index.
    fn checked(self) -> Option<Self> {
        Some(match self {
            In::Welcome { you, host, control, queue, members, state, tick, now } => {
                let state = match state {
                    Some(s) => Some(Stamped { v: s.v.checked()?, ts: s.ts }),
                    None => None,
                };
                In::Welcome { you, host, control, queue, members, state, tick, now }
            }
            In::State(s) => In::State(Stamped { v: s.v.checked()?, ts: s.ts }),
            In::Req { from, name, cmd: Cmd::Add { track } } => In::Req { from, name, cmd: Cmd::Add { track: peer_track(track)? } },
            In::Req { from, name, cmd: Cmd::Next { track, now } } => In::Req { from, name, cmd: Cmd::Next { track: peer_track(track)?, now } },
            m => m,
        })
    }
}

impl RoomState {
    pub fn checked(mut self) -> Option<Self> {
        if !self.vid.is_empty() && !is_video_id(&self.vid) {
            return None;
        }
        self.queue = self.queue.into_iter().map(peer_track).collect::<Option<_>>()?;
        if !self.entries.is_empty() {
            let mut ids = std::collections::HashSet::new();
            if self.entries.len() != self.queue.len() || !self.entries.iter().flatten().all(|e| !e.id.is_empty() && ids.insert(&e.id)) {
                return None;
            }
        }
        Some(self)
    }
}

/// Sanitizes a track before sending or accepting from a peer: validates the YouTube video ID
/// and removes any thumbnail URL not hosted on YouTube's image CDNs over HTTPS.
pub fn peer_track(mut t: Track) -> Option<Track> {
    if !is_video_id(&t.id) || t.stands_for.as_deref().is_some_and(|v| !is_video_id(v)) {
        return None;
    }
    t.thumbs.retain(|th| youtube_image(&th.url));
    Some(t)
}

/// 11 letters, digits, `-` or `_`.
pub fn is_video_id(id: &str) -> bool {
    id.len() == 11 && id.bytes().all(|b| b.is_ascii_alphanumeric() || b == b'-' || b == b'_')
}

/// An https link to one of the hosts YouTube's pictures come from.
pub fn youtube_image(url: &str) -> bool {
    let Some(rest) = url.strip_prefix("https://") else { return false };
    let host = rest.split(['/', '?', '#']).next().unwrap_or_default();
    let ours = |domain: &str| host == domain || host.strip_suffix(domain).is_some_and(|sub| sub.ends_with('.'));
    host.bytes().all(|b| b.is_ascii_alphanumeric() || b == b'.' || b == b'-') && (ours("ytimg.com") || ours("googleusercontent.com") || ours("ggpht.com"))
}

#[derive(Deserialize)]
struct Stamped<T> {
    #[serde(flatten)]
    v: T,
    ts: i64,
}

fn yes() -> bool {
    true
}

/// Why a single WebSocket connection ended.
enum End {
    /// Left, or the room ended: nothing to show or retry.
    Done(Option<CloseCode>),
    /// The server refused us (bad code, full...): show it, don't retry.
    Refused(CloseCode),
    /// Caller requested an immediate reconnect (e.g. network handoff).
    ImmediateReconnect,
    /// The network dropped: try again with exponential backoff.
    Dropped(String),
}

struct Conn {
    code: String,
    server_url: String,
    create: bool,
    name: String,
    initial_permissions: Option<(bool, bool)>,
    on_event: Arc<dyn Fn(CoreEvent) + Send + Sync>,
    /// Server clock minus ours, in ms.
    offset: Arc<AtomicI64>,
    /// Latest measured RTT in ms (`-1` if none yet).
    rtt: Arc<AtomicI64>,
    seq: u64,
}

impl Conn {
    fn emit(&self, e: CoreEvent) {
        (self.on_event)(e);
    }

    fn current_offset(&self) -> i64 {
        self.offset.load(Ordering::Relaxed)
    }

    fn current_rtt(&self) -> Option<i64> {
        let v = self.rtt.load(Ordering::Relaxed);
        (v >= 0).then_some(v)
    }

    fn next_seq(&mut self) -> u64 {
        self.seq = self.seq.saturating_add(1);
        self.seq
    }

    /// When (locally) the server time `ts` was.
    fn local_instant(&self, ts: i64) -> Instant {
        let age = ((crate::unix_ms() as i64) + self.current_offset() - ts).clamp(0, 60_000);
        Instant::now() - Duration::from_millis(age as u64)
    }

    async fn run(mut self, mut out: mpsc::UnboundedReceiver<Out>) {
        const BACKOFF_SECS: [u64; 8] = [1, 2, 4, 8, 12, 15, 15, 15];
        let mut retries = 0usize;
        self.emit(CoreEvent::Connecting { code: self.code.clone(), server_url: self.server_url.clone() });
        loop {
            let started = Instant::now();
            let end = self.session(&mut out).await;
            // Drops spread over a long jam shouldn't add up to giving up.
            if started.elapsed() > Duration::from_secs(60) {
                retries = 0;
            }
            match end {
                End::Done(reason) => {
                    if let Some(r) = reason {
                        self.emit(CoreEvent::Closed(r));
                    }
                    return;
                }
                End::Refused(reason) => {
                    self.emit(CoreEvent::Closed(reason));
                    return;
                }
                End::ImmediateReconnect => {
                    self.create = false;
                    retries = 0;
                    self.emit(CoreEvent::Reconnecting { attempt: 1 });
                }
                End::Dropped(e) => {
                    log::warn!("jam: connection dropped: {e}");
                    // The room survives a few minutes without anyone in it; rejoin it.
                    self.create = false;
                    retries += 1;
                    if retries > BACKOFF_SECS.len() {
                        self.emit(CoreEvent::Closed(CloseCode::ConnectionLost));
                        return;
                    }
                    self.emit(CoreEvent::Reconnecting { attempt: retries as u32 });
                    let wait = Duration::from_secs(BACKOFF_SECS[retries - 1]);
                    let sleep = tokio::time::sleep(wait);
                    tokio::pin!(sleep);
                    loop {
                        tokio::select! {
                            _ = &mut sleep => break,
                            msg = out.recv() => match msg {
                                Some(Out::Leave { .. }) | None => return,
                                Some(Out::Reconnect) => break,
                                Some(Out::Text(_)) | Some(Out::PingBurst) => {}
                            }
                        }
                    }
                }
            }
        }
    }

    async fn session(&mut self, out: &mut mpsc::UnboundedReceiver<Out>) -> End {
        let create = if self.create { "1" } else { "0" };
        let url = match url::Url::parse_with_params(
            &format!("{}/jam/{}", self.server_url.trim_end_matches('/'), self.code),
            [("create", create), ("name", &self.name), ("v", "1")],
        ) {
            Ok(u) => u,
            Err(e) => return End::Refused(CloseCode::BadRequest(e.to_string())),
        };

        let ws = match tokio::time::timeout(Duration::from_secs(10), connect_websocket(&url)).await {
            Ok(Ok(ws)) => ws,
            Ok(Err(e)) => return End::Dropped(e.to_string()),
            Err(_) => return End::Dropped("timed out".into()),
        };

        let (mut tx, mut rx) = ws.split();
        let mut keepalive = tokio::time::interval(Duration::from_secs(25));
        keepalive.tick().await;
        // Clock sync: 5 fast pings on join, then a 2-ping refresh every 20 seconds so RTT & offset stay tight.
        let mut sync_tick = tokio::time::interval(Duration::from_millis(200));
        let mut periodic_sync = tokio::time::interval(Duration::from_secs(20));
        periodic_sync.tick().await;
        let mut pings_left = 0u32;
        let mut best_rtt = i64::MAX;
        let mut sync_rounds = 0u32;
        let mut last_rx = Instant::now();

        loop {
            tokio::select! {
                msg = out.recv() => match msg {
                    Some(Out::Text(t)) => {
                        if let Err(e) = tx.send(Message::text(t)).await {
                            return End::Dropped(e.to_string());
                        }
                    }
                    Some(Out::PingBurst) => {
                        best_rtt = i64::MAX;
                        pings_left = pings_left.max(3);
                    }
                    Some(Out::Reconnect) => {
                        let _ = tx.close().await;
                        return End::ImmediateReconnect;
                    }
                    Some(Out::Leave { end_room }) => {
                        if end_room {
                            let _ = tx.send(Message::text(r#"{"t":"end"}"#)).await;
                        }
                        let _ = tx.send(Message::text(r#"{"t":"bye"}"#)).await;
                        let _ = tx.close().await;
                        return End::Done(None);
                    }
                    None => {
                        let _ = tx.send(Message::text(r#"{"t":"bye"}"#)).await;
                        let _ = tx.close().await;
                        return End::Done(None);
                    }
                },
                _ = keepalive.tick() => {
                    // The server answers every ping; silence means the connection is dead.
                    if last_rx.elapsed() > Duration::from_secs(60) {
                        return End::Dropped("no reply from the server".into());
                    }
                    if let Err(e) = tx.send(Message::text("ping")).await {
                        return End::Dropped(e.to_string());
                    }
                }
                _ = periodic_sync.tick() => {
                    sync_rounds = sync_rounds.wrapping_add(1);
                    // Periodically relax best_rtt so network switches (Wi-Fi <-> cellular) converge smoothly.
                    if sync_rounds.is_multiple_of(3) {
                        best_rtt = i64::MAX;
                    }
                    pings_left = pings_left.max(2);
                }
                _ = sync_tick.tick(), if pings_left > 0 => {
                    pings_left -= 1;
                    let _ = tx.send(Message::text(format!(r#"{{"t":"ping","c":{}}}"#, crate::unix_ms()))).await;
                }
                msg = rx.next() => {
                    last_rx = Instant::now();
                    let text = match msg {
                        Some(Ok(Message::Text(t))) => t,
                        Some(Ok(Message::Close(_))) | None => return End::Dropped("closed by server".into()),
                        Some(Ok(_)) => continue,
                        Some(Err(e)) => return End::Dropped(e.to_string()),
                    };
                    if text.as_str() == "pong" {
                        continue;
                    }
                    let Ok(m) = serde_json::from_str::<In>(&text) else {
                        log::warn!("jam: unreadable message {text}");
                        continue;
                    };
                    // What other members sent is checked before anything uses it.
                    let Some(m) = m.checked() else {
                        log::warn!("jam: dropped a message with a song that isn't a YouTube video");
                        continue;
                    };
                    match m {
                        In::Welcome { you, host, control, queue, members, state, tick, now } => {
                            // A first guess until the pings answer.
                            let init_offset = now - (crate::unix_ms() as i64);
                            self.offset.store(init_offset, Ordering::Relaxed);
                            best_rtt = i64::MAX;
                            pings_left = 5;
                            let was_creator = self.create;
                            self.create = false;
                            let is_host = you == host;
                            let (effective_control, effective_queue) = if was_creator
                                && is_host
                                && let Some((want_control, want_queue)) = self.initial_permissions.take()
                                && (want_control != control || want_queue != queue)
                            {
                                let cmd = serde_json::json!({ "t": "control", "on": want_control, "queue": want_queue }).to_string();
                                let _ = tx.send(Message::text(cmd)).await;
                                (want_control, want_queue)
                            } else {
                                (control, queue)
                            };
                            self.emit(CoreEvent::Welcome {
                                code: self.code.clone(),
                                you,
                                host,
                                control: effective_control,
                                queue: effective_queue,
                                members,
                                server_now_ms: now,
                                clock_offset_ms: init_offset,
                                rtt_ms: self.current_rtt(),
                            });
                            if let Some(s) = state {
                                let at = self.local_instant(s.ts);
                                let seq = self.next_seq();
                                self.emit(CoreEvent::State {
                                    state: s.v,
                                    server_ts_ms: s.ts,
                                    local_at: at,
                                    clock_offset_ms: self.current_offset(),
                                    rtt_ms: self.current_rtt(),
                                    seq,
                                });
                            }
                            if let Some(t) = tick {
                                let at = self.local_instant(t.ts);
                                let seq = self.next_seq();
                                self.emit(CoreEvent::Tick {
                                    tick: t.v,
                                    server_ts_ms: t.ts,
                                    local_at: at,
                                    clock_offset_ms: self.current_offset(),
                                    rtt_ms: self.current_rtt(),
                                    seq,
                                });
                            }
                        }
                        In::Members { host, members } => self.emit(CoreEvent::Members { host, members }),
                        In::Control { on, queue } => self.emit(CoreEvent::Control { on, queue }),
                        In::State(s) => {
                            let at = self.local_instant(s.ts);
                            let seq = self.next_seq();
                            self.emit(CoreEvent::State {
                                state: s.v,
                                server_ts_ms: s.ts,
                                local_at: at,
                                clock_offset_ms: self.current_offset(),
                                rtt_ms: self.current_rtt(),
                                seq,
                            });
                        }
                        In::Tick(t) => {
                            let at = self.local_instant(t.ts);
                            let seq = self.next_seq();
                            self.emit(CoreEvent::Tick {
                                tick: t.v,
                                server_ts_ms: t.ts,
                                local_at: at,
                                clock_offset_ms: self.current_offset(),
                                rtt_ms: self.current_rtt(),
                                seq,
                            });
                        }
                        In::Req { from, name, cmd } => self.emit(CoreEvent::Req { from, name, cmd }),
                        In::Pong { c, s } => {
                            let rtt = (crate::unix_ms() as i64) - c;
                            if (0..10_000).contains(&rtt) {
                                let sample_offset = s - (c + rtt / 2);
                                let next_offset = if rtt <= best_rtt {
                                    best_rtt = rtt;
                                    sample_offset
                                } else if rtt <= best_rtt + 40 {
                                    // Smooth minor jitter while staying anchored to low-RTT paths.
                                    let prev = self.current_offset();
                                    (prev * 3 + sample_offset) / 4
                                } else {
                                    self.current_offset()
                                };
                                self.offset.store(next_offset, Ordering::Relaxed);
                                self.rtt.store(rtt, Ordering::Relaxed);
                                self.emit(CoreEvent::ClockSync { clock_offset_ms: next_offset, rtt_ms: rtt });
                            }
                        }
                        In::Error { code, msg } => {
                            match code.as_str() {
                                "denied" => {
                                    let notice = match msg.as_deref() {
                                        Some("Only the host can control playback") => NoticeCode::DeniedPlayback,
                                        Some("The host turned off adding songs") => NoticeCode::DeniedQueue,
                                        Some(m) if !m.eq_ignore_ascii_case("only the host can do that") => NoticeCode::Custom(m.to_owned()),
                                        _ => NoticeCode::DeniedHostOnly,
                                    };
                                    self.emit(CoreEvent::Notice(notice));
                                }
                                "rate" => self.emit(CoreEvent::Notice(NoticeCode::RateLimited)),
                                "not_found" => return End::Refused(CloseCode::NotFound),
                                "taken" => return End::Refused(CloseCode::CodeTaken),
                                "full" => return End::Refused(CloseCode::RoomFull),
                                "bad" => return End::Refused(CloseCode::BadRequest(msg.unwrap_or(code))),
                                _ => return End::Refused(CloseCode::Custom(msg.unwrap_or(code))),
                            }
                        }
                        In::Ended => return End::Done(Some(CloseCode::HostEnded)),
                    }
                }
            }
        }
    }
}

// ------------------------------------------------------------------ WebSocket TLS

#[cfg(feature = "tls-native")]
type WsStream = tokio_tungstenite::WebSocketStream<tokio_tungstenite::MaybeTlsStream<tokio::net::TcpStream>>;

#[cfg(feature = "tls-native")]
async fn connect_websocket(u: &url::Url) -> anyhow::Result<WsStream> {
    let host = u.host_str().unwrap_or_default().to_owned();
    let port = u.port_or_known_default().unwrap_or(443);
    let tcp = crate::proxy::connect(&host, port).await?;
    let (ws, _) = tokio_tungstenite::client_async_tls(u.as_str(), tcp).await?;
    Ok(ws)
}

#[cfg(all(feature = "tls-rustls", not(feature = "tls-native")))]
mod rustls_ws {
    use std::pin::Pin;
    use std::sync::{Arc, OnceLock};
    use std::task::{Context, Poll};

    use rustls::RootCertStore;
    use rustls_pki_types::ServerName;
    use tokio::io::{AsyncRead, AsyncWrite, ReadBuf};
    use tokio::net::TcpStream;
    use tokio_rustls::TlsConnector;
    use tokio_rustls::client::TlsStream;
    use tokio_tungstenite::WebSocketStream;

    pub enum Transport {
        Plain(TcpStream),
        Tls(Box<TlsStream<TcpStream>>),
    }

    impl AsyncRead for Transport {
        fn poll_read(self: Pin<&mut Self>, cx: &mut Context<'_>, buf: &mut ReadBuf<'_>) -> Poll<std::io::Result<()>> {
            match self.get_mut() {
                Self::Plain(s) => Pin::new(s).poll_read(cx, buf),
                Self::Tls(s) => Pin::new(s.as_mut()).poll_read(cx, buf),
            }
        }
    }

    impl AsyncWrite for Transport {
        fn poll_write(self: Pin<&mut Self>, cx: &mut Context<'_>, buf: &[u8]) -> Poll<std::io::Result<usize>> {
            match self.get_mut() {
                Self::Plain(s) => Pin::new(s).poll_write(cx, buf),
                Self::Tls(s) => Pin::new(s.as_mut()).poll_write(cx, buf),
            }
        }

        fn poll_flush(self: Pin<&mut Self>, cx: &mut Context<'_>) -> Poll<std::io::Result<()>> {
            match self.get_mut() {
                Self::Plain(s) => Pin::new(s).poll_flush(cx),
                Self::Tls(s) => Pin::new(s.as_mut()).poll_flush(cx),
            }
        }

        fn poll_shutdown(self: Pin<&mut Self>, cx: &mut Context<'_>) -> Poll<std::io::Result<()>> {
            match self.get_mut() {
                Self::Plain(s) => Pin::new(s).poll_shutdown(cx),
                Self::Tls(s) => Pin::new(s.as_mut()).poll_shutdown(cx),
            }
        }
    }

    fn tls_config() -> Arc<rustls::ClientConfig> {
        static CFG: OnceLock<Arc<rustls::ClientConfig>> = OnceLock::new();
        CFG.get_or_init(|| {
            let mut roots = RootCertStore::empty();
            roots.extend(webpki_roots::TLS_SERVER_ROOTS.iter().cloned());
            // `ring` is intentionally selected on mobile/Android (pure NDK build without CMake/aws-lc-sys).
            #[allow(deprecated)]
            let provider = Arc::new(rustls::crypto::ring::default_provider());
            let cfg = rustls::ClientConfig::builder_with_provider(provider)
                .with_safe_default_protocol_versions()
                .expect("valid TLS protocol versions")
                .with_root_certificates(roots)
                .with_no_client_auth();
            Arc::new(cfg)
        })
        .clone()
    }

    pub async fn connect(u: &url::Url) -> anyhow::Result<WebSocketStream<Transport>> {
        let host = u.host_str().ok_or_else(|| anyhow::anyhow!("missing relay host"))?.to_owned();
        let port = u.port_or_known_default().unwrap_or(if u.scheme() == "wss" { 443 } else { 80 });
        let tcp = crate::proxy::connect(&host, port).await?;
        let transport = if u.scheme() == "wss" {
            let clean_host = host.trim_start_matches('[').trim_end_matches(']').to_owned();
            let server_name = ServerName::try_from(clean_host).map_err(|_| anyhow::anyhow!("invalid TLS server name"))?;
            let tls = TlsConnector::from(tls_config()).connect(server_name, tcp).await?;
            Transport::Tls(Box::new(tls))
        } else {
            Transport::Plain(tcp)
        };
        let (ws, _) = tokio_tungstenite::client_async(u.as_str(), transport).await?;
        Ok(ws)
    }
}

#[cfg(all(feature = "tls-rustls", not(feature = "tls-native")))]
async fn connect_websocket(u: &url::Url) -> anyhow::Result<tokio_tungstenite::WebSocketStream<rustls_ws::Transport>> {
    rustls_ws::connect(u).await
}

#[cfg(not(any(feature = "tls-native", feature = "tls-rustls")))]
async fn connect_websocket(u: &url::Url) -> anyhow::Result<tokio_tungstenite::WebSocketStream<tokio::net::TcpStream>> {
    anyhow::ensure!(u.scheme() == "ws", "TLS feature is disabled; cannot connect to wss://");
    let host = u.host_str().ok_or_else(|| anyhow::anyhow!("missing relay host"))?.to_owned();
    let port = u.port_or_known_default().unwrap_or(80);
    let tcp = crate::proxy::connect(&host, port).await?;
    let (ws, _) = tokio_tungstenite::client_async(u.as_str(), tcp).await?;
    Ok(ws)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn codes() {
        for _ in 0..50 {
            let c = new_code();
            assert_eq!(normalize_code(&c).as_deref(), Some(c.as_str()));
            assert_eq!(normalize_code(&format!("JM{c}")).as_deref(), Some(c.as_str()));
        }
        assert_eq!(normalize_code(" abc-234 ").as_deref(), Some("ABC234"));
        assert_eq!(normalize_code(" jmab-c234 ").as_deref(), Some("ABC234"));
        assert_eq!(normalize_code("JMABC234").as_deref(), Some("ABC234"));
        assert_eq!(normalize_code("JMAB23").as_deref(), Some("JMAB23"));
        assert_eq!(normalize_code("JMJMAB23").as_deref(), Some("JMAB23"));
        assert_eq!(normalize_code("XXAB-C234"), None);
        assert_eq!(normalize_code("JMAB-C23O"), None);
        assert_eq!(normalize_code("JMABC2345"), None);
        assert_eq!(normalize_code("ABC23O"), None);
        assert_eq!(normalize_code("ABC2345"), None);
    }

    #[test]
    fn extracts_codes_from_links_and_text() {
        assert_eq!(extract_room_code("abc-234").as_deref(), Some("ABC234"));
        assert_eq!(extract_room_code("https://grapedjuice.github.io/ytm-rs/jam/?c=abc234").as_deref(), Some("ABC234"));
        assert_eq!(extract_room_code("ytm-rs://jam/abc234").as_deref(), Some("ABC234"));
        assert_eq!(extract_room_code("Join my jam! https://grapedjuice.github.io/ytm-rs/jam/?c=KM9P2Q").as_deref(), Some("KM9P2Q"));
        assert_eq!(extract_room_code("not-a-code"), None);
    }

    #[test]
    fn normalizes_and_validates_server_urls() {
        assert_eq!(normalize_server_url(Some("wss://relay.example.com/")).unwrap(), "wss://relay.example.com");
        assert_eq!(normalize_server_url(Some("https://relay.example.com/custom/")).unwrap(), "wss://relay.example.com/custom");
        assert_eq!(normalize_server_url(Some("http://127.0.0.1:8787")).unwrap(), "ws://127.0.0.1:8787");
        assert!(normalize_server_url(Some("ftp://relay.example.com")).is_err());
        assert!(normalize_server_url(Some("not a url")).is_err());
        assert!(normalize_server_url(Some("wss://relay.example.com?foo=bar")).is_err());
    }

    #[test]
    fn songs_from_the_room_are_checked() {
        let song = |id: &str, thumb: &str| Track {
            id: id.into(),
            thumbs: vec![crate::model::Thumb { url: thumb.into(), width: 60, height: 60 }],
            ..Default::default()
        };
        let ok = "https://i.ytimg.com/vi/dQw4w9WgXcQ/hqdefault.jpg";
        assert!(peer_track(song("dQw4w9WgXcQ", ok)).is_some_and(|t| t.thumbs.len() == 1));
        for id in ["../../../../x", r"C:\Windows\x", r"\\host\share\x", "/tmp/ytmrs-poc", "dQw4w9WgXcQ/", "short", ""] {
            assert!(peer_track(song(id, ok)).is_none(), "{id}");
        }
        for url in [
            r"file://\\host\share\a.jpg",
            "http://i.ytimg.com/vi/x/a.jpg",
            "https://evil.example/a.jpg",
            "https://ytimg.com.evil.example/a.jpg",
            "https://evilytimg.com/a.jpg",
            "https://user@i.ytimg.com/a.jpg",
            "https://i.ytimg.com:8080/a.jpg",
            "https://127.0.0.1/a.jpg",
        ] {
            assert!(peer_track(song("dQw4w9WgXcQ", url)).is_some_and(|t| t.thumbs.is_empty()), "{url}");
        }
        assert!(youtube_image("https://lh3.googleusercontent.com/abc=w120"));
        assert!(youtube_image("https://yt3.ggpht.com/abc"));
        let state = |q: Vec<Track>| RoomState { queue: q, vid: "dQw4w9WgXcQ".into(), ..Default::default() };
        assert!(state(vec![song("dQw4w9WgXcQ", ok)]).checked().is_some());
        assert!(state(vec![song("dQw4w9WgXcQ", ok), song("../x", ok)]).checked().is_none());
        assert!(RoomState { vid: "../x".into(), ..Default::default() }.checked().is_none());
        let req = |track| In::Req { from: "a".into(), name: "Sam".into(), cmd: Cmd::Add { track } };
        assert!(req(song("../../x", ok)).checked().is_none());
        assert!(req(song("dQw4w9WgXcQ", ok)).checked().is_some());
    }

    #[test]
    fn parses_server_messages() {
        let m: In = serde_json::from_str(r#"{"t":"tick","vid":"x","pos":1200,"playing":true,"ts":5}"#).unwrap();
        assert!(matches!(m, In::Tick(Stamped { ts: 5, .. })));
        let m: In = serde_json::from_str(r#"{"t":"req","from":"a","name":"Sam","cmd":{"k":"seek","pos":3000}}"#).unwrap();
        assert!(matches!(m, In::Req { cmd: Cmd::Seek { pos: 3000 }, .. }));
        let m: In = serde_json::from_str(r#"{"t":"welcome","you":"a","host":"a","control":false,"members":[{"id":"a","name":"Sam"}],"state":null,"tick":null,"now":1}"#).unwrap();
        assert!(matches!(m, In::Welcome { .. }));
    }

    #[test]
    fn a_states_cap_survives_the_relays_stamp() {
        let cap = |extra: &str| {
            let m: In = serde_json::from_str(&format!(r#"{{"t":"state","queue":[],"index":0,"by":{{}},"vid":"","pos":0,"playing":false,"ts":5{extra}}}"#)).unwrap();
            let Some(In::State(s)) = m.checked() else { panic!("not a state") };
            s.v.guest_waiting
        };
        assert_eq!(cap(""), GuestCap::songs(5));
        assert_eq!(cap(r#","guest_waiting":null"#), GuestCap::UNLIMITED);
        assert_eq!(cap(r#","guest_waiting":20"#), GuestCap::songs(20));
    }
}
