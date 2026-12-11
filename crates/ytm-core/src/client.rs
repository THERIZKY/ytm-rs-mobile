//! High-level headless client facade for mobile / FFI consumers.
//!
//! Combines InnerTube API transport (`ytmapi`), search & radio (`ytm`), stream URL
//! resolution (`resolver`), and synced lyrics fetching (`lyrics`) behind one ergonomic
//! entry point without any UI or audio engine dependencies.

use std::path::PathBuf;
use std::sync::Arc;

use crate::locale::Locale;
use crate::lyrics::{self, LyricsSet};
use crate::model::{Card, Track};
use crate::proxy;
use crate::resolver::{MobileStream, Resolver};
use crate::{ytm, ytmapi};

/// Configuration for initializing a headless [`CoreClient`].
#[derive(Clone, Debug)]
pub struct CoreConfig {
    /// Persistent data directory (visitor data cache, etc.).
    pub data_dir: PathBuf,
    /// Cache directory for disk-cached lyrics.
    pub cache_dir: PathBuf,
    /// Content language (`hl`) and country (`gl`).
    pub locale: Locale,
    /// Optional explicit `(IANA time zone, UTC offset minutes)` (recommended on Android).
    pub time_zone: Option<(String, i32)>,
    /// Proxy mode (`Setting::Off` recommended on mobile).
    pub proxy: proxy::Setting,
}

impl CoreConfig {
    pub fn new(data_dir: PathBuf, cache_dir: PathBuf) -> Self {
        Self { data_dir, cache_dir, locale: Locale::default(), time_zone: None, proxy: proxy::Setting::Off }
    }
}

/// Headless YouTube Music client suitable for direct embedding or UniFFI wrapping.
#[derive(Clone)]
pub struct CoreClient {
    api: Arc<ytmapi::Api>,
    resolver: Resolver,
    lyrics: Arc<lyrics::Client>,
}

impl CoreClient {
    pub fn new(cfg: CoreConfig) -> anyhow::Result<Self> {
        std::fs::create_dir_all(&cfg.data_dir)?;
        std::fs::create_dir_all(&cfg.cache_dir)?;
        proxy::init_with(cfg.proxy);
        let api = match cfg.time_zone {
            Some(tz) => Arc::new(ytmapi::Api::with_time_zone(&cfg.data_dir, tz)),
            None => Arc::new(ytmapi::Api::new(&cfg.data_dir)),
        };
        api.set_locale(cfg.locale);
        let resolver = Resolver::new(api.clone());
        let lyrics = Arc::new(lyrics::Client::new(proxy::http(), &cfg.cache_dir));
        Ok(Self { api, resolver, lyrics })
    }

    pub fn api(&self) -> &Arc<ytmapi::Api> {
        &self.api
    }

    pub fn resolver(&self) -> &Resolver {
        &self.resolver
    }

    pub fn lyrics_client(&self) -> &Arc<lyrics::Client> {
        &self.lyrics
    }

    /// Search YouTube Music for songs (anonymous).
    pub async fn search_songs(&self, query: &str) -> anyhow::Result<Vec<Track>> {
        ytm::search_songs(&self.api, query, false).await
    }

    /// Search YouTube Music for songs with pagination continuation token.
    pub async fn search_songs_page(&self, query: &str) -> anyhow::Result<ytm::SearchPage> {
        ytm::search_songs_page(&self.api, query, false).await
    }

    /// Fetch the next page of search results using a continuation token.
    pub async fn search_more(&self, token: &str) -> anyhow::Result<ytm::SearchPage> {
        ytm::search_more(&self.api, token, false).await
    }

    /// Fetch search suggestions and top matching cards.
    pub async fn suggestions(&self, input: &str) -> anyhow::Result<(Vec<ytm::Suggestion>, Vec<Card>)> {
        ytm::suggestions(&self.api, input, false).await
    }

    /// Extract a playable stream URL (progressive Opus/AAC or HLS `.m3u8`) for `video_id`.
    pub async fn resolve_stream(&self, video_id: &str, prefer_hls: bool) -> anyhow::Result<MobileStream> {
        self.resolver.resolve_mobile(video_id, prefer_hls).await
    }

    /// Fetch synced and plain lyrics from all configured providers (Better Lyrics, Unison,
    /// LRCLib, YouTube Music plain fallback) with disk caching.
    pub async fn lyrics(&self, track: &Track) -> anyhow::Result<LyricsSet> {
        let artist = track.artist_line();
        let (bare_song, main_artist) = ytm::lyrics_names(track);
        let query = lyrics::Query {
            video_id: &track.id,
            song: &track.title,
            artist: &artist,
            album: track.album.as_ref().map(|a| a.name.as_str()),
            duration: track.duration,
            bare_song: &bare_song,
            main_artist: &main_artist,
        };
        self.lyrics.fetch(&query, ytm::lyrics(&self.api, &track.id)).await
    }

    /// Fetch radio / "Up next" recommendations seeded from `video_id`.
    pub async fn radio(&self, video_id: &str, limit: usize) -> anyhow::Result<Vec<Track>> {
        ytm::radio(&self.api, video_id, None, false, limit).await
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn constructs_headless_client_with_custom_config() {
        let base = std::env::temp_dir().join(format!("ytm-core-client-test-{}", std::process::id()));
        let mut cfg = CoreConfig::new(base.join("data"), base.join("cache"));
        cfg.locale = Locale::from_codes(Some("id"), Some("ID"));
        cfg.time_zone = Some(("Asia/Jakarta".into(), 420));
        let client = CoreClient::new(cfg).unwrap();
        assert_eq!(client.api().locale(), Locale { hl: "id", gl: "ID" });
        assert!(client.api().account().is_none());
        let _ = std::fs::remove_dir_all(&base);
    }
}
