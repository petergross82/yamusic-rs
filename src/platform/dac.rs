//! Прямой PCM в ALSA-устройство `ampdac`. USB открывает демон из пакета ampdac,
//! этот процесс только пишет кадры частоты файла.

use alsa::pcm::{Access, Format, HwParams, PCM};
use alsa::ValueOr;
use yamusic_core::audio::dac::Sink;
use yamusic_core::audio::pcm::{PcmSpec, FMT_F32, FMT_S16, FMT_S24_3};
use yamusic_core::config::dac_log;

const DEVICE: &str = "ampdac";

struct AlsaDac {
    pcm: Option<PCM>,
    frame_bytes: u16,
}

pub fn install() {
    yamusic_core::audio::dac::set_factory(|| Box::new(AlsaDac { pcm: None, frame_bytes: 4 }));
}

fn alsa_format(format: u8) -> Format {
    match format {
        FMT_S16 => Format::S16LE,
        FMT_S24_3 => Format::S243LE,
        FMT_F32 => Format::FloatLE,
        _ => Format::S32LE,
    }
}

fn err(e: alsa::Error) -> String {
    format!("{DEVICE}: {e}")
}

impl Sink for AlsaDac {
    fn open(&mut self, spec: &PcmSpec) -> Result<String, String> {
        self.close();
        let pcm = PCM::new(DEVICE, alsa::Direction::Playback, false).map_err(err)?;
        {
            let hwp = HwParams::any(&pcm).map_err(err)?;
            hwp.set_rate_resample(false).map_err(err)?;
            hwp.set_access(Access::RWInterleaved).map_err(err)?;
            hwp.set_format(alsa_format(spec.format)).map_err(err)?;
            hwp.set_channels(2).map_err(err)?;
            hwp.set_rate(spec.rate, ValueOr::Nearest).map_err(|_| format!("{DEVICE} не принимает {} Гц", spec.rate))?;
            // Плагин принимает период 4–32 КБ и буфер от 64 КБ, 4 периода.
            let frame = i64::from(spec.frame_bytes.max(1));
            let period = (16384 + frame - 1) / frame;
            hwp.set_period_size(period, ValueOr::Nearest).map_err(err)?;
            hwp.set_buffer_size(period * 4).map_err(err)?;
            pcm.hw_params(&hwp).map_err(err)?;
        }
        pcm.prepare().map_err(err)?;
        self.frame_bytes = spec.frame_bytes;
        dac_log(format!(
            "alsa open device={DEVICE} format={} bits={} rate={} ch={}",
            spec.format, spec.bits, spec.rate, spec.channels
        ));
        self.pcm = Some(pcm);
        Ok(DEVICE.into())
    }

    fn write(&mut self, bytes: &[u8]) -> Result<(), String> {
        let pcm = self.pcm.as_ref().ok_or("ЦАП закрыт")?;
        let frame = usize::from(self.frame_bytes.max(1));
        let io = pcm.io_bytes();
        let mut off = 0;
        let mut recovered = false;
        while off < bytes.len() {
            match io.writei(&bytes[off..]) {
                Ok(0) => return Err(format!("{DEVICE} не принимает данные")),
                Ok(n) => off += n * frame,
                Err(e) if !recovered => {
                    recovered = true;
                    pcm.try_recover(e, true).map_err(err)?;
                }
                Err(e) => return Err(err(e)),
            }
        }
        Ok(())
    }

    fn queued_bytes(&self) -> u32 {
        let Some(pcm) = self.pcm.as_ref() else { return 0 };
        let frames = pcm.delay().unwrap_or(0);
        if frames <= 0 {
            return 0;
        }
        (frames as u32).saturating_mul(u32::from(self.frame_bytes))
    }

    fn close(&mut self) {
        if let Some(pcm) = self.pcm.take() {
            let _ = pcm.drop();
            dac_log(format!("alsa close device={DEVICE}"));
        }
    }
}
