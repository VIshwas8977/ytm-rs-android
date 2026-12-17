use std::collections::HashMap;
use std::path::PathBuf;

uniffi::setup_scaffolding!();

#[derive(Debug, thiserror::Error, uniffi::Error)]
pub enum YtmError {
    #[error("{detail}")]
    Failed { detail: String },
}

impl From<anyhow::Error> for YtmError {
    fn from(err: anyhow::Error) -> Self {
        Self::Failed {
            detail: format!("{err:#}"),
        }
    }
}

#[derive(Clone, Debug, uniffi::Record)]
pub struct TrackItem {
    pub id: String,
    pub title: String,
    pub artists: String,
    pub album: Option<String>,
    pub duration_secs: Option<u32>,
    pub thumbnail_url: Option<String>,
    pub is_explicit: bool,
    pub is_video: bool,
}

#[derive(Clone, Debug, uniffi::Record)]
pub struct ResolvedStreamInfo {
    pub url: String,
    pub mime_type: String,
    pub user_agent: String,
    pub headers: HashMap<String, String>,
    pub expiry_secs: Option<u64>,
    pub is_hls: bool,
    pub duration_ms: u64,
    pub bitrate_bps: Option<u64>,
}

#[derive(uniffi::Object)]
pub struct YtmBridge {
    rt: tokio::runtime::Runtime,
    client: ytm_core::client::YtmClient,
}

#[uniffi::export]
impl YtmBridge {
    #[uniffi::constructor]
    pub fn new(data_dir: String) -> Result<Self, YtmError> {
        #[cfg(target_os = "android")]
        android_logger::init_once(
            android_logger::Config::default()
                .with_max_level(log::LevelFilter::Info)
                .with_tag("ytm-rs"),
        );
        let rt = tokio::runtime::Builder::new_multi_thread()
            .enable_all()
            .build()
            .map_err(|e| YtmError::Failed {
                detail: format!("failed to create tokio runtime: {e}"),
            })?;
        let client = ytm_core::client::YtmClient::new(PathBuf::from(data_dir));
        Ok(Self { rt, client })
    }

    pub fn search(&self, query: String) -> Result<Vec<TrackItem>, YtmError> {
        let items = self.rt.block_on(self.client.search(&query))?;
        Ok(items
            .into_iter()
            .map(|t| TrackItem {
                id: t.id,
                title: t.title,
                artists: t.artists,
                album: t.album,
                duration_secs: t.duration_secs,
                thumbnail_url: t.thumbnail_url,
                is_explicit: t.is_explicit,
                is_video: t.is_video,
            })
            .collect())
    }

    pub fn resolve_stream(&self, video_id: String) -> Result<ResolvedStreamInfo, YtmError> {
        let s = self.rt.block_on(self.client.resolve_stream(&video_id))?;
        Ok(ResolvedStreamInfo {
            url: s.url,
            mime_type: s.mime_type,
            user_agent: s.user_agent,
            headers: s.headers,
            expiry_secs: s.expiry_secs,
            is_hls: s.is_hls,
            duration_ms: s.duration_ms,
            bitrate_bps: s.bitrate_bps,
        })
    }

    pub fn set_auth_cookies(&self, cookie_string: String) -> Result<(), YtmError> {
        self.rt
            .block_on(self.client.set_auth_cookies(cookie_string))?;
        Ok(())
    }

    pub fn is_signed_in(&self) -> bool {
        self.client.is_signed_in()
    }
}
