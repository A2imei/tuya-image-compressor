//! 图压核心库。
//!
//! 对外只有 `cc.tpys.ImageBridge`，内部按功能拆模块。
//! 所有错误在边界转成 null，panic 用 catch_unwind 兜住，绝不让它越过 FFI。

pub mod compress;
pub mod icc;
mod webp_enc;

use jni::objects::{JByteArray, JClass};
use jni::sys::{jbyteArray, jint, jstring};
use jni::JNIEnv;
use std::cell::RefCell;
use std::panic::{catch_unwind, AssertUnwindSafe};

thread_local! {
    static LAST_ERR: RefCell<String> = const { RefCell::new(String::new()) };
    static LAST_EXT: RefCell<String> = const { RefCell::new(String::new()) };
}

fn set_last(err: impl Into<String>, ext: &str) {
    let err = err.into();
    LAST_ERR.with(|c| *c.borrow_mut() = err);
    LAST_EXT.with(|c| *c.borrow_mut() = ext.to_string());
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

/// 编进本 so 的第三方库版本与构建日期。
///
/// 版本号由 build.rs 从 Cargo.lock 提取、编译期烘进二进制（option_env!），
/// 因此弹窗里显示的与实际编译进去的依赖完全一致，不会写一份会过时的常量。
/// 平台信息运行时取，日期取编译时刻。
fn libs_info() -> String {
    macro_rules! ver {
        ($key:literal, $fallback:literal) => {
            option_env!($key).unwrap_or($fallback)
        };
    }
    format!(
        "编译日期：{date}\n\
         核心库：tuya-core {core}\n\
         目标平台：{arch} / Android\n\
         \n\
         ── 原生库 ──\n\
         libwebp        {webp}   （WebP 编码/解码，内嵌于 libwebp-sys）\n\
         mozjpeg        {moz}    （JPEG 编解码）\n\
         libdeflate     {ld}     （PNG/zlib）\n\
         \n\
         ── Rust crate ──\n\
         libwebp-sys    {webp_sys}\n\
         mozjpeg-sys    {moz_sys}\n\
         image          {image}\n\
         fast_image_resize {fir}\n\
         oxipng         {oxipng}\n\
         libdeflater    {ldc}\n\
         jni            {jni}",
        date = ver!("TUYA_BUILD_DATE", "未知"),
        core = env!("CARGO_PKG_VERSION"),
        arch = std::env::consts::ARCH,
        webp = "1.6.0",
        moz = "libjpeg ABI 62",
        ld = "1.26",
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
    env: JNIEnv<'local>,
    _class: JClass<'local>,
) -> jstring {
    match env.new_string(libs_info()) {
        Ok(s) => s.into_raw(),
        Err(_) => std::ptr::null_mut(),
    }
}

#[no_mangle]
pub extern "C" fn Java_cc_tpys_ImageBridge_nativeVersion<'local>(
    env: JNIEnv<'local>,
    _class: JClass<'local>,
) -> jstring {
    match env.new_string(self_check()) {
        Ok(s) => s.into_raw(),
        Err(_) => std::ptr::null_mut(),
    }
}

/// 上一次调用的失败原因。调用方在 compress 返回 null 后立刻读取（同线程）。
#[no_mangle]
pub extern "C" fn Java_cc_tpys_ImageBridge_nativeLastError<'local>(
    env: JNIEnv<'local>,
    _class: JClass<'local>,
) -> jstring {
    let msg = LAST_ERR.with(|c| c.borrow().clone());
    match env.new_string(msg) {
        Ok(s) => s.into_raw(),
        Err(_) => std::ptr::null_mut(),
    }
}

/// 上一次成功调用的输出扩展名。WebP 转 JPEG / PNG 时靠它决定文件名。
#[no_mangle]
pub extern "C" fn Java_cc_tpys_ImageBridge_nativeLastExt<'local>(
    env: JNIEnv<'local>,
    _class: JClass<'local>,
) -> jstring {
    let ext = LAST_EXT.with(|c| c.borrow().clone());
    match env.new_string(ext) {
        Ok(s) => s.into_raw(),
        Err(_) => std::ptr::null_mut(),
    }
}

/// 当前这张图的处理进度（0-100）。Kotlin 侧在处理超过 3 秒时轮询它。
///
/// 故意做成无参查询而不是回调：压缩在 IO 线程上同步跑，
/// 回调要跨线程持有 JVM 引用，风险远大于收益。
#[no_mangle]
pub extern "C" fn Java_cc_tpys_ImageBridge_nativeProgress<'local>(
    _env: JNIEnv<'local>,
    _class: JClass<'local>,
) -> jint {
    compress::progress() as jint
}

/// 请求跳过当前正在处理的这张图。
///
/// 从另一个线程调用（UI 线程），只置一个原子标志；核心在阶段边界自行退出。
/// 这是唯一一个「不产生结果」的导出函数，所以没有返回值。
#[no_mangle]
pub extern "C" fn Java_cc_tpys_ImageBridge_nativeRequestSkip<'local>(
    _env: JNIEnv<'local>,
    _class: JClass<'local>,
) {
    compress::request_skip();
}

/// 每张图开始前清掉跳过标志，避免上一次的请求误伤下一张。
#[no_mangle]
pub extern "C" fn Java_cc_tpys_ImageBridge_nativeClearSkip<'local>(
    _env: JNIEnv<'local>,
    _class: JClass<'local>,
) {
    compress::reset_skip();
}

/// 单张压缩：输入已解码的 RGBA 像素（HEIC / AVIF 走这条），返回压缩后字节。
///
/// 与字节版分开的原因：这两种格式的解码必须交给 Android（系统保证支持），
/// 核心只负责缩放与编码。`icc` 可为 null —— 表示调用方已把颜色转到 sRGB 外，
/// 没有 profile 可搬。
#[no_mangle]
pub extern "C" fn Java_cc_tpys_ImageBridge_nativeCompressPixels<'local>(
    env: JNIEnv<'local>,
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
) -> jbyteArray {
    // 同字节版：入口清跳过标志，防进程级残留误伤本张（见 nativeCompressBytes 注释）
    compress::reset_skip();
    let Ok(raw) = env.convert_byte_array(&pixels) else {
        set_last("读取像素数据失败", "");
        return std::ptr::null_mut();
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
        // 这条路径不带 EXIF：HEIC 的拍摄信息在 iinf/iloc 里，未解析
        keep_exif: false,
        target_bytes: target_kb.max(0) as u64 * 1024,
        format: compress::TargetFormat::from_code(format),
        opt_png: opt_png != 0,
        webp_mode: webp_mode as u8,
        webp_method: webp_method as u8,
        sharp_yuv: sharp_yuv != 0,
        keep_icc: keep_icc != 0,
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

    match outcome {
        Ok(Ok(result)) => match env.byte_array_from_slice(&result.data) {
            Ok(arr) => {
                set_last("", result.ext);
                arr.into_raw()
            }
            Err(_) => {
                set_last("回传结果失败", "");
                std::ptr::null_mut()
            }
        },
        Ok(Err(e)) => {
            set_last(e.to_string(), "");
            std::ptr::null_mut()
        }
        Err(_) => {
            set_last("核心库异常，该图片已跳过", "");
            std::ptr::null_mut()
        }
    }
}

/// 单张压缩：输入原始字节，返回压缩后字节；失败返回 null。
///
/// 只暴露单张而不是批量，是为了让 Kotlin 侧在循环里自然上报进度、
/// 逐张取消，同时保持 JNI 边界极简（无回调对象、无跨线程生命周期）。
#[no_mangle]
pub extern "C" fn Java_cc_tpys_ImageBridge_nativeCompressBytes<'local>(
    env: JNIEnv<'local>,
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
) -> jbyteArray {
    // 入口先清一遍跳过标志：SKIP 是进程级全局量，若上一批因异常路径
    // （用户点跳过本张、或 JNI 抛异常没走到结尾的 reset）残留 true，
    // 这一批第一张会在最开始的 checkpoint(3) 立刻被判「已跳过」——
    // 表现为「开自动模式直接跳过、没输出」。每张只能消费自己的跳过请求。
    compress::reset_skip();
    let Ok(src) = env.convert_byte_array(&input) else {
        set_last("读取输入字节失败", "");
        return std::ptr::null_mut();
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
    };

    // 坏图 / 编码器内部异常都收在这里，避免 panic 穿越 FFI 直接 abort 进程
    let outcome = catch_unwind(AssertUnwindSafe(|| compress::compress_bytes(&src, &opts)));
    // 跳过标志只对当前这张有效，返回前清掉
    compress::reset_skip();

    match outcome {
        Ok(Ok(result)) => match env.byte_array_from_slice(&result.data) {
            Ok(arr) => {
                set_last("", result.ext);
                arr.into_raw()
            }
            Err(_) => {
                set_last("回传结果失败", "");
                std::ptr::null_mut()
            }
        },
        Ok(Err(e)) => {
            set_last(e.to_string(), "");
            std::ptr::null_mut()
        }
        Err(_) => {
            set_last("核心库异常，该图片已跳过", "");
            std::ptr::null_mut()
        }
    }
}
