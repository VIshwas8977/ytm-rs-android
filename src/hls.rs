pub use ytm_core::hls::*;

use std::num::NonZero;
use std::sync::Arc;
use std::time::Duration;

use bytes::Bytes;
use symphonia::core::audio::{Channels, SampleBuffer};
use symphonia::core::codecs::{CODEC_TYPE_AAC, CodecParameters, Decoder, DecoderOptions};
use symphonia::core::formats::Packet;
use symphonia::default::codecs::AacDecoder;

use crate::stream::StreamReader;

fn channel_mask(n: u16) -> Channels {
    match n {
        1 => Channels::FRONT_LEFT,
        _ => Channels::FRONT_LEFT | Channels::FRONT_RIGHT,
    }
}

pub struct HlsSource {
    reader: StreamReader,
    starts: Arc<[f64]>,
    seg: usize,
    data: Bytes,
    off: usize,
    base: Option<f64>,
    decoder: AacDecoder,
    rate: u32,
    channels: u16,
    samples: Option<SampleBuffer<f32>>,
    buf: Vec<f32>,
    pos: usize,
    skip: usize,
    duration: Option<Duration>,
}

impl HlsSource {
    pub fn new(mut reader: StreamReader, starts: Arc<[f64]>, duration_ms: u64) -> anyhow::Result<Self> {
        let data = reader.block_at(0)?;
        let (off, base) = id3(&data);
        let first = (off..data.len().min(off + 4096)).find_map(|o| adts_at(&data, o)).ok_or_else(|| anyhow::anyhow!("no AAC frames in the first HLS segment"))?;
        let (rate, channels) = (first.rate, first.channels);
        anyhow::ensure!(matches!(channels, 1 | 2), "{channels}-channel AAC isn't supported");
        let mut params = CodecParameters::new();
        params.for_codec(CODEC_TYPE_AAC).with_sample_rate(rate).with_channels(channel_mask(channels));
        let decoder = AacDecoder::try_new(&params, &DecoderOptions::default())?;
        Ok(Self {
            reader,
            starts,
            seg: 0,
            data,
            off,
            base,
            decoder,
            rate,
            channels,
            samples: None,
            buf: Vec::new(),
            pos: 0,
            skip: 0,
            duration: (duration_ms > 0).then(|| Duration::from_millis(duration_ms)),
        })
    }

    fn load(&mut self, k: usize) -> Option<f64> {
        if k != self.seg || self.data.is_empty() {
            self.data = self.reader.block_at(k).ok()?;
            self.seg = k;
        }
        let (off, ts) = id3(&self.data);
        self.off = off;
        Some(match (ts, self.base) {
            (Some(t), Some(b)) => t - b,
            _ => self.starts[k],
        })
    }

    fn next_payload(&mut self) -> Option<Bytes> {
        loop {
            if let Some(f) = adts_at(&self.data, self.off) {
                self.off = f.next;
                return Some(self.data.slice(f.payload));
            }
            let resync = (self.off + 1..self.data.len().saturating_sub(1)).find(|&i| self.data[i] == 0xFF && self.data[i + 1] & 0xF6 == 0xF0);
            match resync {
                Some(i) if self.off < self.data.len() => self.off = i,
                _ => {
                    if self.seg + 1 >= self.starts.len() {
                        return None;
                    }
                    self.load(self.seg + 1)?;
                }
            }
        }
    }

    fn refill(&mut self) -> bool {
        loop {
            let Some(payload) = self.next_payload() else { return false };
            let packet = Packet::new_from_slice(0, 0, FRAME, &payload);
            match self.decoder.decode(&packet) {
                Ok(decoded) => {
                    let (spec, cap) = (*decoded.spec(), decoded.capacity() as u64);
                    let sb = match &mut self.samples {
                        Some(sb) if sb.capacity() >= cap as usize * spec.channels.count() => sb,
                        slot => slot.insert(SampleBuffer::new(cap, spec)),
                    };
                    sb.copy_interleaved_ref(decoded);
                    self.buf.clear();
                    self.buf.extend_from_slice(sb.samples());
                    let drop = self.skip.min(self.buf.len());
                    self.skip -= drop;
                    self.pos = drop;
                    if self.pos < self.buf.len() {
                        return true;
                    }
                }
                Err(e) => log::debug!("hls aac: {e}"),
            }
        }
    }
}

impl Iterator for HlsSource {
    type Item = f32;

    fn next(&mut self) -> Option<f32> {
        if self.pos >= self.buf.len() && !self.refill() {
            return None;
        }
        self.pos += 1;
        Some(self.buf[self.pos - 1])
    }
}

impl rodio::Source for HlsSource {
    fn current_span_len(&self) -> Option<usize> {
        Some((self.buf.len() - self.pos).max(self.channels as usize))
    }
    fn channels(&self) -> rodio::ChannelCount {
        NonZero::new(self.channels).unwrap_or(NonZero::<u16>::MIN)
    }
    fn sample_rate(&self) -> rodio::SampleRate {
        NonZero::new(self.rate).unwrap_or(NonZero::<u32>::MIN)
    }
    fn total_duration(&self) -> Option<Duration> {
        self.duration
    }
    fn try_seek(&mut self, pos: Duration) -> Result<(), rodio::source::SeekError> {
        let t = pos.as_secs_f64();
        let failed = || rodio::source::SeekError::Other(Arc::new(std::io::Error::other("the download stopped")));
        let mut k = self.starts.partition_point(|&s| s <= t).saturating_sub(1);
        let mut start = self.load(k).ok_or_else(failed)?;
        if start > t && k > 0 {
            k -= 1;
            start = self.load(k).ok_or_else(failed)?;
        }
        self.decoder.reset();
        self.buf.clear();
        self.pos = 0;
        self.skip = ((t - start).max(0.0) * self.rate as f64) as usize * self.channels as usize;
        Ok(())
    }
}
