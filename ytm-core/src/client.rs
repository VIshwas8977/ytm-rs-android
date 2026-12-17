use std::collections::HashMap;
use std::path::PathBuf;
use std::sync::Arc;

use serde::{Deserialize, Serialize};
use tokio::sync::Mutex;

use crate::innertube::Want;
use crate::lyrics::LyricsSet;
use crate::model::{Track, pick_thumb};
use crate::webmusic::Session;
use crate::{i18n, innertube, jsc, lyrics, proxy, quality, stream, webmusic, ytm, ytmapi};

#[derive(Clone, Debug, Serialize, Deserialize)]
pub struct TrackResult {
    pub id: String,
    pub title: String,
    pub artists: String,
    pub album: Option<String>,
    pub duration_secs: Option<u32>,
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
            album: t.album.as_ref().map(|a| a.name.clone()),
            duration_secs: t.duration,
            thumbnail_url: pick_thumb(&t.thumbs, 240).map(|th| th.url.clone()),
            is_explicit: t.explicit,
            is_video: t.has_video(),
        }
    }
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
}

#[derive(Clone, Debug, Serialize, Deserialize)]
pub struct AccountInfo {
    pub name: Option<String>,
    pub avatar_url: Option<String>,
    pub is_premium: bool,
}

pub struct YtmClient {
    data_dir: PathBuf,
    api: Arc<ytmapi::Api>,
    jsc: Arc<jsc::Solver>,
    lyrics: Arc<lyrics::Client>,
    premium: Mutex<Option<bool>>,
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
        Self { data_dir, api, jsc, lyrics, premium: Mutex::new(None) }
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
        let auth = self.api.account().is_some();
        let tracks = ytm::search_songs(&self.api, query, auth).await?;
        Ok(tracks.iter().map(TrackResult::from_track).collect())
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
        let http = self.http();
        if let Some(session) = self.api.account()
            && self.is_premium(&session).await
        {
            match session.audio_stream(&http, &self.jsc, video_id, Want::Play).await {
                Ok(webmusic::Audio::YouTube(s)) => {
                    return Ok(from_innertube_stream(s, webmusic::UA));
                }
                Ok(webmusic::Audio::Feed(feed)) => {
                    let (url, _) = stream::probe_feed(&http, &feed.url, webmusic::UA).await?;
                    let mime_type = match quality::Codec::from_url(&url) {
                        quality::Codec::Mp3 => "audio/mpeg",
                        quality::Codec::Opus => "audio/ogg; codecs=\"opus\"",
                        quality::Codec::Flac => "audio/flac",
                        _ => "audio/mp4",
                    };
                    let mut headers = HashMap::new();
                    headers.insert("User-Agent".into(), webmusic::UA.to_owned());
                    return Ok(ResolvedAudioStream {
                        expiry_secs: parse_expiry(&url),
                        url,
                        mime_type: mime_type.to_owned(),
                        user_agent: webmusic::UA.to_owned(),
                        headers,
                        is_hls: false,
                        duration_ms: feed.duration_ms,
                        bitrate_bps: None,
                        loudness_db: None,
                    });
                }
                Err(e) => log::warn!("webmusic stream failed for {video_id}, falling back to visionOS: {e:#}"),
            }
        }

        let vd = self.api.visitor_data(false).await?;
        let first = innertube::audio_stream(&http, video_id, &vd, Want::Play).await;
        let stream = match first {
            Ok(s) => s,
            Err(e) => {
                log::info!("visionOS player failed for {video_id} ({e:#}); retrying with fresh visitor data");
                let fresh_vd = self.api.visitor_data(true).await?;
                match innertube::audio_stream(&http, video_id, &fresh_vd, Want::Play).await {
                    Ok(s) => s,
                    Err(e2) => {
                        log::info!("visionOS retry failed for {video_id} ({e2:#}); trying iOS Producer");
                        match innertube::ios_producer_audio_stream(&http, video_id, &fresh_vd).await {
                            Ok(s) => return Ok(from_innertube_stream(s, innertube::IOS_PRODUCER_UA)),
                            Err(_) => return Err(e2),
                        }
                    }
                }
            }
        };
        Ok(from_innertube_stream(stream, innertube::UA))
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
    }
}

fn parse_expiry(raw_url: &str) -> Option<u64> {
    let parsed = url::Url::parse(raw_url).ok()?;
    parsed.query_pairs().find_map(|(k, v)| (k == "expire").then(|| v.parse().ok()).flatten())
}
