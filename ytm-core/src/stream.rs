//! Parallel, seek-aware HTTP audio buffer.
//!
//! The file is split into fixed blocks fetched by a few concurrent range requests.
//! Workers always claim the first missing block at or after the one a reader is
//! waiting on, so playback start and seeks are served first and the rest fills in
//! around them. Reads of a missing block block until it arrives (or the download fails).
//!
//! An HLS stream (`Media::Segments`) is buffered the same way, a segment per block.
//!
//! Several readers may share one buffer (the audio engine opens a second, seekable
//! decoder when the user seeks); the download stops once the last reader is dropped.

use std::future::Future;
use std::io::{self, Read, Seek, SeekFrom};
use std::pin::Pin;
use std::sync::{Arc, Condvar, Mutex, OnceLock};
use std::time::Duration;

use bytes::Bytes;

pub type SourceGetFn = fn(String, bool, reqwest::header::HeaderMap) -> Pin<Box<dyn Future<Output = anyhow::Result<reqwest::Response>> + Send>>;
pub type SourceUnreachableFn = fn(&anyhow::Error) -> bool;

struct SourceHooks {
    get: SourceGetFn,
    unreachable: SourceUnreachableFn,
}

static SOURCE_HOOKS: OnceLock<SourceHooks> = OnceLock::new();

pub fn register_source_hooks(get: SourceGetFn, unreachable: SourceUnreachableFn) {
    let _ = SOURCE_HOOKS.set(SourceHooks { get, unreachable });
}

pub async fn source_get(url: &str, local: bool, headers: reqwest::header::HeaderMap) -> anyhow::Result<reqwest::Response> {
    let Some(hooks) = SOURCE_HOOKS.get() else {
        anyhow::bail!("user sources are not enabled");
    };
    (hooks.get)(url.to_owned(), local, headers).await
}

fn source_unreachable(e: &anyhow::Error) -> bool {
    SOURCE_HOOKS.get().is_some_and(|h| (h.unreachable)(e))
}

pub const BLOCK: u64 = 256 * 1024;
/// The first block is smaller: a decoder opens after a few hundred bytes, so playback
/// waits on this one alone, and it still holds seconds of audio while the next arrive.
const FIRST: u64 = 64 * 1024;
const WORKERS: usize = 4;
/// Tries per block before the download gives up, waiting a little longer each time
/// (about half a minute in all): long enough to ride out a dropped connection.
const RETRIES: u32 = 6;
/// A response that delivers nothing for this long is dead; a slow one that keeps
/// delivering is fine, however long the block takes.
const STALL: Duration = Duration::from_secs(20);
/// For a file of one of the user's own sources, fewer tries and a shorter wait: one whose
/// server dies or goes quiet mid-song is given up on in about ten seconds (two tries of
/// five), and the song goes on from YouTube, which has it too, where it was.
const SOURCE_RETRIES: u32 = 1;
pub const SOURCE_STALL: Duration = Duration::from_secs(5);
/// The largest file of a source's that's opened. The buffer's bookkeeping is sized by
/// what the server says the file's size is, before a byte of it is read.
pub const SOURCE_MAX: u64 = 2 * 1024 * 1024 * 1024;
/// How much of a source's file is read to tell what it is (`probe_source`): an Ogg says
/// what it holds 28 bytes in.
pub const SOURCE_HEAD: usize = 64;
/// googlevideo occasionally starts rejecting a URL partway through (HTTP 403);
/// a freshly resolved URL for the same video resumes the download.
const MAX_REFRESHES: u32 = 2;
/// A prefetch only fetches this much (~10 s of audio at 256 kbps, two HLS segments)
/// until playback actually opens it: enough to start at once, without holding a whole
/// extra song in memory.
const HEAD_BLOCKS: usize = 2;
/// Files larger than this (about 20 minutes at 256 kbps: long mixes, whole albums in
/// one video) aren't kept whole. Each reader keeps a window around where it reads,
/// `AHEAD` blocks forward (about 5 minutes at 256 kbps) and `BEHIND` back; the rest is dropped and
/// fetched again if a seek goes back to it.
pub const WINDOWED_FROM: u64 = 40 * 1024 * 1024;
const AHEAD: usize = 40;
const BEHIND: usize = 8;

/// Block `idx`'s first byte in a file.
fn block_start(idx: usize) -> u64 {
    if idx == 0 { 0 } else { FIRST + (idx as u64 - 1) * BLOCK }
}

/// The block holding byte `pos` of a file.
fn block_of(pos: u64) -> usize {
    if pos < FIRST { 0 } else { 1 + ((pos - FIRST) / BLOCK) as usize }
}

/// How many blocks a file of `total` bytes takes.
fn block_count(total: u64) -> usize {
    if total == 0 { 0 } else { block_of(total - 1) + 1 }
}

/// What a download fetches.
pub enum Media {
    /// One file, in ranges: `FIRST` bytes, then `BLOCK`s.
    File(String),
    /// A podcast feed's file on its own server: the same ranges, asked for in a
    /// `Range` header (googlevideo's `&range=` means nothing there).
    Feed(String),
    /// A file one of the user's own sources pointed at (`sources::Found`), `local` when
    /// the source is: the same ranges in a `Range` header, asked as `sources::get` asks,
    /// with nothing of YouTube's sent along.
    Source { url: String, local: bool },
    /// An HLS playlist's segments, one block each.
    Segments(Vec<String>),
    /// HLS segments carrying audio and video in MPEG-TS. Only the AAC is buffered.
    TransportStream(Vec<String>),
}

/// Resolves fresh URLs for the same video and format.
pub type Refresh = Arc<dyn Fn() -> Pin<Box<dyn Future<Output = anyhow::Result<Media>> + Send>> + Send + Sync>;

pub struct DownloadFailure {
    pub reason: String,
    pub offer_backup: bool,
}

struct Inner {
    blocks: Vec<Option<Bytes>>,
    in_flight: Vec<bool>,
    /// Block a reader most recently needed; workers prioritize from here.
    want: usize,
    error: Option<String>,
    /// The download stopped on HTTP 403s that fresh URLs didn't get past.
    refused: bool,
    after_bot_check: bool,
    readers: usize,
    /// Set once a reader existed and all were dropped.
    cancelled: bool,
    /// Blocks the workers may fetch; lifted to all of them when a reader opens.
    limit: usize,
    /// Each open reader's id and the block it last read (windowed files keep only
    /// what's near these).
    wants: Vec<(u64, usize)>,
    windowed: bool,
    /// Blocks fetched at least once, and how many: the download counts as finished
    /// once each was, even if a windowed file has dropped some since.
    ever: Vec<bool>,
    fetched: usize,
    /// `limit` as it began, which it goes back to after a look at a file nothing plays yet.
    head: usize,
    /// A reader that plays it has opened it.
    played: bool,
}

impl Inner {
    /// Whether block `i` belongs in memory now.
    fn in_window(&self, i: usize) -> bool {
        !self.windowed || self.wants.is_empty() || self.wants.iter().any(|&(_, w)| i + BEHIND >= w && i < w + AHEAD)
    }
}

enum Claim {
    Block(usize),
    /// Everything allowed so far is fetched or in flight; wait for the limit to lift.
    Wait,
    Done,
}

/// Stream buffers alive, for the `YTM_MEM` dev log.
pub static LIVE: std::sync::atomic::AtomicUsize = std::sync::atomic::AtomicUsize::new(0);

impl Drop for Shared {
    fn drop(&mut self) {
        LIVE.fetch_sub(1, std::sync::atomic::Ordering::Relaxed);
    }
}

pub struct Shared {
    inner: Mutex<Inner>,
    ready: Condvar,
    pub total: u64,
    /// Track length reported by the stream metadata (0 if unknown).
    pub duration_ms: u64,
    /// YouTube's loudness for this stream, in dB above its -14 LUFS target.
    pub loudness_db: Option<f32>,
    /// Opus in WebM (or Ogg, a saved .opus); otherwise AAC in MP4, ADTS in HLS segments, or
    /// a saved .mp3.
    pub opus: bool,
    /// A podcast feed's file (`Media::Feed`): MP3 mostly, which seeks by estimate,
    /// since an exact seek in MP3 reads every frame before the spot.
    pub feed: bool,
    /// A file of one of the user's own sources (`Media::Source`): what it is (FLAC, ALAC or
    /// AAC in an MP4, WAV, MP3) is told by its start, never by what the source said of it.
    pub own: bool,
    /// How long the audio runs by the file itself, where that was read (`set_length`).
    length: std::sync::OnceLock<u64>,
    /// What the file's start shows it to be, where that's not what it was taken for (`saw`).
    seen: std::sync::OnceLock<crate::quality::Codec>,
    /// A source's file whose download stopped because its server wasn't reached, or went
    /// quiet: not for what the server said of this file.
    unreached: std::sync::atomic::AtomicBool,
    /// Not to be played from again (`retire`).
    retired: std::sync::atomic::AtomicBool,
    /// Which of the user's sources its file is from (`set_from`).
    from: std::sync::OnceLock<u64>,
    /// HLS: each segment's start (s). Its blocks are the segments.
    pub segments: Option<Arc<[f64]>>,
    /// Flips to true once the download task has stopped (complete, failed or cancelled).
    done: tokio::sync::watch::Sender<bool>,
    /// Wakes waiting workers: `limit` lifted, a reader moved or left, or stopped.
    changed: tokio::sync::Notify,
    /// Set when the download fails, for lock-free checks on the audio callback thread.
    failed: Arc<std::sync::atomic::AtomicBool>,
    /// Told once when the download fails on HTTP 403s that fresh URLs didn't get past. Held
    /// while it runs: no other worker's failure is heard before it's done.
    on_refused: Mutex<Option<Box<dyn FnOnce() + Send>>>,
    /// `on_refused` was told.
    refusal_told: std::sync::atomic::AtomicBool,
    /// What the audio is and where it came from, for Song info.
    info: std::sync::OnceLock<crate::quality::StreamInfo>,
}

impl Shared {
    /// A buffer for `total` bytes. `head_only` (a prefetch) fetches just the start until
    /// a reader opens it.
    pub fn new(total: u64, duration_ms: u64, loudness_db: Option<f32>, opus: bool, head_only: bool) -> Arc<Self> {
        Self::build(block_count(total), total, total > WINDOWED_FROM, duration_ms, loudness_db, opus, false, false, None, head_only)
    }

    /// A buffer for a podcast feed's file of `total` bytes.
    pub fn feed(total: u64, duration_ms: u64, head_only: bool) -> Arc<Self> {
        Self::build(block_count(total), total, total > WINDOWED_FROM, duration_ms, None, false, true, false, None, head_only)
    }

    /// A buffer for a file of `total` bytes from one of the user's own sources. Its length
    /// isn't known before it's looked at (`look`, `set_length`), and nothing says how loud
    /// it is, so normalization leaves it as it is.
    pub fn source(total: u64, opus: bool, head_only: bool) -> Arc<Self> {
        Self::build(block_count(total), total, total > WINDOWED_FROM, 0, None, opus, false, true, None, head_only)
    }

    /// A buffer for an HLS stream's segments, starting at `starts` (s).
    pub fn segmented(starts: Vec<f64>, duration_ms: u64, loudness_db: Option<f32>, head_only: bool) -> Arc<Self> {
        // About as many segments (~7 s) as a windowed file has blocks (~8 s at 256 kbps).
        let windowed = starts.len() as u64 > WINDOWED_FROM / BLOCK;
        Self::build(starts.len(), 0, windowed, duration_ms, loudness_db, false, false, false, Some(starts.into()), head_only)
    }

    #[allow(clippy::too_many_arguments)]
    fn build(n: usize, total: u64, windowed: bool, duration_ms: u64, loudness_db: Option<f32>, opus: bool, feed: bool, own: bool, segments: Option<Arc<[f64]>>, head_only: bool) -> Arc<Self> {
        let limit = if head_only { HEAD_BLOCKS.min(n) } else { n };
        LIVE.fetch_add(1, std::sync::atomic::Ordering::Relaxed);
        Arc::new(Self {
            inner: Mutex::new(Inner {
                blocks: vec![None; n],
                in_flight: vec![false; n],
                want: 0,
                error: None,
                refused: false,
                after_bot_check: false,
                readers: 0,
                cancelled: false,
                limit,
                wants: Vec::new(),
                windowed,
                ever: vec![false; n],
                fetched: 0,
                head: limit,
                played: false,
            }),
            ready: Condvar::new(),
            total,
            duration_ms,
            loudness_db,
            opus,
            feed,
            own,
            length: std::sync::OnceLock::new(),
            seen: std::sync::OnceLock::new(),
            unreached: std::sync::atomic::AtomicBool::new(false),
            retired: std::sync::atomic::AtomicBool::new(false),
            from: std::sync::OnceLock::new(),
            segments,
            done: tokio::sync::watch::Sender::new(false),
            changed: tokio::sync::Notify::new(),
            failed: Arc::new(std::sync::atomic::AtomicBool::new(false)),
            on_refused: Mutex::new(None),
            refusal_told: std::sync::atomic::AtomicBool::new(false),
            info: std::sync::OnceLock::new(),
        })
    }

    /// Says how long the audio runs, once, as the file itself has it.
    pub fn set_length(&self, ms: u64) {
        let _ = self.length.set(ms);
    }

    /// The track's length: the file's own where it was read (`set_length`), else what
    /// the stream's metadata said (0 if unknown).
    pub fn length_ms(&self) -> u64 {
        self.length.get().copied().unwrap_or(self.duration_ms)
    }

    /// Says what the file's start shows it to be, once: a podcast's file, which was taken
    /// for what its address ends in before any of it was read.
    pub fn saw(&self, codec: crate::quality::Codec) {
        let _ = self.seen.set(codec);
    }

    /// What the file's start showed it to be (`saw`), once a decoder has opened it.
    pub fn seen(&self) -> Option<crate::quality::Codec> {
        self.seen.get().copied()
    }

    /// A source's file whose download stopped because its server wasn't reached, or went
    /// quiet, so it's the source that's left out for a while and not only this song.
    pub fn unreached(&self) -> bool {
        self.unreached.load(std::sync::atomic::Ordering::Acquire)
    }

    /// What plays from it goes on, but the song isn't played from it again (a replay, a
    /// repeat): where its audio comes from has changed since it was opened.
    pub fn retire(&self) {
        self.retired.store(true, std::sync::atomic::Ordering::Release);
    }

    pub fn retired(&self) -> bool {
        self.retired.load(std::sync::atomic::Ordering::Acquire)
    }

    /// Which of the user's sources the file is from (`sources::Found::mark`), so a file
    /// that's no use is held against that source alone.
    pub fn set_from(&self, source: u64) {
        let _ = self.from.set(source);
    }

    pub fn from(&self) -> Option<u64> {
        self.from.get().copied()
    }

    /// Says what the audio is, once.
    pub fn set_info(&self, info: crate::quality::StreamInfo) {
        let _ = self.info.set(info);
    }

    pub fn info(&self) -> Option<&crate::quality::StreamInfo> {
        self.info.get()
    }

    /// A buffer that already holds the whole file (a downloaded song).
    pub fn from_bytes(data: Vec<u8>, duration_ms: u64, loudness_db: Option<f32>) -> Arc<Self> {
        let total = data.len() as u64;
        let data = Bytes::from(data);
        // A saved song is AAC in an .m4a, MP3, or Opus: an .opus (Ogg), or WebM as YouTube
        // sent it. The decoder tells MP3 from AAC by the file's start.
        // (An Ogg may hold FLAC instead, saved from one of the user's sources.)
        let opus = opus_container(&data);
        let shared = Self::new(total, duration_ms, loudness_db, opus, false);
        let n = shared.inner.lock().unwrap().blocks.len();
        let blocks: Vec<Option<Bytes>> = (0..n).map(|i| Some(data.slice(block_start(i) as usize..block_start(i + 1).min(total) as usize))).collect();
        {
            let mut inner = shared.inner.lock().unwrap();
            inner.blocks = blocks;
            inner.windowed = false;
            inner.ever = vec![true; n];
            inner.fetched = n;
        }
        shared.done.send_replace(true);
        shared
    }

    /// The whole file, once every block has arrived (a download nobody's reading).
    pub fn bytes(&self) -> Option<Vec<u8>> {
        let inner = self.inner.lock().unwrap();
        let mut out = Vec::with_capacity(self.total as usize);
        for b in &inner.blocks {
            out.extend_from_slice(b.as_ref()?);
        }
        Some(out)
    }

    /// Every block is in memory: readers never wait and the buffer can be replayed.
    pub fn is_complete(&self) -> bool {
        self.inner.lock().unwrap().blocks.iter().all(Option::is_some)
    }

    /// How much of the song's start is in memory, unbroken: reading that far won't wait
    /// on the download. (Estimated from its bytes, outside HLS.)
    pub fn head_in_memory(&self) -> Duration {
        let inner = self.inner.lock().unwrap();
        let n = inner.blocks.iter().take_while(|b| b.is_some()).count();
        let secs = match &self.segments {
            _ if n == inner.blocks.len() => self.length_ms() as f64 / 1000.0,
            Some(starts) => starts.get(n).copied().unwrap_or(0.0),
            None => block_start(n) as f64 / self.total.max(1) as f64 * self.length_ms() as f64 / 1000.0,
        };
        Duration::from_secs_f64(secs.max(0.0))
    }

    /// Wait up to `max_wait` for the first `HEAD_BLOCKS` (~320 KB / ~10 s at 256 kbps, or
    /// two HLS segments) to land in memory, so a staged gapless track doesn't stall the
    /// audio callback on the network right after handoff.
    pub fn warm_head(&self, max_wait: Duration) {
        let deadline = std::time::Instant::now() + max_wait;
        let mut inner = self.inner.lock().unwrap();
        let need = HEAD_BLOCKS.min(inner.blocks.len());
        while !inner.cancelled && inner.error.is_none() && (0..need).any(|i| inner.blocks[i].is_none()) {
            let Some(left) = deadline.checked_duration_since(std::time::Instant::now()) else {
                break;
            };
            let (guard, res) = self.ready.wait_timeout(inner, left).unwrap();
            inner = guard;
            if res.timed_out() {
                break;
            }
        }
    }

    /// Wait until the download stops, however it ends.
    pub async fn finished(&self) {
        let _ = self.done.subscribe().wait_for(|d| *d).await;
    }

    /// Why the download stopped early, if it failed.
    pub fn error(&self) -> Option<String> {
        self.inner.lock().unwrap().error.clone()
    }

    /// The download failed on HTTP 403s that fresh URLs didn't get past.
    pub fn refused(&self) -> bool {
        self.inner.lock().unwrap().refused
    }

    /// Runs `f` when the download fails on HTTP 403s that fresh URLs didn't get past, as
    /// it fails: before a reader hears of it.
    pub fn on_refused(&self, f: impl FnOnce() + Send + 'static) {
        *self.on_refused.lock().unwrap() = Some(Box::new(f));
    }

    /// `on_refused` was told: this download's refusal is on record.
    pub fn refusal_told(&self) -> bool {
        self.refusal_told.load(std::sync::atomic::Ordering::Acquire)
    }

    pub fn mark_after_bot_check(&self) {
        self.inner.lock().unwrap().after_bot_check = true;
    }

    pub fn failure(&self) -> Option<DownloadFailure> {
        let inner = self.inner.lock().unwrap();
        Some(DownloadFailure {
            reason: inner.error.as_ref()?.clone(),
            offer_backup: inner.after_bot_check && inner.refused,
        })
    }

    /// A block a reader may need now is still to come (a windowed file counts only its
    /// window): downloads in the background make way for it.
    pub fn filling(&self) -> bool {
        let inner = self.inner.lock().unwrap();
        !inner.cancelled && inner.error.is_none() && (0..inner.limit).any(|i| inner.blocks[i].is_none() && inner.in_window(i))
    }

    /// Stopped with `cancel`: skipped, or a prefetch that was superseded.
    pub fn cancelled(&self) -> bool {
        self.inner.lock().unwrap().cancelled
    }

    /// Stop downloading (e.g. a prefetch that was superseded).
    pub fn cancel(&self) {
        self.inner.lock().unwrap().cancelled = true;
        self.ready.notify_all();
        self.changed.notify_waiters();
    }

    /// Interrupt all the workers, including requests and retries already in progress.
    async fn stopped(&self) {
        loop {
            // Register before checking, so a stop between the check and await is seen.
            let changed = self.changed.notified();
            tokio::pin!(changed);
            changed.as_mut().enable();
            {
                let inner = self.inner.lock().unwrap();
                if inner.cancelled || inner.error.is_some() {
                    return;
                }
            }
            changed.await;
        }
    }

    fn claim(&self) -> Claim {
        let mut inner = self.inner.lock().unwrap();
        if inner.cancelled || inner.error.is_some() {
            return Claim::Done;
        }
        let n = inner.blocks.len();
        let start = inner.want.min(n.saturating_sub(1));
        let mut missing = false;
        for i in (start..n).chain(0..start) {
            if inner.blocks[i].is_some() || inner.in_flight[i] {
                continue;
            }
            missing = true;
            if i < inner.limit && inner.in_window(i) {
                inner.in_flight[i] = true;
                return Claim::Block(i);
            }
        }
        // A windowed file may need dropped blocks again while it's being read.
        if missing || (inner.windowed && inner.readers > 0) { Claim::Wait } else { Claim::Done }
    }

    fn put(&self, idx: usize, data: Bytes) {
        let mut inner = self.inner.lock().unwrap();
        inner.blocks[idx] = Some(data);
        inner.in_flight[idx] = false;
        if !std::mem::replace(&mut inner.ever[idx], true) {
            inner.fetched += 1;
            if inner.fetched == inner.blocks.len() {
                self.done.send_replace(true);
            }
        }
        if inner.windowed && !inner.wants.is_empty() {
            for i in 0..inner.blocks.len() {
                if inner.blocks[i].is_some() && !inner.in_window(i) {
                    inner.blocks[i] = None;
                }
            }
        }
        self.ready.notify_all();
    }

    /// Lock-free flag that flips to true if this download fails partway through.
    pub fn failed_flag(&self) -> Arc<std::sync::atomic::AtomicBool> {
        self.failed.clone()
    }

    /// `for_good`: refused on every fresh URL too, which `on_refused` hears of.
    fn fail(&self, err: String, refused: bool, for_good: bool) {
        log::error!("download failed: {err}");
        // Told first, and any other worker's failure waits for it: the song may be reopened
        // as soon as its reader hears.
        let mut hook = self.on_refused.lock().unwrap();
        if for_good && let Some(tell) = hook.take() {
            tell();
            self.refusal_told.store(true, std::sync::atomic::Ordering::Release);
        }
        drop(hook);
        FAIL_FROM.store(usize::MAX, std::sync::atomic::Ordering::Relaxed);
        self.failed.store(true, std::sync::atomic::Ordering::Release);
        let mut inner = self.inner.lock().unwrap();
        inner.error = Some(err);
        inner.refused = refused;
        drop(inner);
        self.ready.notify_all();
        self.changed.notify_waiters();
    }

    /// How much of the file is in memory, for other modules' tests.
    #[cfg(test)]
    pub fn held_bytes(&self) -> u64 {
        self.inner.lock().unwrap().blocks.iter().flatten().map(|b| b.len() as u64).sum()
    }

    /// `put`, for other modules' tests.
    #[cfg(test)]
    pub fn put_for_test(&self, idx: usize, data: Bytes) {
        self.put(idx, data);
    }

    /// `fail`, for other modules' tests.
    #[cfg(test)]
    pub fn fail_for_test(&self, err: &str, refused: bool, for_good: bool) {
        self.fail(err.into(), refused, for_good);
    }

    fn range(&self, idx: usize) -> (u64, u64) {
        (block_start(idx), block_start(idx + 1).min(self.total) - 1)
    }
}

/// The current URLs plus how many times they have been replaced.
struct UrlSlot {
    url: tokio::sync::Mutex<(Media, u32)>,
    refresh: Option<Refresh>,
    /// Segments the buffer has: fresh ones must be the same.
    segments: Option<usize>,
}

impl UrlSlot {
    /// Replace the URL if `seen` is still current; returns false when out of refreshes.
    async fn renew(&self, seen: u32) -> bool {
        let mut slot = self.url.lock().await;
        if slot.1 != seen {
            return true; // another worker already refreshed it
        }
        let Some(refresh) = self.refresh.as_ref() else { return false };
        if slot.1 >= MAX_REFRESHES {
            log::warn!("stream URL still refused after {MAX_REFRESHES} refreshes");
            return false;
        }
        match refresh().await {
            // The buffer is laid out for the stream it started with.
            Ok(Media::Segments(urls) | Media::TransportStream(urls)) if Some(urls.len()) != self.segments => {
                log::warn!("stream URL refresh: {} segments for a buffer of {:?}", urls.len(), self.segments);
                false
            }
            Ok(media) if std::mem::discriminant(&media) != std::mem::discriminant(&slot.0) => {
                log::warn!("stream URL refresh: the media type changed");
                false
            }
            Ok(media) => {
                log::info!("stream URL refreshed after 403");
                *slot = (media, slot.1 + 1);
                true
            }
            Err(e) => {
                log::warn!("stream URL refresh failed: {e:#}");
                false
            }
        }
    }

    /// Moves a stream that `tried_host` couldn't be reached on, or that sent nothing from
    /// there, to the other host its URLs name (`second_host`): a file's URL, or all of an
    /// HLS stream's segments. True when it's on another host now, by this or another
    /// worker's doing; false when there's none left to try.
    async fn fall_back(&self, tried_host: &str) -> bool {
        let mut slot = self.url.lock().await;
        let urls: &mut [String] = match &mut slot.0 {
            Media::File(url) => std::slice::from_mut(url),
            Media::Segments(urls) | Media::TransportStream(urls) => urls,
            Media::Feed(_) | Media::Source { .. } => return false,
        };
        if !urls.iter().any(|u| host_of(u) == Some(tried_host)) {
            return true;
        }
        // All of them or none: segments on two hosts would be two streams to keep track of.
        let Some(next) = urls.iter().map(|u| second_host(u)).collect::<Option<Vec<String>>>() else { return false };
        log::warn!("stream host unreachable or not answering, trying the other one YouTube named");
        urls.clone_from_slice(&next);
        true
    }
}

fn host_of(url: &str) -> Option<&str> {
    let rest = url.split_once("://")?.1;
    rest.split(['/', ':', '?']).next()
}

/// The same googlevideo URL on the second host YouTube names for it (#342), as its web
/// player falls back to: `mn` lists the server cluster of the host the URL is on and a
/// second one, `fvip` which server of that second one ("rr{fvip}---{mn[1]}"). `None` for
/// any other URL, and for one already there.
pub fn second_host(url: &str) -> Option<String> {
    let host = host_of(url)?;
    if !host.ends_with(".googlevideo.com") {
        return None;
    }
    // In the query ("&mn=â€¦"), or in the path as HLS segments have them ("/mn/â€¦/").
    let param = |name: &str| {
        let (path, query) = url.split_once('?').unwrap_or((url, ""));
        query.split('&').find_map(|p| p.strip_prefix(name)?.strip_prefix('=')).or_else(|| {
            let mut parts = path.split('/');
            parts.find(|p| *p == name)?;
            parts.next()
        })
    };
    // Commas come percent-encoded too ("sn-a%2Csn-b").
    let mn = param("mn")?.replace("%2C", ",").replace("%2c", ",");
    let cluster = mn.split(',').nth(1)?;
    let server = param("fvip")?;
    let fits = |s: &str, ok: fn(char) -> bool| !s.is_empty() && s.chars().all(ok);
    if !cluster.starts_with("sn-") || !fits(cluster, |c| c.is_ascii_alphanumeric() || c == '-') || !fits(server, |c| c.is_ascii_digit()) {
        return None;
    }
    let next = format!("rr{server}---{cluster}.googlevideo.com");
    (next != host).then(|| url.replacen(&format!("//{host}"), &format!("//{next}"), 1))
}

/// A host that can't be reached, or that took the request and sent nothing for `STALL`
/// (a broken cache, a blackholed address): the second host is worth a try at once.
fn unresponsive(e: &anyhow::Error) -> bool {
    e.is::<Stalled>() || e.downcast_ref::<reqwest::Error>().is_some_and(reqwest::Error::is_connect)
}

/// Nothing came for this long (`STALL`, or `SOURCE_STALL` from one of the user's sources).
#[derive(Debug)]
pub struct Stalled(pub Duration);

impl std::fmt::Display for Stalled {
    fn fmt(&self, f: &mut std::fmt::Formatter) -> std::fmt::Result {
        write!(f, "no data for {} s", self.0.as_secs())
    }
}

impl std::error::Error for Stalled {}

/// The buffer a background download makes way for (the playing song's), if any.
pub type Ahead = Arc<dyn Fn() -> Option<Arc<Shared>> + Send + Sync>;

/// Download into `shared` with parallel range requests; returns when complete,
/// failed, or every reader was dropped.
pub async fn download(http: reqwest::Client, media: Media, ua: String, shared: Arc<Shared>, refresh: Option<Refresh>) {
    download_behind(http, media, ua, shared, refresh, None).await;
}

/// `download`, but before each block it waits while `ahead`'s buffer still has blocks
/// to come that a reader may need: the playing song gets the bandwidth first.
pub async fn download_behind(http: reqwest::Client, media: Media, ua: String, shared: Arc<Shared>, refresh: Option<Refresh>, ahead: Option<Ahead>) {
    run(Some(http), media, ua, shared, refresh, ahead).await;
}

/// `download`, for a file of one of the user's own sources: every request for it goes
/// through `sources::get`, so no client of the app's, and nothing it sends YouTube, is
/// part of it.
pub async fn download_source(url: String, local: bool, shared: Arc<Shared>, refresh: Option<Refresh>) {
    run(None, Media::Source { url, local }, String::new(), shared, refresh, None).await;
}

/// `http`: the client the stream's URLs were resolved with (none for `Media::Source`).
async fn run(http: Option<reqwest::Client>, media: Media, ua: String, shared: Arc<Shared>, refresh: Option<Refresh>, ahead: Option<Ahead>) {
    let segments = shared.segments.as_ref().map(|s| s.len());
    let transport_stream = matches!(&media, Media::TransportStream(_));
    // YouTube sometimes ends a Safari playlist with an empty segment shorter
    // than one AAC frame (e.g. 2 ms).
    let short_tail = transport_stream && shared.segments.as_ref().and_then(|starts| starts.last())
        .is_some_and(|&start| (shared.duration_ms as f64 - start * 1000.0) < 10.0);
    // A source's file that stops for good is one the song isn't opened from again for a
    // while (`on_refused`), whatever stopped it: YouTube has the song too.
    let own = matches!(&media, Media::Source { .. });
    let retries = if own { SOURCE_RETRIES } else { RETRIES };
    let slot = Arc::new(UrlSlot { url: tokio::sync::Mutex::new((media, 0)), refresh, segments });
    let mut set = tokio::task::JoinSet::new();
    for _ in 0..WORKERS {
        let (http, ua, shared, slot, ahead) = (http.clone(), ua.clone(), shared.clone(), slot.clone(), ahead.clone());
        set.spawn(async move {
            loop {
                if let Some(ahead) = &ahead {
                    while ahead().is_some_and(|s| !Arc::ptr_eq(&s, &shared) && s.filling()) {
                        tokio::time::sleep(Duration::from_millis(250)).await;
                    }
                }
                // Registered before claiming, so a change in between isn't missed.
                let changed = shared.changed.notified();
                tokio::pin!(changed);
                changed.as_mut().enable();
                let idx = match shared.claim() {
                    Claim::Block(idx) => idx,
                    Claim::Wait => {
                        changed.await;
                        continue;
                    }
                    Claim::Done => break,
                };
                let (a, b) = if segments.is_none() { shared.range(idx) } else { (0, 0) };
                let what = if segments.is_some() { format!("segment {idx}") } else { format!("range {a}-{b}") };
                let mut attempt = 0;
                loop {
                    let (url, range, version, local) = {
                        let slot = slot.url.lock().await;
                        match &slot.0 {
                            Media::File(url) => (format!("{url}&range={a}-{b}"), Range::Param(a, b), slot.1, None),
                            Media::Feed(url) => (url.clone(), Range::Header(a, b), slot.1, None),
                            Media::Source { url, local } => (url.clone(), Range::Header(a, b), slot.1, Some(*local)),
                            Media::Segments(urls) | Media::TransportStream(urls) => (urls[idx].clone(), Range::Whole, slot.1, None),
                        }
                    };
                    let res = if idx >= FAIL_FROM.load(std::sync::atomic::Ordering::Relaxed) {
                        Err(anyhow::anyhow!("simulated network failure"))
                    } else if segments.is_none() && idx >= REFUSE_FROM.load(std::sync::atomic::Ordering::Relaxed) {
                        Err(anyhow::Error::new(SimulatedRefusal))
                    } else if let Some(local) = local {
                        fetch_source(&url, local, a, b, shared.total).await
                    } else {
                        // A refreshed URL is tied to the address that resolved it, which is the
                        // current shared client's (a proxy may have switched exits since).
                        let client = http.clone().filter(|_| version == 0).unwrap_or_else(crate::proxy::http);
                        fetch(&client, &url, &ua, range).await.and_then(|data| {
                            let empty_tail = short_tail && Some(idx + 1) == segments && data.is_empty();
                            if transport_stream && !empty_tail {
                                crate::hls::unpack_audio(&data)
                            } else {
                                Ok(data)
                            }
                        })
                    };
                    match res {
                        Ok(data) => {
                            shared.put(idx, data);
                            break;
                        }
                        Err(e) if is_forbidden(&e) && slot.renew(version).await => {}
                        // A host that can't be reached (one blocked by name) or that sends
                        // nothing (a broken ISP cache) won't do better on a retry: its URL's
                        // second host, at once.
                        Err(e) if unresponsive(&e) && slot.fall_back(host_of(&url).unwrap_or_default()).await => {
                            log::warn!("{what}: {e:#}");
                        }
                        Err(e) if attempt < retries && !is_forbidden(&e) => {
                            attempt += 1;
                            log::warn!("{what}: {e:#} (retry {attempt})");
                            tokio::time::sleep(Duration::from_millis(400 * (attempt * attempt) as u64)).await;
                        }
                        Err(e) => {
                            // How many fresh URLs were tried tells a URL that keeps being
                            // refused (the player's URLs, the address) from a one-off.
                            let refreshed = slot.url.lock().await.1;
                            let refused = is_forbidden(&e);
                            let tail = if refused { format!(" after {refreshed} URL refresh(es)") } else { String::new() };
                            // One of the user's sources whose server wasn't reached is left out
                            // altogether for a while (`Shared::unreached`), said before the
                            // failure is.
                            if own && unreached(&e) {
                                shared.unreached.store(true, std::sync::atomic::Ordering::Release);
                            }
                            // Only a source whose every fresh URL was refused too goes on record:
                            // a refresh that failed or came back different says nothing of it.
                            shared.fail(format!("{what}: {e:#}{tail}"), refused, own || (refused && refreshed >= MAX_REFRESHES));
                            return;
                        }
                    }
                }
            }
        });
    }
    let stopped = shared.stopped();
    tokio::pin!(stopped);
    loop {
        tokio::select! {
            _ = &mut stopped => {
                // Waiting for the workers to finish by themselves can keep a skipped
                // song alive indefinitely (a server trickling data, a URL refresh).
                // Drain them before reporting completion, releasing their buffers too.
                set.shutdown().await;
                break;
            }
            next = set.join_next() => {
                if next.is_none() {
                    break;
                }
            }
        }
    }
    shared.done.send_replace(true);
}

fn is_forbidden(e: &anyhow::Error) -> bool {
    e.is::<SimulatedRefusal>()
        || e.is::<RanOut>()
        || e.downcast_ref::<reqwest::Error>()
            .and_then(reqwest::Error::status)
            .is_some_and(|s| s == reqwest::StatusCode::FORBIDDEN)
}

/// `YTM_STREAM_REFUSE`'s answer: what googlevideo says to a range it won't serve.
#[derive(Debug)]
struct SimulatedRefusal;

impl std::fmt::Display for SimulatedRefusal {
    fn fmt(&self, f: &mut std::fmt::Formatter) -> std::fmt::Result {
        f.write_str("HTTP status client error (403 Forbidden) (simulated)")
    }
}

impl std::error::Error for SimulatedRefusal {}

/// Dev hook: YTM_STREAM_FAIL=<block> makes the first download fail from that block on,
/// as if the connection died mid-song; later downloads work.
static FAIL_FROM: std::sync::atomic::AtomicUsize = std::sync::atomic::AtomicUsize::new(usize::MAX);

/// Dev hook: YTM_STREAM_REFUSE=<block> answers every file stream's ranges from that
/// block on with HTTP 403, fresh URLs too, as YouTube does past 1 MiB (in block 4) where
/// it wants a PO token for the visionOS player's URLs. HLS segments get through.
static REFUSE_FROM: std::sync::atomic::AtomicUsize = std::sync::atomic::AtomicUsize::new(usize::MAX);

pub fn init_dev_hooks() {
    if let Some(b) = std::env::var("YTM_STREAM_FAIL").ok().and_then(|v| v.parse().ok()) {
        FAIL_FROM.store(b, std::sync::atomic::Ordering::Relaxed);
    }
    if let Some(b) = std::env::var("YTM_STREAM_REFUSE").ok().and_then(|v| v.parse().ok()) {
        REFUSE_FROM.store(b, std::sync::atomic::Ordering::Relaxed);
    }
}

/// The bytes `a`-`b` a request asks for, and how.
#[derive(Clone, Copy)]
enum Range {
    /// googlevideo's `&range=a-b`, already in the URL.
    Param(u64, u64),
    /// An HTTP `Range` header, which the server must honor (206).
    Header(u64, u64),
    /// A whole segment, its length unknown.
    Whole,
}

/// A range comes back with exactly its length; a segment's isn't known.
async fn fetch(http: &reqwest::Client, url: &str, ua: &str, range: Range) -> anyhow::Result<Bytes> {
    let stalled = || anyhow::Error::new(Stalled(STALL));
    let mut req = http.get(url).header("User-Agent", ua);
    if let Range::Header(a, b) = range {
        req = req.header("Range", format!("bytes={a}-{b}"));
    }
    // Errors leave the URL out: it carries the client's IP address and signatures (logs).
    let mut resp = tokio::time::timeout(STALL, req.send())
        .await
        .map_err(|_| stalled())?
        .and_then(reqwest::Response::error_for_status)
        .map_err(reqwest::Error::without_url)?;
    if matches!(range, Range::Header(..)) {
        anyhow::ensure!(resp.status() == reqwest::StatusCode::PARTIAL_CONTENT, "the server sent the whole file, not a range");
    }
    let expect = match range {
        Range::Param(a, b) | Range::Header(a, b) => Some(b - a + 1),
        Range::Whole => None,
    };
    let mut buf = bytes::BytesMut::with_capacity(expect.or(resp.content_length()).unwrap_or(0) as usize);
    while let Some(chunk) = tokio::time::timeout(STALL, resp.chunk()).await.map_err(|_| stalled())?.map_err(reqwest::Error::without_url)? {
        buf.extend_from_slice(&chunk);
    }
    if let Some(expect) = expect {
        anyhow::ensure!(buf.len() as u64 == expect, "short read: {} of {expect} bytes", buf.len());
    }
    Ok(buf.freeze())
}

/// A source's address that doesn't answer for its file any more (it ran out, mostly):
/// a fresh one is asked for, as after YouTube's 403.
#[derive(Debug)]
struct RanOut(reqwest::StatusCode);

impl std::fmt::Display for RanOut {
    fn fmt(&self, f: &mut std::fmt::Formatter) -> std::fmt::Result {
        write!(f, "HTTP {}", self.0.as_u16())
    }
}

impl std::error::Error for RanOut {}

pub fn ran_out(status: reqwest::StatusCode) -> bool {
    matches!(status.as_u16(), 401 | 403 | 404 | 410)
}

/// Whether a source's file failed at the connection (its server wasn't reached, sent
/// nothing, or was cut off), as against by what the server answered for this file.
pub fn unreached(e: &anyhow::Error) -> bool {
    e.is::<Stalled>() || e.is::<Unreached>() || e.is::<ComeBack>() || source_unreachable(e) || e.downcast_ref::<reqwest::Error>().is_some_and(|e| e.status().is_none())
}

async fn fetch_source(url: &str, local: bool, a: u64, b: u64, total: u64) -> anyhow::Result<Bytes> {
    let stalled = || anyhow::Error::new(Stalled(SOURCE_STALL));
    let mut headers = reqwest::header::HeaderMap::new();
    headers.insert(reqwest::header::RANGE, format!("bytes={a}-{b}").parse()?);
    let mut resp = tokio::time::timeout(SOURCE_STALL, source_get(url, local, headers)).await.map_err(|_| stalled())??;
    let status = resp.status();
    if ran_out(status) {
        return Err(RanOut(status).into());
    }
    anyhow::ensure!(status == reqwest::StatusCode::PARTIAL_CONTENT, "the source answered HTTP {} for a range", status.as_u16());
    anyhow::ensure!(content_range(resp.headers()) == Some((a, b, total)), "the source sent another range than the one asked for");
    let expect = (b - a + 1) as usize;
    anyhow::ensure!(resp.content_length().is_none_or(|n| n <= expect as u64), "the source sent more than the range asked for");
    let mut buf = bytes::BytesMut::with_capacity(expect);
    while let Some(chunk) = tokio::time::timeout(SOURCE_STALL, resp.chunk()).await.map_err(|_| stalled())?.map_err(reqwest::Error::without_url)? {
        anyhow::ensure!(buf.len() + chunk.len() <= expect, "the source sent more than the range asked for");
        buf.extend_from_slice(&chunk);
    }
    anyhow::ensure!(buf.len() == expect, "short read: {} of {expect} bytes", buf.len());
    Ok(buf.freeze())
}

/// Why a file of one of the user's sources couldn't be had just now, though it may be
/// another time: as against a file that's no use whenever it's asked for (it isn't
/// audio, isn't the song, isn't served in ranges).
#[derive(Debug)]
pub struct NotNow(pub String);

impl std::fmt::Display for NotNow {
    fn fmt(&self, f: &mut std::fmt::Formatter) -> std::fmt::Result {
        f.write_str(&self.0)
    }
}

impl std::error::Error for NotNow {}

/// `NotNow`, because the file's server wasn't reached or went quiet (it didn't open in
/// time, its download stalled): then it's the source that's left out for a while, and
/// not only this song.
#[derive(Debug)]
pub struct Unreached(pub String);

impl std::fmt::Display for Unreached {
    fn fmt(&self, f: &mut std::fmt::Formatter) -> std::fmt::Result {
        f.write_str(&self.0)
    }
}

impl std::error::Error for Unreached {}

/// `Unreached`, by a server that said so itself (HTTP 429, or an error of its own), and
/// perhaps for how long it wants to be left alone.
#[derive(Debug)]
pub struct ComeBack {
    pub status: u16,
    pub after: Option<Duration>,
}

impl std::fmt::Display for ComeBack {
    fn fmt(&self, f: &mut std::fmt::Formatter) -> std::fmt::Result {
        write!(f, "the source's file wasn't served (HTTP {})", self.status)
    }
}

impl std::error::Error for ComeBack {}

/// How long the server a source's file is on asked to be left alone, if `e` is it
/// saying so (`ComeBack`).
pub fn retry_after(e: &anyhow::Error) -> Option<Duration> {
    e.downcast_ref::<ComeBack>()?.after
}

/// What a `Retry-After` header asks for at the time `now`: a number of seconds, or a
/// date (as HTTP writes one: "Wed, 21 Oct 2015 07:28:00 GMT") to wait until. `None`
/// for anything else.
pub fn retry_after_of(value: &str, now: std::time::SystemTime) -> Option<Duration> {
    let value = value.trim();
    if let Ok(secs) = value.parse::<u64>() {
        return Some(Duration::from_secs(secs));
    }
    let mut parts = value.split_once(", ")?.1.split(' ');
    let (day, month, year, time) = (parts.next()?.parse::<i64>().ok()?, parts.next()?, parts.next()?.parse::<i64>().ok()?, parts.next()?);
    let month = ["Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec"].iter().position(|m| *m == month)? as i64 + 1;
    let mut clock = time.split(':').map(|n| n.parse::<i64>().ok());
    let (h, m, s) = (clock.next()??, clock.next()??, clock.next()??);
    // Days since 1970, counting years from March so a leap day is a year's last.
    let (y, m3) = if month <= 2 { (year - 1, month + 9) } else { (year, month - 3) };
    let days = y.div_euclid(400) * 146_097 + (y.rem_euclid(400) * 365 + y.rem_euclid(400) / 4 - y.rem_euclid(400) / 100) + (153 * m3 + 2) / 5 + day - 1 - 719_468;
    let at = u64::try_from(days * 86_400 + h * 3_600 + m * 60 + s).ok()?;
    let now = now.duration_since(std::time::UNIX_EPOCH).ok()?.as_secs();
    Some(Duration::from_secs(at.saturating_sub(now)))
}

/// A file one of the user's sources pointed at, before any of it is played: where it
/// ends up after its redirects (so they aren't followed again for every range), its size
/// and its first bytes. Asked with a small range, which also shows the server serves
/// ranges: one that doesn't is no use here (the song plays from YouTube), since a file
/// read from its start alone can't be seeked in or kept in memory in part. The size is
/// the server's word, and the buffer is laid out by it: none, zero, one that isn't a
/// number that fits, or more than `SOURCE_MAX` is refused.
pub async fn probe_source(url: &str, local: bool) -> anyhow::Result<(String, u64, Bytes)> {
    let mut headers = reqwest::header::HeaderMap::new();
    headers.insert(reqwest::header::RANGE, format!("bytes=0-{}", SOURCE_HEAD - 1).parse()?);
    let mut resp = source_get(url, local, headers).await?;
    let status = resp.status();
    // An error (its server's, an address that ran out) isn't the file's own doing.
    if !status.is_success() {
        return Err(NotNow(format!("the source's file wasn't served (HTTP {})", status.as_u16())).into());
    }
    anyhow::ensure!(status == reqwest::StatusCode::PARTIAL_CONTENT, "the source's file isn't served in ranges (HTTP {})", status.as_u16());
    let (from, to, total) = content_range(resp.headers()).ok_or_else(|| anyhow::anyhow!("the source didn't give the file's size"))?;
    anyhow::ensure!(total >= SOURCE_HEAD as u64, "the source's file is too short to be audio");
    anyhow::ensure!(total <= SOURCE_MAX, "the source's file is too large ({} MB)", total / (1024 * 1024));
    anyhow::ensure!((from, to) == (0, SOURCE_HEAD as u64 - 1), "the source sent another range than the one asked for");
    anyhow::ensure!(resp.content_length().is_none_or(|n| n <= SOURCE_HEAD as u64), "the source sent more than the range asked for");
    let at = resp.url().to_string();
    let mut head = bytes::BytesMut::with_capacity(SOURCE_HEAD);
    while let Some(chunk) = resp.chunk().await.map_err(reqwest::Error::without_url)? {
        anyhow::ensure!(head.len() + chunk.len() <= SOURCE_HEAD, "the source sent more than the range asked for");
        head.extend_from_slice(&chunk);
    }
    anyhow::ensure!(head.len() == SOURCE_HEAD, "the source's file is too short to be audio");
    Ok((at, total, head.freeze()))
}

/// What a `Content-Range` header says was sent: `bytes a-b/total`, as three numbers.
/// `None` for anything else, a total that isn't known ("*") too, or a range that
/// doesn't lie within the file.
pub fn content_range(headers: &reqwest::header::HeaderMap) -> Option<(u64, u64, u64)> {
    parse_content_range(headers.get(reqwest::header::CONTENT_RANGE)?.to_str().ok()?)
}

fn parse_content_range(value: &str) -> Option<(u64, u64, u64)> {
    // The unit's name is any case (RFC 9110).
    let value = value.trim();
    value.get(..6).filter(|unit| unit.eq_ignore_ascii_case("bytes "))?;
    let (range, total) = value[6..].split_once('/')?;
    let (a, b) = range.split_once('-')?;
    let number = |n: &str| n.trim().parse::<u64>().ok();
    let (a, b, total) = (number(a)?, number(b)?, number(total)?);
    (a <= b && b < total).then_some((a, b, total))
}

/// Whether a file starting with `head` is Opus as this app plays it: in WebM (where what
/// it holds isn't told this early: one that isn't Opus doesn't open), or in an Ogg whose
/// first packet says so. An Ogg holding something else (FLAC) is for the decoder to tell.
pub fn opus_container(head: &[u8]) -> bool {
    if head.starts_with(b"OggS") {
        return head.get(26).and_then(|&n| head.get(27 + n as usize..)).is_some_and(|packet| packet.starts_with(b"OpusHead"));
    }
    head.starts_with(&[0x1a, 0x45, 0xdf, 0xa3])
}

/// Where a podcast feed's file ends up after its redirects (trackers, mostly), and its
/// size: asked with a one-byte range, which also shows the server serves ranges.
pub async fn probe_feed(http: &reqwest::Client, url: &str, ua: &str) -> anyhow::Result<(String, u64)> {
    let resp = tokio::time::timeout(STALL, http.get(url).header("User-Agent", ua).header("Range", "bytes=0-0").send())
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

pub struct StreamReader {
    pub shared: Arc<Shared>,
    pos: u64,
    id: u64,
    /// The block this reader last read.
    block: usize,
    /// Only looking the file over (`looking`).
    looking: bool,
}

impl StreamReader {
    pub fn new(shared: Arc<Shared>) -> Self {
        Self::open(shared, false)
    }

    /// A reader that looks a file over before anything plays it (`look`): it reads
    /// whatever it needs, and once it's done the download neither stops nor, for a
    /// prefetch, goes on past the start it was fetching.
    pub fn looking(shared: Arc<Shared>) -> Self {
        Self::open(shared, true)
    }

    fn open(shared: Arc<Shared>, looking: bool) -> Self {
        static NEXT: std::sync::atomic::AtomicU64 = std::sync::atomic::AtomicU64::new(0);
        let id = NEXT.fetch_add(1, std::sync::atomic::Ordering::Relaxed);
        {
            let mut inner = shared.inner.lock().unwrap();
            inner.readers += 1;
            inner.limit = inner.blocks.len();
            inner.played |= !looking;
            inner.wants.push((id, 0));
        }
        shared.changed.notify_waiters();
        Self { shared, pos: 0, id, block: 0, looking }
    }
}

impl Drop for StreamReader {
    fn drop(&mut self) {
        let mut inner = self.shared.inner.lock().unwrap();
        inner.readers -= 1;
        inner.wants.retain(|&(id, _)| id != self.id);
        if inner.readers == 0 {
            if !self.looking {
                // Stops the workers once their current request finishes.
                inner.cancelled = true;
            } else if !inner.played {
                inner.limit = inner.head;
            }
        }
        self.shared.changed.notify_waiters();
    }
}

impl StreamReader {
    /// Block `idx`, once it's here; an error if the download failed or stopped first.
    pub fn block_at(&mut self, idx: usize) -> io::Result<Bytes> {
        let mut inner = self.shared.inner.lock().unwrap();
        inner.want = idx;
        if idx != self.block {
            self.block = idx;
            if let Some(w) = inner.wants.iter_mut().find(|(id, _)| *id == self.id) {
                w.1 = idx;
            }
            if inner.windowed {
                self.shared.changed.notify_waiters();
            }
        }
        loop {
            if let Some(b) = &inner.blocks[idx] {
                return Ok(b.clone());
            }
            if let Some(e) = &inner.error {
                return Err(io::Error::other(e.clone()));
            }
            if inner.cancelled {
                return Err(io::Error::other("download cancelled"));
            }
            inner = self.shared.ready.wait(inner).unwrap();
        }
    }
}

impl Read for StreamReader {
    fn read(&mut self, out: &mut [u8]) -> io::Result<usize> {
        if out.is_empty() || self.pos >= self.shared.total {
            return Ok(0);
        }
        let idx = block_of(self.pos);
        let block = self.block_at(idx)?;
        let off = (self.pos - block_start(idx)) as usize;
        let n = out.len().min(block.len() - off);
        out[..n].copy_from_slice(&block[off..off + n]);
        self.pos += n as u64;
        Ok(n)
    }
}

impl Seek for StreamReader {
    fn seek(&mut self, to: SeekFrom) -> io::Result<u64> {
        let total = self.shared.total as i64;
        let new = match to {
            SeekFrom::Start(p) => p as i64,
            SeekFrom::End(off) => total + off,
            SeekFrom::Current(off) => self.pos as i64 + off,
        };
        if new < 0 {
            return Err(io::Error::new(io::ErrorKind::InvalidInput, "seek before start"));
        }
        self.pos = new as u64;
        Ok(self.pos)
    }
}

