//! Core compression library.
//!
//! The only external entry point is `cc.tpys.ImageBridge`; internals are split by
//! responsibility. Every error is converted to a null result at the boundary and
//! panics are caught with `catch_unwind`, so nothing unwinds across FFI.

pub mod compress;
pub mod icc;
mod webp_enc;

use jni::errors::ThrowRuntimeExAndDefault;
use jni::objects::{JByteArray, JClass};
use jni::sys::{jbyteArray, jint, jstring};
use jni::EnvUnowned;
use std::cell::RefCell;
use std::panic::{catch_unwind, AssertUnwindSafe};

thread_local! {
    static LAST_ERR: RefCell<String> = const { RefCell::new(String::new()) };
    static LAST_EXT: RefCell<String> = const { RefCell::new(String::new()) };
    static LAST_CODE: RefCell<i32> = const { RefCell::new(0) };
    static LAST_NUM: RefCell<(u32, u32, u64)> = const { RefCell::new((0, 0, 0)) };
}

/// Stores the outcome of the last call for the Kotlin side to read immediately
/// afterwards on the same thread.
fn set_last(code: i32, detail: impl Into<String>, ext: &str, num: (u32, u32, u64)) {
    let detail = detail.into();
    LAST_ERR.with(|c| *c.borrow_mut() = detail);
    LAST_EXT.with(|c| *c.borrow_mut() = ext.to_string());
    LAST_CODE.with(|c| *c.borrow_mut() = code);
    LAST_NUM.with(|c| *c.borrow_mut() = num);
}

/// Same as [`set_last`] for an [`compress::Error`].
fn set_last_error(e: &compress::Error) {
    set_last(e.code(), e.detail(), "", e.numbers());
}

fn self_check() -> String {
    format!(
        "core {} / {} / {}",
        env!("CARGO_PKG_VERSION"),
        std::env::consts::ARCH,
        if cfg!(target_os = "android") {
            "android"
        } else {
            "host"
        }
    )
}

/// Versions of the libraries compiled into this shared object, as `key=value`
/// lines. The Kotlin layer renders the labels, so no human text is produced here.
///
/// Version strings are injected at compile time by `build.rs` from `Cargo.lock`
/// (`option_env!`), which keeps the about dialog in sync with the real build.
fn libs_info() -> String {
    macro_rules! ver {
        ($key:literal, $fallback:literal) => {
            option_env!($key).unwrap_or($fallback)
        };
    }
    format!(
        "date={date}\n\
         core={core}\n\
         arch={arch}\n\
         webp={webp}\n\
         moz={moz}\n\
         libdeflate={ld}\n\
         libwebp_sys={webp_sys}\n\
         mozjpeg_sys={moz_sys}\n\
         image={image}\n\
         fast_image_resize={fir}\n\
         oxipng={oxipng}\n\
         libdeflater={ldc}\n\
         jni={jni}",
        date = ver!("TUYA_BUILD_DATE", "unknown"),
        core = env!("CARGO_PKG_VERSION"),
        arch = std::env::consts::ARCH,
        webp = "1.6.0",
        moz = "libjpeg ABI 62",
        ld = "1.27",
        webp_sys = ver!("TUYA_VER_LIBWEBP_SYS", "?"),
        moz_sys = ver!("TUYA_VER_MOZJPEG_SYS", "?"),
        image = ver!("TUYA_VER_IMAGE", "?"),
        fir = ver!("TUYA_VER_FAST_IMAGE_RESIZE", "?"),
        oxipng = ver!("TUYA_VER_OXIPNG", "?"),
        ldc = ver!("TUYA_VER_LIBDEFLATER", "?"),
        jni = ver!("TUYA_VER_JNI", "?"),
    )
}

#[no_mangle]
pub extern "C" fn Java_cc_tpys_ImageBridge_nativeLibs<'local>(
    mut env: EnvUnowned<'local>,
    _class: JClass<'local>,
) -> jstring {
    let info = libs_info();
    env.with_env(|env| -> jni::errors::Result<jstring> {
        match env.new_string(info) {
            Ok(s) => Ok(s.into_raw()),
            Err(_) => Ok(std::ptr::null_mut()),
        }
    })
    .resolve::<ThrowRuntimeExAndDefault>()
}

#[no_mangle]
pub extern "C" fn Java_cc_tpys_ImageBridge_nativeVersion<'local>(
    mut env: EnvUnowned<'local>,
    _class: JClass<'local>,
) -> jstring {
    let info = self_check();
    env.with_env(|env| -> jni::errors::Result<jstring> {
        match env.new_string(info) {
            Ok(s) => Ok(s.into_raw()),
            Err(_) => Ok(std::ptr::null_mut()),
        }
    })
    .resolve::<ThrowRuntimeExAndDefault>()
}

/// Technical detail of the last failure (English, log-only).
#[no_mangle]
pub extern "C" fn Java_cc_tpys_ImageBridge_nativeLastError<'local>(
    mut env: EnvUnowned<'local>,
    _class: JClass<'local>,
) -> jstring {
    let msg = LAST_ERR.with(|c| c.borrow().clone());
    env.with_env(|env| -> jni::errors::Result<jstring> {
        match env.new_string(msg) {
            Ok(s) => Ok(s.into_raw()),
            Err(_) => Ok(std::ptr::null_mut()),
        }
    })
    .resolve::<ThrowRuntimeExAndDefault>()
}

/// Stable error code of the last failure; see `compress::ERR_*`.
#[no_mangle]
pub extern "C" fn Java_cc_tpys_ImageBridge_nativeLastErrCode<'local>(
    _env: EnvUnowned<'local>,
    _class: JClass<'local>,
) -> jint {
    LAST_CODE.with(|c| *c.borrow()) as jint
}

/// Numeric payload slot A (width for `TooLarge`).
#[no_mangle]
pub extern "C" fn Java_cc_tpys_ImageBridge_nativeLastErrA<'local>(
    _env: EnvUnowned<'local>,
    _class: JClass<'local>,
) -> jint {
    LAST_NUM.with(|c| c.borrow().0) as jint
}

/// Numeric payload slot B (height for `TooLarge`).
#[no_mangle]
pub extern "C" fn Java_cc_tpys_ImageBridge_nativeLastErrB<'local>(
    _env: EnvUnowned<'local>,
    _class: JClass<'local>,
) -> jint {
    LAST_NUM.with(|c| c.borrow().1) as jint
}

/// Numeric payload slot C (pixel cap for `TooLarge`), clamped to `i32`.
#[no_mangle]
pub extern "C" fn Java_cc_tpys_ImageBridge_nativeLastErrC<'local>(
    _env: EnvUnowned<'local>,
    _class: JClass<'local>,
) -> jint {
    let cap = LAST_NUM.with(|c| c.borrow().2);
    cap.min(i32::MAX as u64) as jint
}

/// Output extension of the last successful call. Decides the file name when the
/// output format differs from the input.
#[no_mangle]
pub extern "C" fn Java_cc_tpys_ImageBridge_nativeLastExt<'local>(
    mut env: EnvUnowned<'local>,
    _class: JClass<'local>,
) -> jstring {
    let ext = LAST_EXT.with(|c| c.borrow().clone());
    env.with_env(|env| -> jni::errors::Result<jstring> {
        match env.new_string(ext) {
            Ok(s) => Ok(s.into_raw()),
            Err(_) => Ok(std::ptr::null_mut()),
        }
    })
    .resolve::<ThrowRuntimeExAndDefault>()
}

/// Progress (0-100) of the image currently being processed. Polled by Kotlin when
/// a single image takes more than three seconds.
///
/// A plain poll instead of a callback on purpose: compression runs synchronously
/// on an IO thread, and a cross-thread callback would need a held JVM reference.
#[no_mangle]
pub extern "C" fn Java_cc_tpys_ImageBridge_nativeProgress<'local>(
    _env: EnvUnowned<'local>,
    _class: JClass<'local>,
) -> jint {
    compress::progress() as jint
}

/// Requests skipping the image currently being processed.
///
/// Called from the UI thread; it only sets an atomic flag and the core exits at
/// the next stage boundary. It is the only export that produces no result.
#[no_mangle]
pub extern "C" fn Java_cc_tpys_ImageBridge_nativeRequestSkip<'local>(
    _env: EnvUnowned<'local>,
    _class: JClass<'local>,
) {
    compress::request_skip();
}

/// Clears the skip flag before each image so a stale request cannot leak forward.
#[no_mangle]
pub extern "C" fn Java_cc_tpys_ImageBridge_nativeClearSkip<'local>(
    _env: EnvUnowned<'local>,
    _class: JClass<'local>,
) {
    compress::reset_skip();
}

/// Compresses already-decoded RGBA pixels (HEIC / AVIF) and returns encoded bytes.
///
/// Separate from the byte path because those formats must be decoded by Android;
/// the core only resizes and encodes. `icc` may be null when the caller has already
/// converted colors to sRGB and there is no profile to carry over.
#[no_mangle]
pub extern "C" fn Java_cc_tpys_ImageBridge_nativeCompressPixels<'local>(
    mut unowned_env: EnvUnowned<'local>,
    _class: JClass<'local>,
    pixels: JByteArray<'local>,
    w: jint,
    h: jint,
    src_w: jint,
    src_h: jint,
    icc: JByteArray<'local>,
    quality: jint,
    max_w: jint,
    max_h: jint,
    max_pixels: jint,
    target_kb: jint,
    format: jint,
    opt_png: jint,
    webp_mode: jint,
    webp_method: jint,
    sharp_yuv: jint,
    keep_icc: jint,
    brightness: jint,
) -> jbyteArray {
    unowned_env
        .with_env(|env| -> jni::errors::Result<jbyteArray> {
            // Same as the byte path: clear at entry so a process-wide leftover cannot
            // mark this image as skipped.
            compress::reset_skip();
            let Ok(raw) = env.convert_byte_array(&pixels) else {
                set_last(compress::ERR_INPUT_PIXELS, "", "", (0, 0, 0));
                return Ok(std::ptr::null_mut());
            };
            let profile = if icc.is_null() {
                None
            } else {
                env.convert_byte_array(&icc).ok()
            };

            let opts = compress::Options {
                quality: quality.clamp(1, 100) as u8,
                max_w: max_w.max(0) as u32,
                max_h: max_h.max(0) as u32,
                max_pixels: max_pixels.max(0) as u32,
                // This path never carries EXIF: HEIC metadata lives in iinf/iloc and is
                // not parsed here.
                keep_exif: false,
                target_bytes: target_kb.max(0) as u64 * 1024,
                format: compress::TargetFormat::from_code(format),
                opt_png: opt_png != 0,
                webp_mode: webp_mode as u8,
                webp_method: webp_method as u8,
                sharp_yuv: sharp_yuv != 0,
                keep_icc: keep_icc != 0,
                brightness: brightness.clamp(-60, 60),
            };

            let px = compress::Pixels {
                rgba: raw,
                w: w.max(0) as u32,
                h: h.max(0) as u32,
                src_w: src_w.max(0) as u32,
                src_h: src_h.max(0) as u32,
                icc: profile,
            };

            let outcome = catch_unwind(AssertUnwindSafe(|| compress::compress_pixels(px, &opts)));
            compress::reset_skip();

            Ok(match outcome {
                Ok(Ok(result)) => match env.byte_array_from_slice(&result.data) {
                    Ok(arr) => {
                        set_last(0, "", result.ext, (0, 0, 0));
                        arr.into_raw()
                    }
                    Err(_) => {
                        set_last(compress::ERR_RESULT_BYTES, "", "", (0, 0, 0));
                        std::ptr::null_mut()
                    }
                },
                Ok(Err(e)) => {
                    set_last_error(&e);
                    std::ptr::null_mut()
                }
                Err(_) => {
                    set_last(compress::ERR_PANIC, "", "", (0, 0, 0));
                    std::ptr::null_mut()
                }
            })
        })
        .resolve::<ThrowRuntimeExAndDefault>()
}

/// Compresses one image from raw bytes and returns encoded bytes, or null.
///
/// Only a single image is exported so Kotlin can report progress, cancel between
/// images, and keep the JNI boundary minimal (no callback objects, no cross-thread
/// lifetimes).
#[no_mangle]
pub extern "C" fn Java_cc_tpys_ImageBridge_nativeCompressBytes<'local>(
    mut unowned_env: EnvUnowned<'local>,
    _class: JClass<'local>,
    input: JByteArray<'local>,
    quality: jint,
    max_w: jint,
    max_h: jint,
    max_pixels: jint,
    keep_exif: jint,
    target_kb: jint,
    format: jint,
    opt_png: jint,
    webp_mode: jint,
    webp_method: jint,
    sharp_yuv: jint,
    keep_icc: jint,
    brightness: jint,
) -> jbyteArray {
    unowned_env
        .with_env(|env| -> jni::errors::Result<jbyteArray> {
            // The skip flag is a process-wide global. If an earlier batch left it set
            // (user skipped an image, or a JNI exception skipped the closing reset), the
            // first image of this batch would be reported as skipped before it starts.
            // Each image may only consume its own request, so clear it here.
            compress::reset_skip();
            let Ok(src) = env.convert_byte_array(&input) else {
                set_last(compress::ERR_INPUT_BYTES, "", "", (0, 0, 0));
                return Ok(std::ptr::null_mut());
            };

            let opts = compress::Options {
                quality: quality.clamp(1, 100) as u8,
                max_w: max_w.max(0) as u32,
                max_h: max_h.max(0) as u32,
                max_pixels: max_pixels.max(0) as u32,
                keep_exif: keep_exif != 0,
                target_bytes: target_kb.max(0) as u64 * 1024,
                format: compress::TargetFormat::from_code(format),
                opt_png: opt_png != 0,
                webp_mode: webp_mode as u8,
                webp_method: webp_method as u8,
                sharp_yuv: sharp_yuv != 0,
                keep_icc: keep_icc != 0,
                brightness: brightness.clamp(-60, 60),
            };

            // Corrupt input and encoder failures are caught here so a panic can never
            // unwind across FFI and abort the process.
            let outcome = catch_unwind(AssertUnwindSafe(|| compress::compress_bytes(&src, &opts)));
            // A skip request only applies to the current image.
            compress::reset_skip();

            Ok(match outcome {
                Ok(Ok(result)) => match env.byte_array_from_slice(&result.data) {
                    Ok(arr) => {
                        set_last(0, "", result.ext, (0, 0, 0));
                        arr.into_raw()
                    }
                    Err(_) => {
                        set_last(compress::ERR_RESULT_BYTES, "", "", (0, 0, 0));
                        std::ptr::null_mut()
                    }
                },
                Ok(Err(e)) => {
                    set_last_error(&e);
                    std::ptr::null_mut()
                }
                Err(_) => {
                    set_last(compress::ERR_PANIC, "", "", (0, 0, 0));
                    std::ptr::null_mut()
                }
            })
        })
        .resolve::<ThrowRuntimeExAndDefault>()
}
