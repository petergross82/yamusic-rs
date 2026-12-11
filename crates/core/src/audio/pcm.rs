//! Целочисленный PCM с декодера, без перевода в f32.
//!
//! Прямой вывод на ЦАП забирает байты отсюда. Эквалайзер, громкость, кроссфейд
//! и ресемпл этот модуль не применяет. Моно дублируется во второй канал: транспорт
//! принимает только стерео. MP3 и AAC декодер отдаёт только float — эти байты
//! уходят как есть, без эквалайзера и без второй передискретизации.

use std::io::{Read, Seek};
use std::time::Duration;

use symphonia::core::audio::{AudioBufferRef, Signal, SignalSpec};
use symphonia::core::codecs::{DecoderOptions, CODEC_TYPE_NULL};
use symphonia::core::formats::{FormatOptions, FormatReader, SeekMode, SeekTo};
use symphonia::core::io::{MediaSource, MediaSourceStream};
use symphonia::core::meta::MetadataOptions;
use symphonia::core::probe::Hint;

/// Значения `ampdac_pcm_format`.
pub const FMT_S16: u8 = 0;
pub const FMT_S32: u8 = 1;
pub const FMT_F32: u8 = 2;
pub const FMT_S24_3: u8 = 3;

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub struct PcmSpec {
    pub rate: u32,
    pub channels: u8,
    pub bits: u8,
    pub format: u8,
    pub frame_bytes: u16,
}

/// Строка для плеера: битрейт источника и его частота.
pub fn bitrate_label(spec: &PcmSpec, container: &str) -> String {
    let khz = if spec.rate.is_multiple_of(1000) {
        format!("{} кГц", spec.rate / 1000)
    } else {
        format!("{:.1} кГц", spec.rate as f32 / 1000.0)
    };
    if spec.bits == 0 {
        if container.is_empty() { khz } else { format!("{container} · {khz}") }
    } else if container.is_empty() {
        let kbps = u64::from(spec.rate) * u64::from(spec.bits) * u64::from(spec.channels) / 1000;
        format!("{kbps} кбит/с · {khz} · {} бит", spec.bits)
    } else {
        let kbps = u64::from(spec.rate) * u64::from(spec.bits) * u64::from(spec.channels) / 1000;
        format!("{container} · {kbps} кбит/с · {khz} · {} бит", spec.bits)
    }
}

struct Packed {
    bytes: Vec<u8>,
    format: u8,
    bits: u8,
    sample_bytes: u16,
}

pub struct PcmSource {
    format: Box<dyn FormatReader>,
    decoder: Box<dyn symphonia::core::codecs::Decoder>,
    track: u32,
    spec: PcmSpec,
    bits_hint: Option<u32>,
    /// Первый пакет снят при открытии и ещё не отдан наружу.
    pending: Option<Vec<u8>>,
}

impl PcmSource {
    pub fn open<R: Read + Seek + Send + Sync + 'static>(inner: R) -> Result<Self, String> {
        let seekable = std::sync::Arc::new(std::sync::atomic::AtomicBool::new(false));
        let flag = seekable.clone();
        let mss = MediaSourceStream::new(Box::new(Gate { inner, seekable }), Default::default());
        let opts = FormatOptions { enable_gapless: true, ..Default::default() };
        let probed = symphonia::default::get_probe()
            .format(&Hint::new(), mss, &opts, &MetadataOptions::default())
            .map_err(|e| format!("формат: {e}"))?;
        flag.store(true, std::sync::atomic::Ordering::Relaxed);
        let format = probed.format;
        let track = format.tracks().iter().find(|t| t.codec_params.codec != CODEC_TYPE_NULL).ok_or("нет звуковой дорожки")?;
        let container_bits = track.codec_params.bits_per_sample;
        let decoder = symphonia::default::get_codecs()
            .make(&track.codec_params, &DecoderOptions::default())
            .map_err(|e| format!("кодек: {e}"))?;
        // У FLAC разрядность лежит в STREAMINFO. Её и отдаём транспорту, а не ширину i32.
        let bits_hint = decoder.codec_params().bits_per_sample.or(container_bits);
        let track = track.id;
        let mut src = PcmSource {
            format,
            decoder,
            track,
            spec: PcmSpec { rate: 0, channels: 0, bits: 0, format: FMT_S16, frame_bytes: 0 },
            bits_hint,
            pending: None,
        };
        let Some(bytes) = src.decode_packet()? else { return Err("в треке нет звука".into()) };
        src.pending = Some(bytes);
        Ok(src)
    }

    pub fn spec(&self) -> PcmSpec {
        self.spec
    }

    pub fn seek(&mut self, pos: Duration) -> Result<(), String> {
        self.pending = None;
        let time = pos.as_secs_f64().into();
        let seeked = self
            .format
            .seek(SeekMode::Accurate, SeekTo::Time { time, track_id: Some(self.track) })
            .map_err(|e| format!("перемотка: {e}"))?;
        self.decoder.reset();
        let mut skip = seeked.required_ts.saturating_sub(seeked.actual_ts);
        while skip > 0 {
            let Some(bytes) = self.decode_packet()? else { return Ok(()) };
            let frames = bytes.len() as u64 / u64::from(self.spec.frame_bytes.max(1));
            if frames > skip {
                let drop_bytes = skip as usize * usize::from(self.spec.frame_bytes.max(1));
                self.pending = Some(bytes.get(drop_bytes..).unwrap_or_default().to_vec());
                return Ok(());
            }
            skip -= frames;
        }
        Ok(())
    }

    /// Следующий пакет в формате провода. `Ok(None)` — трек кончился.
    pub fn pull(&mut self) -> Result<Option<Vec<u8>>, String> {
        if let Some(bytes) = self.pending.take() {
            return Ok(Some(bytes));
        }
        self.decode_packet()
    }

    fn decode_packet(&mut self) -> Result<Option<Vec<u8>>, String> {
        let mut errors = 0;
        loop {
            let Ok(packet) = self.format.next_packet() else { return Ok(None) };
            if packet.track_id() != self.track {
                continue;
            }
            match self.decoder.decode(&packet) {
                Ok(decoded) => {
                    let signal = *decoded.spec();
                    let packed = pack(decoded, self.bits_hint)?;
                    if self.spec.rate == 0 {
                        self.spec = spec_of(&signal, &packed);
                    }
                    return Ok(Some(packed.bytes));
                }
                Err(symphonia::core::errors::Error::DecodeError(_)) if errors < 3 => errors += 1,
                Err(e) => return Err(format!("декодер: {e}")),
            }
        }
    }
}

struct Gate<R> {
    inner: R,
    seekable: std::sync::Arc<std::sync::atomic::AtomicBool>,
}

impl<R: Read> Read for Gate<R> {
    fn read(&mut self, buf: &mut [u8]) -> std::io::Result<usize> {
        self.inner.read(buf)
    }
}

impl<R: Seek> Seek for Gate<R> {
    fn seek(&mut self, pos: std::io::SeekFrom) -> std::io::Result<u64> {
        self.inner.seek(pos)
    }
}

impl<R: Read + Seek + Send + Sync> MediaSource for Gate<R> {
    fn is_seekable(&self) -> bool {
        self.seekable.load(std::sync::atomic::Ordering::Relaxed)
    }

    fn byte_len(&self) -> Option<u64> {
        None
    }
}

fn spec_of(signal: &SignalSpec, packed: &Packed) -> PcmSpec {
    PcmSpec {
        rate: signal.rate,
        channels: 2,
        bits: packed.bits,
        format: packed.format,
        frame_bytes: packed.sample_bytes * 2,
    }
}

fn pack(decoded: AudioBufferRef<'_>, bits_hint: Option<u32>) -> Result<Packed, String> {
    let channels = decoded.spec().channels.count();
    if channels == 0 || channels > 2 {
        return Err(format!("ЦАП принимает стерео, в треке {channels} каналов"));
    }
    let frames = decoded.frames();
    let mut bytes = Vec::new();
    let (format, bits, sample_bytes) = match decoded {
        AudioBufferRef::S16(buf) => {
            bytes.reserve(frames * 4);
            for i in 0..frames {
                push_i16(&mut bytes, buf.chan(0)[i]);
                push_i16(&mut bytes, if channels == 1 { buf.chan(0)[i] } else { buf.chan(1)[i] });
            }
            (FMT_S16, 16, 2u16)
        }
        AudioBufferRef::S24(buf) => {
            bytes.reserve(frames * 6);
            for i in 0..frames {
                push_s24(&mut bytes, buf.chan(0)[i].0);
                push_s24(&mut bytes, if channels == 1 { buf.chan(0)[i].0 } else { buf.chan(1)[i].0 });
            }
            (FMT_S24_3, 24, 3)
        }
        AudioBufferRef::S32(buf) => {
            // FLAC лежит в i32, прижатый к старшим битам. В транспорт уходит разрядность
            // файла: 16 бит как S16, 24 бита как S24. Иначе ЦАП открывает 32-битный alternate.
            let bits = bits_hint.filter(|b| (1..=32).contains(b)).unwrap_or(32);
            if bits <= 16 {
                bytes.reserve(frames * 4);
                for i in 0..frames {
                    push_i16(&mut bytes, (buf.chan(0)[i] >> 16) as i16);
                    let right = if channels == 1 { buf.chan(0)[i] } else { buf.chan(1)[i] };
                    push_i16(&mut bytes, (right >> 16) as i16);
                }
                (FMT_S16, bits as u8, 2)
            } else if bits <= 24 {
                bytes.reserve(frames * 6);
                for i in 0..frames {
                    push_s24(&mut bytes, buf.chan(0)[i] >> 8);
                    let right = if channels == 1 { buf.chan(0)[i] } else { buf.chan(1)[i] };
                    push_s24(&mut bytes, right >> 8);
                }
                (FMT_S24_3, bits as u8, 3)
            } else {
                bytes.reserve(frames * 8);
                for i in 0..frames {
                    bytes.extend_from_slice(&buf.chan(0)[i].to_le_bytes());
                    let right = if channels == 1 { buf.chan(0)[i] } else { buf.chan(1)[i] };
                    bytes.extend_from_slice(&right.to_le_bytes());
                }
                (FMT_S32, bits as u8, 4)
            }
        }
        AudioBufferRef::F32(buf) => {
            bytes.reserve(frames * 8);
            for i in 0..frames {
                bytes.extend_from_slice(&buf.chan(0)[i].to_le_bytes());
                let right = if channels == 1 { buf.chan(0)[i] } else { buf.chan(1)[i] };
                bytes.extend_from_slice(&right.to_le_bytes());
            }
            (FMT_F32, 0, 4)
        }
        _ => return Err("декодер отдал формат, который ЦАП не принимает".into()),
    };
    Ok(Packed { bytes, format, bits, sample_bytes })
}

fn push_i16(out: &mut Vec<u8>, sample: i16) {
    out.extend_from_slice(&sample.to_le_bytes());
}

fn push_s24(out: &mut Vec<u8>, sample: i32) {
    let b = sample.to_le_bytes();
    out.extend_from_slice(&b[..3]);
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::io::Cursor;

    #[test]
    fn flac_comes_out_as_integer_frames() {
        let flac = include_bytes!("../../tests/fixtures/native.flac");
        let mut src = PcmSource::open(Cursor::new(&flac[..])).unwrap();
        let spec = src.spec();
        assert_eq!(spec.channels, 2);
        assert!(spec.rate >= 8000);
        assert!(spec.format == FMT_S16 || spec.format == FMT_S24_3 || spec.format == FMT_S32);
        assert_ne!(spec.bits, 0);
        let bytes = src.pull().unwrap().unwrap();
        assert!(bytes.len().is_multiple_of(usize::from(spec.frame_bytes)));
        assert!(!bytes.is_empty());
    }

    #[test]
    fn flac24_asks_for_the_24_bit_alt() {
        let flac = include_bytes!("../../tests/fixtures/flac24.m4a");
        let mut src = PcmSource::open(Cursor::new(&flac[..])).unwrap();
        let spec = src.spec();
        assert_eq!(spec.format, FMT_S24_3);
        assert_eq!(spec.bits, 24);
        assert_eq!(spec.frame_bytes, 6);
        let mut max = 0i32;
        while let Some(bytes) = src.pull().unwrap() {
            assert!(bytes.len().is_multiple_of(6));
            for sample in bytes.as_chunks::<3>().0 {
                let value = i32::from_le_bytes([
                    sample[0],
                    sample[1],
                    sample[2],
                    if sample[2] & 0x80 == 0 { 0 } else { 0xff },
                ]);
                max = max.max(value.abs());
            }
        }
        assert!(max > 0x00ff, "24-битный кадр потерял старший байт, максимум {max:#x}");
    }
}
