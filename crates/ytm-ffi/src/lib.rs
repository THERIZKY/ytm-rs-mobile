//! UniFFI bridge exposing `ytm-core` to Android (Kotlin) without a manual `.udl` file.
//!
//! Async `ytm-core` operations are executed on an internal multi-threaded Tokio runtime
//! stored in a process-wide [`OnceLock`], so foreign callers invoke plain blocking FFI
//! functions (typically from `Dispatchers.IO` on Kotlin).

use std::collections::HashSet;
use std::fmt;
use std::path::PathBuf;
use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::{Arc, OnceLock, RwLock};

use ytm_core::client::AllSearchResults;
use ytm_core::jam::{self, CloseCode, Cmd, CoreEvent, GuestCap, JamClient, JamConfig, Member, NoticeCode, RoomState, Tick};
use ytm_core::locale::Locale;
use ytm_core::lyrics::{self, Line, Lyrics, LyricsSet, Part};
use ytm_core::model::{self, Card, Link, Target, Thumb, Track};
use ytm_core::pages::{ArtistPage, Collection};
use ytm_core::resolver::{MobileStream, MobileStreamKind};
use ytm_core::{CoreClient, CoreConfig, innertube, proxy, ytm, ytmapi};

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

/// Song metadata returned from search, radio, artist pages, or collections.
#[derive(Clone, Debug, PartialEq, Eq, uniffi::Record)]
pub struct FfiTrack {
    pub id: String,
    pub title: String,
    pub artists: Vec<String>,
    pub artist_line: String,
    /// Browse ID (`UC...`) of the primary clickable artist, if known.
    pub artist_browse_id: Option<String>,
    pub album: Option<String>,
    pub duration_secs: Option<u32>,
    /// High-resolution square cover URL suitable for Coil / ExoPlayer artwork.
    pub thumbnail_url: Option<String>,
    pub explicit: bool,
}

/// Entity type represented by a search Top Result card.
#[derive(Clone, Copy, Debug, PartialEq, Eq, uniffi::Enum)]
pub enum FfiTopResultKind {
    Artist,
    Album,
    Playlist,
    Song,
}

/// Top Result card returned at the top of categorized search results.
#[derive(Clone, Debug, PartialEq, Eq, uniffi::Record)]
pub struct FfiTopResult {
    pub kind: FfiTopResultKind,
    /// Browse ID (`UC...`, `MPRE...`, `PL...`, etc.) for artists, albums, and playlists.
    pub browse_id: Option<String>,
    /// Video ID for song top results.
    pub video_id: Option<String>,
    pub title: String,
    pub subtitle: String,
    pub thumbnail_url: Option<String>,
    /// Full track payload when `kind == Song`.
    pub track: Option<FfiTrack>,
    /// Featured songs embedded inside the Top Result card (e.g. top songs for an artist).
    pub featured_tracks: Vec<FfiTrack>,
}

/// Compact artist card returned in search results or similar-artist shelves.
#[derive(Clone, Debug, PartialEq, Eq, uniffi::Record)]
pub struct FfiArtistItem {
    pub browse_id: String,
    pub name: String,
    pub subtitle: String,
    pub thumbnail_url: Option<String>,
}

/// Compact album / single / EP card returned in search results or artist discographies.
#[derive(Clone, Debug, PartialEq, Eq, uniffi::Record)]
pub struct FfiAlbumItem {
    pub browse_id: String,
    pub title: String,
    pub subtitle: String,
    pub thumbnail_url: Option<String>,
}

/// Compact playlist card returned in search results or artist pages.
#[derive(Clone, Debug, PartialEq, Eq, uniffi::Record)]
pub struct FfiPlaylistItem {
    pub browse_id: String,
    pub title: String,
    pub subtitle: String,
    pub thumbnail_url: Option<String>,
}

/// Categorized search response mirroring YouTube Music Mobile.
#[derive(Clone, Debug, PartialEq, Eq, uniffi::Record)]
pub struct FfiSearchResults {
    pub top_result: Option<FfiTopResult>,
    pub songs: Vec<FfiTrack>,
    pub videos: Vec<FfiTrack>,
    pub artists: Vec<FfiArtistItem>,
    pub albums: Vec<FfiAlbumItem>,
    pub playlists: Vec<FfiPlaylistItem>,
}

/// Full artist profile returned by `get_artist_details`.
#[derive(Clone, Debug, PartialEq, Eq, uniffi::Record)]
pub struct FfiArtistDetails {
    pub browse_id: String,
    pub name: String,
    /// Formatted monthly audience or subscriber count (e.g. `"253K monthly audience"`).
    pub subtitle: String,
    /// Compact subscriber count label (e.g. `"83.1K"`), if reported by YouTube Music.
    pub subscribers_text: Option<String>,
    pub description: Option<String>,
    /// Wide banner image URL for the full-bleed artist hero header.
    pub banner_url: Option<String>,
    /// Square portrait fallback URL.
    pub thumbnail_url: Option<String>,
    pub top_songs: Vec<FfiTrack>,
    pub albums: Vec<FfiAlbumItem>,
    pub playlists: Vec<FfiPlaylistItem>,
    pub similar_artists: Vec<FfiArtistItem>,
}

/// Full album or playlist page returned by `get_playlist_or_album`.
#[derive(Clone, Debug, PartialEq, Eq, uniffi::Record)]
pub struct FfiCollectionDetails {
    pub browse_id: String,
    pub is_album: bool,
    pub title: String,
    pub subtitle: String,
    pub description: Option<String>,
    pub thumbnail_url: Option<String>,
    pub tracks: Vec<FfiTrack>,
}

/// Transport type of a resolved audio stream.
#[derive(Clone, Copy, Debug, PartialEq, Eq, uniffi::Enum)]
pub enum FfiStreamKind {
    Progressive,
    Hls,
}

/// Preferred audio quality tier when resolving streams.
#[derive(Clone, Copy, Debug, PartialEq, Eq, uniffi::Enum)]
pub enum FfiAudioQuality {
    Low,
    Normal,
    High,
}

impl From<FfiAudioQuality> for innertube::AudioQuality {
    fn from(value: FfiAudioQuality) -> Self {
        match value {
            FfiAudioQuality::Low => Self::Low,
            FfiAudioQuality::Normal => Self::Normal,
            FfiAudioQuality::High => Self::High,
        }
    }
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

/// Translation shipped with a lyric line, tagged by language code.
#[derive(Clone, Debug, PartialEq, Eq, uniffi::Record)]
pub struct FfiLyricTranslation {
    pub language: String,
    pub text: String,
}

/// Single line of lyrics.
#[derive(Clone, Debug, PartialEq, Eq, uniffi::Record)]
pub struct FfiLyricLine {
    pub start_ms: i32,
    pub dur_ms: i32,
    pub text: String,
    pub parts: Vec<FfiLyricPart>,
    pub agent: Option<String>,
    pub instrumental: bool,
    pub romanization: Option<String>,
    pub timed_roman: Vec<FfiLyricPart>,
    pub translations: Vec<FfiLyricTranslation>,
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
    if ytmapi::is_bot_check_error(&e) {
        return FfiError::RateLimited { msg: proxy::BotCheck.to_string() };
    }
    if let Some(unavail) = e.downcast_ref::<ytmapi::Unavailable>() {
        return FfiError::Api { status: 451, msg: unavail.to_string() };
    }
    if let Some(refused) = e.downcast_ref::<innertube::Refused>() {
        return FfiError::Unplayable { status: refused.status.clone(), reason: refused.reason.clone() };
    }
    if let Some(api) = e.downcast_ref::<ytmapi::ApiError>() {
        if api.status == 429 {
            return FfiError::RateLimited { msg: api.to_string() };
        }
        return FfiError::Api { status: api.status, msg: api.msg.clone() };
    }
    if ytmapi::is_network_error(&e) {
        return FfiError::Network { msg: format!("{e:#}") };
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

fn pick_square_thumb(thumbs: &[Thumb]) -> Option<String> {
    model::pick(thumbs, 226).map(|u| model::sized(u, 544))
}

fn pick_banner_thumb(thumbs: &[Thumb]) -> Option<String> {
    thumbs.iter().max_by_key(|t| t.width).map(|t| t.url.clone())
}

fn format_compact_count(n: u64) -> String {
    if n >= 1_000_000_000 {
        let v = n as f64 / 1_000_000_000.0;
        if v >= 10.0 { format!("{v:.0}B") } else { format!("{v:.1}B").replace(".0B", "B") }
    } else if n >= 1_000_000 {
        let v = n as f64 / 1_000_000.0;
        if v >= 10.0 { format!("{v:.0}M") } else { format!("{v:.1}M").replace(".0M", "M") }
    } else if n >= 1_000 {
        let v = n as f64 / 1_000.0;
        if v >= 100.0 { format!("{v:.0}K") } else { format!("{v:.1}K").replace(".0K", "K") }
    } else {
        n.to_string()
    }
}

fn to_ffi_track(t: Track) -> FfiTrack {
    let artist_line = t.artist_line();
    let artist_browse_id = t.first_artist_id().map(str::to_owned);
    let thumbnail_url = pick_square_thumb(&t.thumbs);
    FfiTrack {
        id: t.id,
        title: t.title,
        artists: t.artists.into_iter().map(|a| a.name).collect(),
        artist_line,
        artist_browse_id,
        album: t.album.map(|a| a.name),
        duration_secs: t.duration,
        thumbnail_url,
        explicit: t.explicit,
    }
}

fn to_ffi_artist_item(c: Card) -> Option<FfiArtistItem> {
    let Target::Artist(browse_id) = c.target else { return None };
    Some(FfiArtistItem {
        browse_id,
        name: c.title,
        subtitle: c.subtitle,
        thumbnail_url: pick_square_thumb(&c.thumbs),
    })
}

fn to_ffi_album_item(c: Card) -> Option<FfiAlbumItem> {
    let Target::Album(browse_id) = c.target else { return None };
    Some(FfiAlbumItem {
        browse_id,
        title: c.title,
        subtitle: c.subtitle,
        thumbnail_url: pick_square_thumb(&c.thumbs),
    })
}

fn to_ffi_playlist_item(c: Card) -> Option<FfiPlaylistItem> {
    let Target::Playlist(browse_id) = c.target else { return None };
    Some(FfiPlaylistItem {
        browse_id,
        title: c.title,
        subtitle: c.subtitle,
        thumbnail_url: pick_square_thumb(&c.thumbs),
    })
}

fn to_ffi_top_result(top: ytm::TopResult) -> FfiTopResult {
    let thumbnail_url = pick_square_thumb(&top.thumbs);
    let featured_tracks = top.featured_tracks.into_iter().map(to_ffi_track).collect();
    match top.target {
        Target::Artist(id) => FfiTopResult {
            kind: FfiTopResultKind::Artist,
            browse_id: Some(id),
            video_id: None,
            title: top.title,
            subtitle: top.subtitle,
            thumbnail_url,
            track: None,
            featured_tracks,
        },
        Target::Album(id) => FfiTopResult {
            kind: FfiTopResultKind::Album,
            browse_id: Some(id),
            video_id: None,
            title: top.title,
            subtitle: top.subtitle,
            thumbnail_url,
            track: None,
            featured_tracks,
        },
        Target::Playlist(id) => FfiTopResult {
            kind: FfiTopResultKind::Playlist,
            browse_id: Some(id),
            video_id: None,
            title: top.title,
            subtitle: top.subtitle,
            thumbnail_url,
            track: None,
            featured_tracks,
        },
        Target::Song(t) => {
            let video_id = t.id.clone();
            let ffi_track = to_ffi_track(t);
            let thumb = thumbnail_url.or_else(|| ffi_track.thumbnail_url.clone());
            FfiTopResult {
                kind: FfiTopResultKind::Song,
                browse_id: None,
                video_id: Some(video_id),
                title: top.title,
                subtitle: top.subtitle,
                thumbnail_url: thumb,
                track: Some(ffi_track),
                featured_tracks,
            }
        }
    }
}

fn to_ffi_search_results(res: AllSearchResults) -> FfiSearchResults {
    FfiSearchResults {
        top_result: res.top_result.map(to_ffi_top_result),
        songs: res.songs.into_iter().map(to_ffi_track).collect(),
        videos: res.videos.into_iter().map(to_ffi_track).collect(),
        artists: res.artists.into_iter().filter_map(to_ffi_artist_item).collect(),
        albums: res.albums.into_iter().filter_map(to_ffi_album_item).collect(),
        playlists: res.playlists.into_iter().filter_map(to_ffi_playlist_item).collect(),
    }
}

fn to_ffi_artist_details(page: ArtistPage) -> FfiArtistDetails {
    let subtitle = if let Some(audience) = page.monthly_audience {
        format!("{} monthly audience", format_compact_count(audience))
    } else if let Some(subs) = page.subscribers {
        format!("{} subscribers", format_compact_count(subs))
    } else {
        "Artist".into()
    };
    let subscribers_text = page.subscribers.map(format_compact_count);
    let banner_url = pick_banner_thumb(&page.banner);
    let thumbnail_url = pick_square_thumb(&page.banner);

    let mut seen_albums = HashSet::new();
    let albums: Vec<FfiAlbumItem> = page
        .releases
        .into_iter()
        .flat_map(|shelf| shelf.cards)
        .filter_map(to_ffi_album_item)
        .filter(|a| seen_albums.insert(a.browse_id.clone()))
        .collect();

    let playlists: Vec<FfiPlaylistItem> = page.playlists.into_iter().filter_map(to_ffi_playlist_item).collect();
    let similar_artists: Vec<FfiArtistItem> = page.similar.into_iter().filter_map(to_ffi_artist_item).collect();

    FfiArtistDetails {
        browse_id: page.id,
        name: page.name,
        subtitle,
        subscribers_text,
        description: page.description,
        banner_url,
        thumbnail_url,
        top_songs: page.top.into_iter().map(to_ffi_track).collect(),
        albums,
        playlists,
        similar_artists,
    }
}

fn to_ffi_collection_details(col: Collection) -> FfiCollectionDetails {
    let subtitle = if col.is_album {
        col.subtitle.clone()
    } else {
        let count = col.count.unwrap_or(col.tracks.len() as u64);
        let songs_label = if count == 1 { "1 song".to_owned() } else { format!("{count} songs") };
        if col.subtitle.is_empty() {
            songs_label
        } else {
            format!("{} • {songs_label}", col.subtitle)
        }
    };
    let thumbnail_url = pick_square_thumb(&col.thumbs);
    FfiCollectionDetails {
        browse_id: col.id,
        is_album: col.is_album,
        title: col.title,
        subtitle,
        description: col.description,
        thumbnail_url,
        tracks: col.tracks.into_iter().map(to_ffi_track).collect(),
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
        agent: l.agent,
        instrumental: l.instrumental,
        romanization: l.romanization,
        timed_roman: l.timed_roman.into_iter().map(to_ffi_part).collect(),
        translations: l.translations.into_iter().map(|(language, text)| FfiLyricTranslation { language, text }).collect(),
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

    pub fn search_all(&self, query: String) -> Result<FfiSearchResults, FfiError> {
        let rt = runtime()?;
        let results = rt.block_on(self.inner.search_all(&query)).map_err(map_error)?;
        Ok(to_ffi_search_results(results))
    }

    pub fn get_artist_details(&self, browse_id: String) -> Result<FfiArtistDetails, FfiError> {
        let rt = runtime()?;
        let page = rt.block_on(self.inner.artist(&browse_id)).map_err(map_error)?;
        Ok(to_ffi_artist_details(page))
    }

    pub fn get_playlist_or_album(&self, browse_id: String) -> Result<FfiCollectionDetails, FfiError> {
        let rt = runtime()?;
        let col = rt.block_on(self.inner.collection(&browse_id)).map_err(map_error)?;
        Ok(to_ffi_collection_details(col))
    }

    pub fn get_stream_url(&self, video_id: String) -> Result<FfiStreamInfo, FfiError> {
        self.get_stream_url_with_options(video_id, false)
    }

    pub fn get_stream_url_with_options(&self, video_id: String, prefer_hls: bool) -> Result<FfiStreamInfo, FfiError> {
        let rt = runtime()?;
        let stream = rt.block_on(self.inner.resolve_stream(&video_id, prefer_hls)).map_err(map_error)?;
        Ok(to_ffi_stream(stream))
    }

    pub fn get_stream_url_with_quality(&self, video_id: String, prefer_hls: bool, quality: FfiAudioQuality) -> Result<FfiStreamInfo, FfiError> {
        let rt = runtime()?;
        let stream = rt.block_on(self.inner.resolve_stream_with_quality(&video_id, prefer_hls, quality.into())).map_err(map_error)?;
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

    pub fn get_radio_queue(&self, video_id: String) -> Result<Vec<FfiTrack>, FfiError> {
        let rt = runtime()?;
        let tracks = rt.block_on(self.inner.radio_queue(&video_id, 25)).map_err(map_error)?;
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

/// Notify Rust core that Android changed network interfaces (e.g. Wi-Fi ↔ 4G/5G):
/// resets pooled HTTP connections and clears transient visitor-ID failure backoff.
#[uniffi::export]
pub fn notify_network_changed() {
    proxy::reset_http_pool();
    if let Ok(guard) = DEFAULT_CLIENT.read()
        && let Some(client) = guard.as_ref()
    {
        client.api().clear_web_backoff();
    }
}

/// Search YouTube Music songs by query string.
#[uniffi::export]
pub fn search_tracks(query: String) -> Result<Vec<FfiTrack>, FfiError> {
    let client = default_client()?;
    let rt = runtime()?;
    let tracks = rt.block_on(client.search_songs(&query)).map_err(map_error)?;
    Ok(tracks.into_iter().map(to_ffi_track).collect())
}

/// Categorized search across Top Result, Songs, Artists, Albums, and Playlists.
#[uniffi::export]
pub fn search_all(query: String) -> Result<FfiSearchResults, FfiError> {
    let client = default_client()?;
    let rt = runtime()?;
    let results = rt.block_on(client.search_all(&query)).map_err(map_error)?;
    Ok(to_ffi_search_results(results))
}

/// Fetch an artist's profile, top songs, albums/singles, playlists, and similar artists.
#[uniffi::export]
pub fn get_artist_details(browse_id: String) -> Result<FfiArtistDetails, FfiError> {
    let client = default_client()?;
    let rt = runtime()?;
    let page = rt.block_on(client.artist(&browse_id)).map_err(map_error)?;
    Ok(to_ffi_artist_details(page))
}

/// Fetch an album (`MPRE...`) or playlist (`PL...`, `VL...`, `RDCLAK...`) and all its tracks.
#[uniffi::export]
pub fn get_playlist_or_album(browse_id: String) -> Result<FfiCollectionDetails, FfiError> {
    let client = default_client()?;
    let rt = runtime()?;
    let col = rt.block_on(client.collection(&browse_id)).map_err(map_error)?;
    Ok(to_ffi_collection_details(col))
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

/// Extract a playable stream URL honoring the preferred audio quality tier (`Low`, `Normal`, `High`).
#[uniffi::export]
pub fn get_stream_url_with_quality(video_id: String, prefer_hls: bool, quality: FfiAudioQuality) -> Result<FfiStreamInfo, FfiError> {
    let client = default_client()?;
    let rt = runtime()?;
    let stream = rt.block_on(client.resolve_stream_with_quality(&video_id, prefer_hls, quality.into())).map_err(map_error)?;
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

/// Fetch YouTube Music Auto-Mix / Radio queue seeded from `video_id` (`RDAMVM<video_id>`),
/// deduplicated and excluding the seed song itself.
#[uniffi::export]
pub fn get_radio_queue(video_id: String) -> Result<Vec<FfiTrack>, FfiError> {
    let client = default_client()?;
    let rt = runtime()?;
    let tracks = rt.block_on(client.radio_queue(&video_id, 25)).map_err(map_error)?;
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

// ============================================================================
// Sync Play ("Listen Together" / Jam v1) UniFFI Bridge
// ============================================================================

const SYNC_QUEUE_BEFORE: usize = 20;
const SYNC_QUEUE_AFTER: usize = 100;

/// Participant inside an active Listen Together room.
#[derive(Clone, Debug, PartialEq, Eq, uniffi::Record)]
pub struct FfiSyncMember {
    pub id: String,
    pub name: String,
}

/// Full room queue and playback snapshot broadcast by the host.
#[derive(Clone, Debug, PartialEq, Eq, uniffi::Record)]
pub struct FfiSyncState {
    pub queue: Vec<FfiTrack>,
    pub index: u32,
    pub vid: String,
    pub pos_ms: u64,
    pub playing: bool,
    /// Authoritative relay server UTC timestamp (ms) when this state was stamped.
    pub server_ts_ms: i64,
}

/// Lightweight playback position heartbeat broadcast by the host.
#[derive(Clone, Debug, PartialEq, Eq, uniffi::Record)]
pub struct FfiSyncTick {
    pub vid: String,
    pub pos_ms: u64,
    pub playing: bool,
    /// Authoritative relay server UTC timestamp (ms) when this tick was stamped.
    pub server_ts_ms: i64,
}

/// Guest playback or queue request forwarded through the relay to the host.
#[derive(Clone, Debug, PartialEq, Eq, uniffi::Enum)]
pub enum FfiSyncCommand {
    Add { track: FfiTrack },
    Next { track: FfiTrack },
    Toggle,
    Skip,
    Prev,
    Seek { pos_ms: u64 },
    Jump { index: u32 },
}

/// Non-fatal server notice while the room stays open.
#[derive(Clone, Debug, PartialEq, Eq, uniffi::Enum)]
pub enum FfiSyncNoticeKind {
    DeniedPlayback,
    DeniedQueue,
    DeniedHostOnly,
    RateLimited,
    Custom { msg: String },
}

/// Terminal reason a Listen Together session closed.
#[derive(Clone, Debug, PartialEq, Eq, uniffi::Enum)]
pub enum FfiSyncCloseReason {
    NotFound,
    CodeTaken,
    RoomFull,
    HostEnded,
    ConnectionLost,
    BadRequest { msg: String },
    Custom { msg: String },
}

/// Real-time event pushed from the Rust WebSocket task to Android.
#[derive(Clone, Debug, PartialEq, Eq, uniffi::Enum)]
pub enum FfiSyncEvent {
    Connecting {
        code: String,
        server_url: String,
    },
    Welcome {
        code: String,
        you_id: String,
        host_id: String,
        allow_guest_control: bool,
        allow_guest_queue: bool,
        members: Vec<FfiSyncMember>,
        server_now_ms: i64,
        clock_offset_ms: i64,
        rtt_ms: Option<i64>,
    },
    Members {
        host_id: String,
        members: Vec<FfiSyncMember>,
    },
    Control {
        allow_guest_control: bool,
        allow_guest_queue: bool,
    },
    State {
        state: FfiSyncState,
        clock_offset_ms: i64,
        rtt_ms: Option<i64>,
        seq: u64,
    },
    Tick {
        tick: FfiSyncTick,
        clock_offset_ms: i64,
        rtt_ms: Option<i64>,
        seq: u64,
    },
    GuestRequest {
        from_id: String,
        from_name: String,
        command: FfiSyncCommand,
    },
    ClockSync {
        clock_offset_ms: i64,
        rtt_ms: i64,
    },
    Notice {
        kind: FfiSyncNoticeKind,
    },
    Reconnecting {
        attempt: u32,
    },
    Closed {
        reason: FfiSyncCloseReason,
    },
}

/// Thread-safe callback implemented on the Android side to receive real-time Sync Play events.
#[uniffi::export(callback_interface)]
pub trait SyncPlayListener: Send + Sync {
    fn on_event(&self, event: FfiSyncEvent);
}

fn to_ffi_member(m: Member) -> FfiSyncMember {
    FfiSyncMember { id: m.id, name: m.name }
}

fn from_ffi_track(t: FfiTrack) -> Option<Track> {
    if !jam::is_video_id(&t.id) {
        return None;
    }
    let artists: Vec<Link> = if !t.artists.is_empty() {
        t.artists
            .into_iter()
            .enumerate()
            .filter(|(_, name)| !name.trim().is_empty())
            .map(|(idx, name)| Link { name, id: if idx == 0 { t.artist_browse_id.clone() } else { None } })
            .collect()
    } else {
        t.artist_line
            .split(',')
            .map(str::trim)
            .filter(|s| !s.is_empty())
            .enumerate()
            .map(|(idx, name)| Link { name: name.to_owned(), id: if idx == 0 { t.artist_browse_id.clone() } else { None } })
            .collect()
    };
    let thumbs = t
        .thumbnail_url
        .filter(|u| jam::youtube_image(u))
        .map(|url| vec![Thumb { url, width: 544, height: 544 }])
        .unwrap_or_default();
    jam::peer_track(Track {
        id: t.id,
        title: t.title,
        artists,
        album: t.album.filter(|a| !a.trim().is_empty()).map(|name| Link { name, id: None }),
        duration: t.duration_secs,
        thumbs,
        explicit: t.explicit,
        ..Default::default()
    })
}

fn from_ffi_command(cmd: FfiSyncCommand) -> Result<Cmd, FfiError> {
    Ok(match cmd {
        FfiSyncCommand::Add { track } => {
            let track = from_ffi_track(track).ok_or_else(|| FfiError::Internal { msg: "invalid YouTube video ID".into() })?;
            Cmd::Add { track }
        }
        FfiSyncCommand::Next { track } => {
            let track = from_ffi_track(track).ok_or_else(|| FfiError::Internal { msg: "invalid YouTube video ID".into() })?;
            Cmd::Next { track, now: false }
        }
        FfiSyncCommand::Toggle => Cmd::Toggle,
        FfiSyncCommand::Skip => Cmd::Skip,
        FfiSyncCommand::Prev => Cmd::Prev,
        FfiSyncCommand::Seek { pos_ms } => Cmd::Seek { pos: pos_ms },
        FfiSyncCommand::Jump { index } => Cmd::Jump { index: index as usize },
    })
}

fn to_ffi_command(cmd: Cmd) -> FfiSyncCommand {
    match cmd {
        Cmd::Add { track } => FfiSyncCommand::Add { track: to_ffi_track(track) },
        Cmd::Next { track, .. } => FfiSyncCommand::Next { track: to_ffi_track(track) },
        Cmd::Toggle => FfiSyncCommand::Toggle,
        Cmd::Skip => FfiSyncCommand::Skip,
        Cmd::Prev => FfiSyncCommand::Prev,
        Cmd::Seek { pos } => FfiSyncCommand::Seek { pos_ms: pos },
        Cmd::Jump { index } => FfiSyncCommand::Jump { index: index.min(u32::MAX as usize) as u32 },
    }
}

fn to_ffi_event(ev: CoreEvent) -> FfiSyncEvent {
    match ev {
        CoreEvent::Connecting { code, server_url } => FfiSyncEvent::Connecting { code, server_url },
        CoreEvent::Welcome { code, you, host, control, queue, members, server_now_ms, clock_offset_ms, rtt_ms } => FfiSyncEvent::Welcome {
            code,
            you_id: you,
            host_id: host,
            allow_guest_control: control,
            allow_guest_queue: queue,
            members: members.into_iter().map(to_ffi_member).collect(),
            server_now_ms,
            clock_offset_ms,
            rtt_ms,
        },
        CoreEvent::Members { host, members } => FfiSyncEvent::Members {
            host_id: host,
            members: members.into_iter().map(to_ffi_member).collect(),
        },
        CoreEvent::Control { on, queue } => FfiSyncEvent::Control {
            allow_guest_control: on,
            allow_guest_queue: queue,
        },
        CoreEvent::State { state, server_ts_ms, clock_offset_ms, rtt_ms, seq, .. } => FfiSyncEvent::State {
            state: FfiSyncState {
                queue: state.queue.into_iter().map(to_ffi_track).collect(),
                index: state.index.min(u32::MAX as usize) as u32,
                vid: state.vid,
                pos_ms: state.pos,
                playing: state.playing,
                server_ts_ms,
            },
            clock_offset_ms,
            rtt_ms,
            seq,
        },
        CoreEvent::Tick { tick, server_ts_ms, clock_offset_ms, rtt_ms, seq, .. } => FfiSyncEvent::Tick {
            tick: FfiSyncTick {
                vid: tick.vid,
                pos_ms: tick.pos,
                playing: tick.playing,
                server_ts_ms,
            },
            clock_offset_ms,
            rtt_ms,
            seq,
        },
        CoreEvent::Req { from, name, cmd } => FfiSyncEvent::GuestRequest {
            from_id: from,
            from_name: name,
            command: to_ffi_command(cmd),
        },
        CoreEvent::ClockSync { clock_offset_ms, rtt_ms } => FfiSyncEvent::ClockSync { clock_offset_ms, rtt_ms },
        CoreEvent::Notice(kind) => FfiSyncEvent::Notice {
            kind: match kind {
                NoticeCode::DeniedPlayback => FfiSyncNoticeKind::DeniedPlayback,
                NoticeCode::DeniedQueue => FfiSyncNoticeKind::DeniedQueue,
                NoticeCode::DeniedHostOnly => FfiSyncNoticeKind::DeniedHostOnly,
                NoticeCode::RateLimited => FfiSyncNoticeKind::RateLimited,
                NoticeCode::Custom(msg) => FfiSyncNoticeKind::Custom { msg },
            },
        },
        CoreEvent::Reconnecting { attempt } => FfiSyncEvent::Reconnecting { attempt },
        CoreEvent::Closed(reason) => FfiSyncEvent::Closed {
            reason: match reason {
                CloseCode::NotFound => FfiSyncCloseReason::NotFound,
                CloseCode::CodeTaken => FfiSyncCloseReason::CodeTaken,
                CloseCode::RoomFull => FfiSyncCloseReason::RoomFull,
                CloseCode::HostEnded => FfiSyncCloseReason::HostEnded,
                CloseCode::ConnectionLost => FfiSyncCloseReason::ConnectionLost,
                CloseCode::BadRequest(msg) => FfiSyncCloseReason::BadRequest { msg },
                CloseCode::Custom(msg) => FfiSyncCloseReason::Custom { msg },
            },
        },
    }
}

fn build_sliced_room_state(queue: Vec<FfiTrack>, index: u32, vid: String, pos_ms: u64, playing: bool) -> Result<(RoomState, u32), FfiError> {
    if !vid.is_empty() && !jam::is_video_id(&vid) {
        return Err(FfiError::Internal { msg: "invalid YouTube video ID".into() });
    }
    let mut sanitized = Vec::with_capacity(queue.len());
    let mut mapped_index = 0usize;
    let raw_index = index as usize;
    for (i, t) in queue.into_iter().enumerate() {
        if let Some(clean) = from_ffi_track(t) {
            if i == raw_index {
                mapped_index = sanitized.len();
            }
            sanitized.push(clean);
        }
    }
    if sanitized.is_empty() {
        let state = RoomState {
            queue: Vec::new(),
            index: 0,
            vid: String::new(),
            pos: pos_ms,
            playing: false,
            guest_waiting: GuestCap::default(),
            ..Default::default()
        };
        return Ok((state, 0));
    }
    let clamped_index = mapped_index.min(sanitized.len() - 1);
    let from = clamped_index.saturating_sub(SYNC_QUEUE_BEFORE);
    let to = (clamped_index + SYNC_QUEUE_AFTER).min(sanitized.len()).max(from);
    let sliced = sanitized.drain(from..to).collect();
    let rel_index = clamped_index.saturating_sub(from);
    let state = RoomState {
        queue: sliced,
        index: rel_index,
        vid,
        pos: pos_ms,
        playing,
        guest_waiting: GuestCap::default(),
        ..Default::default()
    };
    Ok((state, from.min(u32::MAX as usize) as u32))
}

/// Active Listen Together (Sync Play) WebSocket session backed by `ytm-core::jam`.
#[derive(uniffi::Object)]
pub struct SyncPlaySession {
    client: RwLock<Option<JamClient>>,
    code: String,
    server_url: String,
    active: Arc<AtomicBool>,
    ev_tx: tokio::sync::mpsc::UnboundedSender<Option<FfiSyncEvent>>,
}

impl SyncPlaySession {
    fn start(config: JamConfig, listener: Box<dyn SyncPlayListener>) -> Result<Arc<Self>, FfiError> {
        let rt = runtime()?;
        let active = Arc::new(AtomicBool::new(true));
        let (ev_tx, mut ev_rx) = tokio::sync::mpsc::unbounded_channel::<Option<FfiSyncEvent>>();

        let tx_for_core = ev_tx.clone();
        let active_for_core = active.clone();
        let on_event: Arc<dyn Fn(CoreEvent) + Send + Sync> = Arc::new(move |ev| {
            if !active_for_core.load(Ordering::Acquire) {
                return;
            }
            let _ = tx_for_core.send(Some(to_ffi_event(ev)));
        });

        let client = JamClient::connect(rt.handle(), config, on_event).map_err(|e| FfiError::Internal { msg: format!("{e:#}") })?;
        let code = client.code.clone();
        let server_url = client.server_url().to_owned();

        // Dispatch foreign callbacks sequentially off the Tokio async worker pool so
        // Kotlin callbacks can safely invoke FFI methods without runtime re-entrancy.
        let active_for_dispatch = active.clone();
        rt.spawn_blocking(move || {
            while let Some(item) = ev_rx.blocking_recv() {
                let Some(event) = item else { break };
                if !active_for_dispatch.load(Ordering::Acquire) {
                    break;
                }
                listener.on_event(event);
            }
        });

        Ok(Arc::new(Self {
            client: RwLock::new(Some(client)),
            code,
            server_url,
            active,
            ev_tx,
        }))
    }
}

#[uniffi::export]
impl SyncPlaySession {
    /// Host a new Listen Together room with a random 6-character code.
    #[uniffi::constructor]
    pub fn create_room(
        display_name: String,
        allow_guest_control: bool,
        allow_guest_queue: bool,
        custom_server_url: Option<String>,
        listener: Box<dyn SyncPlayListener>,
    ) -> Result<Arc<Self>, FfiError> {
        let code = jam::new_code();
        let cfg = JamConfig {
            code,
            create: true,
            name: display_name,
            server_url: custom_server_url,
            initial_permissions: Some((allow_guest_control, allow_guest_queue)),
        };
        Self::start(cfg, listener)
    }

    /// Join an existing Listen Together room using a 6-character code or share link.
    #[uniffi::constructor]
    pub fn join_room(
        room_code: String,
        display_name: String,
        custom_server_url: Option<String>,
        listener: Box<dyn SyncPlayListener>,
    ) -> Result<Arc<Self>, FfiError> {
        let code = jam::extract_room_code(&room_code).ok_or_else(|| FfiError::Internal {
            msg: "invalid room code".into(),
        })?;
        let cfg = JamConfig {
            code,
            create: false,
            name: display_name,
            server_url: custom_server_url,
            initial_permissions: None,
        };
        Self::start(cfg, listener)
    }

    pub fn room_code(&self) -> String {
        self.code.clone()
    }

    pub fn share_url(&self) -> String {
        jam::share_link(&self.code)
    }

    pub fn server_url(&self) -> String {
        self.server_url.clone()
    }

    pub fn clock_offset_ms(&self) -> i64 {
        self.client
            .read()
            .unwrap_or_else(|e| e.into_inner())
            .as_ref()
            .map_or(0, JamClient::clock_offset_ms)
    }

    pub fn rtt_ms(&self) -> Option<i64> {
        self.client
            .read()
            .unwrap_or_else(|e| e.into_inner())
            .as_ref()
            .and_then(JamClient::rtt_ms)
    }

    /// Host: broadcast full queue window and playback state. Returns the starting index
    /// offset in the host's queue (`sent_from`) used to map incoming guest `Jump` requests.
    pub fn send_state(&self, queue: Vec<FfiTrack>, index: u32, vid: String, pos_ms: u64, playing: bool) -> Result<u32, FfiError> {
        let (state, sent_from) = build_sliced_room_state(queue, index, vid, pos_ms, playing)?;
        let guard = self.client.read().unwrap_or_else(|e| e.into_inner());
        let client = guard.as_ref().ok_or_else(|| FfiError::Internal { msg: "sync session closed".into() })?;
        client.send_state(&state);
        Ok(sent_from)
    }

    /// Host: broadcast lightweight play/pause/seek/heartbeat tick.
    pub fn send_tick(&self, vid: String, pos_ms: u64, playing: bool) -> Result<(), FfiError> {
        if !vid.is_empty() && !jam::is_video_id(&vid) {
            return Err(FfiError::Internal { msg: "invalid YouTube video ID".into() });
        }
        let guard = self.client.read().unwrap_or_else(|e| e.into_inner());
        let client = guard.as_ref().ok_or_else(|| FfiError::Internal { msg: "sync session closed".into() })?;
        client.send_tick(&Tick { vid, pos: pos_ms, playing });
        Ok(())
    }

    /// Host: toggle whether guests can control playback and/or add songs.
    pub fn set_permissions(&self, allow_guest_control: bool, allow_guest_queue: bool) -> Result<(), FfiError> {
        let guard = self.client.read().unwrap_or_else(|e| e.into_inner());
        let client = guard.as_ref().ok_or_else(|| FfiError::Internal { msg: "sync session closed".into() })?;
        client.set_control(allow_guest_control, allow_guest_queue);
        Ok(())
    }

    /// Guest: forward a playback or queue command to the host.
    pub fn send_guest_command(&self, command: FfiSyncCommand) -> Result<(), FfiError> {
        let cmd = from_ffi_command(command)?;
        let guard = self.client.read().unwrap_or_else(|e| e.into_inner());
        let client = guard.as_ref().ok_or_else(|| FfiError::Internal { msg: "sync session closed".into() })?;
        client.request(cmd);
        Ok(())
    }

    /// Trigger an immediate clock-sync ping burst to refresh RTT & clock offset.
    pub fn request_resync_ping(&self) -> Result<(), FfiError> {
        let guard = self.client.read().unwrap_or_else(|e| e.into_inner());
        let client = guard.as_ref().ok_or_else(|| FfiError::Internal { msg: "sync session closed".into() })?;
        client.request_clock_sync();
        Ok(())
    }

    /// Reconnect immediately (e.g. after switching between Wi-Fi and cellular).
    pub fn reconnect_now(&self) -> Result<(), FfiError> {
        let guard = self.client.read().unwrap_or_else(|e| e.into_inner());
        let client = guard.as_ref().ok_or_else(|| FfiError::Internal { msg: "sync session closed".into() })?;
        client.reconnect_now();
        Ok(())
    }

    /// Gracefully leave the room (`end_room = true` ends the session for all members when host).
    pub fn leave(&self, end_room: bool) {
        self.active.store(false, Ordering::Release);
        let _ = self.ev_tx.send(None);
        if let Some(client) = self.client.write().unwrap_or_else(|e| e.into_inner()).take() {
            client.leave_with(end_room);
        }
    }
}

impl Drop for SyncPlaySession {
    fn drop(&mut self) {
        self.leave(false);
    }
}

/// Extract and normalize a 6-character Listen Together room code from raw code or share link.
#[uniffi::export]
pub fn normalize_sync_room_code(input: String) -> Option<String> {
    jam::extract_room_code(&input)
}

/// Validate and normalize a custom Listen Together relay URL (`ws://` or `wss://`).
/// Empty input resolves to the default relay URL.
#[uniffi::export]
pub fn validate_sync_server_url(input: String) -> Result<String, FfiError> {
    jam::normalize_server_url(Some(&input)).map_err(|e| FfiError::Internal { msg: format!("{e:#}") })
}

/// Returns the default Listen Together relay URL documented in `PRIVACY.md`.
#[uniffi::export]
pub fn default_sync_server_url() -> String {
    jam::DEFAULT_SERVER.to_owned()
}

#[cfg(test)]
mod tests {
    use super::*;
    use ytm_core::pages::{ArtistReleaseLoad, ArtistReleaseShelf};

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
        assert_eq!(ffi.artist_browse_id.as_deref(), Some("UC1"));
        assert_eq!(ffi.album.as_deref(), Some("Whenever You Need Somebody"));
        assert_eq!(ffi.duration_secs, Some(213));
        assert_eq!(ffi.thumbnail_url.as_deref(), Some("https://lh3.googleusercontent.com/cover=w544-h544-l90-rj"));
    }

    #[test]
    fn maps_search_videos_and_deduplicates_radio_queue() {
        let search = AllSearchResults {
            top_result: None,
            songs: vec![Track { id: "s1".into(), title: "Song".into(), ..Default::default() }],
            videos: vec![Track { id: "v1".into(), title: "MV".into(), video: true, ..Default::default() }],
            artists: vec![],
            albums: vec![],
            playlists: vec![],
        };
        let ffi_search = to_ffi_search_results(search);
        assert_eq!(ffi_search.songs.len(), 1);
        assert_eq!(ffi_search.videos.len(), 1);
        assert_eq!(ffi_search.videos[0].id, "v1");

        let raw_radio = vec![
            Track { id: "seed".into(), title: "Seed".into(), ..Default::default() },
            Track { id: "r1".into(), title: "Rec 1".into(), ..Default::default() },
            Track { id: "r1".into(), title: "Rec 1 dup".into(), ..Default::default() },
            Track { id: "r2".into(), title: "Rec 2".into(), ..Default::default() },
        ];
        let deduped = ytm_core::client::dedup_radio_tracks("seed", raw_radio, 25);
        let ids: Vec<&str> = deduped.iter().map(|t| t.id.as_str()).collect();
        assert_eq!(ids, vec!["r1", "r2"]);
    }

    #[test]
    fn maps_categorized_search_and_artist_details() {
        let top = ytm::TopResult {
            title: "Aqours".into(),
            subtitle: "253K monthly audience".into(),
            thumbs: vec![Thumb { url: "https://lh3.googleusercontent.com/a=w120-h120-p-l90-rj".into(), width: 120, height: 120 }],
            target: Target::Artist("UCaqours".into()),
            featured_tracks: vec![Track { id: "vid1".into(), title: "DREAMY COLOR".into(), ..Default::default() }],
        };
        let mapped = to_ffi_top_result(top);
        assert_eq!(mapped.kind, FfiTopResultKind::Artist);
        assert_eq!(mapped.browse_id.as_deref(), Some("UCaqours"));
        assert_eq!(mapped.featured_tracks.len(), 1);

        let artist_page = ArtistPage {
            id: "UCaqours".into(),
            name: "Aqours".into(),
            banner: vec![Thumb { url: "https://lh3.googleusercontent.com/banner=w1440-h600-l90-rj".into(), width: 1440, height: 600 }],
            subscribers: Some(83_100),
            monthly_audience: Some(253_000),
            subscribed: false,
            channel_id: None,
            mix: None,
            asked: std::time::Instant::now(),
            description: Some("Love Live! Sunshine!!".into()),
            top: vec![Track { id: "vid1".into(), title: "HAPPY PARTY TRAIN".into(), ..Default::default() }],
            top_playlist: None,
            releases: vec![ArtistReleaseShelf {
                title: "Albums".into(),
                cards: vec![Card {
                    title: "Aqours CHRONICLE".into(),
                    subtitle: "Album • Aqours • 2020".into(),
                    thumbs: vec![],
                    target: Target::Album("MPREb_123".into()),
                    round: false,
                    links: vec![],
                    album: None,
                }],
                load: ArtistReleaseLoad::Exhausted,
            }],
            videos: vec![],
            library: vec![],
            library_list: None,
            playlists: vec![Card {
                title: "Presenting Aqours".into(),
                subtitle: "Playlist • YouTube Music".into(),
                thumbs: vec![],
                target: Target::Playlist("RDCLAK5uy_abc".into()),
                round: false,
                links: vec![],
                album: None,
            }],
            similar: vec![],
        };
        let details = to_ffi_artist_details(artist_page);
        assert_eq!(details.subtitle, "253K monthly audience");
        assert_eq!(details.subscribers_text.as_deref(), Some("83.1K"));
        assert_eq!(details.top_songs.len(), 1);
        assert_eq!(details.albums.len(), 1);
        assert_eq!(details.albums[0].browse_id, "MPREb_123");
        assert_eq!(details.playlists.len(), 1);
        assert_eq!(details.playlists[0].browse_id, "RDCLAK5uy_abc");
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
                    romanization: Some("haro warudo".into()),
                    translations: vec![("en".into(), "hello world".into())],
                    ..Default::default()
                }],
                sync: lyrics::Sync::Word,
                provider: lyrics::Provider::BLyricsRich,
                language: Some("en".into()),
                songwriters: vec!["Writer".into()],
                unison: None,
            }],
            incomplete: false,
        };
        let ffi = to_ffi_lyrics(set);
        let primary = ffi.primary.expect("primary lyrics");
        assert_eq!(primary.provider_key, "bLyrics-richsynced");
        assert_eq!(primary.provider_name, "Better Lyrics");
        assert_eq!(primary.sync, FfiLyricsSync::Word);
        assert_eq!(primary.lines.len(), 1);
        assert_eq!(primary.lines[0].parts.len(), 2);
        assert_eq!(primary.lines[0].romanization.as_deref(), Some("haro warudo"));
        assert_eq!(primary.lines[0].translations.len(), 1);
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

        let bot_err: anyhow::Error = proxy::BotCheck.into();
        assert!(matches!(map_error(bot_err), FfiError::RateLimited { msg } if msg.contains("bot")));

        let unavail_err: anyhow::Error = ytmapi::Unavailable.into();
        assert!(matches!(map_error(unavail_err), FfiError::Api { status: 451, .. }));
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

    #[test]
    fn sync_play_helpers_validate_tracks_codes_and_slicing() {
        assert_eq!(normalize_sync_room_code("https://grapedjuice.github.io/ytm-rs/jam/?c=ab-c234".into()).as_deref(), Some("ABC234"));
        assert_eq!(normalize_sync_room_code("bad".into()), None);
        assert_eq!(default_sync_server_url(), "wss://ytm-rs-jam.grapedjuice.workers.dev");
        assert_eq!(validate_sync_server_url("https://relay.example.com/".into()).unwrap(), "wss://relay.example.com");
        assert!(validate_sync_server_url("ftp://evil.example".into()).is_err());

        let make_track = |i: usize| FfiTrack {
            id: format!("vid00000{:03}", i),
            title: format!("Song {i}"),
            artists: vec!["Artist".into()],
            artist_line: "Artist".into(),
            artist_browse_id: Some("UC123".into()),
            album: Some("Album".into()),
            duration_secs: Some(180),
            thumbnail_url: Some("https://lh3.googleusercontent.com/cover=w544-h544-l90-rj".into()),
            explicit: false,
        };
        let queue: Vec<FfiTrack> = (0..150).map(make_track).collect();
        let (state, sent_from) = build_sliced_room_state(queue, 35, "vid00000035".into(), 12_345, true).unwrap();
        assert_eq!(sent_from, 15);
        assert_eq!(state.index, 20);
        assert_eq!(state.queue.len(), 120);
        assert_eq!(state.queue[state.index].id, "vid00000035");
        assert!(state.checked().is_some());

        // Non-YouTube thumbnail URL is stripped, while invalid video ID is rejected.
        let mut bad_thumb = make_track(1);
        bad_thumb.thumbnail_url = Some("https://evil.example/tracker.png".into());
        let cleaned = from_ffi_track(bad_thumb).unwrap();
        assert!(cleaned.thumbs.is_empty());

        let mut bad_id = make_track(1);
        bad_id.id = "../escape".into();
        assert!(from_ffi_track(bad_id).is_none());
    }
}
