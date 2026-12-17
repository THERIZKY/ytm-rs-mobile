//! Parsed page and collection models returned by `ytm.rs`.

use std::collections::HashSet;

use crate::model::{self, Card, Target, Thumb, Track};
use crate::ytm;

pub struct Explore {
    pub new_albums: Vec<Card>,
    /// Every new album and single, as YouTube Music's own page lists them: Show all's.
    pub new_all: Vec<Card>,
    pub charts: Vec<Card>,
    pub top: Vec<Track>,
    /// Moods & genres: the categories it opens.
    pub moods: Vec<ytm::MoodGroup>,
}

/// A search's list that opens in full from its Show all. The songs' and the videos' pages
/// turn over independently.
#[derive(Clone, Copy, PartialEq, Eq, Hash, Debug)]
pub enum SearchSection {
    Songs,
    Videos,
    /// Every artist, album or playlist found, where the page shows the few the search's
    /// own answer ranked.
    Artists,
    Albums,
    Playlists,
}

pub struct SearchResults {
    pub query: String,
    /// All of YouTube Music, or just your library or your uploads.
    pub scope: ytm::Scope,
    /// YouTube Music's own Top result for the search, when it answered with one.
    pub top: Option<Card>,
    /// The spelling its answer went by, or offers.
    pub spelling: Option<ytm::Spelling>,
    pub tracks: Vec<Track>,
    /// The token for the songs after these, while YouTube Music has more.
    pub tracks_more: Option<String>,
    /// Whether those songs are on their way.
    pub tracks_more_loading: bool,
    /// Videos, including uploads that have no song version (remixes, live sets).
    pub videos: Vec<Track>,
    /// The token for the videos after these, while YouTube Music has more.
    pub videos_more: Option<String>,
    /// Whether those videos are on their way.
    pub videos_more_loading: bool,
    pub albums: Vec<Card>,
    pub artists: Vec<Card>,
    pub playlists: Vec<Card>,
    /// Every artist, album and playlist the searches of each kind found, for Show all,
    /// when the shelves above are the few the search's own answer ranked.
    pub all_artists: Vec<Card>,
    pub all_albums: Vec<Card>,
    pub all_playlists: Vec<Card>,
    /// Playlists made by YouTube Music's listeners.
    pub community: Vec<Card>,
    /// Podcast shows and episodes, when podcasts are shown.
    pub podcasts: Vec<Card>,
    pub episodes: Vec<Track>,
}

/// An album or playlist page.
pub struct Collection {
    pub id: String,
    pub is_album: bool,
    /// Album's playlist ID for saving it to the account library.
    pub save_id: Option<String>,
    /// The list's own mix, which its Radio button plays (see `ytm::radio`).
    pub mix: Option<String>,
    pub title: String,
    pub subtitle: String,
    /// Album artists / playlist owner named in the subtitle, clickable.
    pub artists: Vec<model::Link>,
    pub description: Option<String>,
    pub thumbs: Vec<Thumb>,
    pub tracks: Vec<Track>,
    /// By row, the music video an album row stood for before its song took its place
    /// (`None`: the row wasn't swapped). Its credits link artists the album only names.
    pub album_credit_videos: Vec<Option<String>>,
    /// Each track's playlist entry id (`setVideoId`), for removing it; empty for albums.
    pub set_ids: Vec<Option<String>>,
    /// How many songs the playlist's header counts (unplayable ones too, so it can be more
    /// than `tracks`); kept in step with removals and unlikes made here.
    pub count: Option<u64>,
    /// The account's own playlist (editable), not one saved from someone else.
    pub owned: bool,
    /// Your own playlist's sort orders, from YouTube Music's menu. Empty for anything else.
    pub sorts: Vec<PlaylistSort>,
    /// The token that asks for your own playlist's suggested songs, from the page that
    /// listed it (see `ytm::playlist_suggestions`). `None` for anything else, or when
    /// YouTube Music offers none for it.
    pub suggestions_token: Option<String>,
}

/// One of YouTube Music's orders for your own playlist. Picking one saves it to the
/// playlist, as YouTube Music does, so it loads in that order everywhere. Manual ordering
/// brings the custom order back as it was.
pub struct PlaylistSort {
    pub name: String,
    /// The order it loads in now.
    pub on: bool,
    /// The custom order, the one songs can be dragged around in.
    pub manual: bool,
    /// What picking it sends to `browse/edit_playlist`.
    pub actions: serde_json::Value,
}

impl Collection {
    /// The video whose credits row `row` (playing `playback_id`) links its artists by: the
    /// music video it stood for, else the song itself. By row, as two rows can play one song.
    pub fn artist_credit_video<'a>(&'a self, row: usize, playback_id: &'a str) -> &'a str {
        self.album_credit_videos.get(row).and_then(Option::as_deref).unwrap_or(playback_id)
    }

    /// A podcast show: its page lists episodes.
    pub fn is_show(&self) -> bool {
        ytm::is_show(&self.id)
    }

    /// The number of tracks or episodes in this collection.
    pub fn item_count(&self, count: u64) -> String {
        if self.is_show() {
            crate::tr!("status-episodes", count = count)
        } else {
            crate::tr!("status-songs", count = count)
        }
    }

    /// The subtitle, with the song count for a playlist.
    pub fn byline(&self) -> String {
        match self.count {
            Some(n) if self.subtitle.is_empty() => self.item_count(n),
            Some(n) => format!("{} • {}", self.subtitle, self.item_count(n)),
            None => self.subtitle.clone(),
        }
    }

    /// Move row `from` to the gap `gap` between rows (0 is above the first), both counted
    /// before the move. Returns the entry moved and the one now after it (`None` at the
    /// end), which is how YouTube Music takes a move; `None`, with nothing moved, when
    /// they're out of range or it didn't say which entries they are.
    pub fn move_row(&mut self, from: usize, gap: usize) -> Option<(String, Option<String>)> {
        let n = self.tracks.len();
        if from >= n || gap > n || self.set_ids.len() != n {
            return None;
        }
        let entry = self.set_ids[from].clone()?;
        let next = if gap < n { Some(self.set_ids[gap].clone()?) } else { None };
        let to = if gap > from { gap - 1 } else { gap };
        let (t, set) = (self.tracks.remove(from), self.set_ids.remove(from));
        self.tracks.insert(to, t);
        self.set_ids.insert(to, set);
        Some((entry, next))
    }

    /// Take rows out (sorted indices), and out of the count.
    pub fn remove_rows(&mut self, rows: &[usize]) {
        for &i in rows.iter().rev() {
            if i < self.tracks.len() {
                self.tracks.remove(i);
                if i < self.set_ids.len() {
                    self.set_ids.remove(i);
                }
                self.count = self.count.map(|n| n.saturating_sub(1));
            }
        }
    }
}

#[derive(Clone, Debug, PartialEq, Eq)]
pub struct ArtistReleaseSource {
    pub browse_id: String,
    pub params: String,
    pub continuation: Option<String>,
    pub single: bool,
}

pub type ArtistReleasePage = (Vec<Card>, Option<String>);

pub enum ArtistReleaseLoad {
    Ready(ArtistReleaseSource),
    Loading(ArtistReleaseSource),
    Failed(ArtistReleaseSource),
    Exhausted,
}

pub struct ArtistReleaseShelf {
    pub title: String,
    pub cards: Vec<Card>,
    pub load: ArtistReleaseLoad,
}

impl ArtistReleaseShelf {
    pub fn start(&mut self) -> Option<ArtistReleaseSource> {
        let source = match &self.load {
            ArtistReleaseLoad::Ready(source) | ArtistReleaseLoad::Failed(source) => source.clone(),
            _ => return None,
        };
        self.load = ArtistReleaseLoad::Loading(source.clone());
        Some(source)
    }

    pub fn finish(&mut self, page: Option<ArtistReleasePage>, artist: &model::Link) {
        let ArtistReleaseLoad::Loading(source) = &self.load else { return };
        let Some((cards, next)) = page else {
            self.load = ArtistReleaseLoad::Failed(source.clone());
            return;
        };
        let mut seen: HashSet<String> = self.cards.iter().filter_map(|c| match &c.target {
            Target::Album(id) => Some(id.clone()),
            _ => None,
        }).collect();
        self.cards.extend(cards.into_iter().filter(|c| matches!(&c.target, Target::Album(id) if seen.insert(id.clone())))
            .map(|c| ytm::artist_release_card(c, artist, source.single)));
        self.load = match next {
            Some(next) => ArtistReleaseLoad::Ready(ArtistReleaseSource { continuation: Some(next), ..source.clone() }),
            None => ArtistReleaseLoad::Exhausted,
        };
    }
}

pub struct ArtistPage {
    pub id: String,
    pub name: String,
    pub banner: Vec<Thumb>,
    pub subscribers: Option<u64>,
    /// How many people listened in the last month, as YouTube Music counts them.
    pub monthly_audience: Option<u64>,
    /// The account subscribes to it (false signed out).
    pub subscribed: bool,
    /// What subscribing takes; it isn't always the page's id.
    pub channel_id: Option<String>,
    /// The artist's own mix, which its Radio button plays (see `ytm::radio`).
    pub mix: Option<String>,
    /// When it was asked for: a subscribe change answered since outranks `subscribed`.
    pub asked: std::time::Instant,
    pub description: Option<String>,
    pub top: Vec<Track>,
    /// "Top songs" playlist behind the shelf's Show all button.
    pub top_playlist: Option<String>,
    pub releases: Vec<ArtistReleaseShelf>,
    pub videos: Vec<Card>,
    /// Some of their songs in your library ("From your library"); signed in only.
    pub library: Vec<Card>,
    /// The playlist with all of them (see `ytm::library_artist`).
    pub library_list: Option<String>,
    pub playlists: Vec<Card>,
    pub similar: Vec<Card>,
}

pub struct Library {
    pub playlists: Vec<Card>,
    pub albums: Vec<Card>,
    /// Saved podcast shows, when podcasts are shown.
    pub podcasts: Vec<Card>,
    /// Subscribed artists.
    pub artists: Vec<Card>,
    /// That part didn't load (YouTube Music refused it, say): the one shown stays.
    pub playlists_failed: bool,
    pub albums_failed: bool,
    pub artists_failed: bool,
}

/// The signed-in account's channels.
pub struct Channels {
    pub list: Vec<ytm::Channel>,
    /// The page id of the one requests go as (`None`: the account's own).
    pub current: Option<String>,
    /// [`crate::ytmapi::Api::epoch`] when listed: a switch picked from here applies only then.
    pub epoch: u64,
}
