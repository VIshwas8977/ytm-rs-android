pub use ytm_core::stream::*;

use std::io::{self, Read, Seek, SeekFrom};
use std::path::Path;
use std::sync::Arc;
use std::time::Duration;

use bytes::Bytes;

pub async fn probe_source(url: &str, local: bool) -> anyhow::Result<(String, u64, Bytes)> {
    let mut headers = reqwest::header::HeaderMap::new();
    headers.insert(reqwest::header::RANGE, format!("bytes=0-{}", SOURCE_HEAD - 1).parse()?);
    let mut resp = crate::sources::get(url, local, headers).await?;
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
/// Open a decoder over `shared`. Non-seekable AAC decoders start after the first
/// fragment; seekable ones index every fragment first (i.e. effectively wait for the
/// download). Opus ones are always seekable: WebM's index is at the start.
pub fn decoder(shared: Arc<Shared>, seekable: bool) -> anyhow::Result<TrackDecoder> {
    decoder_over(StreamReader::new(shared), seekable)
}

/// What a file is, by its first bytes: for a file of one of the user's sources, which
/// could be any of these whatever the source called it.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
enum Container {
    Flac,
    Wav,
    Mp3,
    Mp4,
}

fn container(head: &[u8]) -> Option<Container> {
    if head.starts_with(b"fLaC") {
        Some(Container::Flac)
    } else if head.starts_with(b"RIFF") && head.get(8..12) == Some(b"WAVE") {
        Some(Container::Wav)
    } else if head.get(4..8) == Some(b"ftyp") {
        Some(Container::Mp4)
    } else {
        crate::mp3::is_mp3(head).then_some(Container::Mp3)
    }
}

/// Whether an MP4 that starts with `head` keeps its index (`moov`) after its audio
/// (`mdat`), where only a reader that can go back gets to it before the audio.
fn index_follows_audio(head: &[u8]) -> bool {
    let mut at = 0usize;
    while let Some(b) = head.get(at..at + 8) {
        match &b[4..] {
            b"moov" => return false,
            b"mdat" => return true,
            _ => {}
        }
        // (A box of size 0 or 1 runs to the end of the file, or is larger than this reads.)
        match u32::from_be_bytes([b[0], b[1], b[2], b[3]]) as usize {
            size if size >= 8 => at = at.saturating_add(size),
            _ => return false,
        }
    }
    false
}

fn decoder_over(mut reader: StreamReader, seekable: bool) -> anyhow::Result<TrackDecoder> {
    let shared = reader.shared.clone();
    if let Some(starts) = shared.segments.clone() {
        let duration_ms = shared.duration_ms;
        return Ok(TrackDecoder::Hls(Box::new(crate::hls::HlsSource::new(reader, starts, duration_ms)?)));
    }
    let size = shared.total;
    if shared.opus {
        let duration_ms = shared.length_ms();
        return Ok(TrackDecoder::Opus(Box::new(crate::opus::OpusSource::new(reader, size, duration_ms)?)));
    }
    let (feed, own) = (shared.feed, shared.own);
    // A feed's file is probed for what it is: MP3, or AAC in an MP4 whose index may
    // follow the audio (only a seekable reader gets to it). Without a VBR header, an
    // MP3's length is guessed from its first frames, and gapless trimming would cut
    // whatever runs past the guess.
    // Symphonia's ISO-MP4 demuxer ignores the `elst` edit list, leaving ~36 ms of leading
    // AAC priming silence and ~5-20 ms of trailing padding on YouTube's fragmented MP4s
    // (itag 140/141, including uploads and downloads). Read `elst` from `moov` so `Mp4Trim`
    // trims both ends to exact sample boundaries.
    let head = if feed { None } else { reader.block_at(0).ok() };
    // A feed's file was called by what its address ends in, before any of it was read:
    // its start says what it is (an MP4 there holds AAC).
    if feed && let Some(kind) = reader.block_at(0).ok().as_deref().and_then(container) {
        use crate::quality::Codec;
        shared.saw(match kind {
            Container::Mp3 => Codec::Mp3,
            Container::Mp4 => Codec::Aac,
            Container::Flac => Codec::Flac,
            Container::Wav => Codec::Wav,
        });
    }
    // A song downloaded as .mp3: its Info tag gives the length and the gapless trim, so it
    // seeks exactly and keeps gapless on, unlike a feed's.
    let mp3 = head.as_deref().is_some_and(crate::mp3::is_mp3);
    // A source's file: FLAC or WAV (which seek to the sample: FLAC by its seek table, or
    // without one by halving the file, which needs a reader that can go back), or an MP4
    // whose index may follow the audio. Gapless stays on; every sample comes as it is,
    // however many bits it has.
    // One of those saved to disk is FLAC or WAV still; nothing of YouTube's ever is.
    let kind = head.as_deref().and_then(container).filter(|kind| own || matches!(kind, Container::Flac | Container::Wav));
    // A source's file saved as it came may be FLAC in an Ogg, or an MP4 that keeps its
    // index after the audio: like FLAC and WAV, read by a reader that can go back, which
    // a file that's all here always allows.
    let ogg = head.as_deref().is_some_and(|b| b.starts_with(b"OggS"));
    let index_last = head.as_deref().is_some_and(index_follows_audio);
    let whole = shared.is_complete() && (kind.is_some() || ogg || index_last);
    let elst = head.filter(|_| !mp3).and_then(|b| parse_mp4_elst(&b));
    let builder = rodio::Decoder::builder().with_data(reader).with_byte_len(size).with_seekable(seekable || feed || own || whole);
    let builder = match (feed, mp3, kind) {
        (true, ..) => builder.with_coarse_seek(true).with_gapless(false),
        (false, true, _) => builder.with_mime_type("audio/mpeg").with_hint("mp3"),
        (false, false, Some(Container::Flac)) => builder.with_mime_type("audio/flac").with_hint("flac"),
        (false, false, Some(Container::Wav)) => builder.with_mime_type("audio/wav").with_hint("wav"),
        // One that's none of these is for the decoder to tell, or to refuse.
        (false, false, None) if own || ogg => builder,
        (false, false, _) => builder.with_mime_type("audio/mp4").with_hint("m4a"),
    };
    let dec = builder.build()?;
    Ok(TrackDecoder::Aac(Mp4Trim::new(dec, elst)))
}

/// What a file says of itself (`look`).
#[derive(Clone, Copy, Debug, PartialEq)]
pub struct Looked {
    pub codec: crate::quality::Codec,
    /// Bits a sample, for the codecs that keep every one of them (FLAC, ALAC, WAV) as a
    /// whole number: a WAV of floating-point samples has none to speak of.
    pub bit_depth: Option<u32>,
    /// What it decodes at.
    pub sample_rate: u32,
    pub duration: Option<Duration>,
}

/// `StreamReader`, as Symphonia reads a file it may seek in.
struct Seekable(StreamReader, u64);

impl Read for Seekable {
    fn read(&mut self, out: &mut [u8]) -> io::Result<usize> {
        self.0.read(out)
    }
}

impl Seek for Seekable {
    fn seek(&mut self, to: SeekFrom) -> io::Result<u64> {
        self.0.seek(to)
    }
}

impl symphonia::core::io::MediaSource for Seekable {
    fn is_seekable(&self) -> bool {
        true
    }
    fn byte_len(&self) -> Option<u64> {
        Some(self.1)
    }
}

/// Looks over a file one of the user's sources pointed at, before it's taken for the
/// song: that it's audio, read by what's in it and not by what the source called it;
/// what it says of itself; and that it decodes, opened just as playback opens it. Waits
/// on the download for as much of the file as that takes (its start; an MP4's index,
/// wherever it is), and leaves the download as it was (`StreamReader::looking`).
pub fn look(shared: &Arc<Shared>) -> anyhow::Result<Looked> {
    use symphonia::core::codecs::CODEC_TYPE_NULL;
    let mut reader = StreamReader::looking(shared.clone());
    let head = reader.block_at(0)?;
    not_rf64(&head)?;
    let wav = container(&head) == Some(Container::Wav);
    let mss = symphonia::core::io::MediaSourceStream::new(Box::new(Seekable(reader, shared.total)), Default::default());
    let probed = symphonia::default::get_probe().format(&Default::default(), mss, &Default::default(), &Default::default())?;
    let track = probed.format.tracks().iter().find(|t| t.codec_params.codec != CODEC_TYPE_NULL).ok_or_else(|| anyhow::anyhow!("no audio in it"))?;
    let (codec, bit_depth, duration) = told(&track.codec_params, wav);
    let mut d = decoder_over(StreamReader::looking(shared.clone()), true)?;
    let sample_rate = rodio::Source::sample_rate(&d).get();
    anyhow::ensure!(d.by_ref().take(4096).count() > 0, "nothing in it decodes");
    Ok(Looked { codec, bit_depth, sample_rate, duration: duration.or_else(|| rodio::Source::total_duration(&d)) })
}

/// What a file's audio track says it is (`wav`: in a WAV file), how many bits a sample
/// has, and how long it runs.
fn told(p: &symphonia::core::codecs::CodecParameters, wav: bool) -> (crate::quality::Codec, Option<u32>, Option<Duration>) {
    use crate::quality::Codec;
    use symphonia::core::codecs::{CODEC_TYPE_AAC, CODEC_TYPE_ALAC, CODEC_TYPE_FLAC, CODEC_TYPE_MP3, CODEC_TYPE_OPUS, CODEC_TYPE_PCM_F32BE, CODEC_TYPE_PCM_F32LE, CODEC_TYPE_PCM_F64BE, CODEC_TYPE_PCM_F64LE};
    let codec = match p.codec {
        CODEC_TYPE_FLAC => Codec::Flac,
        CODEC_TYPE_ALAC => Codec::Alac,
        CODEC_TYPE_AAC => Codec::Aac,
        CODEC_TYPE_MP3 => Codec::Mp3,
        CODEC_TYPE_OPUS => Codec::Opus,
        _ if wav => Codec::Wav,
        _ => Codec::Unknown,
    };
    // What it holds is the codec its track names, wherever the track is: FLAC in an Ogg
    // is FLAC, ALAC in an MP4 isn't AAC, and what has no name here (Vorbis) gets none,
    // and doesn't open below.
    let float = matches!(p.codec, CODEC_TYPE_PCM_F32LE | CODEC_TYPE_PCM_F32BE | CODEC_TYPE_PCM_F64LE | CODEC_TYPE_PCM_F64BE);
    let bit_depth = match codec {
        Codec::Wav if float => None,
        Codec::Flac | Codec::Wav => p.bits_per_sample,
        // Its settings as the file carries them (the "magic cookie"): the bit depth is
        // their sixth byte. Some files put 24 bytes of two box headers before them.
        Codec::Alac => p.extra_data.as_deref().and_then(|c| c.get(c.len().checked_sub(24)? + 5)).map(|&b| b as u32),
        _ => None,
    }
    .filter(|&b| b > 0);
    let duration = p.n_frames.zip(p.time_base).map(|(frames, base)| Duration::from(base.calc_time(frames))).filter(|d| !d.is_zero());
    (codec, bit_depth, duration)
}

/// A file, read as if it ended at `end`.
pub struct Upto {
    file: std::fs::File,
    at: u64,
    end: u64,
}

impl Read for Upto {
    fn read(&mut self, buf: &mut [u8]) -> io::Result<usize> {
        let most = usize::try_from(self.end.saturating_sub(self.at)).unwrap_or(usize::MAX).min(buf.len());
        let n = self.file.read(&mut buf[..most])?;
        self.at += n as u64;
        Ok(n)
    }
}

impl Seek for Upto {
    fn seek(&mut self, to: SeekFrom) -> io::Result<u64> {
        let to = match to {
            SeekFrom::Start(n) => Some(n),
            SeekFrom::End(n) => self.end.checked_add_signed(n),
            SeekFrom::Current(n) => self.at.checked_add_signed(n),
        };
        let to = to.ok_or_else(|| io::Error::new(io::ErrorKind::InvalidInput, "a seek to before the file"))?;
        self.at = self.file.seek(SeekFrom::Start(to))?;
        Ok(self.at)
    }
}

impl symphonia::core::io::MediaSource for Upto {
    fn is_seekable(&self) -> bool {
        true
    }

    fn byte_len(&self) -> Option<u64> {
        Some(self.end)
    }
}

/// How many of a file's last packets `look_file` decodes.
const LAST_DECODED: usize = 8;

/// A WAV too large for one (RF64, BW64) isn't played or kept: refused by how it starts,
/// before a decoder that doesn't know it says so once for every part it tries.
fn not_rf64(head: &[u8]) -> anyhow::Result<()> {
    anyhow::ensure!(!head.starts_with(b"RF64") && !head.starts_with(b"BW64"), "a WAV of the kind made for files over 4 GB, which isn't played here");
    Ok(())
}

/// What follows the ID3v2 tag `head` starts with, if it does and that's in `head`: a
/// FLAC file may come with one in front.
fn past_id3(head: &[u8]) -> &[u8] {
    let size = |b: &[u8]| b[6..10].iter().fold(0usize, |n, b| n << 7 | usize::from(b & 0x7f)) + if b[5] & 0x10 != 0 { 20 } else { 10 };
    match head.get(..10) {
        Some(b) if b.starts_with(b"ID3") => head.get(size(b)..).unwrap_or(head),
        _ => head,
    }
}

/// A decoder over a file on disk, as `decoder` is one over a song in memory: the same
/// samples, read as they're asked for, so a long file takes no more memory than a
/// short one. Not for Opus, which the app's own decoder plays from memory.
pub fn file_decoder(path: &Path) -> anyhow::Result<Mp4Trim<rodio::Decoder<io::BufReader<Upto>>>> {
    let mut file = std::fs::File::open(path)?;
    // (As far as its audio goes, as `look_file` reads it.)
    let (_, end) = crate::downloads::audio_span(&mut file)?;
    let mut head = Vec::new();
    file.seek(SeekFrom::Start(0))?;
    (&mut file).take(BLOCK).read_to_end(&mut head)?;
    file.seek(SeekFrom::Start(0))?;
    not_rf64(&head)?;
    let builder = rodio::Decoder::builder().with_data(io::BufReader::new(Upto { file, at: 0, end })).with_byte_len(end).with_seekable(true);
    let ogg = head.starts_with(b"OggS");
    let (builder, elst) = match container(past_id3(&head)) {
        Some(Container::Flac) => (builder.with_mime_type("audio/flac").with_hint("flac"), None),
        Some(Container::Wav) => (builder.with_mime_type("audio/wav").with_hint("wav"), None),
        Some(Container::Mp3) => (builder.with_mime_type("audio/mpeg").with_hint("mp3"), None),
        None if ogg => (builder, None),
        _ => (builder.with_mime_type("audio/mp4").with_hint("m4a"), parse_mp4_elst(&head)),
    };
    Ok(Mp4Trim::new(builder.build()?, elst))
}

/// `look`, for a file of one of the user's sources fetched whole to disk, before it's
/// saved for good: what it is by what's in it, that it starts to decode, and that it
/// runs to its end, every packet read through (not decoded: that would take as long as
/// converting it) and adding up to the length it gives. Read from the disk as it goes,
/// so a large file takes no more memory than a small one. (Opus, which a decoder of
/// the app's own plays, is a few megabytes, and is looked over as `look` does.)
pub fn look_file(path: &Path) -> anyhow::Result<Looked> {
    use symphonia::core::codecs::CODEC_TYPE_NULL;
    let mut head = Vec::new();
    std::fs::File::open(path)?.take(BLOCK).read_to_end(&mut head)?;
    if opus_container(&head) {
        // Read whole only up to `WHOLE_MOST`: a WebM or Ogg file of gigabytes isn't Opus
        // as a song comes, and would take that much memory, each download at once.
        anyhow::ensure!(std::fs::metadata(path)?.len() <= crate::downloads::WHOLE_MOST, "too large an Opus file");
        return look(&Shared::from_bytes(std::fs::read(path)?, 0, None));
    }
    not_rf64(&head)?;
    let wav = container(past_id3(&head)) == Some(Container::Wav);
    // Read as far as its audio goes: a tag of another kind stuck on after it (which
    // isn't kept when it's saved) would be taken for part of its last frame.
    let mut file = std::fs::File::open(path)?;
    let (_, end) = crate::downloads::audio_span(&mut file)?;
    file.seek(SeekFrom::Start(0))?;
    let mss = symphonia::core::io::MediaSourceStream::new(Box::new(Upto { file, at: 0, end }), Default::default());
    let mut probed = symphonia::default::get_probe().format(&Default::default(), mss, &Default::default(), &Default::default())?;
    let track = probed.format.tracks().iter().find(|t| t.codec_params.codec != CODEC_TYPE_NULL).ok_or_else(|| anyhow::anyhow!("no audio in it"))?;
    let (id, p) = (track.id, track.codec_params.clone());
    let (codec, bit_depth, duration) = told(&p, wav);
    anyhow::ensure!(codec != crate::quality::Codec::Unknown, "not a kind of audio that plays here");
    // Its last packets are kept, to be decoded: a file cut inside its last frame has
    // every packet but a whole one there.
    let (mut frames, mut longest, mut last) = (0u64, 0u64, std::collections::VecDeque::with_capacity(LAST_DECODED + 1));
    loop {
        match probed.format.next_packet() {
            Ok(packet) if packet.track_id() == id => {
                frames += packet.dur;
                longest = longest.max(packet.dur);
                last.push_back(packet);
                if last.len() > LAST_DECODED {
                    last.pop_front();
                }
            }
            Ok(_) => {}
            // How Symphonia says a file has ended.
            Err(symphonia::core::errors::Error::IoError(e)) if e.kind() == io::ErrorKind::UnexpectedEof => break,
            Err(e) => anyhow::bail!("it stops being audio partway: {e}"),
        }
    }
    let read = p.time_base.map(|base| Duration::from(base.calc_time(frames)));
    // A codec that keeps every sample says exactly how many there are; another's count
    // may be off by what its encoder pads, which is less than a packet.
    if let Some(said) = p.n_frames {
        let spare = if codec.lossless() { 0 } else { longest / 2 };
        anyhow::ensure!(frames + spare >= said, "it says it holds {said} samples and holds {frames}");
    }
    // The ones before the last are only there for it to lean on (as an MP3's frame
    // leans on the ones before): what they come to isn't the file's doing.
    let mut decoder = symphonia::default::get_codecs().make(&p, &Default::default())?;
    let ends = last.iter().map(|packet| decoder.decode(packet).map(|_| ())).last();
    match ends {
        Some(Ok(())) => {}
        Some(Err(e)) => anyhow::bail!("its end doesn't decode: {e}"),
        None => anyhow::bail!("no audio in it"),
    }
    let file = std::fs::File::open(path)?;
    let len = file.metadata()?.len();
    let mut d = rodio::Decoder::builder().with_data(std::io::BufReader::new(file)).with_byte_len(len).with_seekable(true).build()?;
    let sample_rate = rodio::Source::sample_rate(&d).get();
    anyhow::ensure!(d.by_ref().take(4096).count() > 0, "nothing in it decodes");
    Ok(Looked { codec, bit_depth, sample_rate, duration: duration.or(read).filter(|d| !d.is_zero()) })
}

/// The whole of a file one of the user's sources pointed at, written to `to` as it
/// comes (never held in memory), for a download: asked through `sources::get`, as every
/// request for a source's file is. An error, and no file, unless all of it came: as
/// many bytes as its server said. One whose server asks to be left alone for now (HTTP
/// 429) or fails is the source's doing, not the file's (`unreached`).
pub async fn fetch_source_file(url: &str, local: bool, to: &Path) -> anyhow::Result<u64> {
    let fetched = fetch_source_to(url, local, to).await;
    if fetched.is_err() {
        let _ = std::fs::remove_file(to);
    }
    fetched
}

async fn fetch_source_to(url: &str, local: bool, to: &Path) -> anyhow::Result<u64> {
    use std::io::Write;
    let stalled = || anyhow::Error::new(Stalled(SOURCE_STALL));
    let mut resp = tokio::time::timeout(SOURCE_STALL, crate::sources::get(url, local, reqwest::header::HeaderMap::new())).await.map_err(|_| stalled())??;
    let status = resp.status();
    if status.as_u16() == 429 || status.is_server_error() {
        let after = resp.headers().get(reqwest::header::RETRY_AFTER).and_then(|v| v.to_str().ok()).and_then(|v| retry_after_of(v, std::time::SystemTime::now()));
        return Err(ComeBack { status: status.as_u16(), after }.into());
    }
    if status != reqwest::StatusCode::OK {
        return Err(NotNow(format!("the source's file wasn't served (HTTP {})", status.as_u16())).into());
    }
    let said = resp.content_length();
    anyhow::ensure!(said.is_none_or(|n| n <= SOURCE_MAX), "the source's file is too large ({} MB)", said.unwrap_or_default() / (1024 * 1024));
    let mut file = std::io::BufWriter::new(std::fs::File::create(to)?);
    let mut got = 0u64;
    while let Some(chunk) = tokio::time::timeout(SOURCE_STALL, resp.chunk()).await.map_err(|_| stalled())?.map_err(reqwest::Error::without_url)? {
        got += chunk.len() as u64;
        anyhow::ensure!(got <= said.unwrap_or(SOURCE_MAX), "the source sent more than the file it said");
        file.write_all(&chunk)?;
    }
    if let Some(said) = said.filter(|&n| n != got) {
        return Err(NotNow(format!("the source's file was cut short: {got} of {said} bytes")).into());
    }
    anyhow::ensure!(got >= SOURCE_HEAD as u64, "the source's file is too short to be audio");
    file.into_inner().map_err(|e| e.into_error())?.sync_all()?;
    Ok(got)
}

/// Gapless trim points from an MP4 `moov` atom's `elst` edit list.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
struct Mp4Elst {
    movie_timescale: u32,
    media_timescale: u32,
    segment_duration: u64,
    media_time: u64,
}

/// Trims leading AAC priming samples and trailing padding from an MP4 decoder using its
/// `elst` edit list, keeping `try_seek` and `current_span_len` aligned to the trimmed timeline.
pub struct Mp4Trim<S> {
    inner: S,
    channels: usize,
    rate: u32,
    lead_samples: usize,
    total_samples: Option<usize>,
    skip: usize,
    remaining: Option<usize>,
}

impl<S: rodio::Source> Mp4Trim<S> {
    fn new(inner: S, elst: Option<Mp4Elst>) -> Self {
        let (channels, rate) = (inner.channels().get() as usize, inner.sample_rate().get());
        let scale = |v: u64, ts: u32| ((v as u128 * rate as u128 + ts as u128 / 2) / ts as u128) as usize;
        let (lead_samples, total_samples) = match elst {
            Some(e) if e.media_timescale > 0 && e.movie_timescale > 0 => {
                let lead = scale(e.media_time, e.media_timescale);
                // Ignore non-gapless edit lists that skip deep into a track.
                if lead <= rate as usize {
                    let total = (e.segment_duration > 0).then(|| scale(e.segment_duration, e.movie_timescale) * channels);
                    (lead * channels, total)
                } else {
                    (0, None)
                }
            }
            _ => (0, None),
        };
        Self { inner, channels, rate, lead_samples, total_samples, skip: lead_samples, remaining: total_samples }
    }

    fn samples_to_dur(&self, samples: usize) -> Duration {
        Duration::from_secs_f64(samples as f64 / (self.channels.max(1) as f64 * self.rate.max(1) as f64))
    }
}

impl<S: rodio::Source> Iterator for Mp4Trim<S> {
    type Item = rodio::Sample;

    fn next(&mut self) -> Option<rodio::Sample> {
        while self.skip > 0 {
            self.inner.next()?;
            self.skip -= 1;
        }
        if let Some(rem) = &mut self.remaining {
            if *rem == 0 {
                return None;
            }
            *rem -= 1;
        }
        self.inner.next()
    }
}

impl<S: rodio::Source> rodio::Source for Mp4Trim<S> {
    fn current_span_len(&self) -> Option<usize> {
        match (self.inner.current_span_len(), self.remaining) {
            (Some(a), Some(b)) => Some(a.min(b)),
            (a, b) => a.or(b),
        }
    }
    fn channels(&self) -> rodio::ChannelCount {
        self.inner.channels()
    }
    fn sample_rate(&self) -> rodio::SampleRate {
        self.inner.sample_rate()
    }
    fn total_duration(&self) -> Option<Duration> {
        self.total_samples.map(|s| self.samples_to_dur(s)).or_else(|| self.inner.total_duration())
    }
    fn try_seek(&mut self, pos: Duration) -> Result<(), rodio::source::SeekError> {
        if pos.is_zero() {
            self.inner.try_seek(Duration::ZERO)?;
            self.skip = self.lead_samples;
            self.remaining = self.total_samples;
            return Ok(());
        }
        self.inner.try_seek(pos + self.samples_to_dur(self.lead_samples))?;
        self.skip = 0;
        let at_samples = (pos.as_secs_f64() * self.rate as f64).round() as usize * self.channels;
        self.remaining = self.total_samples.map(|t| t.saturating_sub(at_samples));
        Ok(())
    }
}

/// Reads the timescale from an `mvhd` or `mdhd` fullbox body (version 0 or 1).
fn mp4_timescale(body: &[u8]) -> Option<u32> {
    match *body.first()? {
        0 => crate::video::be32(body, 12),
        1 => crate::video::be32(body, 20),
        _ => None,
    }
}

/// Parses a single-entry normal-rate `elst` fullbox body: `(segment_duration, media_time)`.
fn mp4_elst_entry(body: &[u8]) -> Option<(u64, u64)> {
    if crate::video::be32(body, 4)? != 1 {
        return None;
    }
    let (dur, mt, rate_off) = match *body.first()? {
        0 => (crate::video::be32(body, 8)? as u64, crate::video::be32(body, 12)? as i32 as i64, 16),
        1 => (crate::video::be64(body, 8)?, crate::video::be64(body, 16)? as i64, 24),
        _ => return None,
    };
    (crate::video::be32(body, rate_off)? == 0x0001_0000 && mt >= 0).then_some((dur, mt as u64))
}

/// The boxes of `b`, the last one as much of it as there is: a box cut off by the end of
/// block 0 still has its first children.
fn mp4_children_clipped(mut b: &[u8]) -> impl Iterator<Item = (&[u8], &[u8])> {
    std::iter::from_fn(move || {
        let size = crate::video::be32(b, 0)? as usize;
        let kind = b.get(4..8)?;
        if size < 8 {
            return None;
        }
        let body = &b[8..size.min(b.len())];
        b = b.get(size..).unwrap_or_default();
        Some((kind, body))
    })
}

/// Extracts `elst` from block 0's MP4 header, tolerating `moov` cut off after `trak`
/// (e.g. when embedded cover art in `udta` runs past the first 64 KB), or in `trak`,
/// after its `edts` and `mdhd` (a plain file's sample table runs past it for a long song).
fn parse_mp4_elst(mut head: &[u8]) -> Option<Mp4Elst> {
    let moov = loop {
        let raw = crate::video::be32(head, 0)? as u64;
        let kind = head.get(4..8)?;
        let (hdr, size) = match raw {
            0 => (8, head.len() as u64),
            1 => (16, crate::video::be64(head, 8)?),
            n => (8, n),
        };
        if size < hdr as u64 {
            return None;
        }
        if kind == b"moov" {
            let end = usize::try_from(size).unwrap_or(head.len()).min(head.len());
            break &head[hdr..end];
        }
        head = head.get(usize::try_from(size).ok()?..)?;
    };
    let movie_timescale = mp4_timescale(crate::video::find(moov, &["mvhd"])?)?;
    fn child<'a>(b: &'a [u8], kind: &[u8]) -> Option<&'a [u8]> {
        mp4_children_clipped(b).find(|(k, _)| *k == kind).map(|(_, body)| body)
    }
    mp4_children_clipped(moov).filter(|(k, _)| *k == b"trak").find_map(|(_, trak)| {
        let (segment_duration, media_time) = mp4_elst_entry(crate::video::find(trak, &["edts", "elst"])?)?;
        let media_timescale = mp4_timescale(child(child(trak, b"mdia")?, b"mdhd")?)?;
        Some(Mp4Elst { movie_timescale, media_timescale, segment_duration, media_time })
    })
}

/// A song's decoder: rodio's own (AAC, a downloaded .mp3, a podcast feed's MP3, or a file
/// of one of the user's sources: FLAC, ALAC, WAV) or Opus.
pub enum TrackDecoder {
    Aac(Mp4Trim<rodio::Decoder<StreamReader>>),
    /// Boxed: its decoder state is about 11 KB.
    Opus(Box<crate::opus::OpusSource>),
    /// AAC from HLS segments.
    Hls(Box<crate::hls::HlsSource>),
}

impl Iterator for TrackDecoder {
    type Item = rodio::Sample;

    fn next(&mut self) -> Option<rodio::Sample> {
        match self {
            Self::Aac(d) => d.next(),
            Self::Opus(d) => d.next(),
            Self::Hls(d) => d.next(),
        }
    }
}

impl rodio::Source for TrackDecoder {
    fn current_span_len(&self) -> Option<usize> {
        match self {
            Self::Aac(d) => d.current_span_len(),
            Self::Opus(d) => d.current_span_len(),
            Self::Hls(d) => d.current_span_len(),
        }
    }
    fn channels(&self) -> rodio::ChannelCount {
        match self {
            Self::Aac(d) => d.channels(),
            Self::Opus(d) => d.channels(),
            Self::Hls(d) => d.channels(),
        }
    }
    fn sample_rate(&self) -> rodio::SampleRate {
        match self {
            Self::Aac(d) => d.sample_rate(),
            Self::Opus(d) => d.sample_rate(),
            Self::Hls(d) => d.sample_rate(),
        }
    }
    fn total_duration(&self) -> Option<Duration> {
        match self {
            Self::Aac(d) => d.total_duration(),
            Self::Opus(d) => d.total_duration(),
            Self::Hls(d) => d.total_duration(),
        }
    }
    fn try_seek(&mut self, pos: Duration) -> Result<(), rodio::source::SeekError> {
        match self {
            Self::Aac(d) => d.try_seek(pos),
            Self::Opus(d) => d.try_seek(pos),
            Self::Hls(d) => d.try_seek(pos),
        }
    }
}

#[cfg(test)]
mod tests {
    use std::time::{Duration, Instant};

    use rodio::Source;

    /// One response, with the socket kept open so an incomplete body really stalls.
    async fn serve(response: &'static [u8]) -> (String, tokio::sync::oneshot::Receiver<()>, tokio::task::JoinHandle<()>) {
        use tokio::io::{AsyncReadExt, AsyncWriteExt};

        let listener = tokio::net::TcpListener::bind("127.0.0.1:0").await.unwrap();
        let url = format!("http://{}/audio?test=1", listener.local_addr().unwrap());
        let (started, waiting) = tokio::sync::oneshot::channel();
        let server = tokio::spawn(async move {
            let (mut socket, _) = listener.accept().await.unwrap();
            let mut request = Vec::new();
            while !request.ends_with(b"\r\n\r\n") {
                let mut chunk = [0; 1024];
                let n = socket.read(&mut chunk).await.unwrap();
                assert!(n > 0, "connection closed before the request headers arrived");
                request.extend_from_slice(&chunk[..n]);
            }
            socket.write_all(response).await.unwrap();
            let _ = started.send(());
            std::future::pending::<()>().await;
        });
        (url, waiting, server)
    }

    #[test]
    fn a_googlevideo_url_has_a_second_host() {
        // As YouTube hands them out: on the first host `mn` names, `mvi` its server.
        let url = "https://rr1---sn-u15hn5-5n.googlevideo.com/videoplayback?expire=1&mvi=1&mn=sn-u15hn5-5n%2Csn-oj5hn5-5g&fvip=3&sig=AB";
        let next = "https://rr3---sn-oj5hn5-5g.googlevideo.com/videoplayback?expire=1&mvi=1&mn=sn-u15hn5-5n%2Csn-oj5hn5-5g&fvip=3&sig=AB";
        assert_eq!(super::second_host(url).as_deref(), Some(next));
        // Once there, there's no other.
        assert_eq!(super::second_host(next), None);
        assert_eq!(super::second_host("http://rr4---sn-a.googlevideo.com:8080/videoplayback?mn=sn-a,sn-b&fvip=2").as_deref(), Some("http://rr2---sn-b.googlevideo.com:8080/videoplayback?mn=sn-a,sn-b&fvip=2"));
        for none in [
            "https://rr1---sn-a.googlevideo.com/videoplayback?mn=sn-a&fvip=3",
            "https://rr1---sn-a.googlevideo.com/videoplayback?mn=sn-a,sn-b",
            "https://example.com/videoplayback?mn=sn-a,sn-b&fvip=3",
            "https://rr1---sn-a.googlevideo.com/videoplayback?mn=sn-a,sn-b.evil.com/x&fvip=3",
            "https://rr1---sn-a.googlevideo.com/videoplayback?mn=sn-a,evil&fvip=3",
            "https://rr1---sn-a.googlevideo.com/videoplayback?mn=sn-a,sn-b&fvip=3@evil",
        ] {
            assert_eq!(super::second_host(none), None, "{none}");
        }
    }

    #[test]
    fn an_hls_segment_has_a_second_host_in_its_path() {
        // As YouTube lists them: the parameters in the path, and hls_chunk_host signed
        // with the rest, so only the URL's own host may change.
        let url = "https://rr1---sn-u15hn5-5h.googlevideo.com/videoplayback/id/x/itag/234/hls_chunk_host/rr1---sn-u15hn5-5h.googlevideo.com/mn/sn-u15hn5-5h%2Csn-aj4g55-52/fvip/2/sig/AB/file/seg.ts";
        let next = "https://rr2---sn-aj4g55-52.googlevideo.com/videoplayback/id/x/itag/234/hls_chunk_host/rr1---sn-u15hn5-5h.googlevideo.com/mn/sn-u15hn5-5h%2Csn-aj4g55-52/fvip/2/sig/AB/file/seg.ts";
        assert_eq!(super::second_host(url).as_deref(), Some(next));
        assert_eq!(super::second_host(next), None);
    }

    /// An HLS stream's segments all move to the second host together.
    #[tokio::test]
    async fn an_hls_streams_segments_fall_back_together() {
        use tokio::io::{AsyncReadExt, AsyncWriteExt};
        let listener = tokio::net::TcpListener::bind("127.0.0.1:0").await.unwrap();
        let port = listener.local_addr().unwrap().port();
        let server = tokio::spawn(async move {
            loop {
                let (mut socket, _) = listener.accept().await.unwrap();
                let _ = socket.read(&mut [0; 4096]).await;
                let _ = socket.write_all(b"HTTP/1.1 200 OK\r\nContent-Length: 1\r\n\r\nx").await;
            }
        });
        let http = reqwest::Client::builder()
            .no_proxy()
            .resolve("rr4---sn-first.googlevideo.com", "[::1]:0".parse().unwrap())
            .resolve("rr2---sn-second.googlevideo.com", "127.0.0.1:0".parse().unwrap())
            .build()
            .unwrap();
        let segment = |i: usize| format!("http://rr4---sn-first.googlevideo.com:{port}/videoplayback/mn/sn-first%2Csn-second/fvip/2/seg/{i}");
        let shared = super::Shared::segmented(vec![0.0, 1.0], 2000, None, false);
        let download = super::download(http, super::Media::Segments(vec![segment(0), segment(1)]), String::new(), shared.clone(), None);
        tokio::time::timeout(Duration::from_secs(10), download).await.expect("the download hung");
        server.abort();
        assert_eq!(shared.error(), None);
        assert!(shared.is_complete());
    }

    /// A host that takes the request and sends nothing (a broken cache): after `STALL`,
    /// the download goes on from the second host, rather than waiting it out again there.
    /// Not on macOS: its loopback has no 127.0.0.2, and on ::1 instead paused time runs
    /// out the stall before the socket answers. The fallback is the same code everywhere.
    #[tokio::test(start_paused = true)]
    #[cfg_attr(target_os = "macos", ignore)]
    async fn a_host_that_sends_nothing_falls_back_to_the_second_one() {
        use tokio::io::{AsyncReadExt, AsyncWriteExt};
        let silent = tokio::net::TcpListener::bind("127.0.0.1:0").await.unwrap();
        let port = silent.local_addr().unwrap().port();
        let answers = tokio::net::TcpListener::bind(("127.0.0.2", port)).await.unwrap();
        // How many times the first host was asked.
        let asked = std::sync::Arc::new(std::sync::atomic::AtomicUsize::new(0));
        let held = tokio::spawn({
            let asked = asked.clone();
            async move {
                let mut kept = Vec::new();
                while let Ok((socket, _)) = silent.accept().await {
                    asked.fetch_add(1, std::sync::atomic::Ordering::Relaxed);
                    kept.push(socket);
                }
            }
        });
        let served = tokio::spawn(async move {
            loop {
                let (mut socket, _) = answers.accept().await.unwrap();
                let _ = socket.read(&mut [0; 4096]).await;
                let _ = socket.write_all(b"HTTP/1.1 200 OK\r\nContent-Length: 1\r\n\r\nx").await;
            }
        });
        let http = reqwest::Client::builder()
            .no_proxy()
            .resolve("rr4---sn-first.googlevideo.com", "127.0.0.1:0".parse().unwrap())
            .resolve("rr2---sn-second.googlevideo.com", "127.0.0.2:0".parse().unwrap())
            .build()
            .unwrap();
        let url = format!("http://rr4---sn-first.googlevideo.com:{port}/videoplayback?mn=sn-first,sn-second&fvip=2");
        let shared = super::Shared::new(1, 0, None, false, true);
        super::download(http, super::Media::File(url), String::new(), shared.clone(), None).await;
        held.abort();
        served.abort();
        assert_eq!(shared.error(), None);
        assert_eq!(shared.bytes().as_deref(), Some(&b"x"[..]));
        // Asked once, and left: retried there, it would be asked once per try. (Not timed:
        // paused time can count a wait for the second host as a stall too.)
        assert_eq!(asked.load(std::sync::atomic::Ordering::Relaxed), 1);
    }

    /// A host that refuses the connection: the download goes on from the URL's second
    /// host (#342). Retried on the first, it never would.
    #[tokio::test]
    async fn an_unreachable_host_falls_back_to_the_second_one() {
        let (served, _, server) = serve(b"HTTP/1.1 200 OK\r\nContent-Length: 1\r\n\r\nx").await;
        let port = served.split(':').nth(2).and_then(|p| p.split('/').next()).unwrap().to_owned();
        let shared = super::Shared::new(1, 0, None, false, true);
        // The first host's address listens on nothing; the second's is the server.
        let http = reqwest::Client::builder()
            .no_proxy()
            .resolve("rr4---sn-first.googlevideo.com", "[::1]:0".parse().unwrap())
            .resolve("rr2---sn-second.googlevideo.com", "127.0.0.1:0".parse().unwrap())
            .build()
            .unwrap();
        let url = format!("http://rr4---sn-first.googlevideo.com:{port}/videoplayback?mn=sn-first,sn-second&fvip=2");
        let download = super::download(http, super::Media::File(url), String::new(), shared.clone(), None);
        // Windows takes about 2 s to give up on a refused connection.
        tokio::time::timeout(Duration::from_secs(10), download).await.expect("the download hung");
        server.abort();
        assert_eq!(shared.error(), None);
        assert_eq!(shared.bytes().as_deref(), Some(&b"x"[..]));
    }

    /// Skipping a song must release its buffer even if the server stops mid-block.
    #[tokio::test]
    async fn dropping_last_reader_stops_a_stalled_download() {
        let (url, waiting, server) = serve(b"HTTP/1.1 200 OK\r\nContent-Length: 262144\r\n\r\nx").await;
        let shared = super::Shared::new(super::FIRST + super::BLOCK, 0, None, false, false);
        shared.put(0, bytes::Bytes::from(vec![0; super::FIRST as usize]));
        let reader = super::StreamReader::new(shared.clone());
        let weak = std::sync::Arc::downgrade(&shared);
        let mut download = tokio::spawn(super::download(
            reqwest::Client::builder().no_proxy().build().unwrap(),
            super::Media::File(url), String::new(), shared.clone(), None,
        ));
        tokio::time::timeout(Duration::from_secs(5), waiting).await.unwrap().unwrap();
        drop(reader);
        drop(shared);
        let stopped = tokio::time::timeout(Duration::from_secs(1), &mut download).await;
        server.abort();
        if stopped.is_err() {
            download.abort();
        }
        stopped.expect("a skipped song kept its stalled download alive").unwrap();
        assert!(weak.upgrade().is_none(), "the old song's buffer is still held");
    }

    #[tokio::test]
    async fn cancelling_a_prefetch_interrupts_url_refresh() {
        use std::sync::Arc;

        let (url, _, server) = serve(b"HTTP/1.1 403 Forbidden\r\nContent-Length: 0\r\n\r\n").await;
        let entered = Arc::new(tokio::sync::Notify::new());
        let refresh: super::Refresh = Arc::new({
            let entered = entered.clone();
            move || {
                entered.notify_one();
                Box::pin(std::future::pending())
            }
        });
        let shared = super::Shared::new(1, 0, None, false, true);
        let weak = Arc::downgrade(&shared);
        let mut download = tokio::spawn(super::download(
            reqwest::Client::builder().no_proxy().build().unwrap(),
            super::Media::File(url), String::new(), shared.clone(), Some(refresh),
        ));
        tokio::time::timeout(Duration::from_secs(5), entered.notified()).await.unwrap();
        shared.cancel();
        drop(shared);
        let stopped = tokio::time::timeout(Duration::from_secs(1), &mut download).await;
        server.abort();
        if stopped.is_err() {
            download.abort();
        }
        stopped.expect("a cancelled prefetch kept refreshing its URL").unwrap();
        assert!(weak.upgrade().is_none(), "the prefetch buffer is still held");
    }

    #[tokio::test]
    async fn cancelled_background_download_stops_waiting_for_playback() {
        use std::sync::Arc;

        let playing = super::Shared::new(1, 0, None, false, false);
        let shared = super::Shared::new(1, 0, None, false, true);
        let entered = Arc::new(tokio::sync::Notify::new());
        let ahead: super::Ahead = Arc::new({
            let entered = entered.clone();
            move || {
                entered.notify_one();
                Some(playing.clone())
            }
        });
        let weak = Arc::downgrade(&shared);
        let mut download = tokio::spawn(super::download_behind(
            reqwest::Client::new(), super::Media::File(String::new()), String::new(),
            shared.clone(), None, Some(ahead),
        ));
        tokio::time::timeout(Duration::from_secs(5), entered.notified()).await.unwrap();
        shared.cancel();
        drop(shared);
        let stopped = tokio::time::timeout(Duration::from_secs(1), &mut download).await;
        if stopped.is_err() {
            download.abort();
        }
        stopped.expect("a cancelled download kept waiting for the playing song").unwrap();
        assert!(weak.upgrade().is_none(), "the cancelled buffer is still held");
    }

    #[tokio::test]
    async fn failure_stops_workers_waiting_on_the_prefetch_limit() {
        let shared = super::Shared::new(super::FIRST + 2 * super::BLOCK, 0, None, false, true);
        shared.put(0, bytes::Bytes::from_static(b"head"));
        shared.put(1, bytes::Bytes::from_static(b"head"));
        let mut download = tokio::spawn(super::download(
            reqwest::Client::new(), super::Media::File(String::new()), String::new(), shared.clone(), None,
        ));
        // Poll the coordinator until it is waiting, then fail the buffer as a worker would.
        assert!(tokio::time::timeout(Duration::from_millis(50), &mut download).await.is_err());
        shared.fail("test download failed".into(), true, true);
        tokio::time::timeout(Duration::from_secs(1), download).await.expect("workers slept through failure").unwrap();
        shared.finished().await;
        assert!(shared.refused());
        assert_eq!(shared.error().as_deref(), Some("test download failed"));
    }

    #[tokio::test]
    async fn a_download_refused_past_its_url_refreshes_tells_once() {
        use std::sync::Arc;
        use std::sync::atomic::{AtomicUsize, Ordering};
        use tokio::io::{AsyncReadExt, AsyncWriteExt};

        // Every request refused, fresh URLs too.
        let listener = tokio::net::TcpListener::bind("127.0.0.1:0").await.unwrap();
        let url = format!("http://{}/audio?test=1", listener.local_addr().unwrap());
        let server = tokio::spawn(async move {
            loop {
                let (mut socket, _) = listener.accept().await.unwrap();
                tokio::spawn(async move {
                    let mut request = Vec::new();
                    while !request.ends_with(b"\r\n\r\n") {
                        let mut chunk = [0; 1024];
                        match socket.read(&mut chunk).await {
                            Ok(0) | Err(_) => return,
                            Ok(n) => request.extend_from_slice(&chunk[..n]),
                        }
                    }
                    let _ = socket.write_all(b"HTTP/1.1 403 Forbidden\r\nContent-Length: 0\r\nConnection: close\r\n\r\n").await;
                });
            }
        });
        let refreshes = Arc::new(AtomicUsize::new(0));
        let refresh: super::Refresh = Arc::new({
            let (refreshes, url) = (refreshes.clone(), url.clone());
            move || {
                refreshes.fetch_add(1, Ordering::Relaxed);
                let url = url.clone();
                Box::pin(async move { Ok(super::Media::File(url)) })
            }
        });
        let told = Arc::new(AtomicUsize::new(0));
        let shared = super::Shared::new(1, 0, None, false, false);
        shared.on_refused({
            let told = told.clone();
            move || {
                told.fetch_add(1, Ordering::Relaxed);
            }
        });
        let client = reqwest::Client::builder().no_proxy().build().unwrap();
        let download = super::download(client.clone(), super::Media::File(url.clone()), String::new(), shared.clone(), Some(refresh));
        tokio::time::timeout(Duration::from_secs(10), download).await.expect("the refused download didn't stop");
        assert!(shared.refused() && shared.refusal_told());
        assert_eq!(refreshes.load(Ordering::Relaxed), super::MAX_REFRESHES as usize);
        assert_eq!(told.load(Ordering::Relaxed), 1);

        // A refresh that fails says nothing of the source: refused, but not on record.
        let failing: super::Refresh = Arc::new(|| Box::pin(async { Err(anyhow::anyhow!("resolver timed out")) }));
        let shared = super::Shared::new(1, 0, None, false, false);
        shared.on_refused({
            let told = told.clone();
            move || {
                told.fetch_add(1, Ordering::Relaxed);
            }
        });
        let download = super::download(client, super::Media::File(url), String::new(), shared.clone(), Some(failing));
        tokio::time::timeout(Duration::from_secs(10), download).await.expect("the refused download didn't stop");
        server.abort();
        assert!(shared.refused() && !shared.refusal_told());
        assert_eq!(told.load(Ordering::Relaxed), 1);
    }

    #[tokio::test]
    async fn stopping_before_download_starts_is_not_missed() {
        let playing = super::Shared::new(1, 0, None, false, false);
        let ahead: super::Ahead = std::sync::Arc::new(move || Some(playing.clone()));
        for fail in [false, true] {
            let shared = super::Shared::new(1, 0, None, false, true);
            if fail {
                shared.fail("test download failed".into(), false, false);
            } else {
                shared.cancel();
            }
            tokio::time::timeout(Duration::from_secs(1), super::download_behind(
                reqwest::Client::new(), super::Media::File(String::new()), String::new(), shared.clone(), None, Some(ahead.clone()),
            )).await.expect("a stop before registration was missed");
            shared.finished().await;
            assert_eq!(shared.error().is_some(), fail);
        }
    }

    #[tokio::test]
    async fn completed_download_can_be_read_again() {
        let (url, _, server) = serve(b"HTTP/1.1 200 OK\r\nContent-Length: 1\r\n\r\nx").await;
        let shared = super::Shared::new(1, 0, None, false, false);
        tokio::time::timeout(Duration::from_secs(5), super::download(
            reqwest::Client::builder().no_proxy().build().unwrap(),
            super::Media::File(url), String::new(), shared.clone(), None,
        )).await.expect("a successful download didn't finish");
        server.abort();
        assert!(shared.is_complete());
        assert!(shared.error().is_none());
        for _ in 0..2 {
            assert_eq!(super::StreamReader::new(shared.clone()).block_at(0).unwrap(), b"x"[..]);
        }
    }

    #[tokio::test]
    async fn windowed_download_keeps_workers_until_last_reader_leaves() {
        let shared = super::Shared::build(1, 1, true, 0, None, false, false, false, None, false);
        let reader = super::StreamReader::new(shared.clone());
        shared.put(0, bytes::Bytes::from_static(b"x"));
        // Fetching every block once signals finished, but seeks may need evicted blocks again.
        shared.finished().await;
        let mut download = tokio::spawn(super::download(
            reqwest::Client::new(), super::Media::File(String::new()), String::new(), shared.clone(), None,
        ));
        assert!(tokio::time::timeout(Duration::from_millis(50), &mut download).await.is_err());
        drop(reader);
        tokio::time::timeout(Duration::from_secs(1), download).await.expect("the windowed download stayed alive").unwrap();
        assert!(shared.error().is_none());
    }

    #[test]
    fn backup_offer_requires_both_a_bot_check_and_a_refused_stream() {
        let shared = || super::Shared::new(1, 0, None, false, false);
        let ordinary = shared();
        ordinary.fail("403".into(), true, true);
        assert!(!ordinary.failure().unwrap().offer_backup);

        let interrupted = shared();
        interrupted.mark_after_bot_check();
        assert!(interrupted.failure().is_none());
        interrupted.fail("connection lost".into(), false, false);
        assert!(!interrupted.failure().unwrap().offer_backup);

        let refused = shared();
        refused.mark_after_bot_check();
        refused.fail("403".into(), true, true);
        assert!(refused.failure().unwrap().offer_backup);
    }

    #[test]
    fn mp4_elst_parses_and_trims_leading_and_trailing_padding() {
        use std::num::NonZero;
        fn box_bytes(kind: &[u8; 4], body: &[u8]) -> Vec<u8> {
            let mut out = ((body.len() + 8) as u32).to_be_bytes().to_vec();
            out.extend_from_slice(kind);
            out.extend_from_slice(body);
            out
        }
        // Minimal ftyp + moov (mvhd + trak{edts/elst + mdia/mdhd}) matching YouTube AAC.
        let mut mvhd = vec![0u8; 20];
        mvhd[12..16].copy_from_slice(&44_100u32.to_be_bytes());
        let mut mdhd = vec![0u8; 20];
        mdhd[12..16].copy_from_slice(&44_100u32.to_be_bytes());
        let mut elst = vec![0u8; 20];
        elst[4..8].copy_from_slice(&1u32.to_be_bytes()); // entry_count = 1
        elst[8..12].copy_from_slice(&100u32.to_be_bytes()); // segment_duration = 100 frames
        elst[12..16].copy_from_slice(&16u32.to_be_bytes()); // media_time = 16 frames
        elst[16..18].copy_from_slice(&1i16.to_be_bytes()); // media_rate = 1.0
        let edts = box_bytes(b"edts", &box_bytes(b"elst", &elst));
        let mdia = box_bytes(b"mdia", &box_bytes(b"mdhd", &mdhd));
        let mut trak_body = edts;
        trak_body.extend_from_slice(&mdia);
        let mut moov_body = box_bytes(b"mvhd", &mvhd);
        moov_body.extend_from_slice(&box_bytes(b"trak", &trak_body));
        let mut mp4 = box_bytes(b"ftyp", b"dash\0\0\0\0");
        mp4.extend_from_slice(&box_bytes(b"moov", &moov_body));

        let parsed = super::parse_mp4_elst(&mp4).unwrap();
        assert_eq!(parsed, super::Mp4Elst { movie_timescale: 44_100, media_timescale: 44_100, segment_duration: 100, media_time: 16 });

        // Large embedded cover art in `udta` pushing `moov` past the 64 KB first block still parses.
        let mut big_moov_body = moov_body;
        big_moov_body.extend_from_slice(&box_bytes(b"udta", &vec![0u8; 80_000]));
        let mut big_mp4 = box_bytes(b"ftyp", b"dash\0\0\0\0");
        big_mp4.extend_from_slice(&box_bytes(b"moov", &big_moov_body));
        assert_eq!(super::parse_mp4_elst(&big_mp4[..65_536]), Some(parsed));

        // So does a long song laid out plain, its sample table in `trak` past the first block.
        let mdia = box_bytes(b"mdia", &[box_bytes(b"mdhd", &mdhd), box_bytes(b"minf", &box_bytes(b"stbl", &vec![0u8; 80_000]))].concat());
        let trak = box_bytes(b"trak", &[box_bytes(b"edts", &box_bytes(b"elst", &elst)), mdia].concat());
        let long_mp4 = [box_bytes(b"ftyp", b"M4A \0\0\0\0"), box_bytes(b"moov", &[box_bytes(b"mvhd", &mvhd), trak].concat())].concat();
        assert_eq!(super::parse_mp4_elst(&long_mp4[..65_536]), Some(parsed));

        // Stereo stream of 140 frames: 16 leading zeros, 100 ones, 24 trailing zeros.
        let mut samples = vec![0.0f32; 16 * 2];
        samples.extend(std::iter::repeat_n(1.0f32, 100 * 2));
        samples.extend(std::iter::repeat_n(0.0f32, 24 * 2));
        let src = rodio::buffer::SamplesBuffer::new(NonZero::new(2).unwrap(), NonZero::new(44_100).unwrap(), samples);
        let trimmed: Vec<f32> = super::Mp4Trim::new(src, Some(parsed)).collect();
        assert_eq!(trimmed.len(), 100 * 2);
        assert!(trimmed.iter().all(|&s| s == 1.0));
    }

    /// A file of one of the user's sources, all of it here already.
    /// A file on disk is looked over as one in memory is, and to its end besides: one
    /// that stops before the length it gives isn't taken, nor one that isn't audio.
    #[test]
    fn a_file_on_disk_is_looked_over_to_its_end() {
        use crate::quality::Codec;
        let dir = std::env::temp_dir().join(format!("ytm-rs-look-file-{}", std::process::id()));
        let _ = std::fs::remove_dir_all(&dir);
        std::fs::create_dir_all(&dir).unwrap();
        let file = dir.join("file");
        let files: [(&str, &[u8], Codec, u32); 4] = [
            ("FLAC", include_bytes!("testdata/ramp-24-96.flac"), Codec::Flac, 96_000),
            ("FLAC 16/44", include_bytes!("testdata/ramp-16-44.flac"), Codec::Flac, 44_100),
            ("ALAC", include_bytes!("testdata/ramp-24-48.m4a"), Codec::Alac, 48_000),
            ("Ogg FLAC", include_bytes!("testdata/flac-16-44.oga"), Codec::Flac, 44_100),
        ];
        for (name, data, codec, rate) in files {
            std::fs::write(&file, data).unwrap();
            let looked = super::look_file(&file).unwrap_or_else(|e| panic!("{name}: {e:#}"));
            assert_eq!((looked.codec, looked.sample_rate), (codec, rate), "{name}");
            let whole = super::look(&own(data)).unwrap();
            assert_eq!((looked.bit_depth, looked.duration), (whole.bit_depth, whole.duration), "{name}");
            assert!(looked.duration.is_some_and(|d| !d.is_zero()), "{name}");
            std::fs::write(&file, &data[..data.len() / 2]).unwrap();
            assert!(super::look_file(&file).is_err(), "{name}, cut short");
            // Cut inside its last frame, it's all there but that: refused as well.
            for less in [1, 7, 40] {
                std::fs::write(&file, &data[..data.len() - less]).unwrap();
                assert!(super::look_file(&file).is_err(), "{name}, {less} bytes short");
            }
        }
        // What's stuck on after the audio does no harm: a tag of another kind, or nothing much.
        let flac = include_bytes!("testdata/ramp-16-44.flac");
        let whole = super::look(&own(flac)).unwrap();
        for (name, more) in [("an ID3v1 tag", [&b"TAG"[..], &[b' '; 125]].concat()), ("zeros", vec![0; 300])] {
            std::fs::write(&file, [&flac[..], &more].concat()).unwrap();
            let looked = super::look_file(&file).unwrap_or_else(|e| panic!("with {name} after it: {e:#}"));
            assert_eq!((looked.codec, looked.duration), (Codec::Flac, whole.duration), "with {name} after it");
        }
        // Nor does an ID3 tag in front of a FLAC file: it's FLAC still.
        let tag = [&b"ID3\x04\0\0\0\0\x02\x00"[..], &[0; 256]].concat();
        std::fs::write(&file, [&tag[..], flac].concat()).unwrap();
        let looked = super::look_file(&file).unwrap();
        assert_eq!((looked.codec, looked.bit_depth, looked.duration), (Codec::Flac, whole.bit_depth, whole.duration));
        let samples: Vec<f32> = super::file_decoder(&file).unwrap().collect();
        assert!(samples == super::decoder(super::Shared::from_bytes(flac.to_vec(), 0, None), true).unwrap().collect::<Vec<f32>>() && !samples.is_empty());
        // A WAV of the kind made for files over 4 GB is refused by its first bytes.
        for kind in [b"RF64", b"BW64"] {
            std::fs::write(&file, [&kind[..], &[0xff; 4], b"WAVEds64", &[0; 200_000]].concat()).unwrap();
            let e = super::look_file(&file).unwrap_err();
            assert!(format!("{e:#}").contains("over 4 GB"), "{e:#}");
            assert!(super::file_decoder(&file).is_err());
        }
        std::fs::write(&file, include_bytes!("testdata/opus.webm")).unwrap();
        assert_eq!(super::look_file(&file).unwrap().codec, Codec::Opus);
        std::fs::write(&file, vec![b'x'; 200_000]).unwrap();
        assert!(super::look_file(&file).is_err());
        let _ = std::fs::remove_dir_all(&dir);
    }

    /// When a server asks to be asked again: in seconds, or at a time of day.
    #[test]
    fn retry_after_is_read_as_seconds_or_a_date() {
        use std::time::{Duration, UNIX_EPOCH};
        let now = UNIX_EPOCH + Duration::from_secs(1_445_412_480);
        assert_eq!(super::retry_after_of("120", now), Some(Duration::from_secs(120)));
        assert_eq!(super::retry_after_of(" 0 ", now), Some(Duration::ZERO));
        // 07:28:00 that day is `now`.
        assert_eq!(super::retry_after_of("Wed, 21 Oct 2015 07:28:30 GMT", now), Some(Duration::from_secs(30)));
        assert_eq!(super::retry_after_of("Wed, 21 Oct 2015 07:28:00 GMT", now), Some(Duration::ZERO));
        assert_eq!(super::retry_after_of("Wed, 21 Oct 2015 07:00:00 GMT", now), Some(Duration::ZERO));
        assert_eq!(super::retry_after_of("Thu, 22 Oct 2015 07:28:00 GMT", now), Some(Duration::from_secs(86_400)));
        assert_eq!(super::retry_after_of("Tue, 01 Mar 2016 00:00:00 GMT", UNIX_EPOCH + Duration::from_secs(1_456_704_000)), Some(Duration::from_secs(86_400)));
        for not in ["", "soon", "-5", "Wed, 21 Okt 2015 07:28:00 GMT", "Wed, 21 Oct 2015"] {
            assert_eq!(super::retry_after_of(not, now), None, "{not:?}");
        }
        let e = anyhow::Error::new(super::ComeBack { status: 429, after: Some(Duration::from_secs(7)) });
        assert_eq!(super::retry_after(&e), Some(Duration::from_secs(7)));
        assert!(super::unreached(&e) && !format!("{e:#}").contains("://"));
        assert_eq!(super::retry_after(&anyhow::anyhow!("no")), None);
    }

    fn own(data: &[u8]) -> std::sync::Arc<super::Shared> {
        let shared = super::Shared::source(data.len() as u64, super::opus_container(data), false);
        for i in 0..super::block_count(data.len() as u64) {
            let (a, b) = shared.range(i);
            shared.put(i, bytes::Bytes::copy_from_slice(&data[a as usize..=b as usize]));
        }
        shared
    }

    /// A mono WAV of 24-bit samples.
    fn wav24(rate: u32, samples: impl ExactSizeIterator<Item = i32>) -> Vec<u8> {
        let bytes = samples.len() as u32 * 3;
        let mut out = Vec::with_capacity(44 + bytes as usize);
        out.extend_from_slice(b"RIFF");
        out.extend_from_slice(&(36 + bytes).to_le_bytes());
        out.extend_from_slice(b"WAVEfmt ");
        out.extend_from_slice(&16u32.to_le_bytes());
        // PCM, one channel.
        out.extend_from_slice(&[1, 0, 1, 0]);
        out.extend_from_slice(&rate.to_le_bytes());
        out.extend_from_slice(&(rate * 3).to_le_bytes());
        out.extend_from_slice(&[3, 0, 24, 0]);
        out.extend_from_slice(b"data");
        out.extend_from_slice(&bytes.to_le_bytes());
        for s in samples {
            out.extend_from_slice(&s.to_le_bytes()[..3]);
        }
        out
    }

    /// The fixtures (ffmpeg's) and the WAV made here are ramps: sample `n` is `n - zero`
    /// steps of the smallest one its bit depth has, so any sample says where it is and
    /// whether a bit of it was lost.
    struct Ramp {
        name: &'static str,
        data: Vec<u8>,
        codec: crate::quality::Codec,
        bits: u32,
        rate: u32,
        frames: usize,
        zero: i32,
    }

    impl Ramp {
        fn at(&self, n: usize) -> f32 {
            (n as i32 - self.zero) as f32 / (1u32 << (self.bits - 1)) as f32
        }

        /// Which sample `value` is.
        fn frame_of(&self, value: f32) -> i64 {
            (value as f64 * (1u64 << (self.bits - 1)) as f64).round() as i64 + self.zero as i64
        }
    }

    fn ramps() -> Vec<Ramp> {
        use crate::quality::Codec;
        vec![
            Ramp { name: "FLAC 16/44.1", data: include_bytes!("testdata/ramp-16-44.flac").to_vec(), codec: Codec::Flac, bits: 16, rate: 44_100, frames: 26_460, zero: 16_384 },
            Ramp { name: "FLAC 24/96", data: include_bytes!("testdata/ramp-24-96.flac").to_vec(), codec: Codec::Flac, bits: 24, rate: 96_000, frames: 24_000, zero: 24_000 },
            Ramp { name: "ALAC 24/48", data: include_bytes!("testdata/ramp-24-48.m4a").to_vec(), codec: Codec::Alac, bits: 24, rate: 48_000, frames: 24_000, zero: 12_000 },
            Ramp { name: "WAV 24/48", data: wav24(48_000, (0..24_000).map(|n| n - 12_000)), codec: Codec::Wav, bits: 24, rate: 48_000, frames: 24_000, zero: 12_000 },
        ]
    }

    #[test]
    fn lossless_files_decode_to_the_sample_and_say_what_they_are() {
        for r in ramps() {
            let shared = own(&r.data);
            let looked = super::look(&shared).unwrap_or_else(|e| panic!("{}: {e:#}", r.name));
            assert_eq!((looked.codec, looked.bit_depth, looked.sample_rate), (r.codec, Some(r.bits), r.rate), "{}", r.name);
            assert_eq!(looked.duration, Some(Duration::from_secs_f64(r.frames as f64 / r.rate as f64)), "{}", r.name);
            // Looked at only: nothing stopped, and it plays after.
            assert!(!shared.cancelled(), "{}", r.name);
            let d = super::decoder(shared, false).unwrap();
            assert_eq!((d.channels().get(), d.sample_rate().get()), (1, r.rate), "{}", r.name);
            let samples: Vec<f32> = d.collect();
            assert_eq!(samples.len(), r.frames, "{}", r.name);
            // Every sample as it was encoded, to its last bit: nothing cut down to 16.
            for n in [0, 1, 2, r.frames / 3, r.frames - 1] {
                assert_eq!(samples[n], r.at(n), "{}: sample {n}", r.name);
            }
        }
    }

    #[test]
    fn lossless_files_seek_to_the_sample() {
        for r in ramps() {
            let shared = own(&r.data);
            // Opened as playback opens it from the top (not asked to seek), then sought in.
            let mut d = super::decoder(shared, false).unwrap();
            for to in [r.frames / 2, r.frames / 7, r.frames - 100, 0, r.frames * 3 / 4] {
                d.try_seek(Duration::from_secs_f64(to as f64 / r.rate as f64)).unwrap_or_else(|e| panic!("{}: seek to {to}: {e}", r.name));
                let got = r.frame_of(d.next().unwrap());
                // (The fast-forward to the spot counts in 32-bit seconds: a sample out at most.)
                assert!((got - to as i64).abs() <= 1, "{}: sought {to}, at {got}", r.name);
            }
        }
    }

    #[test]
    fn the_flac_fixtures_have_no_seek_table() {
        for name in ["FLAC 16/44.1", "FLAC 24/96"] {
            let data = ramps().into_iter().find(|r| r.name == name).unwrap().data;
            let mut at = 4;
            loop {
                let (kind, len) = (data[at], u32::from_be_bytes([0, data[at + 1], data[at + 2], data[at + 3]]) as usize);
                assert_ne!(kind & 0x7f, 3, "{name} has a seek table");
                at += 4 + len;
                if kind & 0x80 != 0 {
                    break;
                }
            }
        }
    }

    #[test]
    fn what_isnt_audio_is_refused_whatever_it_is_called() {
        let page = [b"<!doctype html><html><body>Not found</body></html>".as_slice(), &[b' '; 4096]].concat();
        assert!(super::look(&own(&page)).is_err());
        assert!(super::look(&own(br#"{"error":"not available"}"#)).is_err());
        // A FLAC's first bytes and nothing after them.
        let cut = &include_bytes!("testdata/ramp-16-44.flac")[..42];
        assert!(super::look(&own(cut)).is_err());
        // Told by what's in it: the same bytes are FLAC, MP4 or WAV whatever their name was.
        assert_eq!(super::container(include_bytes!("testdata/ramp-16-44.flac")), Some(super::Container::Flac));
        assert_eq!(super::container(include_bytes!("testdata/ramp-24-48.m4a")), Some(super::Container::Mp4));
        assert_eq!(super::container(&wav24(48_000, 0..4)), Some(super::Container::Wav));
        assert_eq!(super::container(b"ID3\x04\0\0\0\0\0\0"), Some(super::Container::Mp3));
        assert_eq!(super::container(&page), None);
    }

    /// A `Content-Range` is taken only as `bytes a-b/total`, the range within the file.
    #[test]
    fn content_ranges_are_read_strictly() {
        use super::parse_content_range as read;
        assert_eq!(read("bytes 0-63/1000"), Some((0, 63, 1000)));
        assert_eq!(read(" bytes 64-999/1000 "), Some((64, 999, 1000)));
        assert_eq!(read("Bytes 0-63/1000"), Some((0, 63, 1000)), "the unit in any case");
        assert_eq!(read("BYTES 0-63/1000"), Some((0, 63, 1000)));
        for wrong in ["bytes 0-63/*", "bytes */1000", "bytes 0-1000/1000", "bytes 9-8/1000", "items 0-63/1000", "0-63/1000", "bytes 0-63", "bytes -1-63/1000", ""] {
            assert_eq!(read(wrong), None, "{wrong:?}");
        }
    }

    /// What a file holds is what its track says, wherever the track is: FLAC in an Ogg is
    /// FLAC and plays; Vorbis, in an Ogg or a WebM, isn't Opus, and isn't taken at all.
    #[test]
    fn a_file_is_what_it_holds_not_what_holds_it() {
        use crate::quality::Codec;
        let flac = include_bytes!("testdata/flac-16-44.oga");
        assert!(!super::opus_container(flac));
        let shared = own(flac);
        assert!(!shared.opus);
        let looked = super::look(&shared).unwrap();
        assert_eq!((looked.codec, looked.bit_depth, looked.sample_rate), (Codec::Flac, Some(16), 44_100));
        assert!(looked.duration.is_some_and(|d| d.abs_diff(Duration::from_millis(200)) < Duration::from_millis(5)), "{:?}", looked.duration);
        let d = super::decoder(shared, false).unwrap();
        assert_eq!((d.channels().get(), d.sample_rate().get()), (1, 44_100));
        assert_eq!(d.count(), 8_820);

        for (name, vorbis) in [("Ogg", &include_bytes!("testdata/vorbis.ogg")[..]), ("WebM", include_bytes!("testdata/vorbis.webm"))] {
            let shared = own(vorbis);
            assert!(super::look(&shared).is_err(), "Vorbis in {name} was taken");
            assert!(super::decoder(shared, false).is_err(), "Vorbis in {name} was opened");
        }
        assert!(!super::opus_container(include_bytes!("testdata/vorbis.ogg")));

        // Opus is Opus in either, as ever.
        let webm = include_bytes!("testdata/opus.webm");
        let ogg = crate::opus::webm_to_ogg(webm).unwrap();
        assert!(super::opus_container(webm) && super::opus_container(&ogg) && super::opus_container(&ogg[..64]));
        for opus in [&webm[..], &ogg] {
            let looked = super::look(&own(opus)).unwrap();
            assert_eq!((looked.codec, looked.bit_depth), (Codec::Opus, None));
        }
        // Too little of an Ogg to tell: not Opus by its being an Ogg.
        assert!(!super::opus_container(b"OggS\0\x02\0\0\0\0\0\0\0\0\0\0"));
        // ALAC in an MP4 isn't the AAC an MP4 mostly holds.
        assert_eq!(super::look(&own(include_bytes!("testdata/ramp-24-48.m4a"))).unwrap().codec, Codec::Alac);
    }

    /// A WAV of floating-point samples plays, and claims no bit depth: its 32 bits
    /// aren't a 32-bit file's.
    #[test]
    fn a_wav_of_floats_has_no_bit_depth() {
        let mut wav = b"RIFF".to_vec();
        let samples: Vec<u8> = (0..4_800).flat_map(|n| (n as f32 / 9_600.0).to_le_bytes()).collect();
        wav.extend_from_slice(&(36 + samples.len() as u32).to_le_bytes());
        // Format 3 (floating point), one channel, 48 kHz, 4 bytes a sample.
        wav.extend_from_slice(b"WAVEfmt \x10\0\0\0\x03\0\x01\0");
        wav.extend_from_slice(&48_000u32.to_le_bytes());
        wav.extend_from_slice(&192_000u32.to_le_bytes());
        wav.extend_from_slice(b"\x04\0\x20\0data");
        wav.extend_from_slice(&(samples.len() as u32).to_le_bytes());
        wav.extend_from_slice(&samples);
        let shared = own(&wav);
        let looked = super::look(&shared).unwrap();
        assert_eq!((looked.codec, looked.bit_depth, looked.sample_rate), (crate::quality::Codec::Wav, None, 48_000));
        assert_eq!(looked.duration, Some(Duration::from_millis(100)));
        let samples: Vec<f32> = super::decoder(shared, false).unwrap().collect();
        assert_eq!((samples.len(), samples[0], samples[2_400]), (4_800, 0.0, 0.25));
        // Whole-number samples of as many bits do say so.
        let looked = super::look(&own(&wav24(48_000, 0..4_800))).unwrap();
        assert_eq!((looked.codec, looked.bit_depth), (crate::quality::Codec::Wav, Some(24)));
    }

    /// A podcast's file is called by what its address ends in before any of it is read;
    /// once it's opened, by what it is.
    #[test]
    fn a_feeds_file_says_what_it_is_once_opened() {
        let data = include_bytes!("testdata/ramp-16-44.flac");
        let shared = super::Shared::feed(data.len() as u64, 600, false);
        for i in 0..super::block_count(data.len() as u64) {
            let (a, b) = shared.range(i);
            shared.put(i, bytes::Bytes::copy_from_slice(&data[a as usize..=b as usize]));
        }
        assert_eq!(shared.seen(), None);
        assert!(super::decoder(shared.clone(), false).is_ok());
        assert_eq!(shared.seen(), Some(crate::quality::Codec::Flac));
        // Only a feed's: any other was read before it was called anything.
        let shared = own(data);
        super::decoder(shared.clone(), false).unwrap();
        assert_eq!(shared.seen(), None);
    }

    /// A prefetch fetches a file's start; looking the file over reads what it needs and
    /// leaves the prefetch as it was: not stopped, and not fetching the rest.
    #[test]
    fn looking_a_file_over_leaves_its_prefetch_as_it_was() {
        let data = wav24(48_000, (0..400_000).map(|n| n % 1000));
        let shared = super::Shared::source(data.len() as u64, false, true);
        let n = super::block_count(data.len() as u64);
        assert!(n > super::HEAD_BLOCKS + 1);
        for i in 0..super::HEAD_BLOCKS {
            let (a, b) = shared.range(i);
            shared.put(i, bytes::Bytes::copy_from_slice(&data[a as usize..=b as usize]));
        }
        assert!(matches!(shared.claim(), super::Claim::Wait));
        let looked = super::look(&shared).unwrap();
        assert_eq!((looked.codec, looked.bit_depth), (crate::quality::Codec::Wav, Some(24)));
        assert!(!shared.cancelled());
        assert!(matches!(shared.claim(), super::Claim::Wait), "the rest is fetched before anything plays it");
        // Once it plays, the rest is fetched, and its reader leaving stops it as ever.
        let reader = super::StreamReader::new(shared.clone());
        assert!(matches!(shared.claim(), super::Claim::Block(i) if i == super::HEAD_BLOCKS));
        drop(reader);
        assert!(shared.cancelled());
    }

    /// A real podcast's newest episode played the way an RSS episode is: found past its
    /// tracking redirects, downloaded in `Range` requests, decoded as MP3, seeked.
    /// `cargo test --release -- --ignored feed_file_live --nocapture`
    #[tokio::test]
    #[ignore]
    async fn feed_file_live() {
        let (http, ua) = (reqwest::Client::new(), crate::webmusic::UA);
        let rss = http.get("https://feeds.npr.org/510289/podcast.xml").header("User-Agent", ua).send().await.unwrap().text().await.unwrap();
        let tag = &rss[rss.find("<enclosure").unwrap()..];
        let url = tag[tag.find(" url=\"").unwrap() + 6..].split('"').next().unwrap().replace("&amp;", "&");
        let (file, size) = super::probe_feed(&http, &url, ua).await.unwrap();
        println!("{url}\n  -> {file}: {size} bytes");
        let shared = super::Shared::feed(size, 0, false);
        let t = Instant::now();
        super::download(http, super::Media::Feed(file), ua.to_owned(), shared.clone(), None).await;
        assert!(shared.error().is_none(), "{:?}", shared.error());
        println!("  downloaded in {:?}", t.elapsed());
        let mut d = super::decoder(shared.clone(), true).unwrap();
        let (ch, rate) = (d.channels().get() as usize, d.sample_rate().get() as usize);
        let secs = d.by_ref().count() as f64 / (ch * rate) as f64;
        println!("  {ch} ch {rate} Hz, {secs:.1} s");
        assert!(secs > 60.0, "too short: {secs} s");
        let mut d = super::decoder(shared, true).unwrap();
        let half = Duration::from_secs_f64(secs / 2.0);
        let t = Instant::now();
        d.try_seek(half).unwrap();
        println!("  seek to {:.1} s took {:?}", half.as_secs_f64(), t.elapsed());
        let left = d.count() as f64 / (ch * rate) as f64;
        println!("  {left:.1} s left");
        // Coarse: an estimate from the bitrate.
        assert!((left - (secs - half.as_secs_f64())).abs() < 5.0, "seek off");
    }
}
