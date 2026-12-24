use std::collections::HashMap;
use std::path::PathBuf;
use std::sync::Arc;

use serde::{Deserialize, Serialize};
use tokio::sync::Mutex;

use crate::innertube::Want;
use crate::lyrics::LyricsSet;
use crate::model::{ArtistPage, Card, Collection, Shelf, ShelfKind, Target, Track, pick_thumb};
use crate::webmusic::Session;
use crate::{i18n, innertube, jsc, lyrics, proxy, quality, stream, webmusic, ytm, ytmapi};

#[derive(Clone, Debug, Serialize, Deserialize)]
pub struct TrackResult {
    pub id: String,
    pub title: String,
    pub artists: String,
    pub artist_id: Option<String>,
    pub album: Option<String>,
    pub album_id: Option<String>,
    pub duration_secs: Option<u32>,
    pub plays: Option<u64>,
    pub thumbnail_url: Option<String>,
    pub is_explicit: bool,
    pub is_video: bool,
}

impl TrackResult {
    pub fn from_track(t: &Track) -> Self {
        Self {
            id: t.id.clone(),
            title: t.title.clone(),
            artists: t.artist_line(),
            artist_id: t.first_artist_id().map(str::to_owned),
            album: t.album.as_ref().map(|a| a.name.clone()),
            album_id: t.album.as_ref().and_then(|a| a.id.clone()),
            duration_secs: t.duration,
            plays: t.plays,
            thumbnail_url: pick_thumb(&t.thumbs, 544).map(|th| th.url.clone()),
            is_explicit: t.explicit,
            is_video: t.has_video(),
        }
    }
}

#[derive(Clone, Debug, Serialize, Deserialize)]
pub struct CreditSection {
    pub role: String,
    pub names: Vec<String>,
}

#[derive(Clone, Debug, Serialize, Deserialize)]
pub struct PlaylistSortOption {
    pub name: String,
    pub selected: bool,
    pub is_manual: bool,
    pub actions_json: String,
}

#[derive(Clone, Debug, Serialize, Deserialize)]
pub struct ResolvedAudioStream {
    pub url: String,
    pub mime_type: String,
    pub user_agent: String,
    pub headers: HashMap<String, String>,
    pub expiry_secs: Option<u64>,
    pub is_hls: bool,
    pub duration_ms: u64,
    pub bitrate_bps: Option<u64>,
    pub loudness_db: Option<f32>,
    pub content_length: Option<u64>,
}

#[derive(Clone, Debug, Serialize, Deserialize)]
pub struct AccountInfo {
    pub name: Option<String>,
    pub avatar_url: Option<String>,
    pub is_premium: bool,
}

#[derive(Clone, Copy, Debug, PartialEq, Eq, Serialize, Deserialize)]
pub enum CardTargetKind {
    Song,
    Album,
    Playlist,
    Artist,
}

#[derive(Clone, Debug, Serialize, Deserialize)]
pub struct CardResult {
    pub id: String,
    pub kind: CardTargetKind,
    pub title: String,
    pub subtitle: String,
    pub thumbnail_url: Option<String>,
    pub is_round: bool,
    pub song: Option<TrackResult>,
}

#[derive(Clone, Copy, Debug, PartialEq, Eq, Serialize, Deserialize)]
pub enum SearchFilter {
    Everything,
    Songs,
    Albums,
    Artists,
    Playlists,
    Community,
}

#[derive(Clone, Debug, Default, Serialize, Deserialize)]
pub struct SearchResponse {
    pub top: Option<CardResult>,
    pub tracks: Vec<TrackResult>,
    pub albums: Vec<CardResult>,
    pub artists: Vec<CardResult>,
    pub playlists: Vec<CardResult>,
    pub community: Vec<CardResult>,
    pub cards: Vec<CardResult>,
}

#[derive(Clone, Debug, Serialize, Deserialize)]
pub struct SearchSuggestion {
    pub text: String,
    pub is_history: bool,
}

#[derive(Clone, Debug, Default, Serialize, Deserialize)]
pub struct SearchSuggestions {
    pub queries: Vec<SearchSuggestion>,
    pub hits: Vec<CardResult>,
}

impl CardResult {
    pub fn from_card(c: &Card) -> Self {
        let (id, kind, song) = match &c.target {
            Target::Song(t) => (t.id.clone(), CardTargetKind::Song, Some(TrackResult::from_track(t))),
            Target::Album(id) => (id.clone(), CardTargetKind::Album, None),
            Target::Playlist(id) => (id.clone(), CardTargetKind::Playlist, None),
            Target::Artist(id) => (id.clone(), CardTargetKind::Artist, None),
        };
        Self {
            id,
            kind,
            title: c.title.clone(),
            subtitle: c.subtitle.clone(),
            thumbnail_url: pick_thumb(&c.thumbs, 544).map(|th| th.url.clone()),
            is_round: c.round,
            song,
        }
    }
}

#[derive(Clone, Debug, Serialize, Deserialize)]
pub struct CollectionTrack {
    pub track: TrackResult,
    pub set_id: Option<String>,
}

#[derive(Clone, Debug, Serialize, Deserialize)]
pub struct CollectionDetail {
    pub id: String,
    pub is_album: bool,
    pub save_id: Option<String>,
    pub mix_id: Option<String>,
    pub title: String,
    pub subtitle: String,
    pub artists: String,
    pub description: Option<String>,
    pub thumbnail_url: Option<String>,
    pub count: Option<u64>,
    pub owned: bool,
    pub sorts: Vec<PlaylistSortOption>,
    pub tracks: Vec<CollectionTrack>,
    pub continuation: Option<String>,
}

#[derive(Clone, Debug, Serialize, Deserialize)]
pub struct PlaylistPage {
    pub tracks: Vec<CollectionTrack>,
    pub continuation: Option<String>,
}

#[derive(Clone, Debug, Serialize, Deserialize)]
pub struct ArtistReleaseGroup {
    pub title: String,
    pub cards: Vec<CardResult>,
}

#[derive(Clone, Debug, Serialize, Deserialize)]
pub struct ArtistDetail {
    pub id: String,
    pub name: String,
    pub banner_url: Option<String>,
    pub subscribers: Option<u64>,
    pub monthly_audience: Option<u64>,
    pub subscribed: bool,
    pub channel_id: Option<String>,
    pub mix_id: Option<String>,
    pub description: Option<String>,
    pub top_tracks: Vec<TrackResult>,
    pub top_playlist_id: Option<String>,
    pub releases: Vec<ArtistReleaseGroup>,
    pub similar: Vec<CardResult>,
}

#[derive(Clone, Copy, Debug, PartialEq, Eq, Serialize, Deserialize)]
pub enum TrackRating {
    Like,
    Dislike,
    Indifferent,
    Unknown,
}

impl From<Option<ytm::SongRating>> for TrackRating {
    fn from(value: Option<ytm::SongRating>) -> Self {
        match value {
            Some(ytm::SongRating::Like) => Self::Like,
            Some(ytm::SongRating::Dislike) => Self::Dislike,
            Some(ytm::SongRating::Indifferent) => Self::Indifferent,
            None => Self::Unknown,
        }
    }
}

#[derive(Clone, Debug, Serialize, Deserialize)]
pub struct HomeChip {
    pub title: String,
    pub params: Option<String>,
    pub selected: bool,
}

#[derive(Clone, Debug, Serialize, Deserialize)]
pub struct HomeShelf {
    pub title: String,
    pub strapline: Option<String>,
    pub is_speed_dial: bool,
    pub is_songs: bool,
    pub rows: u32,
    pub cards: Vec<CardResult>,
    pub songs: Vec<TrackResult>,
}

#[derive(Clone, Debug, Serialize, Deserialize)]
pub struct HomeFeedPage {
    pub chips: Vec<HomeChip>,
    pub shelves: Vec<HomeShelf>,
    pub continuation: Option<String>,
}

#[derive(Clone, Copy, Debug, PartialEq, Eq, Serialize, Deserialize)]
pub enum LyricsSyncMode {
    None,
    Line,
    Word,
}

#[derive(Clone, Debug, Serialize, Deserialize)]
pub struct LyricsPart {
    pub start_ms: i32,
    pub dur_ms: i32,
    pub text: String,
    pub is_bg: bool,
}

#[derive(Clone, Debug, Serialize, Deserialize)]
pub struct LyricsLine {
    pub start_ms: i32,
    pub dur_ms: i32,
    pub text: String,
    pub instrumental: bool,
    pub parts: Vec<LyricsPart>,
    pub translation_en: Option<String>,
    pub romanization: Option<String>,
}

#[derive(Clone, Debug, Serialize, Deserialize)]
pub struct LyricsSource {
    pub provider: String,
    pub sync: LyricsSyncMode,
    pub songwriters: Vec<String>,
    pub lines: Vec<LyricsLine>,
}

#[derive(Clone, Debug, Serialize, Deserialize)]
pub struct TrackLyrics {
    pub sources: Vec<LyricsSource>,
    pub incomplete: bool,
}

#[derive(Clone, Copy, Debug, PartialEq, Eq, Serialize, Deserialize)]
pub enum AudioPreference {
    Auto,
    Aac,
    Opus,
}

impl AudioPreference {
    fn to_want(self) -> Want {
        match self {
            Self::Auto => Want::Play,
            Self::Aac => Want::Aac,
            Self::Opus => Want::Opus,
        }
    }
}

#[derive(Clone, Debug, Serialize, Deserialize)]
pub struct ClientSettings {
    pub private_mode: bool,
    pub external_lyrics: bool,
    pub audio_preference: AudioPreference,
    pub include_videos: bool,
}

impl Default for ClientSettings {
    fn default() -> Self {
        Self {
            private_mode: false,
            external_lyrics: true,
            audio_preference: AudioPreference::Auto,
            include_videos: false,
        }
    }
}

pub const LIKED_MUSIC_PLAYLIST_ID: &str = "LM";

pub struct YtmClient {
    data_dir: PathBuf,
    api: Arc<ytmapi::Api>,
    jsc: Arc<jsc::Solver>,
    lyrics: Arc<lyrics::Client>,
    premium: Mutex<Option<bool>>,
    settings: std::sync::RwLock<ClientSettings>,
}

impl YtmClient {
    pub fn new(data_dir: PathBuf) -> Self {
        let _ = std::fs::create_dir_all(&data_dir);
        i18n::init(None);
        proxy::init(&data_dir);
        stream::init_dev_hooks();
        let api = Arc::new(ytmapi::Api::new(&data_dir));
        let jsc = Arc::new(jsc::Solver::new(&data_dir));
        let lyrics = Arc::new(lyrics::Client::new(proxy::http(), &data_dir));
        Self {
            data_dir,
            api,
            jsc,
            lyrics,
            premium: Mutex::new(None),
            settings: std::sync::RwLock::new(ClientSettings::default()),
        }
    }

    pub fn update_settings(&self, settings: ClientSettings) {
        if let Ok(mut slot) = self.settings.write() {
            *slot = settings;
        }
    }

    pub fn current_settings(&self) -> ClientSettings {
        self.settings.read().map(|g| g.clone()).unwrap_or_default()
    }

    pub fn clear_caches(&self) {
        for sub in ["lyrics_cache", "lyrics_custom"] {
            let dir = self.data_dir.join(sub);
            if dir.exists() {
                let _ = std::fs::remove_dir_all(&dir);
                let _ = std::fs::create_dir_all(&dir);
            }
        }
    }

    fn http(&self) -> reqwest::Client {
        proxy::http()
    }

    pub fn is_signed_in(&self) -> bool {
        self.api.account().is_some()
    }

    pub async fn set_auth_cookies(&self, cookie_string: String) -> anyhow::Result<AccountInfo> {
        let session = self.api.session_from_cookie(&cookie_string).await?;
        anyhow::ensure!(session.has_auth_cookie(), "cookie string does not contain SAPISID or __Secure-1PAPISID");
        anyhow::ensure!(self.api.sign_in(session), "failed to save signed-in session");
        *self.premium.lock().await = None;
        self.warm_signed_in();
        self.account_info().await?.ok_or_else(|| anyhow::anyhow!("signed-in session not active"))
    }

    pub async fn clear_auth(&self) {
        self.api.sign_out();
        *self.premium.lock().await = None;
    }

    pub async fn account_info(&self) -> anyhow::Result<Option<AccountInfo>> {
        let Some(session) = self.api.account() else {
            return Ok(None);
        };
        let is_premium = self.is_premium(&session).await;
        let (name, avatar_url) = match ytm::account(&self.api).await {
            Ok(pair) => pair,
            Err(e) => {
                log::warn!("failed to fetch account profile: {e:#}");
                (None, None)
            }
        };
        Ok(Some(AccountInfo {
            name,
            avatar_url,
            is_premium,
        }))
    }

    pub fn warm_signed_in(&self) {
        let api = self.api.clone();
        let jsc = self.jsc.clone();
        tokio::spawn(async move {
            let Some(session) = api.account() else { return };
            let http = proxy::http();
            if session.is_premium(&http).await.unwrap_or(false)
                && let Err(e) = jsc.warm(&http).await
            {
                log::warn!("solver warm-up failed: {e:#}");
            }
        });
    }

    pub async fn maintain_session(&self) {
        if self.api.account().is_some() {
            self.api.ensure_visitor().await;
            if let Err(e) = self.api.rotate().await {
                log::info!("refreshing session cookies failed: {e:#}");
            }
        }
    }

    pub async fn search(&self, query: &str) -> anyhow::Result<Vec<TrackResult>> {
        let query = query.trim();
        if query.is_empty() {
            return Ok(Vec::new());
        }
        let settings = self.current_settings();
        let auth = !settings.private_mode && self.api.account().is_some();
        let tracks = ytm::search_songs(&self.api, query, auth).await?;
        Ok(tracks.iter().map(TrackResult::from_track).collect())
    }

    pub async fn search_suggestions(&self, input: &str) -> anyhow::Result<SearchSuggestions> {
        let settings = self.current_settings();
        let auth = !settings.private_mode && self.api.account().is_some();
        let (queries, hits) = ytm::suggestions(&self.api, input, auth).await?;
        Ok(SearchSuggestions {
            queries: queries
                .into_iter()
                .map(|s| SearchSuggestion {
                    text: s.text,
                    is_history: s.forget.is_some(),
                })
                .collect(),
            hits: hits.iter().map(CardResult::from_card).collect(),
        })
    }

    pub async fn search_filtered(
        &self,
        query: &str,
        filter: SearchFilter,
    ) -> anyhow::Result<SearchResponse> {
        let query = query.trim();
        if query.is_empty() {
            return Ok(SearchResponse::default());
        }
        let settings = self.current_settings();
        let auth = !settings.private_mode && self.api.account().is_some();

        match filter {
            SearchFilter::Songs => {
                let tracks = ytm::search_songs(&self.api, query, auth).await?;
                Ok(SearchResponse {
                    tracks: tracks.iter().map(TrackResult::from_track).collect(),
                    ..Default::default()
                })
            }
            SearchFilter::Albums => {
                let cards = ytm::search_cards(&self.api, query, ytm::Filter::Albums, auth).await?;
                Ok(SearchResponse {
                    cards: cards.iter().map(CardResult::from_card).collect(),
                    ..Default::default()
                })
            }
            SearchFilter::Artists => {
                let cards = ytm::search_cards(&self.api, query, ytm::Filter::Artists, auth).await?;
                Ok(SearchResponse {
                    cards: cards.iter().map(CardResult::from_card).collect(),
                    ..Default::default()
                })
            }
            SearchFilter::Playlists => {
                let cards =
                    ytm::search_cards(&self.api, query, ytm::Filter::Playlists, auth).await?;
                Ok(SearchResponse {
                    cards: cards.iter().map(CardResult::from_card).collect(),
                    ..Default::default()
                })
            }
            SearchFilter::Community => {
                let cards =
                    ytm::search_cards(&self.api, query, ytm::Filter::Community, auth).await?;
                Ok(SearchResponse {
                    cards: cards
                        .iter()
                        .filter(|c| matches!(c.target, Target::Playlist(_)))
                        .map(CardResult::from_card)
                        .collect(),
                    ..Default::default()
                })
            }
            SearchFilter::Everything => {
                let (lead, songs, al, ar, pl, cm) = tokio::join!(
                    ytm::search_lead(&self.api, query, auth),
                    ytm::search_songs(&self.api, query, auth),
                    ytm::search_cards(&self.api, query, ytm::Filter::Albums, auth),
                    ytm::search_cards(&self.api, query, ytm::Filter::Artists, auth),
                    ytm::search_cards(&self.api, query, ytm::Filter::Playlists, auth),
                    ytm::search_cards(&self.api, query, ytm::Filter::Community, auth),
                );
                let songs = songs?;
                let lead = lead.unwrap_or_default();
                let albums_src = if !lead.albums.is_empty() {
                    lead.albums
                } else {
                    al.unwrap_or_default()
                };
                let artists_src = if !lead.artists.is_empty() {
                    lead.artists
                } else {
                    ar.unwrap_or_default()
                };
                let playlists_src = if !lead.playlists.is_empty() {
                    lead.playlists
                } else {
                    pl.unwrap_or_default()
                };
                let community_src: Vec<Card> = cm
                    .unwrap_or_default()
                    .into_iter()
                    .filter(|c| matches!(c.target, Target::Playlist(_)))
                    .collect();

                Ok(SearchResponse {
                    top: lead.top.as_ref().map(CardResult::from_card),
                    tracks: songs.iter().map(TrackResult::from_track).collect(),
                    albums: albums_src.iter().map(CardResult::from_card).collect(),
                    artists: artists_src.iter().map(CardResult::from_card).collect(),
                    playlists: playlists_src.iter().map(CardResult::from_card).collect(),
                    community: community_src.iter().map(CardResult::from_card).collect(),
                    cards: Vec::new(),
                })
            }
        }
    }

    async fn is_premium(&self, session: &Session) -> bool {
        let mut slot = self.premium.lock().await;
        if let Some(p) = *slot {
            return p;
        }
        match session.is_premium(&self.http()).await {
            Ok(p) => {
                *slot = Some(p);
                p
            }
            Err(e) => {
                log::warn!("Premium check failed: {e:#}");
                false
            }
        }
    }

    pub async fn resolve_stream(&self, video_id: &str) -> anyhow::Result<ResolvedAudioStream> {
        let want = self.current_settings().audio_preference.to_want();
        self.resolve_stream_with_want(video_id, want).await
    }

    /// Resolve a stream specifically for offline downloading using the requested format preference
    /// (preserves FLAC when a feed returns `audio/flac`, otherwise honors `preference`).
    pub async fn resolve_download_stream(
        &self,
        video_id: &str,
        preference: AudioPreference,
    ) -> anyhow::Result<ResolvedAudioStream> {
        self.resolve_stream_with_want(video_id, preference.to_want())
            .await
    }

    /// Resolves an HLS playlist URL (itag 234 AAC-LC preferred) for playback fallback when
    /// progressive streams are refused with HTTP 403 or fail mid-stream.
    pub async fn resolve_hls_stream(&self, video_id: &str) -> anyhow::Result<ResolvedAudioStream> {
        let http = self.http();
        let vd = self.api.visitor_data(false).await?;
        let manifest = match innertube::hls_manifest(&http, video_id, &vd).await {
            Ok(m) => m,
            Err(e) => {
                log::info!("HLS manifest failed for {video_id} ({e:#}); retrying with fresh visitor data");
                let fresh_vd = self.api.visitor_data(true).await?;
                innertube::hls_manifest(&http, video_id, &fresh_vd).await?
            }
        };
        let mut headers = HashMap::new();
        headers.insert("User-Agent".into(), innertube::UA.to_owned());
        Ok(ResolvedAudioStream {
            expiry_secs: parse_expiry(&manifest.url),
            url: manifest.url,
            mime_type: "application/x-mpegURL".to_owned(),
            user_agent: innertube::UA.to_owned(),
            headers,
            is_hls: true,
            duration_ms: manifest.duration_ms,
            bitrate_bps: Some(128_000),
            loudness_db: manifest.loudness_db,
            content_length: None,
        })
    }

    /// Downloads the resolved audio track directly to `dest_path` using parallel byte-range
    /// requests (`stream::download`, 4 concurrent workers + edge host failover) to bypass
    /// YouTube's single-stream throttling. Falls back to `iOS Producer` and HLS itag 234
    /// (ADTS-stripped AAC) if YouTube refuses progressive byte ranges (HTTP 403).
    pub async fn download_audio_to_file(
        &self,
        video_id: &str,
        preference: AudioPreference,
        dest_path: &std::path::Path,
    ) -> anyhow::Result<ResolvedAudioStream> {
        let (resolved, is_feed) = self
            .resolve_stream_with_want_meta(video_id, preference.to_want())
            .await?;

        let http = self.http();
        match self.download_resolved_to_file(&http, &resolved, is_feed, dest_path).await {
            Ok(()) => return Ok(resolved),
            Err(first_err) => {
                log::warn!("primary download failed for {video_id}: {first_err:#}");
                let _ = std::fs::remove_file(dest_path);
                if !is_feed {
                    // Fallback 1: try iOS Producer progressive AAC (different client, no PO token).
                    if let Ok(fresh_vd) = self.api.visitor_data(true).await {
                        if let Ok(alt) = innertube::ios_producer_audio_stream(&http, video_id, &fresh_vd).await {
                            let alt_resolved = from_innertube_stream(alt, innertube::IOS_PRODUCER_UA);
                            if self
                                .download_resolved_to_file(&http, &alt_resolved, false, dest_path)
                                .await
                                .is_ok()
                            {
                                return Ok(alt_resolved);
                            }
                            let _ = std::fs::remove_file(dest_path);
                        }
                        // Fallback 2: visionOS HLS itag 234 segments -> raw ADTS AAC stream.
                        if let Ok(hls_resolved) = self.download_hls_to_file(&http, video_id, &fresh_vd, dest_path).await {
                            return Ok(hls_resolved);
                        }
                        let _ = std::fs::remove_file(dest_path);
                    }
                }
                Err(first_err)
            }
        }
    }

    async fn download_resolved_to_file(
        &self,
        http: &reqwest::Client,
        resolved: &ResolvedAudioStream,
        is_feed: bool,
        dest_path: &std::path::Path,
    ) -> anyhow::Result<()> {
        if let Some(total) = resolved.content_length.filter(|&n| n > 0) {
            let is_opus = resolved.mime_type.contains("opus") || resolved.mime_type.contains("webm");
            let shared = if is_feed {
                stream::Shared::feed(total, resolved.duration_ms, false)
            } else {
                stream::Shared::new(total, resolved.duration_ms, resolved.loudness_db, is_opus, false)
            };
            let media = if is_feed {
                stream::Media::Feed(resolved.url.clone())
            } else {
                stream::Media::File(resolved.url.clone())
            };

            let dl_http = http.clone();
            let dl_ua = resolved.user_agent.clone();
            let dl_shared = shared.clone();
            let dl_task = tokio::spawn(async move {
                stream::download(dl_http, media, dl_ua, dl_shared, None).await;
            });

            let out_path = dest_path.to_path_buf();
            let read_shared = shared.clone();
            let copy_res = tokio::task::spawn_blocking(move || -> anyhow::Result<()> {
                let mut reader = stream::StreamReader::new(read_shared);
                let file = std::fs::File::create(&out_path)?;
                let mut writer = std::io::BufWriter::with_capacity(256 * 1024, file);
                std::io::copy(&mut reader, &mut writer)?;
                use std::io::Write;
                writer.flush()?;
                Ok(())
            })
            .await?;

            if copy_res.is_err() {
                shared.cancel();
            }
            let _ = dl_task.await;
            if let Some(err) = shared.error() {
                anyhow::bail!("{err}");
            }
            copy_res?;
            return Ok(());
        }

        // Fallback when total byte size is unavailable.
        let mut req = http.get(&resolved.url);
        if !resolved.user_agent.is_empty() {
            req = req.header("User-Agent", &resolved.user_agent);
        }
        for (k, v) in &resolved.headers {
            req = req.header(k, v);
        }
        let mut resp = req.send().await?.error_for_status().map_err(reqwest::Error::without_url)?;
        let mut file = std::io::BufWriter::with_capacity(256 * 1024, std::fs::File::create(dest_path)?);
        use std::io::Write;
        while let Some(chunk) = resp.chunk().await.map_err(reqwest::Error::without_url)? {
            file.write_all(&chunk)?;
        }
        file.flush()?;
        Ok(())
    }

    async fn download_hls_to_file(
        &self,
        http: &reqwest::Client,
        video_id: &str,
        visitor_data: &str,
        dest_path: &std::path::Path,
    ) -> anyhow::Result<ResolvedAudioStream> {
        let hls = innertube::hls_audio(http, video_id, visitor_data).await?;
        let (starts, urls): (Vec<f64>, Vec<String>) = hls.segments.into_iter().unzip();
        let seg_count = starts.len();
        let shared = stream::Shared::segmented(starts, hls.duration_ms, hls.loudness_db, false);
        let dl_http = http.clone();
        let dl_shared = shared.clone();
        let dl_task = tokio::spawn(async move {
            stream::download(
                dl_http,
                stream::Media::Segments(urls),
                innertube::UA.to_owned(),
                dl_shared,
                None,
            )
            .await;
        });

        let out_path = dest_path.to_path_buf();
        let read_shared = shared.clone();
        let write_res = tokio::task::spawn_blocking(move || -> anyhow::Result<()> {
            use std::io::Write;
            let mut reader = stream::StreamReader::new(read_shared);
            let file = std::fs::File::create(&out_path)?;
            let mut writer = std::io::BufWriter::with_capacity(256 * 1024, file);
            for idx in 0..seg_count {
                let seg = reader.block_at(idx)?;
                let (adts_off, _) = crate::hls::id3(&seg);
                if adts_off < seg.len() {
                    writer.write_all(&seg[adts_off..])?;
                }
            }
            writer.flush()?;
            Ok(())
        })
        .await?;

        if write_res.is_err() {
            shared.cancel();
        }
        let _ = dl_task.await;
        if let Some(err) = shared.error() {
            anyhow::bail!("{err}");
        }
        write_res?;

        let mut headers = HashMap::new();
        headers.insert("User-Agent".into(), innertube::UA.to_owned());
        Ok(ResolvedAudioStream {
            expiry_secs: None,
            url: String::new(),
            mime_type: "audio/aac".to_owned(),
            user_agent: innertube::UA.to_owned(),
            headers,
            is_hls: true,
            duration_ms: hls.duration_ms,
            bitrate_bps: Some(128_000),
            loudness_db: hls.loudness_db,
            content_length: std::fs::metadata(dest_path).ok().map(|m| m.len()),
        })
    }

    /// Writes title, artist, album, and optional front cover artwork metadata tags into a
    /// downloaded `.m4a` / `.aac` / `.opus` / `.flac` file. Best-effort for cover art.
    #[cfg(feature = "tagging")]
    pub async fn tag_audio_file(
        &self,
        path: &std::path::Path,
        title: &str,
        artist: &str,
        album: Option<&str>,
        thumbnail_url: Option<&str>,
    ) -> anyhow::Result<()> {
        let cover_bytes = if let Some(url) = thumbnail_url.filter(|u| !u.trim().is_empty()) {
            let local_path = std::path::Path::new(url);
            if url.starts_with('/') && local_path.is_file() {
                let bytes = std::fs::read(local_path).ok();
                let ctype = if url.ends_with(".png") { "image/png" } else { "image/jpeg" };
                bytes.map(|b| (b, ctype.to_owned()))
            } else {
                let http = self.http();
                match http
                    .get(url)
                    .timeout(std::time::Duration::from_secs(10))
                    .send()
                    .await
                {
                    Ok(resp) if resp.status().is_success() => {
                        let ctype = resp
                            .headers()
                            .get(reqwest::header::CONTENT_TYPE)
                            .and_then(|v| v.to_str().ok())
                            .unwrap_or("image/jpeg")
                            .to_owned();
                        resp.bytes().await.ok().map(|b| (b.to_vec(), ctype))
                    }
                    _ => None,
                }
            }
        } else {
            None
        };

        let path = path.to_path_buf();
        let title = title.to_owned();
        let artist = artist.to_owned();
        let album = album.map(str::to_owned);
        tokio::task::spawn_blocking(move || -> anyhow::Result<()> {
            use lofty::config::WriteOptions;
            use lofty::file::TaggedFileExt;
            use lofty::picture::{MimeType, Picture, PictureType};
            use lofty::probe::Probe;
            use lofty::tag::{Accessor, Tag, TagExt};

            let mut tagged = Probe::open(&path)?.read()?;
            let tag_type = tagged.primary_tag_type();
            if tagged.primary_tag().is_none() {
                tagged.insert_tag(Tag::new(tag_type));
            }
            let tag = tagged
                .primary_tag_mut()
                .ok_or_else(|| anyhow::anyhow!("no writable tag container for file"))?;
            if !title.is_empty() {
                tag.set_title(title);
            }
            if !artist.is_empty() {
                tag.set_artist(artist);
            }
            if let Some(alb) = album.filter(|a| !a.is_empty()) {
                tag.set_album(alb);
            }
            if let Some((bytes, ctype)) = cover_bytes
                && !bytes.is_empty()
            {
                let mime = if ctype.contains("png") {
                    MimeType::Png
                } else if ctype.contains("webp") {
                    // MP4/ID3 readers handle JPEG far more reliably than WebP; skip if unknown.
                    MimeType::Unknown("image/webp".into())
                } else {
                    MimeType::Jpeg
                };
                if !matches!(mime, MimeType::Unknown(_)) {
                    let pic = Picture::unchecked(bytes)
                        .pic_type(PictureType::CoverFront)
                        .mime_type(mime)
                        .build();
                    tag.push_picture(pic);
                }
            }
            tag.save_to_path(&path, WriteOptions::default())?;
            Ok(())
        })
        .await??;
        Ok(())
    }

    #[cfg(not(feature = "tagging"))]
    pub async fn tag_audio_file(
        &self,
        _path: &std::path::Path,
        _title: &str,
        _artist: &str,
        _album: Option<&str>,
        _thumbnail_url: Option<&str>,
    ) -> anyhow::Result<()> {
        Ok(())
    }

    async fn resolve_stream_with_want(
        &self,
        video_id: &str,
        want: Want,
    ) -> anyhow::Result<ResolvedAudioStream> {
        let (stream, _) = self.resolve_stream_with_want_meta(video_id, want).await?;
        Ok(stream)
    }

    async fn resolve_stream_with_want_meta(
        &self,
        video_id: &str,
        want: Want,
    ) -> anyhow::Result<(ResolvedAudioStream, bool)> {
        let http = self.http();
        let settings = self.current_settings();
        if !settings.private_mode
            && let Some(session) = self.api.account()
            && self.is_premium(&session).await
        {
            match session.audio_stream(&http, &self.jsc, video_id, want).await {
                Ok(webmusic::Audio::YouTube(s)) => {
                    return Ok((from_innertube_stream(s, webmusic::UA), false));
                }
                Ok(webmusic::Audio::Feed(feed)) => {
                    let (url, size) = stream::probe_feed(&http, &feed.url, webmusic::UA).await?;
                    let mime_type = match quality::Codec::from_url(&url) {
                        quality::Codec::Mp3 => "audio/mpeg",
                        quality::Codec::Opus => "audio/ogg; codecs=\"opus\"",
                        quality::Codec::Flac => "audio/flac",
                        _ => "audio/mp4",
                    };
                    let mut headers = HashMap::new();
                    headers.insert("User-Agent".into(), webmusic::UA.to_owned());
                    return Ok((
                        ResolvedAudioStream {
                            expiry_secs: parse_expiry(&url),
                            url,
                            mime_type: mime_type.to_owned(),
                            user_agent: webmusic::UA.to_owned(),
                            headers,
                            is_hls: false,
                            duration_ms: feed.duration_ms,
                            bitrate_bps: None,
                            loudness_db: None,
                            content_length: (size > 0).then_some(size),
                        },
                        true,
                    ));
                }
                Err(e) => log::warn!("webmusic stream failed for {video_id}, falling back to visionOS: {e:#}"),
            }
        }

        let vd = self.api.visitor_data(false).await?;
        let first = innertube::audio_stream(&http, video_id, &vd, want).await;
        let stream = match first {
            Ok(s) => s,
            Err(e) => {
                log::info!("visionOS player failed for {video_id} ({e:#}); retrying with fresh visitor data");
                let fresh_vd = self.api.visitor_data(true).await?;
                match innertube::audio_stream(&http, video_id, &fresh_vd, want).await {
                    Ok(s) => s,
                    Err(e2) => {
                        log::info!("visionOS retry failed for {video_id} ({e2:#}); trying iOS Producer");
                        match innertube::ios_producer_audio_stream(&http, video_id, &fresh_vd).await {
                            Ok(s) => return Ok((from_innertube_stream(s, innertube::IOS_PRODUCER_UA), false)),
                            Err(_) => return Err(e2),
                        }
                    }
                }
            }
        };
        Ok((from_innertube_stream(stream, innertube::UA), false))
    }

    pub async fn get_lyrics(
        &self,
        video_id: &str,
        title: &str,
        artist: &str,
        album: Option<&str>,
        duration_secs: Option<u32>,
    ) -> anyhow::Result<LyricsSet> {
        let query = lyrics::Query {
            video_id,
            song: title,
            artist,
            album,
            duration: duration_secs,
            bare_song: title,
            main_artist: artist,
        };
        let api = self.api.clone();
        let vid = video_id.to_owned();
        self.lyrics.fetch(&query, async move { ytm::lyrics(&api, &vid).await }).await
    }

    pub async fn get_track_lyrics(
        &self,
        video_id: &str,
        title: &str,
        artist: &str,
        album: Option<&str>,
        duration_secs: Option<u32>,
    ) -> anyhow::Result<TrackLyrics> {
        if !self.current_settings().external_lyrics {
            let plain = ytm::lyrics(&self.api, video_id).await?;
            let sources = plain
                .into_iter()
                .map(|raw| LyricsSource {
                    provider: "YouTube Music".to_owned(),
                    sync: LyricsSyncMode::None,
                    songwriters: Vec::new(),
                    lines: raw
                        .lines()
                        .map(|text| LyricsLine {
                            start_ms: 0,
                            dur_ms: 0,
                            text: text.to_owned(),
                            instrumental: false,
                            parts: Vec::new(),
                            translation_en: None,
                            romanization: None,
                        })
                        .collect(),
                })
                .filter(|s| !s.lines.is_empty())
                .collect();
            return Ok(TrackLyrics {
                sources,
                incomplete: false,
            });
        }
        let set = self
            .get_lyrics(video_id, title, artist, album, duration_secs)
            .await?;
        let sources = set
            .sources
            .into_iter()
            .map(|src| LyricsSource {
                provider: src.provider.name().to_owned(),
                sync: match src.sync {
                    lyrics::Sync::None => LyricsSyncMode::None,
                    lyrics::Sync::Line => LyricsSyncMode::Line,
                    lyrics::Sync::Word => LyricsSyncMode::Word,
                },
                songwriters: src.songwriters,
                lines: src
                    .lines
                    .into_iter()
                    .map(|l| {
                        let translation_en = l
                            .translations
                            .iter()
                            .find(|(lang, text)| {
                                lang.to_ascii_lowercase().starts_with("en") && !text.trim().is_empty()
                            })
                            .map(|(_, text)| text.clone());
                        let romanization = l.romanization.filter(|r| !r.trim().is_empty());
                        LyricsLine {
                            start_ms: l.start,
                            dur_ms: l.dur,
                            text: l.text,
                            instrumental: l.instrumental,
                            parts: l
                                .parts
                                .into_iter()
                                .map(|p| LyricsPart {
                                    start_ms: p.start,
                                    dur_ms: p.dur,
                                    text: p.text,
                                    is_bg: p.bg,
                                })
                                .collect(),
                            translation_en,
                            romanization,
                        }
                    })
                    .collect(),
            })
            .collect();
        Ok(TrackLyrics {
            sources,
            incomplete: set.incomplete,
        })
    }

    fn require_signed_in(&self) -> anyhow::Result<()> {
        anyhow::ensure!(self.is_signed_in(), "Sign in required");
        Ok(())
    }

    pub async fn saved_playlists(&self) -> anyhow::Result<Vec<CardResult>> {
        self.require_signed_in()?;
        let cards = ytm::saved_playlists(&self.api).await?;
        Ok(cards.iter().map(CardResult::from_card).collect())
    }

    pub async fn saved_albums(&self) -> anyhow::Result<Vec<CardResult>> {
        self.require_signed_in()?;
        let cards = ytm::saved_albums(&self.api).await?;
        Ok(cards.iter().map(CardResult::from_card).collect())
    }

    pub async fn subscribed_artists(&self) -> anyhow::Result<Vec<CardResult>> {
        self.require_signed_in()?;
        let cards = ytm::subscribed_artists(&self.api).await?;
        Ok(cards.iter().map(CardResult::from_card).collect())
    }

    pub async fn liked_songs(&self, limit: Option<usize>) -> anyhow::Result<CollectionDetail> {
        self.require_signed_in()?;
        self.playlist(LIKED_MUSIC_PLAYLIST_ID, limit).await
    }

    pub async fn playlist(&self, id: &str, limit: Option<usize>) -> anyhow::Result<CollectionDetail> {
        let auth = self.is_signed_in();
        let (collection, continuation, _) = ytm::playlist_start(&self.api, id, auth, limit).await?;
        Ok(collection_detail_from(collection, continuation))
    }

    pub async fn playlist_more(&self, token: &str) -> anyhow::Result<PlaylistPage> {
        let auth = self.is_signed_in();
        let (tracks, set_ids, continuation) = ytm::playlist_more(&self.api, token, auth).await?;
        Ok(PlaylistPage {
            tracks: pair_collection_tracks(tracks, set_ids),
            continuation,
        })
    }

    pub async fn album(&self, id: &str) -> anyhow::Result<CollectionDetail> {
        let collection = ytm::album(&self.api, id).await?;
        Ok(collection_detail_from(collection, None))
    }

    pub async fn artist(&self, id: &str) -> anyhow::Result<ArtistDetail> {
        let auth = self.is_signed_in();
        let page = ytm::artist(&self.api, id, auth).await?;
        Ok(artist_detail_from(page))
    }

    pub async fn create_playlist(&self, title: &str, video_id: Option<&str>) -> anyhow::Result<String> {
        self.require_signed_in()?;
        ytm::create_playlist(&self.api, title, video_id).await
    }

    pub async fn edit_playlist(
        &self,
        id: &str,
        title: &str,
        description: &str,
        privacy: Option<&str>,
    ) -> anyhow::Result<()> {
        self.require_signed_in()?;
        ytm::edit_playlist(&self.api, id, title, description, privacy).await
    }

    pub async fn delete_playlist(&self, id: &str) -> anyhow::Result<()> {
        self.require_signed_in()?;
        ytm::delete_playlist(&self.api, id).await
    }

    pub async fn add_videos(
        &self,
        playlist_id: &str,
        video_ids: &[String],
        skip_duplicates: bool,
    ) -> anyhow::Result<bool> {
        self.require_signed_in()?;
        let dup = if skip_duplicates {
            ytm::Duplicates::Skip
        } else {
            ytm::Duplicates::Add
        };
        ytm::add_videos(&self.api, playlist_id, video_ids, dup).await
    }

    pub async fn remove_video(
        &self,
        playlist_id: &str,
        video_id: &str,
        set_id: Option<&str>,
    ) -> anyhow::Result<()> {
        self.require_signed_in()?;
        let pair = [(video_id.to_owned(), set_id.unwrap_or_default().to_owned())];
        ytm::remove_videos(&self.api, playlist_id, &pair).await
    }

    pub async fn set_like(&self, video_id: &str, like: bool) -> anyhow::Result<()> {
        self.require_signed_in()?;
        ytm::set_like(&self.api, video_id, like).await
    }

    pub async fn dislike(&self, video_id: &str) -> anyhow::Result<()> {
        self.require_signed_in()?;
        ytm::dislike(&self.api, video_id).await
    }

    pub async fn song_rating(&self, video_id: &str) -> anyhow::Result<TrackRating> {
        if !self.is_signed_in() {
            return Ok(TrackRating::Unknown);
        }
        Ok(ytm::song_rating(&self.api, video_id).await?.into())
    }

    pub async fn save_collection(&self, playlist_id: &str, save: bool) -> anyhow::Result<()> {
        self.require_signed_in()?;
        ytm::save_collection(&self.api, playlist_id, save).await
    }

    pub async fn save_track(&self, video_id: &str, save: bool) -> anyhow::Result<()> {
        self.require_signed_in()?;
        ytm::save_song(&self.api, video_id, save).await
    }

    pub async fn start_mix(
        &self,
        video_id: &str,
        mix_id: Option<&str>,
    ) -> anyhow::Result<Vec<TrackResult>> {
        let settings = self.current_settings();
        let auth = !settings.private_mode && self.api.account().is_some();
        let tracks = ytm::radio(&self.api, video_id, mix_id, auth, 25).await?;
        Ok(tracks.iter().map(TrackResult::from_track).collect())
    }

    pub async fn track_credits(&self, video_id: &str) -> anyhow::Result<Vec<CreditSection>> {
        let items = ytm::credits(&self.api, video_id).await?;
        Ok(items
            .into_iter()
            .map(|c| CreditSection {
                role: c.role,
                names: c.names,
            })
            .collect())
    }

    pub async fn sort_playlist(
        &self,
        playlist_id: &str,
        actions_json: &str,
    ) -> anyhow::Result<()> {
        self.require_signed_in()?;
        let actions: serde_json::Value = serde_json::from_str(actions_json)?;
        ytm::sort_playlist(&self.api, playlist_id, actions).await
    }

    pub async fn set_subscribed(&self, channel_id: &str, subscribed: bool) -> anyhow::Result<()> {
        self.require_signed_in()?;
        ytm::set_subscribed(&self.api, channel_id, subscribed).await
    }

    pub async fn home(&self, params: Option<&str>) -> anyhow::Result<HomeFeedPage> {
        let settings = self.current_settings();
        let auth = !settings.private_mode && self.is_signed_in();
        let page = ytm::home(&self.api, params, auth, settings.include_videos).await?;
        Ok(home_feed_page_from(page))
    }

    pub async fn home_more(&self, token: &str) -> anyhow::Result<HomeFeedPage> {
        let settings = self.current_settings();
        let auth = !settings.private_mode && self.is_signed_in();
        let page = ytm::home_more(&self.api, token, auth, settings.include_videos).await?;
        Ok(home_feed_page_from(page))
    }
}

fn home_feed_page_from(page: ytm::HomePage) -> HomeFeedPage {
    HomeFeedPage {
        chips: page
            .chips
            .into_iter()
            .map(|c| HomeChip {
                title: c.title,
                params: c.params,
                selected: c.selected,
            })
            .collect(),
        shelves: page.shelves.into_iter().map(home_shelf_from).collect(),
        continuation: page.continuation,
    }
}

fn home_shelf_from(s: Shelf) -> HomeShelf {
    match s.kind {
        ShelfKind::Cards(cards) => HomeShelf {
            title: s.title,
            strapline: s.strapline,
            is_speed_dial: s.speed_dial,
            is_songs: false,
            rows: 1,
            cards: cards.iter().map(CardResult::from_card).collect(),
            songs: Vec::new(),
        },
        ShelfKind::Songs { tracks, rows, .. } => HomeShelf {
            title: s.title,
            strapline: s.strapline,
            is_speed_dial: s.speed_dial,
            is_songs: true,
            rows: rows.max(1) as u32,
            cards: Vec::new(),
            songs: tracks.iter().map(TrackResult::from_track).collect(),
        },
    }
}

fn pair_collection_tracks(tracks: Vec<Track>, set_ids: Vec<Option<String>>) -> Vec<CollectionTrack> {
    tracks
        .into_iter()
        .enumerate()
        .map(|(i, t)| CollectionTrack {
            track: TrackResult::from_track(&t),
            set_id: set_ids.get(i).and_then(|s| s.clone()),
        })
        .collect()
}

fn collection_detail_from(c: Collection, continuation: Option<String>) -> CollectionDetail {
    let artists = c
        .artists
        .iter()
        .map(|a| a.name.as_str())
        .collect::<Vec<_>>()
        .join(", ");
    let thumbnail_url = pick_thumb(&c.thumbs, 544).map(|th| th.url.clone());
    CollectionDetail {
        id: c.id,
        is_album: c.is_album,
        save_id: c.save_id,
        mix_id: c.mix,
        title: c.title,
        subtitle: c.subtitle,
        artists,
        description: c.description,
        thumbnail_url,
        count: c.count,
        owned: c.owned,
        sorts: c
            .sorts
            .into_iter()
            .map(|s| PlaylistSortOption {
                name: s.name,
                selected: s.on,
                is_manual: s.manual,
                actions_json: s.actions.to_string(),
            })
            .collect(),
        tracks: pair_collection_tracks(c.tracks, c.set_ids),
        continuation,
    }
}

fn artist_detail_from(p: ArtistPage) -> ArtistDetail {
    ArtistDetail {
        id: p.id,
        name: p.name,
        banner_url: pick_thumb(&p.banner, 540).map(|th| th.url.clone()),
        subscribers: p.subscribers,
        monthly_audience: p.monthly_audience,
        subscribed: p.subscribed,
        channel_id: p.channel_id,
        mix_id: p.mix,
        description: p.description,
        top_tracks: p.top.iter().map(TrackResult::from_track).collect(),
        top_playlist_id: p.top_playlist,
        releases: p
            .releases
            .into_iter()
            .map(|r| ArtistReleaseGroup {
                title: r.title,
                cards: r.cards.iter().map(CardResult::from_card).collect(),
            })
            .collect(),
        similar: p.similar.iter().map(CardResult::from_card).collect(),
    }
}

fn from_innertube_stream(s: innertube::Stream, ua: &str) -> ResolvedAudioStream {
    let mime_type = if s.opus {
        "audio/webm; codecs=\"opus\""
    } else {
        "audio/mp4; codecs=\"mp4a.40.2\""
    };
    let mut headers = HashMap::new();
    headers.insert("User-Agent".into(), ua.to_owned());
    ResolvedAudioStream {
        expiry_secs: parse_expiry(&s.url),
        url: s.url,
        mime_type: mime_type.to_owned(),
        user_agent: ua.to_owned(),
        headers,
        is_hls: false,
        duration_ms: s.duration_ms,
        bitrate_bps: s.bitrate,
        loudness_db: s.loudness_db,
        content_length: (s.size > 0).then_some(s.size),
    }
}

fn parse_expiry(raw_url: &str) -> Option<u64> {
    let parsed = url::Url::parse(raw_url).ok()?;
    parsed.query_pairs().find_map(|(k, v)| (k == "expire").then(|| v.parse().ok()).flatten())
}
