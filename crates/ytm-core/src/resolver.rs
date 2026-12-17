//! Stream URL resolution: picks the fastest available YouTube audio source,
//! handles fallbacks (visionOS progressive, visionOS HLS, iOS Producer, and
//! desktop-supplied signed-in / external resolvers), and tracks per-song refusals.

use std::future::Future;
use std::pin::Pin;
use std::sync::Arc;
use std::sync::atomic::{AtomicBool, Ordering};
use std::time::{Duration, Instant};

use crate::innertube::{self, AudioQuality, Want};
use crate::webmusic::{self, ChallengeSolver};
use crate::{proxy, ytmapi};

/// Timeout used when probing a podcast feed redirect chain.
const PROBE_TIMEOUT: Duration = Duration::from_secs(20);

/// How long a source that refused a song's stream is passed over for it.
pub const REFUSAL_KEPT: Duration = Duration::from_secs(10 * 60);

/// What a stream download or player fetches.
#[derive(Clone, Debug, PartialEq, Eq)]
pub enum Media {
    /// One file, in ranges: `FIRST` bytes, then `BLOCK`s.
    File(String),
    /// A podcast feed's file on its own server: the same ranges, asked for in a
    /// `Range` header (googlevideo's `&range=` means nothing there).
    Feed(String),
    /// An HLS playlist's segments, one block each.
    Segments(Vec<String>),
    /// HLS segments carrying audio and video in MPEG-TS. Only the AAC is buffered.
    TransportStream(Vec<String>),
}

/// Where a podcast feed's file ends up after its redirects (trackers, mostly), and its
/// size: asked with a one-byte range, which also shows the server serves ranges.
pub async fn probe_feed(http: &reqwest::Client, url: &str, ua: &str) -> anyhow::Result<(String, u64)> {
    let resp = tokio::time::timeout(PROBE_TIMEOUT, http.get(url).header("User-Agent", ua).header("Range", "bytes=0-0").send())
        .await
        .map_err(|_| anyhow::anyhow!("the podcast's server didn't answer"))?
        .and_then(reqwest::Response::error_for_status)
        .map_err(reqwest::Error::without_url)?;
    anyhow::ensure!(resp.status() == reqwest::StatusCode::PARTIAL_CONTENT, "the podcast's server doesn't serve ranges ({})", resp.status());
    let total = resp
        .headers()
        .get(reqwest::header::CONTENT_RANGE)
        .and_then(|v| v.to_str().ok())
        .and_then(|v| v.rsplit_once('/'))
        .and_then(|(_, t)| t.parse().ok())
        .ok_or_else(|| anyhow::anyhow!("the podcast's server didn't give the file's size"))?;
    Ok((resp.url().to_string(), total))
}

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum Source {
    VisionOs,
    /// The visionOS player's HLS segments: where its file URLs are cut off at 1 MiB.
    VisionOsHls,
    /// iOS Producer's file, for a Made for Kids song visionOS refuses (#497).
    IosProducer,
    WebMusic,
    /// An RSS podcast episode's file, which the web player finds without Premium.
    Feed,
    YtDlp,
    YtDlpAfterBotCheck,
    SafariHls,
}

/// Resolved audio stream metadata and media URLs.
#[derive(Clone, Debug)]
pub struct ResolvedStream {
    pub media: Media,
    /// HLS: each segment's start (s).
    pub starts: Option<Vec<f64>>,
    /// Bytes (a file; 0 for segments).
    pub size: u64,
    pub duration_ms: u64,
    pub user_agent: String,
    pub loudness_db: Option<f32>,
    /// Opus in WebM; otherwise AAC in MP4, or a podcast feed's file.
    pub opus: bool,
}

impl ResolvedStream {
    /// For the log.
    pub fn kind(&self) -> &'static str {
        match (&self.media, self.opus) {
            (Media::Feed(_), _) => "podcast feed file",
            (_, true) => "Opus",
            _ => "AAC",
        }
    }
}

/// Stream transport kind returned for native mobile players such as ExoPlayer.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum MobileStreamKind {
    Progressive,
    Hls,
}

/// Direct playable stream URL and headers for mobile/ExoPlayer playback.
#[derive(Clone, Debug)]
pub struct MobileStream {
    pub url: String,
    pub kind: MobileStreamKind,
    pub mime_type: String,
    pub user_agent: String,
    pub duration_ms: u64,
    pub content_length: Option<u64>,
    pub loudness_db: Option<f32>,
    pub expires_at_unix: Option<u64>,
    pub source: Source,
}

/// Optional platform hook for desktop-only external resolvers (yt-dlp, Safari HLS).
pub trait ExternalResolver: Send + Sync {
    fn resolve_external<'a>(
        &'a self,
        source: Source,
        session: &'a webmusic::Session,
        video_id: &'a str,
        want: Want,
    ) -> Pin<Box<dyn Future<Output = anyhow::Result<ResolvedStream>> + Send + 'a>>;
}

/// The signed-in players a song visionOS can't play tries in turn: Premium's web player,
/// the Safari HLS backup (`safari`: playback with the setting on) after a bot check, then
/// yt-dlp. Those that refused the song's stream lately (`refused`) are passed over.
pub fn signed_in_order(premium: bool, safari: bool, blocked: bool, refused: impl Fn(Source) -> bool) -> Vec<Source> {
    let ytdlp = if blocked { Source::YtDlpAfterBotCheck } else { Source::YtDlp };
    [premium.then_some(Source::WebMusic), (safari && blocked).then_some(Source::SafariHls), Some(ytdlp)]
        .into_iter()
        .flatten()
        .filter(|&s| !refused(s))
        .collect()
}

/// Whether visionOS's file is out for a song: it refused the song's stream lately
/// (`refused`), or, for a download (`best`), its files are refused past 1 MiB here
/// (`hls_only`). A download takes the whole file, so it would stop there too.
pub fn visionos_file_out(best: bool, hls_only: bool, refused: impl FnOnce() -> bool) -> bool {
    (best && hls_only) || refused()
}

/// Songs whose stream a source refused for good (HTTP 403s past fresh URLs), lately.
#[derive(Default)]
pub struct Refusals(std::sync::Mutex<Vec<(String, Source, Instant)>>);

impl Refusals {
    pub fn add(&self, video_id: &str, source: Source, now: Instant) {
        let mut list = self.0.lock().unwrap();
        list.retain(|(_, _, at)| now.duration_since(*at) < REFUSAL_KEPT);
        list.push((video_id.to_owned(), Self::player(source), now));
    }

    pub fn has(&self, video_id: &str, source: Source, now: Instant) -> bool {
        let source = Self::player(source);
        self.0.lock().unwrap().iter().any(|(id, s, at)| id == video_id && *s == source && now.duration_since(*at) < REFUSAL_KEPT)
    }

    /// yt-dlp is one player, bot check or not.
    fn player(source: Source) -> Source {
        if source == Source::YtDlpAfterBotCheck { Source::YtDlp } else { source }
    }
}

/// The anonymous visionOS player refused because the song needs an account:
/// age-restricted (LOGIN_REQUIRED) or Music Premium only.
pub fn needs_account(e: &anyhow::Error) -> bool {
    let msg = e.to_string();
    msg.contains("LOGIN_REQUIRED") || msg.contains("Premium")
}

pub fn bot_check(e: &anyhow::Error) -> bool {
    e.downcast_ref::<innertube::Refused>().is_some_and(|r| {
        r.status == "LOGIN_REQUIRED" && r.reason.to_ascii_lowercase().contains("not a bot")
    })
}

/// Whether a refreshed stream's segments fit the buffer. The download checks their
/// count. A Safari playlist can be cut differently each time, and each block holds
/// one segment's audio, so its start times must match too.
pub fn same_segments(source: Source, old: Option<&[f64]>, new: Option<&[f64]>) -> bool {
    source != Source::SafariHls || old == new
}

/// The anonymous visionOS player says the video isn't there ("ERROR: This video is not
/// available"), which is also its answer for an episode of a podcast added by RSS.
/// Nothing in that answer tells the two apart.
pub fn not_available(e: &anyhow::Error) -> bool {
    e.downcast_ref::<innertube::Refused>().is_some_and(|r| matches!(r.status.as_str(), "ERROR" | "UNPLAYABLE"))
}

/// Stateful stream URL resolver shared between desktop and headless/mobile clients.
#[derive(Clone)]
pub struct Resolver {
    api: Arc<ytmapi::Api>,
    solver: Option<Arc<dyn ChallengeSolver>>,
    external: Option<Arc<dyn ExternalResolver>>,
    /// Whether the signed-in account has Premium; checked once per sign-in. A failed
    /// check is retried no sooner than `PREMIUM_RETRY` later.
    premium: Arc<tokio::sync::Mutex<Result<bool, Option<Instant>>>>,
    /// High quality: with Premium, every song goes through the signed-in web player
    /// for its 256 kbps stream instead of the anonymous 128 kbps one.
    hq: Arc<AtomicBool>,
    backup_stream: Arc<AtomicBool>,
    /// The visionOS player's file URLs were refused past 1 MiB this session (YouTube
    /// wants a PO token for them on this network): songs play from its HLS segments.
    visionos_hls: Arc<AtomicBool>,
    /// Sources whose stream of a song was refused lately: it reopens from the next one.
    refusals: Arc<Refusals>,
}

impl Resolver {
    pub fn new(api: Arc<ytmapi::Api>) -> Self {
        Self {
            api,
            solver: None,
            external: None,
            premium: Arc::new(tokio::sync::Mutex::new(Err(None))),
            hq: Default::default(),
            backup_stream: Default::default(),
            visionos_hls: Default::default(),
            refusals: Default::default(),
        }
    }

    pub fn with_solver(mut self, solver: Arc<dyn ChallengeSolver>) -> Self {
        self.solver = Some(solver);
        self
    }

    pub fn with_external(mut self, external: Arc<dyn ExternalResolver>) -> Self {
        self.external = Some(external);
        self
    }

    fn http(&self) -> reqwest::Client {
        proxy::http()
    }

    pub fn set_high_quality(&self, on: bool) {
        self.hq.store(on, Ordering::Relaxed);
    }

    pub fn backup_stream(&self) -> bool {
        self.backup_stream.load(Ordering::Relaxed)
    }

    pub fn swap_backup_stream(&self, on: bool) -> bool {
        self.backup_stream.swap(on, Ordering::Relaxed)
    }

    pub fn visionos_hls_enabled(&self) -> bool {
        self.visionos_hls.load(Ordering::Relaxed)
    }

    /// Flip the session to visionOS HLS; returns whether it was already enabled.
    pub fn mark_visionos_hls(&self) -> bool {
        self.visionos_hls.swap(true, Ordering::Relaxed)
    }

    /// Record that `source` refused its stream for `video_id` for good (HTTP 403s past refreshes).
    pub fn note_refusal(&self, source: Source, video_id: &str) {
        log::warn!("{video_id}: {source:?} refused its stream; trying the next source from now on");
        // visionOS's HLS, next in line, goes before its file once the song reopens.
        if source == Source::VisionOs && !self.visionos_hls.swap(true, Ordering::Relaxed) {
            log::warn!("visionOS file streams are refused here past 1 MiB; playing HLS from now on");
        }
        self.refusals.add(video_id, source, Instant::now());
    }

    /// Whether `source` refused its stream of `video_id` lately.
    pub fn refused(&self, video_id: &str, source: Source) -> bool {
        let refused = self.refusals.has(video_id, source, Instant::now());
        if refused {
            log::info!("{video_id}: {source:?} refused it lately; passing it over");
        }
        refused
    }

    pub async fn reset_premium(&self) {
        *self.premium.lock().await = Err(None);
    }

    pub async fn lock_premium(&self) -> tokio::sync::MutexGuard<'_, Result<bool, Option<Instant>>> {
        self.premium.lock().await
    }

    /// The Premium check has answered, and the account doesn't have it. Doesn't ask or
    /// wait: while a check is running, it's not known yet.
    pub fn known_not_premium(&self) -> bool {
        self.premium.try_lock().is_ok_and(|p| matches!(*p, Ok(false)))
    }

    /// Premium accounts can stream signed-in web player URLs without a PO token.
    pub async fn is_premium(&self, session: &webmusic::Session) -> bool {
        const PREMIUM_RETRY: Duration = Duration::from_secs(300);
        let mut premium = self.premium.lock().await;
        match *premium {
            Ok(p) => return p,
            Err(Some(at)) if at.elapsed() < PREMIUM_RETRY => return false,
            Err(_) => {}
        }
        match session.is_premium(&self.http()).await {
            Ok(p) => {
                log::info!("account has Premium: {p}");
                *premium = Ok(p);
                p
            }
            Err(e) => {
                log::warn!("Premium check failed: {e:#}");
                *premium = Err(Some(Instant::now()));
                false
            }
        }
    }

    /// Warm up the signed-in solver if the account has Premium.
    pub async fn warm_signed_in_now(&self) {
        let Some(solver) = self.solver.as_ref() else { return };
        let Some(session) = self.api.account() else { return };
        if self.is_premium(&session).await
            && let Err(e) = solver.warm(&self.http()).await
        {
            log::warn!("solver warm-up failed: {e:#}");
        }
    }

    /// Resolve a playable stream URL for mobile players (ExoPlayer): returns either a
    /// direct progressive audio URL (Opus/WebM or AAC/MP4) or an HLS media playlist URL
    /// (`itag 234`), falling back to iOS Producer for Made for Kids tracks.
    pub async fn resolve_mobile(&self, video_id: &str, prefer_hls: bool) -> anyhow::Result<MobileStream> {
        self.resolve_mobile_with_quality(video_id, prefer_hls, AudioQuality::High).await
    }

    /// Resolve a playable mobile stream URL honoring the user's preferred [`AudioQuality`] tier.
    pub async fn resolve_mobile_with_quality(&self, video_id: &str, prefer_hls: bool, quality: AudioQuality) -> anyhow::Result<MobileStream> {
        let use_hls = prefer_hls || self.visionos_hls_enabled();
        if use_hls && !self.refused(video_id, Source::VisionOsHls) {
            match self.visionos_hls_playlist(video_id).await {
                Ok(p) => return Ok(mobile_hls(p)),
                Err(e) if needs_account(&e) => return Err(e),
                Err(e) => log::warn!("mobile HLS failed for {video_id} ({e:#}); trying progressive"),
            }
        }
        if !self.refused(video_id, Source::VisionOs) {
            match self.visionos_stream_with_quality(video_id, quality).await {
                Ok(s) => return Ok(mobile_progressive(s, innertube::UA, Source::VisionOs)),
                Err(e) if needs_account(&e) => return Err(e),
                Err(e) if not_available(&e) => {
                    if !self.refused(video_id, Source::IosProducer) {
                        match self.ios_producer_stream_with_quality(video_id, quality).await {
                            Ok(s) => return Ok(mobile_progressive(s, innertube::IOS_PRODUCER_UA, Source::IosProducer)),
                            Err(ios) => {
                                log::info!("{video_id}: iOS Producer can't play it either ({ios:#})");
                                return Err(e);
                            }
                        }
                    }
                    return Err(e);
                }
                Err(e) => {
                    // Progressive failed for another reason; try HLS once if we haven't already.
                    if !use_hls
                        && !self.refused(video_id, Source::VisionOsHls)
                        && let Ok(p) = self.visionos_hls_playlist(video_id).await
                    {
                        return Ok(mobile_hls(p));
                    }
                    return Err(e);
                }
            }
        }
        anyhow::ensure!(!self.refused(video_id, Source::IosProducer), "{}", crate::tr!("backend-stream-refused"));
        Ok(mobile_progressive(self.ios_producer_stream_with_quality(video_id, quality).await?, innertube::IOS_PRODUCER_UA, Source::IosProducer))
    }

    /// Find a stream URL, trying the fastest source that can play the song. A download
    /// (`want` other than `Play`) takes the high quality stream whatever the setting, and
    /// waits for the solver it needs. Playback takes Opus where there is one (Premium's
    /// 774 at ~256 kbps, else 251); a download takes the format it's saved in.
    pub async fn resolve(&self, video_id: &str, want: Want) -> anyhow::Result<(Source, ResolvedStream)> {
        let best = want != Want::Play;
        let hq = best || self.hq.load(Ordering::Relaxed);
        if best
            && let Some(solver) = self.solver.as_ref()
            && !solver.ready()
            && let Some(session) = self.api.account()
            && self.is_premium(&session).await
            && let Err(e) = solver.warm(&self.http()).await
        {
            log::warn!("solver warm-up failed: {e:#}");
        }
        // High quality needs the signed-in player's solver. Until it's prepared (a new
        // install, a new player version: ~5 s or more), play standard quality at once.
        // Without Premium it's never prepared, and standard quality is all there is.
        let solver_ready = self.solver.as_ref().is_some_and(|s| s.ready());
        if hq && self.solver.is_some() && !solver_ready && self.api.account().is_some() && !self.known_not_premium() {
            log::info!("{video_id}: solver not ready yet, standard quality for now");
            let this = self.clone();
            tokio::spawn(async move { this.warm_signed_in_now().await });
        }
        let visionos_out = || visionos_file_out(best, self.visionos_hls.load(Ordering::Relaxed), || self.refused(video_id, Source::VisionOs));
        // The signed-in web player refused already: it isn't asked again below.
        let mut web_refused = false;
        if hq
            && solver_ready
            && let Some(session) = self.api.account()
            && self.is_premium(&session).await
            && !self.refused(video_id, Source::WebMusic)
        {
            match self.resolve_from(Source::WebMusic, video_id, want).await {
                // No Opus for an .opus download: visionOS's 251, else this 256 kbps AAC.
                Ok(aac) if want == Want::Opus && !aac.opus && !visionos_out() => {
                    return Ok(match self.resolve_from(Source::VisionOs, video_id, want).await {
                        Ok(s) if s.opus => (Source::VisionOs, s),
                        _ => (Source::WebMusic, aac),
                    });
                }
                Ok(s) => return Ok((Source::WebMusic, s)),
                // Not fatal: the usual 128 kbps stream still plays.
                Err(e) => {
                    web_refused = e.downcast_ref::<innertube::Refused>().is_some();
                    log::warn!("high quality stream failed for {video_id} ({e:#}); using standard quality");
                }
            }
        }
        // Downloads stay on the file stream: they're saved as the file it is.
        if !best && self.visionos_hls.load(Ordering::Relaxed) && !self.refused(video_id, Source::VisionOsHls) {
            match self.resolve_from(Source::VisionOsHls, video_id, Want::Aac).await {
                Ok(s) => return Ok((Source::VisionOsHls, s)),
                // The signed-in paths below take it.
                Err(e) if needs_account(&e) => {}
                Err(e) => log::warn!("HLS stream failed for {video_id} ({e:#}); trying the file stream"),
            }
        }
        // visionOS refused this song's stream lately, or its files here for a download: the
        // players after it take it.
        if visionos_out() {
            if let Some(session) = self.api.account() {
                match self.signed_in(&session, video_id, want, false).await {
                    Ok(found) => return Ok(found),
                    Err(e) => log::warn!("{video_id}: no signed-in player took it ({e:#}); trying iOS Producer"),
                }
            }
            anyhow::ensure!(!self.refused(video_id, Source::IosProducer), "{}", crate::tr!("backend-stream-refused"));
            return Ok((Source::IosProducer, self.resolve_from(Source::IosProducer, video_id, Want::Aac).await?));
        }
        match self.resolve_from(Source::VisionOs, video_id, want).await {
            Ok(s) => Ok((Source::VisionOs, s)),
            // Age-restricted or Premium-only: only signed-in web players get it.
            Err(e) if needs_account(&e) => {
                log::info!("{video_id} needs a signed-in player ({e:#})");
                let session = self.api.account().ok_or_else(|| anyhow::anyhow!("sign in to play this song"))?;
                self.signed_in(&session, video_id, want, bot_check(&e)).await
            }
            // visionOS answers the same for a video that's gone, one blocked where the
            // user is (#373), a Made for Kids song (#497), and an episode of a podcast added
            // by RSS. The signed-in web player gets one try: it may play the first two, and
            // has the episode's feed. Then iOS Producer, which plays Made for Kids songs: last,
            // so the others don't wait for it.
            Err(e) if not_available(&e) => {
                if let Some(session) = self.api.account().filter(|_| !web_refused) {
                    match self.signed_in_retry(&session, video_id, want).await {
                        Ok(found) => {
                            log::info!("{video_id}: visionOS said {e}; {:?} plays it", found.0);
                            return Ok(found);
                        }
                        Err(web) if web.downcast_ref::<innertube::Refused>().is_some() => {
                            log::info!("{video_id}: the signed-in web player says {web} too");
                        }
                        Err(web) => log::warn!("{video_id}: signed-in retry failed: {web:#}"),
                    }
                }
                if self.refused(video_id, Source::IosProducer) {
                    return Err(anyhow::anyhow!("{}", crate::tr!("backend-stream-refused")));
                }
                match self.resolve_from(Source::IosProducer, video_id, Want::Aac).await {
                    Ok(s) => {
                        log::info!("{video_id}: visionOS said {e}; iOS Producer plays it");
                        Ok((Source::IosProducer, s))
                    }
                    Err(ios) => {
                        log::info!("{video_id}: iOS Producer can't play it either ({ios:#})");
                        Err(e)
                    }
                }
            }
            Err(e) => Err(e),
        }
    }

    /// For a song visionOS says isn't available, ask the signed-in web player: an RSS
    /// episode plays from its feed, and a song it plays comes from it with Premium, else
    /// from yt-dlp. A video that's gone costs that one request, as it did before.
    async fn signed_in_retry(&self, session: &webmusic::Session, video_id: &str, want: Want) -> anyhow::Result<(Source, ResolvedStream)> {
        if !self.refused(video_id, Source::Feed)
            && let Some(solver) = self.solver.as_deref()
            && let Some(feed) = session.feed(&self.http(), solver, video_id).await?
        {
            return Ok((Source::Feed, self.feed_stream(feed).await?));
        }
        let source = if self.is_premium(session).await { Source::WebMusic } else { Source::YtDlp };
        // iOS Producer, after this, may still have it.
        anyhow::ensure!(!self.refused(video_id, source), "{source:?} refused this song lately");
        Ok((source, self.resolve_from(source, video_id, want).await?))
    }

    /// A song visionOS can't play, from the signed-in players in turn (`signed_in_order`).
    /// `blocked`: visionOS ran into YouTube's bot check.
    async fn signed_in(&self, session: &webmusic::Session, video_id: &str, want: Want, blocked: bool) -> anyhow::Result<(Source, ResolvedStream)> {
        let premium = self.is_premium(session).await;
        // Downloads stay on the file stream: they're saved as the file it is.
        let safari = want == Want::Play && self.backup_stream.load(Ordering::Relaxed);
        let mut last = None;
        let mut feed_asked = false;
        for source in signed_in_order(premium, safari, blocked, |s| self.refused(video_id, s)) {
            // Should visionOS ask to sign in for an episode of a podcast added by RSS
            // (it says those aren't available too), the web player has its file.
            if source != Source::WebMusic
                && !std::mem::replace(&mut feed_asked, true)
                && let Some(s) = self.rss_episode(session, video_id).await?
            {
                return Ok((Source::Feed, s));
            }
            match self.resolve_from(source, video_id, want).await {
                Ok(s) => return Ok((source, s)),
                Err(e) => {
                    log::warn!("{source:?} failed for {video_id} ({e:#})");
                    last = Some(e);
                }
            }
        }
        if !feed_asked && let Some(s) = self.rss_episode(session, video_id).await? {
            return Ok((Source::Feed, s));
        }
        Err(last.unwrap_or_else(|| anyhow::anyhow!("{}", crate::tr!("backend-stream-refused"))))
    }

    /// The feed's file when `video_id` is an episode of a podcast added by RSS, `None`
    /// for anything else. The web player's refusal is only logged: the caller has its own
    /// error to give.
    async fn rss_episode(&self, session: &webmusic::Session, video_id: &str) -> anyhow::Result<Option<ResolvedStream>> {
        if self.refused(video_id, Source::Feed) {
            return Ok(None);
        }
        let Some(solver) = self.solver.as_deref() else {
            return Ok(None);
        };
        match session.feed(&self.http(), solver, video_id).await {
            Ok(Some(feed)) => self.feed_stream(feed).await.map(Some),
            Ok(None) => Ok(None),
            Err(e) => {
                log::info!("{video_id}: web player: {e:#}");
                Ok(None)
            }
        }
    }

    /// The stream `want` takes from `source`: Opus can come from visionOS (251), the web
    /// player (Premium's 774 too) or, for a download, yt-dlp (251); HLS is AAC.
    pub async fn resolve_from(&self, source: Source, video_id: &str, want: Want) -> anyhow::Result<ResolvedStream> {
        let plain = |s: innertube::Stream, ua: &str| ResolvedStream {
            media: Media::File(s.url),
            starts: None,
            size: s.size,
            duration_ms: s.duration_ms,
            user_agent: ua.to_owned(),
            loudness_db: s.loudness_db,
            opus: s.opus,
        };
        Ok(match source {
            Source::VisionOs => plain(self.visionos_stream(video_id, want).await?, innertube::UA),
            Source::IosProducer => plain(self.ios_producer_stream(video_id).await?, innertube::IOS_PRODUCER_UA),
            Source::VisionOsHls => {
                let s = self.visionos_hls(video_id).await?;
                let (starts, urls) = s.segments.into_iter().unzip();
                ResolvedStream { media: Media::Segments(urls), starts: Some(starts), size: 0, duration_ms: s.duration_ms, user_agent: innertube::UA.to_owned(), loudness_db: s.loudness_db, opus: false }
            }
            Source::WebMusic => {
                let session = self.api.account().ok_or_else(|| anyhow::anyhow!("signed out"))?;
                let solver = self.solver.as_deref().ok_or_else(|| anyhow::anyhow!("web player solver unavailable"))?;
                match session.audio_stream(&self.http(), solver, video_id, want).await? {
                    webmusic::Audio::YouTube(s) => plain(s, webmusic::UA),
                    webmusic::Audio::Feed(feed) => self.feed_stream(feed).await?,
                }
            }
            Source::Feed => {
                let session = self.api.account().ok_or_else(|| anyhow::anyhow!("signed out"))?;
                let solver = self.solver.as_deref().ok_or_else(|| anyhow::anyhow!("web player solver unavailable"))?;
                let feed = session.feed(&self.http(), solver, video_id).await?.ok_or_else(|| anyhow::anyhow!("not an RSS podcast episode"))?;
                self.feed_stream(feed).await?
            }
            Source::YtDlp | Source::YtDlpAfterBotCheck | Source::SafariHls => {
                let session = self.api.account().ok_or_else(|| anyhow::anyhow!("sign in to play this song"))?;
                let ext = self.external.as_deref().ok_or_else(|| anyhow::anyhow!("external resolver unavailable"))?;
                ext.resolve_external(source, &session, video_id, want).await?
            }
        })
    }

    /// An RSS podcast episode's file, fetched from where its redirects (trackers, mostly)
    /// end, so they aren't followed again for every range.
    async fn feed_stream(&self, feed: webmusic::Feed) -> anyhow::Result<ResolvedStream> {
        let (url, size) = probe_feed(&self.http(), &feed.url, webmusic::UA).await?;
        log::info!("podcast feed file on {}", reqwest::Url::parse(&url).ok().as_ref().and_then(reqwest::Url::host_str).unwrap_or("?"));
        Ok(ResolvedStream {
            media: Media::Feed(url),
            starts: None,
            size,
            duration_ms: feed.duration_ms,
            user_agent: webmusic::UA.to_owned(),
            loudness_db: None,
            opus: false,
        })
    }

    async fn ios_producer_stream(&self, video_id: &str) -> anyhow::Result<innertube::Stream> {
        let vd = self.api.visitor_data(false).await?;
        innertube::ios_producer_audio_stream(&self.http(), video_id, &vd).await
    }

    async fn ios_producer_stream_with_quality(&self, video_id: &str, quality: AudioQuality) -> anyhow::Result<innertube::Stream> {
        let vd = self.api.visitor_data(false).await?;
        innertube::ios_producer_audio_stream_with_quality(&self.http(), video_id, &vd, quality).await
    }

    async fn visionos_hls(&self, video_id: &str) -> anyhow::Result<innertube::HlsStream> {
        let vd = self.api.visitor_data(false).await?;
        match innertube::hls_audio(&self.http(), video_id, &vd).await {
            Ok(s) => Ok(s),
            Err(e) if needs_account(&e) || crate::ytmapi::is_bot_check_error(&e) => Err(e),
            Err(e) if crate::ytmapi::is_network_error(&e) => {
                log::info!("visionOS player (HLS): transport error ({e:#}); resetting pool and retrying");
                crate::proxy::reset_http_pool();
                innertube::hls_audio(&self.http(), video_id, &vd).await
            }
            Err(e) => {
                log::info!("visionOS player (HLS): {e:#}; retrying with new visitor data");
                self.api.invalidate_visitor_data();
                let vd = self.api.visitor_data(true).await?;
                innertube::hls_audio(&self.http(), video_id, &vd).await
            }
        }
    }

    async fn visionos_hls_playlist(&self, video_id: &str) -> anyhow::Result<innertube::HlsPlaylist> {
        let vd = self.api.visitor_data(false).await?;
        match innertube::hls_audio_playlist_url(&self.http(), video_id, &vd).await {
            Ok(s) => Ok(s),
            Err(e) if needs_account(&e) || crate::ytmapi::is_bot_check_error(&e) => Err(e),
            Err(e) if crate::ytmapi::is_network_error(&e) => {
                log::info!("visionOS player (HLS playlist): transport error ({e:#}); resetting pool and retrying");
                crate::proxy::reset_http_pool();
                innertube::hls_audio_playlist_url(&self.http(), video_id, &vd).await
            }
            Err(e) => {
                log::info!("visionOS player (HLS playlist): {e:#}; retrying with new visitor data");
                self.api.invalidate_visitor_data();
                let vd = self.api.visitor_data(true).await?;
                innertube::hls_audio_playlist_url(&self.http(), video_id, &vd).await
            }
        }
    }

    async fn visionos_stream(&self, video_id: &str, want: Want) -> anyhow::Result<innertube::Stream> {
        let vd = self.api.visitor_data(false).await?;
        match innertube::audio_stream(&self.http(), video_id, &vd, want).await {
            Ok(s) => Ok(s),
            Err(e) if needs_account(&e) || crate::ytmapi::is_bot_check_error(&e) => Err(e),
            Err(e) if crate::ytmapi::is_network_error(&e) => {
                log::info!("visionOS player: transport error ({e:#}); resetting pool and retrying");
                crate::proxy::reset_http_pool();
                innertube::audio_stream(&self.http(), video_id, &vd, want).await
            }
            Err(e) => {
                // A stale/flagged visitor ID is the usual cause; retry once with a fresh one.
                log::info!("visionOS player: {e:#}; retrying with new visitor data");
                self.api.invalidate_visitor_data();
                let vd = self.api.visitor_data(true).await?;
                innertube::audio_stream(&self.http(), video_id, &vd, want).await
            }
        }
    }

    async fn visionos_stream_with_quality(&self, video_id: &str, quality: AudioQuality) -> anyhow::Result<innertube::Stream> {
        let vd = self.api.visitor_data(false).await?;
        match innertube::audio_stream_with_quality(&self.http(), video_id, &vd, quality).await {
            Ok(s) => Ok(s),
            Err(e) if needs_account(&e) || crate::ytmapi::is_bot_check_error(&e) => Err(e),
            Err(e) if crate::ytmapi::is_network_error(&e) => {
                log::info!("visionOS player: transport error ({e:#}); resetting pool and retrying");
                crate::proxy::reset_http_pool();
                innertube::audio_stream_with_quality(&self.http(), video_id, &vd, quality).await
            }
            Err(e) => {
                log::info!("visionOS player: {e:#}; retrying with new visitor data");
                self.api.invalidate_visitor_data();
                let vd = self.api.visitor_data(true).await?;
                innertube::audio_stream_with_quality(&self.http(), video_id, &vd, quality).await
            }
        }
    }
}

fn mobile_progressive(s: innertube::Stream, ua: &str, source: Source) -> MobileStream {
    let expires_at_unix = innertube::url_expires_at(&s.url);
    MobileStream {
        url: s.url,
        kind: MobileStreamKind::Progressive,
        mime_type: if s.opus { "audio/webm" } else { "audio/mp4" }.to_owned(),
        user_agent: ua.to_owned(),
        duration_ms: s.duration_ms,
        content_length: (s.size > 0).then_some(s.size),
        loudness_db: s.loudness_db,
        expires_at_unix,
        source,
    }
}

fn mobile_hls(p: innertube::HlsPlaylist) -> MobileStream {
    let expires_at_unix = innertube::url_expires_at(&p.url);
    MobileStream {
        url: p.url,
        kind: MobileStreamKind::Hls,
        mime_type: "application/x-mpegURL".to_owned(),
        user_agent: innertube::UA.to_owned(),
        duration_ms: p.duration_ms,
        content_length: None,
        loudness_db: p.loudness_db,
        expires_at_unix,
        source: Source::VisionOsHls,
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn refused(status: &str, reason: &str) -> anyhow::Error {
        innertube::Refused { status: status.into(), reason: reason.into() }.into()
    }

    #[test]
    fn a_video_visionos_says_isnt_there_may_be_an_rss_episode() {
        assert!(not_available(&refused("ERROR", "This video is not available")));
        assert!(not_available(&refused("UNPLAYABLE", "This video is unavailable")));
        assert!(not_available(&refused("ERROR", "x").context("visionOS player")));
        assert!(!not_available(&refused("LOGIN_REQUIRED", "Sign in to confirm your age")));
        assert!(needs_account(&refused("LOGIN_REQUIRED", "Sign in to confirm your age")));
        assert!(!bot_check(&refused("LOGIN_REQUIRED", "Sign in to confirm your age")));
        assert!(bot_check(&refused("LOGIN_REQUIRED", "Sign in to confirm you’re not a bot")));
        assert!(!needs_account(&refused("ERROR", "This video is not available")));
        let region = refused("UNPLAYABLE", "The uploader has not made this video available in your country");
        assert!(not_available(&region) && !needs_account(&region));
        let premium = refused("UNPLAYABLE", "This video is only available to Music Premium members");
        assert!(needs_account(&premium));
        assert!(!not_available(&anyhow::anyhow!("ERROR: This video is not available")));
    }

    #[test]
    fn only_a_safari_refresh_must_keep_its_segment_starts() {
        let (old, moved) = ([0.0, 7.0, 14.0], [0.0, 6.9, 14.0]);
        assert!(same_segments(Source::VisionOsHls, Some(&old), Some(&moved)));
        assert!(same_segments(Source::VisionOs, None, None));
        assert!(same_segments(Source::SafariHls, Some(&old), Some(&old)));
        assert!(!same_segments(Source::SafariHls, Some(&old), Some(&moved)));
    }

    #[test]
    fn a_refused_player_is_passed_over_for_the_next() {
        use Source::*;
        let none = |_: Source| false;
        assert_eq!(signed_in_order(false, false, false, none), [YtDlp]);
        assert_eq!(signed_in_order(true, true, false, none), [WebMusic, YtDlp]);
        assert_eq!(signed_in_order(false, false, true, none), [YtDlpAfterBotCheck]);
        assert_eq!(signed_in_order(true, true, true, none), [WebMusic, SafariHls, YtDlpAfterBotCheck]);
        assert_eq!(signed_in_order(true, true, true, |s| s == WebMusic), [SafariHls, YtDlpAfterBotCheck]);
        assert_eq!(signed_in_order(false, true, true, |s| s == SafariHls), [YtDlpAfterBotCheck]);
        assert!(signed_in_order(true, true, true, |_| true).is_empty());
    }

    #[test]
    fn a_refusal_holds_for_its_song_and_source_for_a_while() {
        let (r, t) = (Refusals::default(), Instant::now());
        r.add("a", Source::YtDlpAfterBotCheck, t);
        r.add("b", Source::VisionOs, t);
        assert!(r.has("a", Source::YtDlp, t) && r.has("a", Source::YtDlpAfterBotCheck, t));
        assert!(!r.has("a", Source::SafariHls, t) && !r.has("a", Source::VisionOs, t));
        assert!(r.has("b", Source::VisionOs, t) && !r.has("c", Source::VisionOs, t));
        let later = t + REFUSAL_KEPT;
        assert!(r.has("a", Source::YtDlp, later - Duration::from_secs(1)));
        assert!(!r.has("a", Source::YtDlp, later));
        r.add("c", Source::VisionOs, later);
        assert_eq!(r.0.lock().unwrap().len(), 1);
    }

    #[test]
    fn a_download_passes_visionos_files_over_once_they_are_cut_off_here() {
        assert!(visionos_file_out(true, true, || false));
        assert!(!visionos_file_out(false, true, || false));
        assert!(!visionos_file_out(true, false, || false));
        assert!(visionos_file_out(false, false, || true));
        assert!(visionos_file_out(true, false, || true));
    }

    #[test]
    fn mobile_stream_metadata_sets_mime_and_expiry() {
        let s = mobile_progressive(
            innertube::Stream {
                url: "https://rr1.googlevideo.com/videoplayback?expire=1760000000&itag=251".into(),
                size: 123_456,
                duration_ms: 210_000,
                loudness_db: Some(-1.5),
                opus: true,
                itag: 251,
                bitrate: Some(128_000),
            },
            innertube::UA,
            Source::VisionOs,
        );
        assert_eq!(s.kind, MobileStreamKind::Progressive);
        assert_eq!(s.mime_type, "audio/webm");
        assert_eq!(s.content_length, Some(123_456));
        assert_eq!(s.expires_at_unix, Some(1_760_000_000));

        let hls = mobile_hls(innertube::HlsPlaylist {
            url: "https://manifest.googlevideo.com/api/manifest/hls_playlist/expire/1760000000/index.m3u8?expire=1760000000".into(),
            duration_ms: 210_000,
            loudness_db: None,
        });
        assert_eq!(hls.kind, MobileStreamKind::Hls);
        assert_eq!(hls.mime_type, "application/x-mpegURL");
        assert_eq!(hls.content_length, None);
        assert_eq!(hls.expires_at_unix, Some(1_760_000_000));
    }
}
