//! UniFFI bridge exposing `ytm-core` to Android (Kotlin) without a manual `.udl` file.
//!
//! Async `ytm-core` operations are executed on an internal multi-threaded Tokio runtime
//! stored in a process-wide [`OnceLock`], so foreign callers invoke plain blocking FFI
//! functions (typically from `Dispatchers.IO` on Kotlin).

use std::fmt;
use std::path::PathBuf;
use std::sync::{Arc, OnceLock, RwLock};

use ytm_core::locale::Locale;
use ytm_core::lyrics::{self, Line, Lyrics, LyricsSet, Part};
use ytm_core::model::{self, Link, Track};
use ytm_core::resolver::{MobileStream, MobileStreamKind};
use ytm_core::{CoreClient, CoreConfig, innertube, proxy, ytmapi};

uniffi::setup_scaffolding!();

/// Process-wide Tokio runtime shared by all FFI calls.
fn runtime() -> Result<&'static tokio::runtime::Runtime, FfiError> {
    static RT: OnceLock<Result<tokio::runtime::Runtime, String>> = OnceLock::new();
    match RT.get_or_init(|| {
        tokio::runtime::Builder::new_multi_thread()
            .worker_threads(2)
            .thread_name("ytm-ffi")
            .enable_all()
            .build()
            .map_err(|e| format!("failed to start Tokio runtime: {e}"))
    }) {
        Ok(rt) => Ok(rt),
        Err(msg) => Err(FfiError::Init { msg: msg.clone() }),
    }
}

static DEFAULT_CLIENT: RwLock<Option<Arc<CoreClient>>> = RwLock::new(None);

fn default_client() -> Result<Arc<CoreClient>, FfiError> {
    if let Some(c) = DEFAULT_CLIENT.read().unwrap_or_else(|e| e.into_inner()).as_ref() {
        return Ok(c.clone());
    }
    let mut slot = DEFAULT_CLIENT.write().unwrap_or_else(|e| e.into_inner());
    if let Some(c) = slot.as_ref() {
        return Ok(c.clone());
    }
    let base = std::env::temp_dir().join("ytm-ffi");
    let cfg = CoreConfig::new(base.join("data"), base.join("cache"));
    let client = Arc::new(CoreClient::new(cfg).map_err(|e| FfiError::Init { msg: format!("{e:#}") })?);
    *slot = Some(client.clone());
    Ok(client)
}

/// Configuration passed from Android (`filesDir`, `cacheDir`, locale, time zone).
#[derive(Clone, Debug, uniffi::Record)]
pub struct FfiConfig {
    pub data_dir: String,
    pub cache_dir: String,
    /// Content language code (e.g. `"en"`, `"id"`, `"ja"`). Unknown codes fall back to `"en"`.
    pub hl: String,
    /// Content country code (e.g. `"US"`, `"ID"`, `"JP"`). Unknown codes fall back to `"US"`.
    pub gl: String,
    /// Optional IANA time zone name (e.g. `"Asia/Jakarta"`).
    pub time_zone: Option<String>,
    /// Optional UTC offset in minutes (e.g. `420` for UTC+7). Defaults to `0` when `time_zone` is set.
    pub utc_offset_minutes: Option<i32>,
}

/// Song metadata returned from search or radio.
#[derive(Clone, Debug, PartialEq, Eq, uniffi::Record)]
pub struct FfiTrack {
    pub id: String,
    pub title: String,
    pub artists: Vec<String>,
    pub artist_line: String,
    pub album: Option<String>,
    pub duration_secs: Option<u32>,
    /// High-resolution square cover URL suitable for Coil / ExoPlayer artwork.
    pub thumbnail_url: Option<String>,
    pub explicit: bool,
}

/// Transport type of a resolved audio stream.
#[derive(Clone, Copy, Debug, PartialEq, Eq, uniffi::Enum)]
pub enum FfiStreamKind {
    Progressive,
    Hls,
}

/// Playable audio stream URL and required HTTP metadata for ExoPlayer.
#[derive(Clone, Debug, PartialEq, uniffi::Record)]
pub struct FfiStreamInfo {
    pub url: String,
    pub kind: FfiStreamKind,
    pub mime_type: String,
    /// Must be sent as the `User-Agent` header when ExoPlayer fetches `url`.
    pub user_agent: String,
    pub duration_ms: u64,
    pub content_length: Option<u64>,
    /// Loudness in dB relative to YouTube's -14 LUFS target (positive = louder).
    pub loudness_db: Option<f32>,
    /// Unix timestamp (seconds) from the URL's `expire=` query parameter, if present.
    pub expires_at_unix: Option<u64>,
}

/// Synchronization granularity of a lyrics source.
#[derive(Clone, Copy, Debug, PartialEq, Eq, uniffi::Enum)]
pub enum FfiLyricsSync {
    None,
    Line,
    Word,
}

/// Timed syllable or word inside a synced lyric line.
#[derive(Clone, Debug, PartialEq, Eq, uniffi::Record)]
pub struct FfiLyricPart {
    pub start_ms: i32,
    pub dur_ms: i32,
    pub text: String,
    pub is_background: bool,
}

/// Single line of lyrics.
#[derive(Clone, Debug, PartialEq, Eq, uniffi::Record)]
pub struct FfiLyricLine {
    pub start_ms: i32,
    pub dur_ms: i32,
    pub text: String,
    pub parts: Vec<FfiLyricPart>,
    pub instrumental: bool,
}

/// Lyrics returned by a single provider (e.g. Better Lyrics, Unison, LRCLib, YouTube Music).
#[derive(Clone, Debug, PartialEq, Eq, uniffi::Record)]
pub struct FfiLyricsSource {
    pub provider_key: String,
    pub provider_name: String,
    pub sync: FfiLyricsSync,
    pub lines: Vec<FfiLyricLine>,
    pub language: Option<String>,
    pub songwriters: Vec<String>,
}

/// Lyrics result for a track, including the top-priority source and all alternates.
#[derive(Clone, Debug, PartialEq, Eq, uniffi::Record)]
pub struct FfiLyrics {
    /// Highest-priority lyrics source available, if any.
    pub primary: Option<FfiLyricsSource>,
    /// Every lyrics source found for this track, ordered by provider priority.
    pub sources: Vec<FfiLyricsSource>,
}

/// Structured error crossed over UniFFI to Kotlin.
#[derive(Debug, PartialEq, Eq, uniffi::Error)]
pub enum FfiError {
    Init { msg: String },
    Network { msg: String },
    Unplayable { status: String, reason: String },
    RateLimited { msg: String },
    Api { status: u16, msg: String },
    Internal { msg: String },
}

impl fmt::Display for FfiError {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        match self {
            Self::Init { msg } => write!(f, "initialization error: {msg}"),
            Self::Network { msg } => write!(f, "network error: {msg}"),
            Self::Unplayable { status, reason } => write!(f, "unplayable ({status}): {reason}"),
            Self::RateLimited { msg } => write!(f, "rate limited: {msg}"),
            Self::Api { status, msg } if msg.is_empty() => write!(f, "API error (HTTP {status})"),
            Self::Api { status, msg } => write!(f, "API error (HTTP {status}): {msg}"),
            Self::Internal { msg } => write!(f, "{msg}"),
        }
    }
}

impl std::error::Error for FfiError {}

fn map_error(e: anyhow::Error) -> FfiError {
    if let Some(refused) = e.downcast_ref::<innertube::Refused>() {
        return FfiError::Unplayable { status: refused.status.clone(), reason: refused.reason.clone() };
    }
    if let Some(api) = e.downcast_ref::<ytmapi::ApiError>() {
        if api.status == 429 {
            return FfiError::RateLimited { msg: api.to_string() };
        }
        return FfiError::Api { status: api.status, msg: api.msg.clone() };
    }
    let msg = format!("{e:#}");
    let lower = msg.to_ascii_lowercase();
    if lower.contains("dns") || lower.contains("connect") || lower.contains("timed out") || lower.contains("timeout") || lower.contains("network") {
        return FfiError::Network { msg };
    }
    FfiError::Internal { msg }
}

fn to_core_config(cfg: FfiConfig) -> CoreConfig {
    let hl = (!cfg.hl.trim().is_empty()).then_some(cfg.hl.as_str());
    let gl = (!cfg.gl.trim().is_empty()).then_some(cfg.gl.as_str());
    let time_zone = cfg.time_zone.filter(|tz| !tz.trim().is_empty()).map(|tz| (tz, cfg.utc_offset_minutes.unwrap_or(0)));
    CoreConfig {
        data_dir: PathBuf::from(cfg.data_dir),
        cache_dir: PathBuf::from(cfg.cache_dir),
        locale: Locale::from_codes(hl, gl),
        time_zone,
        proxy: proxy::Setting::Off,
    }
}

fn to_ffi_track(t: Track) -> FfiTrack {
    let artist_line = t.artist_line();
    let thumbnail_url = model::pick(&t.thumbs, 226).map(|u| model::sized(u, 544));
    FfiTrack {
        id: t.id,
        title: t.title,
        artists: t.artists.into_iter().map(|a| a.name).collect(),
        artist_line,
        album: t.album.map(|a| a.name),
        duration_secs: t.duration,
        thumbnail_url,
        explicit: t.explicit,
    }
}

fn to_ffi_stream(s: MobileStream) -> FfiStreamInfo {
    FfiStreamInfo {
        url: s.url,
        kind: match s.kind {
            MobileStreamKind::Progressive => FfiStreamKind::Progressive,
            MobileStreamKind::Hls => FfiStreamKind::Hls,
        },
        mime_type: s.mime_type,
        user_agent: s.user_agent,
        duration_ms: s.duration_ms,
        content_length: s.content_length,
        loudness_db: s.loudness_db,
        expires_at_unix: s.expires_at_unix,
    }
}

fn to_ffi_part(p: Part) -> FfiLyricPart {
    FfiLyricPart { start_ms: p.start, dur_ms: p.dur, text: p.text, is_background: p.bg }
}

fn to_ffi_line(l: Line) -> FfiLyricLine {
    FfiLyricLine {
        start_ms: l.start,
        dur_ms: l.dur,
        text: l.text,
        parts: l.parts.into_iter().map(to_ffi_part).collect(),
        instrumental: l.instrumental,
    }
}

fn to_ffi_lyrics_source(l: Lyrics) -> FfiLyricsSource {
    FfiLyricsSource {
        provider_key: l.provider.key().to_owned(),
        provider_name: l.provider.name().to_owned(),
        sync: match l.sync {
            lyrics::Sync::None => FfiLyricsSync::None,
            lyrics::Sync::Line => FfiLyricsSync::Line,
            lyrics::Sync::Word => FfiLyricsSync::Word,
        },
        lines: l.lines.into_iter().map(to_ffi_line).collect(),
        language: l.language,
        songwriters: l.songwriters,
    }
}

fn to_ffi_lyrics(set: LyricsSet) -> FfiLyrics {
    let sources: Vec<FfiLyricsSource> = set.sources.into_iter().map(to_ffi_lyrics_source).collect();
    let primary = sources.first().cloned();
    FfiLyrics { primary, sources }
}

fn build_lyrics_track(video_id: String, title: String, artist: String, album: Option<String>, duration_secs: Option<u32>) -> Track {
    let artists = artist
        .split([',', '&'])
        .map(str::trim)
        .filter(|s| !s.is_empty())
        .map(|name| Link { name: name.to_owned(), id: None })
        .collect();
    Track {
        id: video_id,
        title,
        artists,
        album: album.filter(|a| !a.trim().is_empty()).map(|name| Link { name, id: None }),
        duration: duration_secs,
        ..Default::default()
    }
}

/// Stateful client handle for object-oriented Kotlin usage alongside the top-level API.
#[derive(uniffi::Object)]
pub struct YtmClient {
    inner: Arc<CoreClient>,
}

#[uniffi::export]
impl YtmClient {
    #[uniffi::constructor]
    pub fn new(config: FfiConfig) -> Result<Arc<Self>, FfiError> {
        let client = CoreClient::new(to_core_config(config)).map_err(|e| FfiError::Init { msg: format!("{e:#}") })?;
        Ok(Arc::new(Self { inner: Arc::new(client) }))
    }

    pub fn search_tracks(&self, query: String) -> Result<Vec<FfiTrack>, FfiError> {
        let rt = runtime()?;
        let tracks = rt.block_on(self.inner.search_songs(&query)).map_err(map_error)?;
        Ok(tracks.into_iter().map(to_ffi_track).collect())
    }

    pub fn get_stream_url(&self, video_id: String) -> Result<FfiStreamInfo, FfiError> {
        self.get_stream_url_with_options(video_id, false)
    }

    pub fn get_stream_url_with_options(&self, video_id: String, prefer_hls: bool) -> Result<FfiStreamInfo, FfiError> {
        let rt = runtime()?;
        let stream = rt.block_on(self.inner.resolve_stream(&video_id, prefer_hls)).map_err(map_error)?;
        Ok(to_ffi_stream(stream))
    }

    pub fn get_lyrics(&self, video_id: String, title: String, artist: String) -> Result<FfiLyrics, FfiError> {
        self.get_lyrics_detailed(video_id, title, artist, None, None)
    }

    pub fn get_lyrics_detailed(&self, video_id: String, title: String, artist: String, album: Option<String>, duration_secs: Option<u32>) -> Result<FfiLyrics, FfiError> {
        let rt = runtime()?;
        let track = build_lyrics_track(video_id, title, artist, album, duration_secs);
        let set = rt.block_on(self.inner.lyrics(&track)).map_err(map_error)?;
        Ok(to_ffi_lyrics(set))
    }

    pub fn get_radio(&self, video_id: String, limit: u32) -> Result<Vec<FfiTrack>, FfiError> {
        let rt = runtime()?;
        let tracks = rt.block_on(self.inner.radio(&video_id, limit as usize)).map_err(map_error)?;
        Ok(tracks.into_iter().map(to_ffi_track).collect())
    }

    pub fn get_suggestions(&self, input: String) -> Result<Vec<String>, FfiError> {
        let rt = runtime()?;
        let (terms, _) = rt.block_on(self.inner.suggestions(&input)).map_err(map_error)?;
        Ok(terms.into_iter().map(|s| s.text).collect())
    }
}

/// Configure the process-wide default client (call once from Android `Application.onCreate`).
#[uniffi::export]
pub fn init_client(config: FfiConfig) -> Result<(), FfiError> {
    let client = Arc::new(CoreClient::new(to_core_config(config)).map_err(|e| FfiError::Init { msg: format!("{e:#}") })?);
    *DEFAULT_CLIENT.write().unwrap_or_else(|e| e.into_inner()) = Some(client);
    Ok(())
}

/// Search YouTube Music songs by query string.
#[uniffi::export]
pub fn search_tracks(query: String) -> Result<Vec<FfiTrack>, FfiError> {
    let client = default_client()?;
    let rt = runtime()?;
    let tracks = rt.block_on(client.search_songs(&query)).map_err(map_error)?;
    Ok(tracks.into_iter().map(to_ffi_track).collect())
}

/// Extract a playable stream URL (progressive Opus/AAC, falling back to HLS or iOS Producer).
#[uniffi::export]
pub fn get_stream_url(video_id: String) -> Result<FfiStreamInfo, FfiError> {
    get_stream_url_with_options(video_id, false)
}

/// Extract a playable stream URL, optionally preferring HLS (`itag 234`) first.
#[uniffi::export]
pub fn get_stream_url_with_options(video_id: String, prefer_hls: bool) -> Result<FfiStreamInfo, FfiError> {
    let client = default_client()?;
    let rt = runtime()?;
    let stream = rt.block_on(client.resolve_stream(&video_id, prefer_hls)).map_err(map_error)?;
    Ok(to_ffi_stream(stream))
}

/// Fetch synced and plain lyrics for a track.
#[uniffi::export]
pub fn get_lyrics(video_id: String, title: String, artist: String) -> Result<FfiLyrics, FfiError> {
    get_lyrics_detailed(video_id, title, artist, None, None)
}

/// Fetch synced and plain lyrics with optional album and duration metadata (improves synced matching & disk caching).
#[uniffi::export]
pub fn get_lyrics_detailed(video_id: String, title: String, artist: String, album: Option<String>, duration_secs: Option<u32>) -> Result<FfiLyrics, FfiError> {
    let client = default_client()?;
    let rt = runtime()?;
    let track = build_lyrics_track(video_id, title, artist, album, duration_secs);
    let set = rt.block_on(client.lyrics(&track)).map_err(map_error)?;
    Ok(to_ffi_lyrics(set))
}

/// Fetch radio / "Up next" recommendations seeded from `video_id`.
#[uniffi::export]
pub fn get_radio(video_id: String, limit: u32) -> Result<Vec<FfiTrack>, FfiError> {
    let client = default_client()?;
    let rt = runtime()?;
    let tracks = rt.block_on(client.radio(&video_id, limit as usize)).map_err(map_error)?;
    Ok(tracks.into_iter().map(to_ffi_track).collect())
}

/// Fetch search query autocomplete suggestions.
#[uniffi::export]
pub fn get_suggestions(input: String) -> Result<Vec<String>, FfiError> {
    let client = default_client()?;
    let rt = runtime()?;
    let (terms, _) = rt.block_on(client.suggestions(&input)).map_err(map_error)?;
    Ok(terms.into_iter().map(|s| s.text).collect())
}

#[cfg(test)]
mod tests {
    use super::*;
    use ytm_core::model::Thumb;

    #[test]
    fn maps_track_to_ffi_with_sized_thumbnail() {
        let track = Track {
            id: "dQw4w9WgXcQ".into(),
            title: "Never Gonna Give You Up".into(),
            artists: vec![Link { name: "Rick Astley".into(), id: Some("UC1".into()) }],
            album: Some(Link { name: "Whenever You Need Somebody".into(), id: Some("MPRE1".into()) }),
            duration: Some(213),
            thumbs: vec![Thumb { url: "https://lh3.googleusercontent.com/cover=w120-h120-l90-rj".into(), width: 120, height: 120 }],
            explicit: false,
            ..Default::default()
        };
        let ffi = to_ffi_track(track);
        assert_eq!(ffi.id, "dQw4w9WgXcQ");
        assert_eq!(ffi.artists, vec!["Rick Astley"]);
        assert_eq!(ffi.artist_line, "Rick Astley");
        assert_eq!(ffi.album.as_deref(), Some("Whenever You Need Somebody"));
        assert_eq!(ffi.duration_secs, Some(213));
        assert_eq!(ffi.thumbnail_url.as_deref(), Some("https://lh3.googleusercontent.com/cover=w544-h544-l90-rj"));
    }

    #[test]
    fn maps_lyrics_set_to_ffi_preserving_primary_and_words() {
        let set = LyricsSet {
            sources: vec![Lyrics {
                lines: vec![Line {
                    start: 1000,
                    dur: 2500,
                    text: "hello world".into(),
                    parts: vec![
                        Part { start: 1000, dur: 1000, text: "hello ".into(), bg: false },
                        Part { start: 2000, dur: 1500, text: "world".into(), bg: false },
                    ],
                    ..Default::default()
                }],
                sync: lyrics::Sync::Word,
                provider: lyrics::Provider::BLyricsRich,
                language: Some("en".into()),
                songwriters: vec!["Writer".into()],
                unison: None,
            }],
        };
        let ffi = to_ffi_lyrics(set);
        let primary = ffi.primary.expect("primary lyrics");
        assert_eq!(primary.provider_key, "bLyrics-richsynced");
        assert_eq!(primary.provider_name, "Better Lyrics");
        assert_eq!(primary.sync, FfiLyricsSync::Word);
        assert_eq!(primary.lines.len(), 1);
        assert_eq!(primary.lines[0].parts.len(), 2);
        assert_eq!(ffi.sources.len(), 1);
    }

    #[test]
    fn maps_errors_into_structured_variants() {
        let refused: anyhow::Error = innertube::Refused { status: "LOGIN_REQUIRED".into(), reason: "Sign in".into() }.into();
        assert_eq!(map_error(refused), FfiError::Unplayable { status: "LOGIN_REQUIRED".into(), reason: "Sign in".into() });

        let limited: anyhow::Error = ytmapi::ApiError { status: 429, msg: "Too many".into() }.into();
        assert!(matches!(map_error(limited), FfiError::RateLimited { .. }));

        let api_err: anyhow::Error = ytmapi::ApiError { status: 500, msg: "Oops".into() }.into();
        assert_eq!(map_error(api_err), FfiError::Api { status: 500, msg: "Oops".into() });
    }

    #[test]
    fn initializes_client_and_tokio_runtime() {
        let base = std::env::temp_dir().join(format!("ytm-ffi-init-test-{}", std::process::id()));
        let cfg = FfiConfig {
            data_dir: base.join("data").to_string_lossy().into_owned(),
            cache_dir: base.join("cache").to_string_lossy().into_owned(),
            hl: "id".into(),
            gl: "ID".into(),
            time_zone: Some("Asia/Jakarta".into()),
            utc_offset_minutes: Some(420),
        };
        init_client(cfg.clone()).unwrap();
        let client = YtmClient::new(cfg).unwrap();
        assert_eq!(client.inner.api().locale(), Locale { hl: "id", gl: "ID" });
        let sum = runtime().unwrap().block_on(async { 2 + 2 });
        assert_eq!(sum, 4);
        let _ = std::fs::remove_dir_all(&base);
    }
}
