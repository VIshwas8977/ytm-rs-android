use std::collections::HashMap;
use std::path::PathBuf;
use std::sync::Arc;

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
    pub artist_id: Option<String>,
    pub album: Option<String>,
    pub album_id: Option<String>,
    pub duration_secs: Option<u32>,
    pub plays: Option<u64>,
    pub thumbnail_url: Option<String>,
    pub is_explicit: bool,
    pub is_video: bool,
}

impl From<ytm_core::client::TrackResult> for TrackItem {
    fn from(t: ytm_core::client::TrackResult) -> Self {
        Self {
            id: t.id,
            title: t.title,
            artists: t.artists,
            artist_id: t.artist_id,
            album: t.album,
            album_id: t.album_id,
            duration_secs: t.duration_secs,
            plays: t.plays,
            thumbnail_url: t.thumbnail_url,
            is_explicit: t.is_explicit,
            is_video: t.is_video,
        }
    }
}

#[derive(Clone, Debug, uniffi::Record)]
pub struct CreditSectionItem {
    pub role: String,
    pub names: Vec<String>,
}

impl From<ytm_core::client::CreditSection> for CreditSectionItem {
    fn from(c: ytm_core::client::CreditSection) -> Self {
        Self {
            role: c.role,
            names: c.names,
        }
    }
}

#[derive(Clone, Debug, uniffi::Record)]
pub struct PlaylistSortItem {
    pub name: String,
    pub selected: bool,
    pub is_manual: bool,
    pub actions_json: String,
}

impl From<ytm_core::client::PlaylistSortOption> for PlaylistSortItem {
    fn from(s: ytm_core::client::PlaylistSortOption) -> Self {
        Self {
            name: s.name,
            selected: s.selected,
            is_manual: s.is_manual,
            actions_json: s.actions_json,
        }
    }
}

#[derive(Clone, Copy, Debug, PartialEq, Eq, uniffi::Enum)]
pub enum CardKind {
    Song,
    Album,
    Playlist,
    Artist,
}

impl From<ytm_core::client::CardTargetKind> for CardKind {
    fn from(k: ytm_core::client::CardTargetKind) -> Self {
        match k {
            ytm_core::client::CardTargetKind::Song => Self::Song,
            ytm_core::client::CardTargetKind::Album => Self::Album,
            ytm_core::client::CardTargetKind::Playlist => Self::Playlist,
            ytm_core::client::CardTargetKind::Artist => Self::Artist,
        }
    }
}

#[derive(Clone, Debug, uniffi::Record)]
pub struct CardItem {
    pub id: String,
    pub kind: CardKind,
    pub title: String,
    pub subtitle: String,
    pub thumbnail_url: Option<String>,
    pub is_round: bool,
    pub song: Option<TrackItem>,
}

impl From<ytm_core::client::CardResult> for CardItem {
    fn from(c: ytm_core::client::CardResult) -> Self {
        Self {
            id: c.id,
            kind: c.kind.into(),
            title: c.title,
            subtitle: c.subtitle,
            thumbnail_url: c.thumbnail_url,
            is_round: c.is_round,
            song: c.song.map(Into::into),
        }
    }
}

#[derive(Clone, Debug, uniffi::Record)]
pub struct CollectionTrackItem {
    pub track: TrackItem,
    pub set_id: Option<String>,
}

impl From<ytm_core::client::CollectionTrack> for CollectionTrackItem {
    fn from(t: ytm_core::client::CollectionTrack) -> Self {
        Self {
            track: t.track.into(),
            set_id: t.set_id,
        }
    }
}

#[derive(Clone, Debug, uniffi::Record)]
pub struct CollectionDetailInfo {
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
    pub sorts: Vec<PlaylistSortItem>,
    pub tracks: Vec<CollectionTrackItem>,
    pub continuation: Option<String>,
}

impl From<ytm_core::client::CollectionDetail> for CollectionDetailInfo {
    fn from(c: ytm_core::client::CollectionDetail) -> Self {
        Self {
            id: c.id,
            is_album: c.is_album,
            save_id: c.save_id,
            mix_id: c.mix_id,
            title: c.title,
            subtitle: c.subtitle,
            artists: c.artists,
            description: c.description,
            thumbnail_url: c.thumbnail_url,
            count: c.count,
            owned: c.owned,
            sorts: c.sorts.into_iter().map(Into::into).collect(),
            tracks: c.tracks.into_iter().map(Into::into).collect(),
            continuation: c.continuation,
        }
    }
}

#[derive(Clone, Debug, uniffi::Record)]
pub struct PlaylistPageInfo {
    pub tracks: Vec<CollectionTrackItem>,
    pub continuation: Option<String>,
}

impl From<ytm_core::client::PlaylistPage> for PlaylistPageInfo {
    fn from(p: ytm_core::client::PlaylistPage) -> Self {
        Self {
            tracks: p.tracks.into_iter().map(Into::into).collect(),
            continuation: p.continuation,
        }
    }
}

#[derive(Clone, Debug, uniffi::Record)]
pub struct ArtistReleaseGroupInfo {
    pub title: String,
    pub cards: Vec<CardItem>,
}

#[derive(Clone, Debug, uniffi::Record)]
pub struct ArtistDetailInfo {
    pub id: String,
    pub name: String,
    pub banner_url: Option<String>,
    pub subscribers: Option<u64>,
    pub monthly_audience: Option<u64>,
    pub subscribed: bool,
    pub channel_id: Option<String>,
    pub mix_id: Option<String>,
    pub description: Option<String>,
    pub top_tracks: Vec<TrackItem>,
    pub top_playlist_id: Option<String>,
    pub releases: Vec<ArtistReleaseGroupInfo>,
    pub similar: Vec<CardItem>,
}

impl From<ytm_core::client::ArtistDetail> for ArtistDetailInfo {
    fn from(a: ytm_core::client::ArtistDetail) -> Self {
        Self {
            id: a.id,
            name: a.name,
            banner_url: a.banner_url,
            subscribers: a.subscribers,
            monthly_audience: a.monthly_audience,
            subscribed: a.subscribed,
            channel_id: a.channel_id,
            mix_id: a.mix_id,
            description: a.description,
            top_tracks: a.top_tracks.into_iter().map(Into::into).collect(),
            top_playlist_id: a.top_playlist_id,
            releases: a
                .releases
                .into_iter()
                .map(|r| ArtistReleaseGroupInfo {
                    title: r.title,
                    cards: r.cards.into_iter().map(Into::into).collect(),
                })
                .collect(),
            similar: a.similar.into_iter().map(Into::into).collect(),
        }
    }
}

#[derive(Clone, Copy, Debug, PartialEq, Eq, uniffi::Enum)]
pub enum TrackRatingValue {
    Like,
    Dislike,
    Indifferent,
    Unknown,
}

#[derive(Clone, Debug, uniffi::Record)]
pub struct HomeChipItem {
    pub title: String,
    pub params: Option<String>,
    pub selected: bool,
}

#[derive(Clone, Debug, uniffi::Record)]
pub struct HomeShelfItem {
    pub title: String,
    pub strapline: Option<String>,
    pub is_speed_dial: bool,
    pub is_songs: bool,
    pub rows: u32,
    pub cards: Vec<CardItem>,
    pub songs: Vec<TrackItem>,
}

#[derive(Clone, Debug, uniffi::Record)]
pub struct HomeFeedInfo {
    pub chips: Vec<HomeChipItem>,
    pub shelves: Vec<HomeShelfItem>,
    pub continuation: Option<String>,
}

#[derive(Clone, Copy, Debug, PartialEq, Eq, uniffi::Enum)]
pub enum SearchFilterValue {
    Everything,
    Songs,
    Albums,
    Artists,
    Playlists,
    Community,
}

impl From<SearchFilterValue> for ytm_core::client::SearchFilter {
    fn from(v: SearchFilterValue) -> Self {
        match v {
            SearchFilterValue::Everything => Self::Everything,
            SearchFilterValue::Songs => Self::Songs,
            SearchFilterValue::Albums => Self::Albums,
            SearchFilterValue::Artists => Self::Artists,
            SearchFilterValue::Playlists => Self::Playlists,
            SearchFilterValue::Community => Self::Community,
        }
    }
}

#[derive(Clone, Debug, uniffi::Record)]
pub struct SearchResponseInfo {
    pub top: Option<CardItem>,
    pub tracks: Vec<TrackItem>,
    pub albums: Vec<CardItem>,
    pub artists: Vec<CardItem>,
    pub playlists: Vec<CardItem>,
    pub community: Vec<CardItem>,
    pub cards: Vec<CardItem>,
}

#[derive(Clone, Debug, uniffi::Record)]
pub struct SearchSuggestionItem {
    pub text: String,
    pub is_history: bool,
}

#[derive(Clone, Debug, uniffi::Record)]
pub struct SearchSuggestionsInfo {
    pub queries: Vec<SearchSuggestionItem>,
    pub hits: Vec<CardItem>,
}

impl From<ytm_core::client::SearchSuggestions> for SearchSuggestionsInfo {
    fn from(s: ytm_core::client::SearchSuggestions) -> Self {
        Self {
            queries: s
                .queries
                .into_iter()
                .map(|q| SearchSuggestionItem {
                    text: q.text,
                    is_history: q.is_history,
                })
                .collect(),
            hits: s.hits.into_iter().map(Into::into).collect(),
        }
    }
}

impl From<ytm_core::client::SearchResponse> for SearchResponseInfo {
    fn from(r: ytm_core::client::SearchResponse) -> Self {
        Self {
            top: r.top.map(Into::into),
            tracks: r.tracks.into_iter().map(Into::into).collect(),
            albums: r.albums.into_iter().map(Into::into).collect(),
            artists: r.artists.into_iter().map(Into::into).collect(),
            playlists: r.playlists.into_iter().map(Into::into).collect(),
            community: r.community.into_iter().map(Into::into).collect(),
            cards: r.cards.into_iter().map(Into::into).collect(),
        }
    }
}

#[derive(Clone, Copy, Debug, PartialEq, Eq, uniffi::Enum)]
pub enum LyricsSyncModeValue {
    None,
    Line,
    Word,
}

#[derive(Clone, Debug, uniffi::Record)]
pub struct LyricsPartItem {
    pub start_ms: i32,
    pub dur_ms: i32,
    pub text: String,
    pub is_bg: bool,
}

#[derive(Clone, Debug, uniffi::Record)]
pub struct LyricsLineItem {
    pub start_ms: i32,
    pub dur_ms: i32,
    pub text: String,
    pub instrumental: bool,
    pub parts: Vec<LyricsPartItem>,
    pub translation_en: Option<String>,
    pub romanization: Option<String>,
}

#[derive(Clone, Debug, uniffi::Record)]
pub struct LyricsSourceItem {
    pub provider: String,
    pub sync: LyricsSyncModeValue,
    pub songwriters: Vec<String>,
    pub lines: Vec<LyricsLineItem>,
}

#[derive(Clone, Debug, uniffi::Record)]
pub struct TrackLyricsInfo {
    pub sources: Vec<LyricsSourceItem>,
    pub incomplete: bool,
}

impl From<ytm_core::client::TrackLyrics> for TrackLyricsInfo {
    fn from(t: ytm_core::client::TrackLyrics) -> Self {
        Self {
            sources: t
                .sources
                .into_iter()
                .map(|s| LyricsSourceItem {
                    provider: s.provider,
                    sync: match s.sync {
                        ytm_core::client::LyricsSyncMode::None => LyricsSyncModeValue::None,
                        ytm_core::client::LyricsSyncMode::Line => LyricsSyncModeValue::Line,
                        ytm_core::client::LyricsSyncMode::Word => LyricsSyncModeValue::Word,
                    },
                    songwriters: s.songwriters,
                    lines: s
                        .lines
                        .into_iter()
                        .map(|l| LyricsLineItem {
                            start_ms: l.start_ms,
                            dur_ms: l.dur_ms,
                            text: l.text,
                            instrumental: l.instrumental,
                            parts: l
                                .parts
                                .into_iter()
                                .map(|p| LyricsPartItem {
                                    start_ms: p.start_ms,
                                    dur_ms: p.dur_ms,
                                    text: p.text,
                                    is_bg: p.is_bg,
                                })
                                .collect(),
                            translation_en: l.translation_en,
                            romanization: l.romanization,
                        })
                        .collect(),
                })
                .collect(),
            incomplete: t.incomplete,
        }
    }
}

impl From<ytm_core::client::HomeFeedPage> for HomeFeedInfo {
    fn from(p: ytm_core::client::HomeFeedPage) -> Self {
        Self {
            chips: p
                .chips
                .into_iter()
                .map(|c| HomeChipItem {
                    title: c.title,
                    params: c.params,
                    selected: c.selected,
                })
                .collect(),
            shelves: p
                .shelves
                .into_iter()
                .map(|s| HomeShelfItem {
                    title: s.title,
                    strapline: s.strapline,
                    is_speed_dial: s.is_speed_dial,
                    is_songs: s.is_songs,
                    rows: s.rows,
                    cards: s.cards.into_iter().map(Into::into).collect(),
                    songs: s.songs.into_iter().map(Into::into).collect(),
                })
                .collect(),
            continuation: p.continuation,
        }
    }
}

impl From<ytm_core::client::TrackRating> for TrackRatingValue {
    fn from(r: ytm_core::client::TrackRating) -> Self {
        match r {
            ytm_core::client::TrackRating::Like => Self::Like,
            ytm_core::client::TrackRating::Dislike => Self::Dislike,
            ytm_core::client::TrackRating::Indifferent => Self::Indifferent,
            ytm_core::client::TrackRating::Unknown => Self::Unknown,
        }
    }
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
    pub loudness_db: Option<f32>,
}

#[derive(Clone, Copy, Debug, PartialEq, Eq, uniffi::Enum)]
pub enum AudioPreferenceValue {
    Auto,
    Aac,
    Opus,
}

impl From<AudioPreferenceValue> for ytm_core::client::AudioPreference {
    fn from(v: AudioPreferenceValue) -> Self {
        match v {
            AudioPreferenceValue::Auto => Self::Auto,
            AudioPreferenceValue::Aac => Self::Aac,
            AudioPreferenceValue::Opus => Self::Opus,
        }
    }
}

#[derive(Clone, Debug, uniffi::Record)]
pub struct ClientSettingsInput {
    pub private_mode: bool,
    pub external_lyrics: bool,
    pub audio_preference: AudioPreferenceValue,
    pub include_videos: bool,
}

#[derive(Clone, Debug, uniffi::Record)]
pub struct AccountInfo {
    pub name: Option<String>,
    pub avatar_url: Option<String>,
    pub is_premium: bool,
}

impl From<ytm_core::client::AccountInfo> for AccountInfo {
    fn from(a: ytm_core::client::AccountInfo) -> Self {
        Self {
            name: a.name,
            avatar_url: a.avatar_url,
            is_premium: a.is_premium,
        }
    }
}

#[derive(uniffi::Object)]
pub struct YtmBridge {
    rt: tokio::runtime::Runtime,
    client: Arc<ytm_core::client::YtmClient>,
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
        let client = Arc::new(ytm_core::client::YtmClient::new(PathBuf::from(data_dir)));
        let keep_alive = client.clone();
        rt.spawn(async move {
            keep_alive.warm_signed_in();
            loop {
                keep_alive.maintain_session().await;
                tokio::time::sleep(std::time::Duration::from_secs(10 * 60)).await;
            }
        });
        Ok(Self { rt, client })
    }

    pub fn search(&self, query: String) -> Result<Vec<TrackItem>, YtmError> {
        let items = self.rt.block_on(self.client.search(&query))?;
        Ok(items.into_iter().map(Into::into).collect())
    }

    pub fn search_suggestions(&self, input: String) -> Result<SearchSuggestionsInfo, YtmError> {
        let res = self.rt.block_on(self.client.search_suggestions(&input))?;
        Ok(res.into())
    }

    pub fn search_filtered(
        &self,
        query: String,
        filter: SearchFilterValue,
    ) -> Result<SearchResponseInfo, YtmError> {
        let res = self
            .rt
            .block_on(self.client.search_filtered(&query, filter.into()))?;
        Ok(res.into())
    }

    pub fn resolve_stream(&self, video_id: String) -> Result<ResolvedStreamInfo, YtmError> {
        let s = self.rt.block_on(self.client.resolve_stream(&video_id))?;
        Ok(stream_info_from(s))
    }

    pub fn resolve_hls_stream(&self, video_id: String) -> Result<ResolvedStreamInfo, YtmError> {
        let s = self.rt.block_on(self.client.resolve_hls_stream(&video_id))?;
        Ok(stream_info_from(s))
    }

    pub fn resolve_download_stream(
        &self,
        video_id: String,
        preference: AudioPreferenceValue,
    ) -> Result<ResolvedStreamInfo, YtmError> {
        let s = self
            .rt
            .block_on(self.client.resolve_download_stream(&video_id, preference.into()))?;
        Ok(stream_info_from(s))
    }

    pub fn download_audio_file(
        &self,
        video_id: String,
        preference: AudioPreferenceValue,
        dest_path: String,
    ) -> Result<ResolvedStreamInfo, YtmError> {
        let s = self.rt.block_on(self.client.download_audio_to_file(
            &video_id,
            preference.into(),
            std::path::Path::new(&dest_path),
        ))?;
        Ok(stream_info_from(s))
    }

    pub fn tag_audio_file(
        &self,
        path: String,
        title: String,
        artist: String,
        album: Option<String>,
        thumbnail_url: Option<String>,
    ) -> Result<(), YtmError> {
        self.rt.block_on(self.client.tag_audio_file(
            std::path::Path::new(&path),
            &title,
            &artist,
            album.as_deref(),
            thumbnail_url.as_deref(),
        ))?;
        Ok(())
    }

    pub fn apply_settings(&self, settings: ClientSettingsInput) {
        self.client.update_settings(ytm_core::client::ClientSettings {
            private_mode: settings.private_mode,
            external_lyrics: settings.external_lyrics,
            audio_preference: settings.audio_preference.into(),
            include_videos: settings.include_videos,
        });
    }

    pub fn clear_caches(&self) {
        self.client.clear_caches();
    }

    pub fn set_auth_cookies(&self, cookie_string: String) -> Result<AccountInfo, YtmError> {
        let info = self.rt.block_on(self.client.set_auth_cookies(cookie_string))?;
        Ok(info.into())
    }

    pub fn account_info(&self) -> Result<Option<AccountInfo>, YtmError> {
        let info = self.rt.block_on(self.client.account_info())?;
        Ok(info.map(Into::into))
    }

    pub fn sign_out(&self) {
        self.rt.block_on(self.client.clear_auth());
    }

    pub fn is_signed_in(&self) -> bool {
        self.client.is_signed_in()
    }

    pub fn saved_playlists(&self) -> Result<Vec<CardItem>, YtmError> {
        let cards = self.rt.block_on(self.client.saved_playlists())?;
        Ok(cards.into_iter().map(Into::into).collect())
    }

    pub fn saved_albums(&self) -> Result<Vec<CardItem>, YtmError> {
        let cards = self.rt.block_on(self.client.saved_albums())?;
        Ok(cards.into_iter().map(Into::into).collect())
    }

    pub fn subscribed_artists(&self) -> Result<Vec<CardItem>, YtmError> {
        let cards = self.rt.block_on(self.client.subscribed_artists())?;
        Ok(cards.into_iter().map(Into::into).collect())
    }

    pub fn liked_songs(&self, limit: Option<u32>) -> Result<CollectionDetailInfo, YtmError> {
        let detail = self
            .rt
            .block_on(self.client.liked_songs(limit.map(|n| n as usize)))?;
        Ok(detail.into())
    }

    pub fn playlist(&self, id: String, limit: Option<u32>) -> Result<CollectionDetailInfo, YtmError> {
        let detail = self
            .rt
            .block_on(self.client.playlist(&id, limit.map(|n| n as usize)))?;
        Ok(detail.into())
    }

    pub fn playlist_more(&self, continuation: String) -> Result<PlaylistPageInfo, YtmError> {
        let page = self.rt.block_on(self.client.playlist_more(&continuation))?;
        Ok(page.into())
    }

    pub fn album(&self, id: String) -> Result<CollectionDetailInfo, YtmError> {
        let detail = self.rt.block_on(self.client.album(&id))?;
        Ok(detail.into())
    }

    pub fn artist(&self, id: String) -> Result<ArtistDetailInfo, YtmError> {
        let detail = self.rt.block_on(self.client.artist(&id))?;
        Ok(detail.into())
    }

    pub fn create_playlist(&self, title: String, video_id: Option<String>) -> Result<String, YtmError> {
        let id = self
            .rt
            .block_on(self.client.create_playlist(&title, video_id.as_deref()))?;
        Ok(id)
    }

    pub fn edit_playlist(
        &self,
        id: String,
        title: String,
        description: String,
        privacy: Option<String>,
    ) -> Result<(), YtmError> {
        self.rt
            .block_on(self.client.edit_playlist(&id, &title, &description, privacy.as_deref()))?;
        Ok(())
    }

    pub fn delete_playlist(&self, id: String) -> Result<(), YtmError> {
        self.rt.block_on(self.client.delete_playlist(&id))?;
        Ok(())
    }

    pub fn add_playlist_tracks(
        &self,
        playlist_id: String,
        video_ids: Vec<String>,
        skip_duplicates: bool,
    ) -> Result<bool, YtmError> {
        let ok = self
            .rt
            .block_on(self.client.add_videos(&playlist_id, &video_ids, skip_duplicates))?;
        Ok(ok)
    }

    pub fn remove_playlist_track(
        &self,
        playlist_id: String,
        video_id: String,
        set_id: Option<String>,
    ) -> Result<(), YtmError> {
        self.rt
            .block_on(self.client.remove_video(&playlist_id, &video_id, set_id.as_deref()))?;
        Ok(())
    }

    pub fn set_track_like(&self, video_id: String, liked: bool) -> Result<(), YtmError> {
        self.rt.block_on(self.client.set_like(&video_id, liked))?;
        Ok(())
    }

    pub fn dislike_track(&self, video_id: String) -> Result<(), YtmError> {
        self.rt.block_on(self.client.dislike(&video_id))?;
        Ok(())
    }

    pub fn track_rating(&self, video_id: String) -> Result<TrackRatingValue, YtmError> {
        let rating = self.rt.block_on(self.client.song_rating(&video_id))?;
        Ok(rating.into())
    }

    pub fn save_collection(&self, playlist_id: String, save: bool) -> Result<(), YtmError> {
        self.rt.block_on(self.client.save_collection(&playlist_id, save))?;
        Ok(())
    }

    pub fn save_track(&self, video_id: String, save: bool) -> Result<(), YtmError> {
        self.rt.block_on(self.client.save_track(&video_id, save))?;
        Ok(())
    }

    pub fn start_mix(
        &self,
        video_id: String,
        mix_id: Option<String>,
    ) -> Result<Vec<TrackItem>, YtmError> {
        let items = self
            .rt
            .block_on(self.client.start_mix(&video_id, mix_id.as_deref()))?;
        Ok(items.into_iter().map(Into::into).collect())
    }

    pub fn track_credits(&self, video_id: String) -> Result<Vec<CreditSectionItem>, YtmError> {
        let items = self.rt.block_on(self.client.track_credits(&video_id))?;
        Ok(items.into_iter().map(Into::into).collect())
    }

    pub fn sort_playlist(&self, playlist_id: String, actions_json: String) -> Result<(), YtmError> {
        self.rt
            .block_on(self.client.sort_playlist(&playlist_id, &actions_json))?;
        Ok(())
    }

    pub fn set_artist_subscribed(&self, channel_id: String, subscribed: bool) -> Result<(), YtmError> {
        self.rt
            .block_on(self.client.set_subscribed(&channel_id, subscribed))?;
        Ok(())
    }

    pub fn home_feed(&self, params: Option<String>) -> Result<HomeFeedInfo, YtmError> {
        let feed = self.rt.block_on(self.client.home(params.as_deref()))?;
        Ok(feed.into())
    }

    pub fn home_more(&self, continuation: String) -> Result<HomeFeedInfo, YtmError> {
        let feed = self.rt.block_on(self.client.home_more(&continuation))?;
        Ok(feed.into())
    }

    pub fn get_lyrics(
        &self,
        video_id: String,
        title: String,
        artist: String,
        album: Option<String>,
        duration_secs: Option<u32>,
    ) -> Result<TrackLyricsInfo, YtmError> {
        let lyrics = self.rt.block_on(self.client.get_track_lyrics(
            &video_id,
            &title,
            &artist,
            album.as_deref(),
            duration_secs,
        ))?;
        Ok(lyrics.into())
    }
}

fn stream_info_from(s: ytm_core::client::ResolvedAudioStream) -> ResolvedStreamInfo {
    ResolvedStreamInfo {
        url: s.url,
        mime_type: s.mime_type,
        user_agent: s.user_agent,
        headers: s.headers,
        expiry_secs: s.expiry_secs,
        is_hls: s.is_hls,
        duration_ms: s.duration_ms,
        bitrate_bps: s.bitrate_bps,
        loudness_db: s.loudness_db,
    }
}
