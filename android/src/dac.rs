//! Прямой PCM в USB-ЦАП через libampdac. Эквалайзер и кроссфейд сюда не входят.

use std::ffi::{c_char, CStr};
use std::os::raw::{c_int, c_void};
use std::ptr;
use std::sync::atomic::{AtomicPtr, Ordering};
use std::time::{Duration, Instant};

use jni::objects::{JClass, JObject, JString, JValue};
use yamusic_core::audio::dac::Sink;
use yamusic_core::audio::pcm::PcmSpec;

#[repr(C)]
struct PcmConfig {
    sample_rate_hz: u32,
    channels: u8,
    _pad: [u8; 3],
    format: u32,
    volume: f32,
}

#[repr(C)]
struct Stats {
    underrun: u64,
    _feedback: u32,
    ring_bytes: u32,
    _capacity: u32,
    _pad: u32,
}

unsafe extern "C" {
    fn ampdac_open_fd(fd: c_int) -> *mut c_void;
    fn ampdac_configure_pcm(session: *mut c_void, config: *const PcmConfig) -> c_int;
    fn ampdac_start(session: *mut c_void) -> c_int;
    fn ampdac_write(session: *mut c_void, pcm: *const c_void, bytes: usize) -> c_int;
    fn ampdac_get_stats(session: *const c_void, out: *mut Stats) -> c_int;
    fn ampdac_set_volume(session: *mut c_void, volume: f32);
    fn ampdac_set_feature_volume(session: *mut c_void, position: f32);
    fn ampdac_host_owns_volume(session: *const c_void) -> c_int;
    fn ampdac_feature_position(session: *mut c_void) -> f32;
    fn ampdac_feature_needs_align(session: *const c_void) -> c_int;
    fn ampdac_close(session: *mut c_void);
    fn ampdac_last_error() -> *const c_char;
    fn ampdac_set_log(fn_: Option<unsafe extern "C" fn(*const c_char)>);
    fn ampdac_output_hold(hold: c_int);
}

unsafe extern "C" fn transport_log(line: *const c_char) {
    if line.is_null() {
        return;
    }
    let text = CStr::from_ptr(line).to_string_lossy();
    yamusic_core::config::dac_log(text.as_ref());
}

struct Session(*mut c_void);

unsafe impl Send for Session {}

impl Drop for Session {
    fn drop(&mut self) {
        if !self.0.is_null() {
            unsafe { ampdac_close(self.0) };
            self.0 = ptr::null_mut();
        }
    }
}

pub struct UsbDac {
    session: Option<Session>,
    name: String,
    underruns: u64,
    underrun_at: Option<Instant>,
}

impl UsbDac {
    fn new() -> Self {
        UsbDac { session: None, name: String::new(), underruns: 0, underrun_at: None }
    }
}

static LIVE: AtomicPtr<c_void> = AtomicPtr::new(ptr::null_mut());

pub fn install() {
    unsafe { ampdac_set_log(Some(transport_log)) };
    yamusic_core::audio::dac::set_factory(|| Box::new(UsbDac::new()));
}

pub fn apply_system_volume(level: i32, max: i32) {
    if max <= 0 {
        return;
    }
    let session = LIVE.load(Ordering::Acquire);
    if session.is_null() {
        return;
    }
    unsafe { apply_host_volume(session, level, max) };
}

unsafe fn apply_host_volume(session: *mut c_void, mut level: i32, max: i32) {
    if ampdac_host_owns_volume(session) == 0 {
        return;
    }
    if ampdac_feature_needs_align(session) != 0 {
        let held = ampdac_feature_position(session);
        if held >= 0.0 && (level as f32) / (max as f32) > held {
            let mut lowered = (held * max as f32) as i32;
            if lowered < 0 {
                lowered = 0;
            }
            if lowered > max {
                lowered = max;
            }
            if lowered != level {
                set_stream_level(lowered);
                level = stream_level().unwrap_or(lowered);
            }
        }
    }
    let position = (level.clamp(0, max) as f32) / (max as f32);
    ampdac_set_feature_volume(session, position);
}

fn stream_level() -> Option<i32> {
    crate::sys::with_env(|env, activity| {
        let class = media_class(env, activity)?;
        Ok(env
            .call_static_method(
                &class,
                "streamLevel",
                "(Landroid/content/Context;)I",
                &[JValue::Object(activity)],
            )?
            .i()?)
    })
    .filter(|level| *level >= 0)
}

fn stream_max() -> Option<i32> {
    crate::sys::with_env(|env, activity| {
        let class = media_class(env, activity)?;
        Ok(env
            .call_static_method(
                &class,
                "streamMax",
                "(Landroid/content/Context;)I",
                &[JValue::Object(activity)],
            )?
            .i()?)
    })
    .filter(|max| *max > 0)
}

fn set_stream_level(level: i32) {
    crate::sys::with_env(|env, activity| {
        let class = media_class(env, activity)?;
        env.call_static_method(
            &class,
            "setStreamLevel",
            "(Landroid/content/Context;I)V",
            &[JValue::Object(activity), JValue::Int(level)],
        )?;
        Ok(())
    });
}

fn media_class<'a>(env: &mut jni::JNIEnv<'a>, activity: &JObject<'_>) -> jni::errors::Result<JClass<'a>> {
    let loader = env.call_method(activity, "getClassLoader", "()Ljava/lang/ClassLoader;", &[])?.l()?;
    let name = env.new_string("io.github.spolzermod.yamusicrs.MediaService")?;
    let class = env
        .call_method(&loader, "loadClass", "(Ljava/lang/String;)Ljava/lang/Class;", &[JValue::Object(&name)])?
        .l()?;
    Ok(JClass::from(class))
}

impl Sink for UsbDac {
    fn open(&mut self, spec: &PcmSpec) -> Result<String, String> {
        self.close();
        self.underruns = 0;
        self.underrun_at = None;
        yamusic_core::config::dac_log(format!(
            "request format={} bits={} rate={} ch={}",
            spec.format, spec.bits, spec.rate, spec.channels
        ));
        if let Err(error) = usb_ask() {
            yamusic_core::config::dac_log(format!("usb: {error}"));
            return Err(error);
        }
        let (fd, name) = match usb_open() {
            Ok(opened) => opened,
            Err(error) => {
                yamusic_core::config::dac_log(format!("usb: {error}"));
                return Err(error);
            }
        };
        let session = unsafe { ampdac_open_fd(fd) };
        if session.is_null() {
            usb_close();
            return Err(last_error("ЦАП не открылся"));
        }
        let cfg = PcmConfig {
            sample_rate_hz: spec.rate,
            channels: spec.channels,
            _pad: [0; 3],
            format: u32::from(spec.format),
            volume: 1.0,
        };
        let status = unsafe { ampdac_configure_pcm(session, &cfg) };
        if status != 0 {
            unsafe { ampdac_close(session) };
            usb_close();
            return Err(last_error("формат ЦАП"));
        }
        unsafe { ampdac_set_volume(session, 1.0) };
        let status = unsafe { ampdac_start(session) };
        if status != 0 {
            unsafe { ampdac_close(session) };
            usb_close();
            return Err(last_error("поток ЦАП"));
        }
        LIVE.store(session, Ordering::Release);
        if let (Some(level), Some(max)) = (stream_level(), stream_max()) {
            unsafe { apply_host_volume(session, level, max) };
        }
        // Prefill is only 50 ms. Hold until the first write so a download
        // wait at the start of the track does not underrun the ring.
        unsafe { ampdac_output_hold(1) };
        yamusic_core::audio::stream::set_source_wait_hook(Some(std::sync::Arc::new(|waiting| {
            // Unhold only on the next write, after decoded bytes are ready.
            if waiting {
                unsafe { ampdac_output_hold(1) };
            }
        })));
        self.session = Some(Session(session));
        self.name = name;
        Ok(self.name.clone())
    }

    fn write(&mut self, pcm: &[u8]) -> Result<(), String> {
        let Some(session) = self.session.as_ref() else { return Err("ЦАП закрыт".into()) };
        unsafe { ampdac_output_hold(0) };
        let mut off = 0;
        while off < pcm.len() {
            let n = unsafe { ampdac_write(session.0, pcm[off..].as_ptr().cast(), pcm.len() - off) };
            if n < 0 {
                return Err(last_error("запись в ЦАП"));
            }
            if n == 0 {
                return Err("ЦАП не принимает данные".into());
            }
            off += n as usize;
        }
        self.note_underrun();
        Ok(())
    }

    fn queued_bytes(&self) -> u32 {
        let Some(session) = self.session.as_ref() else { return 0 };
        let mut stats = Stats { underrun: 0, _feedback: 0, ring_bytes: 0, _capacity: 0, _pad: 0 };
        let status = unsafe { ampdac_get_stats(session.0, &mut stats) };
        if status != 0 { 0 } else { stats.ring_bytes }
    }

    fn close(&mut self) {
        yamusic_core::audio::stream::set_source_wait_hook(None);
        unsafe { ampdac_output_hold(0) };
        LIVE.store(ptr::null_mut(), Ordering::Release);
        self.session = None;
        usb_close();
    }

    fn hold(&mut self, on: bool) {
        unsafe { ampdac_output_hold(if on { 1 } else { 0 }) };
    }
}

impl UsbDac {
    fn note_underrun(&mut self) {
        let Some(session) = self.session.as_ref() else { return };
        let mut stats = Stats { underrun: 0, _feedback: 0, ring_bytes: 0, _capacity: 0, _pad: 0 };
        if unsafe { ampdac_get_stats(session.0, &mut stats) } != 0 || stats.underrun == self.underruns {
            return;
        }
        if self.underrun_at.is_some_and(|at| at.elapsed() < Duration::from_secs(1)) {
            return;
        }
        self.underruns = stats.underrun;
        self.underrun_at = Some(Instant::now());
        yamusic_core::config::dac_log(format!("underrun count={}", stats.underrun));
    }
}

fn last_error(what: &str) -> String {
    let detail = unsafe {
        let ptr = ampdac_last_error();
        if ptr.is_null() { String::new() } else { CStr::from_ptr(ptr).to_string_lossy().into_owned() }
    };
    if detail.is_empty() { what.into() } else { format!("{what}: {detail}") }
}

fn usb_ask() -> Result<(), String> {
    let asked = crate::sys::with_env(|env, activity| {
        let result = (|| {
            let class = usb_class(env, activity)?;
            let granted = env
                .call_static_method(&class, "ask", "(Landroid/app/Activity;)Z", &[JValue::Object(activity)])?
                .z()?;
            let error = string_field(env, &class, "error")?;
            Ok::<_, jni::errors::Error>((granted, error))
        })();
        Ok(match result {
            Ok(value) => Ok(value),
            Err(e) => Err(jni_error(env, e)),
        })
    });
    match asked {
        Some(Ok((true, _))) => Ok(()),
        Some(Ok((false, error))) if !error.is_empty() => Err(error),
        Some(Ok((false, _))) => Err("нет разрешения на USB-ЦАП".into()),
        Some(Err(error)) => Err(error),
        None => Err("нет доступа к Java".into()),
    }
}

fn usb_open() -> Result<(i32, String), String> {
    // FindClass с аудиопотока не видит классы приложения: их берём у загрузчика активити.
    let opened = crate::sys::with_env(|env, activity| {
        let result = (|| {
            let class = usb_class(env, activity)?;
            let fd = env
                .call_static_method(&class, "open", "(Landroid/app/Activity;)I", &[JValue::Object(activity)])?
                .i()?;
            let product = string_field(env, &class, "product")?;
            let error = string_field(env, &class, "error")?;
            Ok::<_, jni::errors::Error>((fd, product, error))
        })();
        Ok(match result {
            Ok(value) => Ok(value),
            Err(e) => Err(jni_error(env, e)),
        })
    });
    match opened {
        Some(Ok((fd, name, _))) if fd >= 0 => Ok((fd, if name.is_empty() { "USB DAC".into() } else { name })),
        Some(Ok((_, _, error))) if !error.is_empty() => Err(error),
        Some(Err(error)) => Err(error),
        Some(Ok(_)) => Err("USB-ЦАП не открылся".into()),
        None => Err("нет доступа к Java".into()),
    }
}

fn usb_close() {
    crate::sys::with_env(|env, activity| {
        let class = usb_class(env, activity)?;
        env.call_static_method(&class, "close", "()V", &[])?;
        Ok(())
    });
}

fn usb_class<'a>(env: &mut jni::JNIEnv<'a>, activity: &JObject<'_>) -> jni::errors::Result<JClass<'a>> {
    let loader = env.call_method(activity, "getClassLoader", "()Ljava/lang/ClassLoader;", &[])?.l()?;
    let name = env.new_string("io.github.spolzermod.yamusicrs.UsbBridge")?;
    let class = env
        .call_method(&loader, "loadClass", "(Ljava/lang/String;)Ljava/lang/Class;", &[JValue::Object(&name)])?
        .l()?;
    Ok(JClass::from(class))
}

fn string_field(env: &mut jni::JNIEnv, class: &JClass, name: &str) -> jni::errors::Result<String> {
    let value = env.call_static_method(class, name, "()Ljava/lang/String;", &[])?.l()?;
    Ok(java_string(env, value).unwrap_or_default())
}

fn jni_error(env: &mut jni::JNIEnv, err: jni::errors::Error) -> String {
    if env.exception_check().unwrap_or(false) {
        let throwable = env.exception_occurred().ok();
        let _ = env.exception_clear();
        if let Some(throwable) = throwable.filter(|t| !t.as_raw().is_null()) {
            if let Ok(text) = env.call_method(throwable, "toString", "()Ljava/lang/String;", &[]).and_then(|v| v.l()) {
                if let Some(text) = java_string(env, text) {
                    if !text.is_empty() {
                        return text;
                    }
                }
            }
            let _ = env.exception_clear();
        }
    }
    err.to_string()
}

fn java_string(env: &mut jni::JNIEnv, obj: JObject) -> Option<String> {
    if obj.as_raw().is_null() {
        return None;
    }
    env.get_string(&JString::from(obj)).ok().map(|s| s.into())
}

unsafe extern "C" {
    fn ioctl(fd: c_int, request: usize, ...) -> c_int;
}

/// USBDEVFS_RESET: после убитого процесса возвращает перечисление ЦАПа.
#[no_mangle]
pub unsafe extern "system" fn Java_io_github_spolzermod_yamusicrs_UsbBridge_resetFd(
    _env: jni::JNIEnv,
    _class: jni::objects::JClass,
    fd: jni::sys::jint,
) -> jni::sys::jint {
    if fd < 0 {
        return -1;
    }
    ioctl(fd, 0x5514)
}
