#[macro_use]
pub mod i18n;
pub mod client;
pub mod fs_cache;
pub mod hls;
pub mod innertube;
pub mod jsc;
pub mod locale;
pub mod lyrics;
pub mod lyrics_cache;
pub mod model;
pub mod proxy;
pub mod quality;
pub mod stream;
pub mod vault;
pub mod webmusic;
pub mod ytm;
pub mod ytmapi;

/// Milliseconds since 1970, by the system clock (0 should it be set before then).
pub fn unix_ms() -> u64 {
    std::time::SystemTime::now()
        .duration_since(std::time::UNIX_EPOCH)
        .map_or(0, |d| d.as_millis() as u64)
}

/// Seconds since 1970, by the system clock.
pub fn unix_secs() -> u64 {
    unix_ms() / 1000
}
