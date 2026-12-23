//! Прямой вывод PCM на ЦАП: один трек, частота файла, без обработки.
//!
//! Плеер включает этот путь, когда оболочка зарегистрировала приёмник и
//! пользователь включил его в настройках. Приёмник сам открывает устройство.

use std::io::{Read, Seek};
use std::sync::atomic::{AtomicBool, AtomicU32, AtomicU64, Ordering};
use std::sync::{Arc, Mutex, OnceLock};
use std::thread::{self, JoinHandle};
use std::time::Duration;

use super::pcm::{self, PcmSource, PcmSpec};

const CHUNK: usize = 16 * 1024;

pub trait Sink: Send {
    /// Открыть устройство под этот поток. Имя — то, что показать в плеере.
    fn open(&mut self, spec: &PcmSpec) -> Result<String, String>;
    fn write(&mut self, pcm: &[u8]) -> Result<(), String>;
    fn queued_bytes(&self) -> u32;
    fn close(&mut self);
    /// Пока источник ждёт байты, USB должен слать тишину и не опустошать кольцо.
    fn hold(&mut self, _on: bool) {}
}

type Factory = Arc<dyn Fn() -> Box<dyn Sink> + Send + Sync>;

fn factory() -> &'static Mutex<Option<Factory>> {
    static FACTORY: OnceLock<Mutex<Option<Factory>>> = OnceLock::new();
    FACTORY.get_or_init(|| Mutex::new(None))
}

pub fn set_factory(make: impl Fn() -> Box<dyn Sink> + Send + Sync + 'static) {
    *factory().lock().unwrap() = Some(Arc::new(make));
}

fn make_sink() -> Result<Box<dyn Sink>, String> {
    let guard = factory().lock().unwrap();
    let make = guard.as_ref().ok_or("прямой вывод не подключён")?;
    Ok(make())
}

struct Run {
    stop: AtomicBool,
    written: AtomicU64,
    queued: AtomicU32,
    finished: AtomicBool,
    failed: AtomicBool,
    error: Mutex<String>,
}

pub struct Stream {
    run: Arc<Run>,
    join: Option<JoinHandle<()>>,
    spec: PcmSpec,
    /// Секунды, с которых начат этот поток. После перемотки счётчик байт идёт с нуля.
    origin: f32,
    pub line: String,
}

impl Stream {
    pub fn open<R: Read + Seek + Send + Sync + 'static>(inner: R, at: f32, container: &str) -> Result<Self, String> {
        let mut src = PcmSource::open(inner)?;
        if at > 0.05 {
            src.seek(Duration::from_secs_f32(at))?;
        }
        let spec = src.spec();
        if spec.rate == 0 {
            return Err("у трека нет частоты".into());
        }
        let origin = if at > 0.05 { at } else { 0.0 };
        let mut sink = make_sink()?;
        let name = sink.open(&spec)?;
        let line = format!("ЦАП · {name} · {}", pcm::bitrate_label(&spec, container));
        let run = Arc::new(Run {
            stop: AtomicBool::new(false),
            written: AtomicU64::new(0),
            queued: AtomicU32::new(0),
            finished: AtomicBool::new(false),
            failed: AtomicBool::new(false),
            error: Mutex::new(String::new()),
        });
        let shared = run.clone();
        let join = thread::Builder::new()
            .name("dac".into())
            .spawn(move || pump(src, sink, shared))
            .map_err(|e| format!("поток ЦАП: {e}"))?;
        Ok(Stream { run, join: Some(join), spec, origin, line })
    }

    pub fn position(&self) -> f32 {
        let written = self.run.written.load(Ordering::Relaxed);
        let queued = self.run.queued.load(Ordering::Relaxed);
        played_seconds(self.origin, written, queued, self.spec.frame_bytes, self.spec.rate)
    }

    pub fn finished(&self) -> bool {
        self.run.finished.load(Ordering::Relaxed)
    }

    pub fn failed(&self) -> bool {
        self.run.failed.load(Ordering::Relaxed)
    }

    pub fn error(&self) -> String {
        self.run.error.lock().unwrap().clone()
    }
}

impl Drop for Stream {
    fn drop(&mut self) {
        self.run.stop.store(true, Ordering::Relaxed);
        if let Some(join) = self.join.take() {
            let _ = join.join();
        }
    }
}

fn played_seconds(origin: f32, written: u64, queued: u32, frame_bytes: u16, rate: u32) -> f32 {
    let frame = u64::from(frame_bytes.max(1));
    let played = written.saturating_sub(u64::from(queued)) / frame;
    origin + played as f32 / rate.max(1) as f32
}

fn pump(mut src: PcmSource, mut sink: Box<dyn Sink>, run: Arc<Run>) {
    let frame = usize::from(src.spec().frame_bytes.max(1));
    let mut pending = Vec::new();
    let mut failed = false;
    while !run.stop.load(Ordering::Relaxed) {
        match src.pull() {
            Ok(Some(bytes)) => pending.extend_from_slice(&bytes),
            Ok(None) => break,
            Err(e) => {
                *run.error.lock().unwrap() = e;
                run.failed.store(true, Ordering::Relaxed);
                failed = true;
                break;
            }
        }
        while pending.len() >= CHUNK && !run.stop.load(Ordering::Relaxed) {
            let mut n = CHUNK.min(pending.len());
            n -= n % frame;
            if n == 0 {
                break;
            }
            if let Err(e) = sink.write(&pending[..n]) {
                *run.error.lock().unwrap() = e;
                run.failed.store(true, Ordering::Relaxed);
                failed = true;
                break;
            }
            pending.drain(..n);
            run.written.fetch_add(n as u64, Ordering::Relaxed);
            run.queued.store(sink.queued_bytes(), Ordering::Relaxed);
        }
        if failed {
            break;
        }
    }
    if !failed && !run.stop.load(Ordering::Relaxed) && !pending.is_empty() {
        let n = pending.len() - pending.len() % frame;
        if n > 0 {
            if let Err(e) = sink.write(&pending[..n]) {
                *run.error.lock().unwrap() = e;
                run.failed.store(true, Ordering::Relaxed);
                failed = true;
            } else {
                run.written.fetch_add(n as u64, Ordering::Relaxed);
                run.queued.store(sink.queued_bytes(), Ordering::Relaxed);
            }
        }
    }
    if !failed && !run.stop.load(Ordering::Relaxed) {
        let start = std::time::Instant::now();
        while start.elapsed() < Duration::from_secs(3) && !run.stop.load(Ordering::Relaxed) {
            let queued = sink.queued_bytes();
            run.queued.store(queued, Ordering::Relaxed);
            if queued < frame as u32 * 64 {
                break;
            }
            thread::sleep(Duration::from_millis(20));
        }
        run.finished.store(true, Ordering::Relaxed);
    }
    sink.close();
}

#[cfg(test)]
mod tests {
    use super::played_seconds;

    #[test]
    fn seek_origin_stays_in_the_position() {
        assert!((played_seconds(12.5, 0, 0, 8, 44_100) - 12.5).abs() < 0.001);
        let second = 44_100u64 * 8;
        assert!((played_seconds(10.0, second, 0, 8, 44_100) - 11.0).abs() < 0.001);
        assert!((played_seconds(10.0, second, (second / 2) as u32, 8, 44_100) - 10.5).abs() < 0.001);
    }
}
