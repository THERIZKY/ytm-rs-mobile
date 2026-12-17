//! High-level headless client facade for mobile / FFI consumers.
//!
//! Combines InnerTube API transport (`ytmapi`), search & radio (`ytm`), stream URL
//! resolution (`resolver`), and synced lyrics fetching (`lyrics`) behind one ergonomic
//! entry point without any UI or audio engine dependencies.

use std::collections::HashSet;
use std::path::PathBuf;
use std::sync::Arc;

use crate::innertube::AudioQuality;
use crate::locale::Locale;
use crate::lyrics::{self, LyricsSet};
use crate::model::{Card, Target, Track};
use crate::pages::{ArtistPage, Collection};
use crate::proxy;
use crate::resolver::{MobileStream, Resolver};
use crate::{ytm, ytmapi};

/// Categorized search results matching YouTube Music Mobile's search layout.
#[derive(Clone, Debug, Default)]
pub struct AllSearchResults {
    pub top_result: Option<ytm::TopResult>,
    pub songs: Vec<Track>,
    pub videos: Vec<Track>,
    pub artists: Vec<Card>,
    pub albums: Vec<Card>,
    pub playlists: Vec<Card>,
}

/// Filters out the seed `video_id` and deduplicates tracks while preserving recommendation order.
pub fn dedup_radio_tracks(seed_video_id: &str, tracks: Vec<Track>, limit: usize) -> Vec<Track> {
    let mut seen = HashSet::new();
    seen.insert(seed_video_id.to_owned());
    tracks
        .into_iter()
        .filter(|t| !t.id.is_empty() && seen.insert(t.id.clone()))
        .take(limit)
        .collect()
}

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

    /// Extract a playable stream URL honoring the requested [`AudioQuality`] tier.
    pub async fn resolve_stream_with_quality(&self, video_id: &str, prefer_hls: bool, quality: AudioQuality) -> anyhow::Result<MobileStream> {
        self.resolver.resolve_mobile_with_quality(video_id, prefer_hls, quality).await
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

    /// Fetch Auto-Mix Radio queue seeded from `video_id` (`RDAMVM<video_id>`), excluding `video_id`
    /// itself and removing duplicate video IDs.
    pub async fn radio_queue(&self, video_id: &str, limit: usize) -> anyhow::Result<Vec<Track>> {
        let tracks = ytm::radio(&self.api, video_id, None, false, limit.saturating_add(1)).await?;
        Ok(dedup_radio_tracks(video_id, tracks, limit))
    }

    /// Categorized search across Top Result, Songs, Videos, Artists, Albums, and Playlists in parallel.
    pub async fn search_all(&self, query: &str) -> anyhow::Result<AllSearchResults> {
        let (top_res, songs_res, videos_res, artists_res, albums_res, playlists_res, community_res) = tokio::join!(
            ytm::search_top_result(&self.api, query, false),
            ytm::search_songs(&self.api, query, false),
            ytm::search_videos(&self.api, query, false),
            ytm::search_cards(&self.api, query, ytm::Filter::Artists, false),
            ytm::search_cards(&self.api, query, ytm::Filter::Albums, false),
            ytm::search_cards(&self.api, query, ytm::Filter::Playlists, false),
            ytm::search_cards(&self.api, query, ytm::Filter::Community, false),
        );

        let songs = match songs_res {
            Ok(s) => s,
            Err(e) => {
                // Only fail the entire search if every section failed.
                if top_res.is_err() && videos_res.is_err() && artists_res.is_err() && albums_res.is_err() && playlists_res.is_err() {
                    return Err(e);
                }
                Vec::new()
            }
        };
        let videos = videos_res.unwrap_or_default();
        let artists: Vec<Card> = artists_res
            .unwrap_or_default()
            .into_iter()
            .filter(|c| matches!(c.target, Target::Artist(_)))
            .collect();
        let albums: Vec<Card> = albums_res
            .unwrap_or_default()
            .into_iter()
            .filter(|c| matches!(c.target, Target::Album(_)))
            .collect();

        let mut seen_playlists = HashSet::new();
        let playlists: Vec<Card> = playlists_res
            .unwrap_or_default()
            .into_iter()
            .chain(community_res.unwrap_or_default())
            .filter(|c| matches!(&c.target, Target::Playlist(id) if seen_playlists.insert(id.clone())))
            .collect();

        let mut top_result = top_res.ok().flatten();
        if let Some(top) = &mut top_result {
            // If Top Result is an artist without embedded featured tracks, fill with up to 3 top matching songs.
            if matches!(top.target, Target::Artist(_)) && top.featured_tracks.is_empty() && !songs.is_empty() {
                top.featured_tracks = songs.iter().take(3).cloned().collect();
            }
        } else {
            // Smart fallback when InnerTube omits `musicCardShelfRenderer`.
            let q_lower = query.trim().to_ascii_lowercase();
            let matching_artist = artists
                .first()
                .filter(|a| !q_lower.is_empty() && (a.title.to_ascii_lowercase().contains(&q_lower) || q_lower.contains(&a.title.to_ascii_lowercase())));
            if let Some(artist) = matching_artist {
                top_result = Some(ytm::TopResult {
                    title: artist.title.clone(),
                    subtitle: artist.subtitle.clone(),
                    thumbs: artist.thumbs.clone(),
                    target: artist.target.clone(),
                    featured_tracks: songs.iter().take(3).cloned().collect(),
                });
            } else if let Some(song) = songs.first() {
                top_result = Some(ytm::TopResult {
                    title: song.title.clone(),
                    subtitle: song.artist_line(),
                    thumbs: song.thumbs.clone(),
                    target: Target::Song(song.clone()),
                    featured_tracks: Vec::new(),
                });
            }
        }

        Ok(AllSearchResults { top_result, songs, videos, artists, albums, playlists })
    }

    /// Fetch an artist's profile, top songs, albums/singles, playlists, and similar artists.
    pub async fn artist(&self, browse_id: &str) -> anyhow::Result<ArtistPage> {
        let mut page = ytm::artist(&self.api, browse_id, false).await?;
        if page.top.is_empty()
            && let Some(pl_id) = page.top_playlist.as_deref()
            && let Ok(pl) = ytm::playlist(&self.api, pl_id, false, Some(25)).await
        {
            page.top = pl.tracks;
        }
        Ok(page)
    }

    /// Fetch an album (`MPRE...`) or playlist (`PL...`, `VL...`, `RDCLAK...`, `OLAK...`) and its tracks.
    pub async fn collection(&self, browse_id: &str) -> anyhow::Result<Collection> {
        let id = browse_id.trim();
        if id.starts_with("MPRE") || id.starts_with("FEmusic_library_privately_owned_release") {
            ytm::album(&self.api, id).await
        } else {
            let playlist_id = id.strip_prefix("VL").unwrap_or(id);
            ytm::playlist(&self.api, playlist_id, false, Some(500)).await
        }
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
