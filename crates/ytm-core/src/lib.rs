//! Headless YouTube Music core library: InnerTube API transport, search & page
//! parsing, stream URL resolution, and synced lyrics fetching.
//!
//! Free of desktop UI (`egui`/`eframe`) and audio playback (`rodio`) dependencies.

#[macro_use]
pub mod i18n;
pub mod cache;
pub mod client;
pub mod innertube;
pub mod jam;
pub mod locale;
pub mod lyrics;
pub mod lyrics_cache;
pub mod model;
pub mod pages;
pub mod proxy;
pub mod resolver;
pub mod time;
pub mod vault;
pub mod webmusic;
pub mod ytm;
pub mod ytmapi;

pub use client::{CoreClient, CoreConfig};
pub use time::{unix_ms, unix_secs};
