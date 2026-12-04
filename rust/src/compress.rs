//! 图片压缩核心逻辑。
//!
//! 设计要点：
//! - 输入输出都是字节切片，不碰文件系统。CLI 与 JNI 复用同一份逻辑。
//! - JPEG 走 mozjpeg：解码侧用 DCT 缩放（1/2、1/4、1/8），编码侧用 trellis 量化。
//! - 其他格式走 image crate。
//! - EXIF 方向在像素上落地，并把 Orientation 改写为 1，避免「竖拍变侧躺」。
//! - 内存闸门：解码后的像素数超过上限直接拒绝，不让 OOM 杀掉整个进程。

use crate::icc;
use image::{DynamicImage, ImageEncoder};
use std::io::Cursor;
use std::sync::atomic::{AtomicBool, AtomicU8, Ordering};

/// 单张处理进度（0-100）。Kotlin 侧按需轮询，用于「处理超过 3 秒」的慢图。
///
/// 只用阶段粒度（解码 / 缩放 / 编码），不做逐行回调：跨线程回调会把
/// JNI 边界搞复杂，而一张图也就三个阶段，够用户判断是不是卡住了。
static PROGRESS: AtomicU8 = AtomicU8::new(0);

/// 「跳过当前这张」的请求标志。
///
/// 压缩在 IO 线程上同步阻塞，外部没法中断正在跑的 JNI 调用，
/// 只能让核心自己在阶段之间看一眼这个标志。粒度就是「解码后 / 缩放后 / 每轮编码后」，
/// 最坏情况多等一轮编码（通常几十毫秒，极端大图 1~2 秒）。
static SKIP: AtomicBool = AtomicBool::new(false);

pub fn progress() -> u8 {
    PROGRESS.load(Ordering::Relaxed)
}

/// 请求跳过当前正在处理的图。每张图开始前由调用方清掉。
pub fn request_skip() {
    SKIP.store(true, Ordering::Relaxed);
}

pub fn reset_skip() {
    SKIP.store(false, Ordering::Relaxed);
}

fn stage(p: u8) {
    PROGRESS.store(p, Ordering::Relaxed);
}

/// 标记阶段并检查跳过请求；被请求跳过时立刻返回，交由上层记一条「已跳过」。
fn checkpoint(p: u8) -> Result<(), Error> {
    stage(p);
    if SKIP.load(Ordering::Relaxed) {
        return Err(Error::Skipped);
    }
    Ok(())
}

/// 目标输出格式。Original 表示跟随输入格式。
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum TargetFormat {
    Original,
    Jpeg,
    Png,
    Webp,
}

impl TargetFormat {
    pub fn from_code(code: i32) -> Self {
        match code {
            1 => TargetFormat::Jpeg,
            2 => TargetFormat::Png,
            3 => TargetFormat::Webp,
            _ => TargetFormat::Original,
        }
    }
}

#[derive(Debug, Clone, Copy)]
pub struct Options {
    /// 质量 1-100（PNG 无损，此项只影响有损格式）
    pub quality: u8,
    /// 最大宽度，0 表示不限
    pub max_w: u32,
    /// 最大高度，0 表示不限
    pub max_h: u32,
    /// 解码像素上限（宽×高）。0 表示按输入格式取默认档（见 `pixel_cap`）。
    /// 这是防 OOM 的闸门，调用方只能收紧，不能超过格式上限
    pub max_pixels: u32,
    /// 是否保留原始 EXIF（拍摄时间、机型、GPS 等）
    pub keep_exif: bool,
    /// 目标体积上限（字节），0 表示不限。仅对有损格式生效
    pub target_bytes: u64,
    /// 输出格式
    pub format: TargetFormat,
    /// PNG 输出后用 oxipng 再跑一遍无损优化（体积通常再降 5~15%，耗时略增）
    pub opt_png: bool,
    /// WebP 编码模式：0 有损(quality) / 1 近无损(near-lossless) / 2 无损 / 3 自动。
    /// 近无损像素近似一致、比纯无损小得多，适合截图/文字；照片仍可能变大。
    /// 自动(3)按内容判别：图形走近无损、照片走有损，并带体积回退护栏。
    pub webp_mode: u8,
    /// WebP 编码力度（libwebp method）：4 = 默认均衡，6 = 最强搜索（更慢）。
    /// 与 sharp_yuv 彼此独立：method 管体积/速度，sharp_yuv 管色度精度/画质。
    pub webp_method: u8,
    /// 有损模式启用 sharp_yuv：RGB→YUV 用更精确的转换，画质更好，
    /// 但实测体积可能略增（不是省体积的旋钮）。近无损/无损档 libwebp 忽略此位。
    pub sharp_yuv: bool,
    /// 把输入的 ICC 色彩配置原样搬到输出（见 icc 模块）。默认关闭：
    /// 浏览器 canvas 路径天然丢 ICC，去掉可明显缩小体积；广色域照片需手动开回。
    pub keep_icc: bool,
}

impl Default for Options {
    fn default() -> Self {
        Self {
            quality: 80,
            max_w: 0,
            max_h: 0,
            max_pixels: 0,
            keep_exif: false,
            target_bytes: 0,
            format: TargetFormat::Original,
            opt_png: true,
            webp_mode: 0,
            webp_method: 4,
            sharp_yuv: false,
            keep_icc: false,
        }
    }
}

impl Options {
    /// 实际生效的解码像素上限。
    ///
    /// `max_pixels` 为 0 时取该格式的默认档；显式给出时与格式上限取小。
    /// 上限是安全阀，不允许调用方调高——1 亿像素的 PNG 在 4GB 手机上
    /// 就是一次必现的 OOM，这不是参数能救回来的。
    pub fn limit_for(&self, fmt: OutFormat) -> u64 {
        let cap = pixel_cap(fmt);
        match self.max_pixels {
            0 => cap,
            n => (n as u64).min(cap),
        }
    }
}

/// 各输入格式的解码像素上限（宽×高）。
///
/// 这条线卡的是「解码后真正驻留的像素」，不是原图像素：`compress_jpeg` 会先按
/// 目标尺寸选 DCT 档位，1 亿像素的图缩到 800 宽只解 1/8（约 1.5MP，14MB 峰值），
/// 根本碰不到上限。只有「保持原尺寸」时解码像素才等于原图像素。
///
/// 峰值经验值约 12 字节/像素（解码缓冲 + 系数 + 编码输入拷贝各一份）：
/// 50MP 约 590MB，40MP 约 480MB。再往上，8GB 机型的 native 堆就开始赌运气了。
///
/// - JPEG：超限不报错，降一档 DCT（1/2）继续，输出尺寸跟着变小。
/// - PNG / WebP：没有任何降档能力，必须整幅解出再缩，超限只能拒绝。
pub fn pixel_cap(fmt: OutFormat) -> u64 {
    match fmt {
        OutFormat::Jpeg => 50_000_000,
        OutFormat::Png | OutFormat::Webp => 40_000_000,
    }
}

#[derive(Debug)]
pub struct Compressed {
    pub data: Vec<u8>,
    pub width: u32,
    pub height: u32,
    pub src_width: u32,
    pub src_height: u32,
    /// 输出扩展名（不含点）。WebP 带透明会被转成 PNG，因此由核心决定
    pub ext: &'static str,
}

#[derive(Debug)]
pub enum Error {
    Decode(String),
    Encode(String),
    Unsupported,
    Resize(String),
    /// 解码像素超出该格式的安全上限。带上上限值，用户才知道差多少
    TooLarge { w: u32, h: u32, cap: u64 },
    /// 用户主动要求跳过当前这张
    Skipped,
}

impl std::fmt::Display for Error {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        match self {
            Error::Decode(e) => write!(f, "解码失败：{e}"),
            Error::Encode(e) => write!(f, "编码失败：{e}"),
            Error::Unsupported => write!(f, "不支持的格式"),
            Error::Resize(e) => write!(f, "缩放失败：{e}"),
            Error::TooLarge { w, h, cap } => write!(
                f,
                "图片过大（{w}×{h}，约 {} 万像素），超出 {} 万像素上限",
                *w as u64 * *h as u64 / 10_000,
                *cap / 10_000
            ),
            Error::Skipped => write!(f, "已跳过"),
        }
    }
}

/// 输出目标格式，由输入格式决定。
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum OutFormat {
    Jpeg,
    Png,
    Webp,
}

impl OutFormat {
    pub fn ext(self) -> &'static str {
        match self {
            OutFormat::Jpeg => "jpg",
            OutFormat::Png => "png",
            OutFormat::Webp => "webp",
        }
    }
}

pub fn sniff(bytes: &[u8]) -> Option<OutFormat> {
    if bytes.len() < 12 {
        return None;
    }
    if bytes[0] == 0xFF && bytes[1] == 0xD8 {
        return Some(OutFormat::Jpeg);
    }
    if &bytes[0..8] == b"\x89PNG\r\n\x1a\n" {
        return Some(OutFormat::Png);
    }
    if &bytes[0..4] == b"RIFF" && &bytes[8..12] == b"WEBP" {
        return Some(OutFormat::Webp);
    }
    None
}

/// 只读文件头取尺寸，不解码像素。用于 UI 预判与内存闸门。
pub fn probe(bytes: &[u8]) -> Option<(u32, u32, OutFormat)> {
    let fmt = sniff(bytes)?;
    match fmt {
        OutFormat::Jpeg => {
            let dec = mozjpeg::Decompress::new_mem(bytes).ok()?;
            Some((dec.width() as u32, dec.height() as u32, fmt))
        }
        _ => {
            let reader = image::ImageReader::new(Cursor::new(bytes))
                .with_guessed_format()
                .ok()?;
            let (w, h) = reader.into_dimensions().ok()?;
            Some((w, h, fmt))
        }
    }
}

// ---------------------------------------------------------------- 缩放

/// 等比缩放到不超过 (max_w, max_h)，绝不放大。任一维为 0 表示该维不限。
fn fit_dims(w: u32, h: u32, max_w: u32, max_h: u32) -> (u32, u32) {
    if max_w == 0 && max_h == 0 {
        return (w, h);
    }
    let mut s = 1.0f64;
    if max_w > 0 && w > max_w {
        s = s.min(max_w as f64 / w as f64);
    }
    if max_h > 0 && h > max_h {
        s = s.min(max_h as f64 / h as f64);
    }
    if s >= 1.0 {
        return (w, h);
    }
    let nw = ((w as f64 * s).round() as u32).max(1);
    let nh = ((h as f64 * s).round() as u32).max(1);
    (nw, nh)
}

/// WebP 单边上限 16383（libwebp 的宽高字段各 14 位）。
///
/// 超出时编码器直接报错而不是警告，所以必须在缩放阶段就等比压下来。
/// 1 亿像素的原图若长宽比很扁（20000×5033），就会撞上这条限制。
fn clamp_webp_dims(w: u32, h: u32) -> (u32, u32) {
    const MAX: u32 = 16_383;
    let m = w.max(h);
    if m <= MAX {
        return (w, h);
    }
    let s = MAX as f64 / m as f64;
    (
        ((w as f64 * s).round() as u32).max(1),
        ((h as f64 * s).round() as u32).max(1),
    )
}

/// 等比缩放（SIMD），缓冲区原地接管，避免整份克隆。
fn resize_owned(
    img: DynamicImage,
    max_w: u32,
    max_h: u32,
    filter: fast_image_resize::FilterType,
) -> Result<DynamicImage, Error> {
    use fast_image_resize::{images::Image as FirImage, PixelType, ResizeAlg, ResizeOptions, Resizer};

    let (w, h) = (img.width(), img.height());
    let (nw, nh) = fit_dims(w, h, max_w, max_h);
    if nw == w && nh == h {
        return Ok(img);
    }

    // 直接吃掉像素缓冲：12MP 图中这一条就省下 36MB 峰值内存。
    // 灰度/灰度+alpha 保持原通道数，否则灰度 PNG 会被撑成三倍大的 RGB。
    let (buf, pixel) = match img {
        DynamicImage::ImageLuma8(b) => (b.into_raw(), PixelType::U8),
        DynamicImage::ImageLumaA8(b) => (b.into_raw(), PixelType::U8x2),
        DynamicImage::ImageRgb8(b) => (b.into_raw(), PixelType::U8x3),
        DynamicImage::ImageRgba8(b) => (b.into_raw(), PixelType::U8x4),
        other => {
            if other.color().has_alpha() {
                (other.to_rgba8().into_raw(), PixelType::U8x4)
            } else {
                (other.to_rgb8().into_raw(), PixelType::U8x3)
            }
        }
    };

    let src = FirImage::from_vec_u8(w, h, buf, pixel)
        .map_err(|e| Error::Resize(format!("{e:?}")))?;
    let mut dst = FirImage::new(nw, nh, pixel);

    let mut resizer = Resizer::new();
    let opts = ResizeOptions::new().resize_alg(ResizeAlg::Convolution(filter));
    resizer
        .resize(&src, &mut dst, &opts)
        .map_err(|e| Error::Resize(format!("{e:?}")))?;

    let raw = dst.into_vec();
    let out = match pixel {
        PixelType::U8 => image::GrayImage::from_raw(nw, nh, raw).map(DynamicImage::ImageLuma8),
        PixelType::U8x2 => {
            image::GrayAlphaImage::from_raw(nw, nh, raw).map(DynamicImage::ImageLumaA8)
        }
        PixelType::U8x4 => image::RgbaImage::from_raw(nw, nh, raw).map(DynamicImage::ImageRgba8),
        _ => image::RgbImage::from_raw(nw, nh, raw).map(DynamicImage::ImageRgb8),
    };
    out.ok_or_else(|| Error::Resize("缓冲区尺寸不符".into()))
}

// ---------------------------------------------------------------- EXIF

fn rd16(b: &[u8], le: bool) -> u16 {
    if le { u16::from_le_bytes([b[0], b[1]]) } else { u16::from_be_bytes([b[0], b[1]]) }
}

fn rd32(b: &[u8], le: bool) -> u32 {
    if le {
        u32::from_le_bytes([b[0], b[1], b[2], b[3]])
    } else {
        u32::from_be_bytes([b[0], b[1], b[2], b[3]])
    }
}

/// 在 TIFF 结构里找 Orientation 条目，返回 (小端标记, 值字段在 tiff 内的偏移)。
///
/// 刻意不用现成的 EXIF 库：相机与各类 App 写出的 EXIF 常有越界的 next-IFD
/// 指针或多余字节，严格解析器会整份拒绝，而我们只需要 IFD0 里的一个 SHORT。
fn find_orientation(tiff: &[u8]) -> Option<(bool, usize)> {
    if tiff.len() < 8 {
        return None;
    }
    let le = match &tiff[0..2] {
        b"II" => true,
        b"MM" => false,
        _ => return None,
    };
    let ifd = rd32(&tiff[4..8], le) as usize;
    if ifd + 2 > tiff.len() {
        return None;
    }
    let count = rd16(&tiff[ifd..ifd + 2], le).min(512) as usize;
    let mut p = ifd + 2;
    for _ in 0..count {
        if p + 12 > tiff.len() {
            return None;
        }
        if rd16(&tiff[p..p + 2], le) == 0x0112 {
            return Some((le, p + 8));
        }
        p += 12;
    }
    None
}

/// EXIF 里的 APP1 载荷（从 "Exif\0\0" 开始）。
fn exif_payload(input: &[u8]) -> Option<&[u8]> {
    let (s, e) = exif_app1_range(input)?;
    let payload = input.get(s + 4..e)?;
    if payload.len() > 6 && &payload[0..6] == b"Exif\0\0" {
        Some(payload)
    } else {
        None
    }
}

/// 读 EXIF Orientation（1-8），读不到就按 1 处理。
fn exif_orientation(input: &[u8]) -> u16 {
    let Some(payload) = exif_payload(input) else {
        return 1;
    };
    let tiff = &payload[6..];
    let Some((le, off)) = find_orientation(tiff) else {
        return 1;
    };
    if off + 2 > tiff.len() {
        return 1;
    }
    let v = rd16(&tiff[off..off + 2], le);
    if (1..=8).contains(&v) { v } else { 1 }
}

/// 把方向落到像素上。必须在编码前做，且做完要把 Orientation 改成 1，
/// 否则同一个文件会被旋转两次。
fn apply_orientation(img: DynamicImage, o: u16) -> DynamicImage {
    match o {
        2 => img.fliph(),
        3 => img.rotate180(),
        4 => img.flipv(),
        5 => img.rotate90().fliph(),   // 沿主对角线翻转
        6 => img.rotate90(),           // 竖拍最常见的一档
        7 => img.rotate270().fliph(),  // 沿副对角线翻转
        8 => img.rotate270(),
        _ => img,
    }
}

/// 在原始字节里定位 APP1/Exif 段，返回含 marker 的完整区间。
fn exif_app1_range(bytes: &[u8]) -> Option<(usize, usize)> {
    if bytes.len() < 4 || bytes[0] != 0xFF || bytes[1] != 0xD8 {
        return None;
    }
    let mut i = 2usize;
    while i + 4 <= bytes.len() {
        if bytes[i] != 0xFF {
            return None;
        }
        let marker = bytes[i + 1];
        // 无长度字段的标记
        if marker == 0x01 || (0xD0..=0xD7).contains(&marker) {
            i += 2;
            continue;
        }
        if marker == 0xDA || marker == 0xD9 {
            return None; // 到 SOS/EOI 之前都没找到
        }
        let len = u16::from_be_bytes([bytes[i + 2], bytes[i + 3]]) as usize;
        if len < 2 || i + 2 + len > bytes.len() {
            return None;
        }
        if marker == 0xE1 && bytes.get(i + 4..i + 10) == Some(b"Exif\0\0") {
            return Some((i, i + 2 + len));
        }
        i += 2 + len;
    }
    None
}

/// 把 APP1 里的 Orientation 改成 1。只动 TIFF IFD0 中该条目的值字段。
fn patch_orientation_to_one(payload: &mut [u8]) {
    if payload.len() < 14 || &payload[0..6] != b"Exif\0\0" {
        return;
    }
    let (le, off) = match find_orientation(&payload[6..]) {
        Some(v) => v,
        None => return,
    };
    let base = 6 + off;
    if base + 2 > payload.len() {
        return;
    }
    let one: [u8; 2] = if le { [1, 0] } else { [0, 1] };
    payload[base] = one[0];
    payload[base + 1] = one[1];
}

/// 把 EXIF 段插回 JPEG 输出。插在 APP0 之后、其余段之前，符合常见布局。
fn splice_exif(out: &mut Vec<u8>, app1: &[u8]) {
    if out.len() < 4 || app1.is_empty() {
        return;
    }
    let mut pos = 2usize; // 跳过 SOI
    // 跳过紧邻的 APP0(JFIF)
    if out.len() > 4 && out[2] == 0xFF && out[3] == 0xE0 {
        let len = u16::from_be_bytes([out[4], out[5]]) as usize;
        if 2 + 2 + len <= out.len() {
            pos = 2 + 2 + len;
        }
    }
    let mut merged = Vec::with_capacity(out.len() + app1.len());
    merged.extend_from_slice(&out[..pos]);
    merged.extend_from_slice(app1);
    merged.extend_from_slice(&out[pos..]);
    *out = merged;
}

// ---------------------------------------------------------------- JPEG

fn compress_jpeg(input: &[u8], opts: &Options) -> Result<Compressed, Error> {
    let mut dec =
        mozjpeg::Decompress::new_mem(input).map_err(|e| Error::Decode(e.to_string()))?;
    let (sw, sh) = (dec.width() as u32, dec.height() as u32);
    if sw == 0 || sh == 0 {
        return Err(Error::Decode("尺寸为 0".into()));
    }
    let limit = opts.limit_for(OutFormat::Jpeg);

    // 方向为转置档（5-8）时像素宽高与显示宽高互换，尺寸限制必须按「显示方向」
    // 判定，否则竖拍照片会缩错边（3000×2000 配 EXIF=6 应按 2000×3000 去限）。
    let orientation = exif_orientation(input);
    let transposed = matches!(orientation, 5..=8);
    let (mw, mh) = if transposed {
        (opts.max_h, opts.max_w)
    } else {
        (opts.max_w, opts.max_h)
    };
    let (tw, th) = fit_dims(sw, sh, mw, mh);

    // 选 DCT 档位：从最低清档（1/8）往上找第一个「解码后仍不小于目标」的档位，
    // 这样解码的像素数最少，剩下的差额交给 SIMD 缩放补齐。
    let mut n = 8u8;
    for cand in [1u8, 2, 4, 8] {
        let dw = (sw as u64 * cand as u64 / 8).max(1);
        let dh = (sh as u64 * cand as u64 / 8).max(1);
        if dw >= tw as u64 && dh >= th as u64 {
            n = cand;
            break;
        }
    }
    if limit > 0 {
        loop {
            let dw = (sw as u64 * n as u64 / 8).max(1);
            let dh = (sh as u64 * n as u64 / 8).max(1);
            if dw * dh <= limit {
                break;
            }
            match n {
                8 => n = 4,
                4 => n = 2,
                2 => n = 1,
                _ => {
                    return Err(Error::TooLarge { w: sw, h: sh, cap: limit });
                }
            }
        }
    }
    // 闸门降档后目标尺寸不能超过解码尺寸
    let (tw, th) = {
        let dw = (sw as u64 * n as u64 / 8).max(1) as u32;
        let dh = (sh as u64 * n as u64 / 8).max(1) as u32;
        (tw.min(dw).max(1), th.min(dh).max(1))
    };

    // 4 分量 = CMYK/YCCK。libjpeg 不支持 CMYK→RGB 直接转换，
    // 走 JCS_RGB 会触发 JERR_CONVERSION_NOTIMPL 把进程带走，必须单独处理。
    let ncomp = dec.components().len();
    let is_cmyk = ncomp == 4;
    let is_gray = ncomp == 1;

    dec.scale(n);
    let mut started = if is_cmyk {
        dec.to_colorspace(mozjpeg::ColorSpace::JCS_CMYK)
    } else if is_gray {
        dec.to_colorspace(mozjpeg::ColorSpace::JCS_GRAYSCALE)
    } else {
        dec.rgb()
    }
    .map_err(|e| Error::Decode(e.to_string()))?;
    let (dw, dh) = (started.width() as u32, started.height() as u32);
    let raw = started
        .read_scanlines::<u8>()
        .map_err(|e| Error::Decode(e.to_string()))?;

    // 灰度：把 profile 曲线直接烘进像素，输出就是 sRGB 数值。
    // 保持单通道不转 RGB —— 灰度 JPEG 的熵编码只有一个通道，转成立体三通道
    // 白多出 Cb/Cr 两份常数，体积要涨 2% 左右。
    //
    // 这一步与「保留 ICC」开关无关：它不是搬标签，是修正数值。不做的话，
    // 那些从 Photoshop 导出的扫描件（Dot Gain 15% 之类）会整体偏暗。
    let (img, gray_baked) = if is_gray {
        let lut = icc::extract(input, OutFormat::Jpeg).and_then(|p| icc::gray_to_srgb_lut(&p));
        let mut gray = raw;
        if let Some(l) = &lut {
            for v in gray.iter_mut() {
                *v = l[*v as usize];
            }
        }
        let g = image::GrayImage::from_raw(dw, dh, gray)
            .ok_or_else(|| Error::Decode("像素缓冲区尺寸不符".into()))?;
        (DynamicImage::ImageLuma8(g), lut.is_some())
    } else {
        let rgb = if is_cmyk { cmyk_to_rgb(&raw) } else { raw };
        let img = image::RgbImage::from_raw(dw, dh, rgb)
            .ok_or_else(|| Error::Decode("像素缓冲区尺寸不符".into()))?;
        (DynamicImage::ImageRgb8(img), false)
    };
    checkpoint(45)?;

    let img = resize_owned(img, tw, th, fast_image_resize::FilterType::Lanczos3)?;
    checkpoint(68)?;

    // 方向校正必须无条件执行：关掉「保留 EXIF」只是不写元数据，
    // 若同时跳过旋转，竖拍照片就会侧躺（输出里已经没有 Orientation 可依赖）。
    let img = apply_orientation(img, orientation);
    checkpoint(78)?;

    // 截图/彩色文字走 4:4:4，照片走 4:2:0。只判一次，质量二分时不重算。
    let fff = img.as_luma8().is_none() && needs_full_chroma(&img);
    let (mut data, img) = encode_under_target(img, opts.target_bytes, opts.quality, |im, q| {
        let (w, h) = (im.width(), im.height());
        match im.as_luma8() {
            Some(l) => encode_jpeg_gray(l.as_raw(), w, h, q),
            None => {
                let raw = im.to_rgb8().into_raw();
                encode_jpeg(&raw, w, h, q, fff)
            }
        }
    })?;
    let (w, h) = (img.width(), img.height());

    if opts.keep_exif && data.len() >= 6 {
        if let Some((s, e)) = exif_app1_range(input) {
            let mut app1 = input[s..e].to_vec();
            if app1.len() > 10 {
                patch_orientation_to_one(&mut app1[4..]); // 跳过 marker 与长度字段
                splice_exif(&mut data, &app1);
            }
        }
    }
    // ICC 必须紧跟 SOI，所以放在 EXIF 之后再插一次到最前面。
    // 灰度曲线已经烘进像素时不再写：那份 GRAY profile 描述的是旧数值。
    if opts.keep_icc && !gray_baked {
        if let Some(profile) = icc::extract(input, OutFormat::Jpeg) {
            icc::splice_jpeg(&mut data, &profile);
        }
    }

    Ok(Compressed {
        data,
        width: w,
        height: h,
        src_width: sw,
        src_height: sh,
        ext: "jpg",
    })
}

/// CMYK/YCCK → RGB。
///
/// JPEG 里的 CMYK 分量是「反相」存储的（255 表示无油墨），
/// libjpeg 原样透出，所以这里用经典乘法模型：`R = C*K/255`。
fn cmyk_to_rgb(src: &[u8]) -> Vec<u8> {
    let mut out = Vec::with_capacity(src.len() / 4 * 3);
    for px in src.chunks_exact(4) {
        let k = px[3] as u32;
        out.push((px[0] as u32 * k / 255) as u8);
        out.push((px[1] as u32 * k / 255) as u8);
        out.push((px[2] as u32 * k / 255) as u8);
    }
    out
}

/// 把灰度 profile 的色调曲线烘进像素：`存储值 → sRGB 编码值`。
///
/// 烘过之后像素已经是 sRGB 数值，那个 GRAY profile 必须丢掉 —— 留着会让
/// 解码端以为还是原来的打印曲线，再解释一次就变成双重提亮。
fn bake_gray_curve(img: DynamicImage, lut: &[u8; 256]) -> DynamicImage {
    match img {
        DynamicImage::ImageLuma8(mut b) => {
            for p in b.pixels_mut() {
                p.0[0] = lut[p.0[0] as usize];
            }
            DynamicImage::ImageLuma8(b)
        }
        DynamicImage::ImageLumaA8(mut b) => {
            for p in b.pixels_mut() {
                p.0[0] = lut[p.0[0] as usize];
            }
            DynamicImage::ImageLumaA8(b)
        }
        other => other,
    }
}

/// 判断这张图是不是「色度敏感」的截图类图像：彩色文字、UI、图表、纯色 logo。
///
/// 这类图用默认的 4:2:0 会把色度分辨率砍半，彩色边缘糊出一圈毛边；换 4:4:4
/// 体积只多 10% 左右，观感差别明显。照片正好反过来——平坦区域少、色度过渡连续，
/// 两条判据都不满足，继续走 4:2:0 不吃亏。
///
/// 采样步长按「最长边压到 256」算：100MP 的图也只走 6 万个点，不会因为判个色度
/// 就把整幅图再扫一遍。步长大于 1 时相邻采样点跨了像素，边缘强度会略偏大，
/// 但这只影响阈值附近的少数图，代价可控。
/// 内容判别采样：返回 (平坦区占比, 色度边缘比)。
///
/// 抽成公共函数供两处复用，采样逻辑只写一遍：
/// - JPEG 路径的 `needs_full_chroma` 用阈值 0.55 / 0.25，误判代价只是多 10% 体积；
/// - WebP 自动模式的 `is_graphic_for_webp` 用更保守的 0.65 / 0.30，
///   因为照片误判成图形走 near-lossless 会导致体积暴涨数倍，代价高得多。
fn content_scores(img: &DynamicImage) -> (f32, f32) {
    let rgb = img.to_rgb8();
    let (w, h) = (rgb.width() as usize, rgb.height() as usize);
    if w < 16 || h < 16 {
        return (0.0, 0.0);
    }
    let p = rgb.as_raw();
    let step = ((w.max(h) as f32 / 256.0).ceil() as usize).max(1);

    // 整数版 YCbCr。Cb/Cr 放大 1000 倍只为留精度，判据只看相对大小。
    let at = |x: usize, y: usize| -> (i32, i32, i32) {
        let i = (y * w + x) * 3;
        let (r, g, b) = (p[i] as i32, p[i + 1] as i32, p[i + 2] as i32);
        let yv = (r * 299 + g * 587 + b * 114) / 1000;
        let cb = (-16874 * r - 33126 * g + 50_000 * b) / 1000;
        let cr = (50_000 * r - 41869 * g - 8131 * b) / 1000;
        (yv, cb, cr)
    };

    let (mut edge, mut chroma_edge, mut flat, mut total) = (0usize, 0usize, 0usize, 0usize);
    let mut y = 0usize;
    while y + step < h {
        let mut x = 0usize;
        while x + step < w {
            let c = at(x, y);
            let rx = at(x + step, y);
            let dn = at(x, y + step);
            let dy = (rx.0 - c.0).abs().max((dn.0 - c.0).abs());
            let dc = ((rx.1 - c.1).abs() + (rx.2 - c.2).abs())
                .max((dn.1 - c.1).abs() + (dn.2 - c.2).abs());
            if dy > 24 {
                edge += 1;
                if dc > 18 {
                    chroma_edge += 1;
                }
            } else if dy < 5 && dc < 5 {
                flat += 1;
            }
            total += 1;
            x += step;
        }
        y += step;
    }
    if total == 0 || edge == 0 {
        return (0.0, 0.0);
    }
    (
        flat as f32 / total as f32,
        chroma_edge as f32 / edge as f32,
    )
}

/// JPEG 色度采样判定（门槛宽松）。实测分布：照片平坦区占 22% 左右，
/// UI 截图 / 图表都在 90% 以上，中间是空的。阈值 0.55 宁可漏判
/// （照片误走 4:4:4 只是多 10% 体积），也不错判成 4:2:0（彩色文字糊掉没得救）。
fn needs_full_chroma(img: &DynamicImage) -> bool {
    let (flat, chroma_edge) = content_scores(img);
    flat > 0.55 && chroma_edge > 0.25
}

/// WebP 自动模式的「图形/截图」判定（门槛保守，但分级）。
///
/// 关键实测：照片的 chroma_edge 恒在 0.1 以下（自然图像色度边缘稀疏），
/// 而 UI 截图 / 文档 / 图表的 chroma_edge 接近 1.0（彩色文字、色块边缘密集）。
/// 这是一个比 flat 更干净的判别轴。
///
/// 原判据 `flat>0.65 && chroma_edge>0.30` 对**密集文字截图**失效：采样步长下
/// dy 落在 5..24 中间地带的点既不算边缘也不算平坦，flat 被压到 0.4，
/// 明明是文档截图却被判成照片、走有损——用户看到的「自动档没保住锐利」。
///
/// 分级：chroma_edge 极高（>0.85）时基本可断定是图形，flat 门槛放宽到 0.30；
/// chroma_edge 中低时仍要求 flat>0.65。照片 chroma_edge 极低，两条都进不去，
/// 误判成图形（near-lossless 暴涨）的风险依旧被挡住。
fn is_graphic_for_webp(img: &DynamicImage) -> bool {
    let (flat, chroma_edge) = content_scores(img);
    if chroma_edge > 0.85 {
        return flat > 0.30;
    }
    flat > 0.65 && chroma_edge > 0.30
}

fn encode_jpeg(raw: &[u8], w: u32, h: u32, quality: u8, full_chroma: bool) -> Result<Vec<u8>, Error> {
    let mut comp = mozjpeg::Compress::new(mozjpeg::ColorSpace::JCS_RGB);
    comp.set_size(w as usize, h as usize);
    comp.set_quality(quality.clamp(1, 100) as f32);
    // 默认 4:2:0 对照片够用，但彩色文字和 UI 边缘会糊出彩边。
    // 截图类走 4:4:4：色度全保留，体积只大 10% 上下。
    if full_chroma {
        comp.set_chroma_sampling_pixel_sizes((1, 1), (1, 1));
    }
    // 渐进式：同质量下通常再小 3~8%，Android 4.0+ 全支持
    comp.set_progressive_mode();
    let mut started = comp
        .start_compress(Vec::new())
        .map_err(|e| Error::Encode(e.to_string()))?;
    started
        .write_scanlines(raw)
        .map_err(|e| Error::Encode(e.to_string()))?;
    started.finish().map_err(|e| Error::Encode(e.to_string()))
}

/// 单通道 JPEG 编码。灰度图专用：只有亮度分量，省掉两份常数色度。
fn encode_jpeg_gray(raw: &[u8], w: u32, h: u32, quality: u8) -> Result<Vec<u8>, Error> {
    let mut comp = mozjpeg::Compress::new(mozjpeg::ColorSpace::JCS_GRAYSCALE);
    comp.set_size(w as usize, h as usize);
    comp.set_quality(quality.clamp(1, 100) as f32);
    comp.set_progressive_mode();
    let mut started = comp
        .start_compress(Vec::new())
        .map_err(|e| Error::Encode(e.to_string()))?;
    started
        .write_scanlines(raw)
        .map_err(|e| Error::Encode(e.to_string()))?;
    started.finish().map_err(|e| Error::Encode(e.to_string()))
}

// ---------------------------------------------------------------- 其他格式

/// 用 mozjpeg 解 JPEG，供「JPEG → WebP / PNG」转格式路径使用。
///
/// 与 `compress_jpeg` 的选择保持一致：按目标尺寸挑 DCT 缩放档（1/2、1/4、1/8），
/// 解码像素数最少；灰度保持单通道（转三通道的熵编码要白涨约 2%），CMYK 先转 RGB。
/// EXIF 方向与 ICC 曲线不在这里处理，由调用方统一做。
fn decode_jpeg_for_convert(
    input: &[u8],
    out_fmt: OutFormat,
    mw: u32,
    mh: u32,
    limit: u64,
) -> Result<(DynamicImage, u32, u32), Error> {
    let mut dec =
        mozjpeg::Decompress::new_mem(input).map_err(|e| Error::Decode(e.to_string()))?;
    let (sw, sh) = (dec.width() as u32, dec.height() as u32);
    if sw == 0 || sh == 0 {
        return Err(Error::Decode("尺寸为 0".into()));
    }

    // 先按显示方向算出目标尺寸，再挑「解码后仍不小于目标」的最小档
    let (tw, th) = fit_dims(sw, sh, mw, mh);
    let (tw, th) = if out_fmt == OutFormat::Webp {
        clamp_webp_dims(tw, th)
    } else {
        (tw, th)
    };
    let mut n = 8u8;
    for cand in [1u8, 2, 4, 8] {
        let dw = (sw as u64 * cand as u64 / 8).max(1);
        let dh = (sh as u64 * cand as u64 / 8).max(1);
        if dw >= tw as u64 && dh >= th as u64 {
            n = cand;
            break;
        }
    }
    if limit > 0 {
        loop {
            let dw = (sw as u64 * n as u64 / 8).max(1);
            let dh = (sh as u64 * n as u64 / 8).max(1);
            if dw * dh <= limit {
                break;
            }
            match n {
                8 => n = 4,
                4 => n = 2,
                2 => n = 1,
                _ => {
                    return Err(Error::TooLarge { w: sw, h: sh, cap: limit });
                }
            }
        }
    }

    // 4 分量 = CMYK/YCCK。libjpeg 不支持 CMYK→RGB 直接转换，
    // 走 JCS_RGB 会触发 JERR_CONVERSION_NOTIMPL 把进程带走，必须单独处理。
    let ncomp = dec.components().len();
    let is_cmyk = ncomp == 4;
    let is_gray = ncomp == 1;
    dec.scale(n);
    let mut started = if is_cmyk {
        dec.to_colorspace(mozjpeg::ColorSpace::JCS_CMYK)
    } else if is_gray {
        dec.to_colorspace(mozjpeg::ColorSpace::JCS_GRAYSCALE)
    } else {
        dec.rgb()
    }
    .map_err(|e| Error::Decode(e.to_string()))?;
    let (dw, dh) = (started.width() as u32, started.height() as u32);
    let raw = started
        .read_scanlines::<u8>()
        .map_err(|e| Error::Decode(e.to_string()))?;

    let img = if is_gray {
        image::GrayImage::from_raw(dw, dh, raw).map(DynamicImage::ImageLuma8)
    } else {
        let rgb = if is_cmyk { cmyk_to_rgb(&raw) } else { raw };
        image::RgbImage::from_raw(dw, dh, rgb).map(DynamicImage::ImageRgb8)
    }
    .ok_or_else(|| Error::Decode("像素缓冲区尺寸不符".into()))?;

    Ok((img, sw, sh))
}

fn compress_generic(
    input: &[u8],
    in_fmt: OutFormat,
    out_fmt: OutFormat,
    opts: &Options,
) -> Result<Compressed, Error> {
    let limit = opts.limit_for(in_fmt);
    // 只有 JPEG 的方向写在 APP1 里；PNG/WebP 的 eXIf 块结构不同，暂不解析
    let orientation = if in_fmt == OutFormat::Jpeg {
        exif_orientation(input)
    } else {
        1
    };
    let transposed = matches!(orientation, 5..=8);
    let (mw, mh) = if transposed {
        (opts.max_h, opts.max_w)
    } else {
        (opts.max_w, opts.max_h)
    };

    // JPEG 转格式（→ WebP / PNG）也交给 mozjpeg：一是把 image 里整套 zune-jpeg
    // 从依赖中摘掉（so 省约 144KB），二是能复用 DCT 缩放档，大图解码又快又省内存。
    let (img, sw, sh) = if in_fmt == OutFormat::Jpeg {
        decode_jpeg_for_convert(input, out_fmt, mw, mh, limit)?
    } else {
        let img = image::load_from_memory(input).map_err(|e| Error::Decode(e.to_string()))?;
        let (sw, sh) = (img.width(), img.height());
        // PNG / WebP 必须整幅解码，闸门按输入格式分档
        if limit > 0 && sw as u64 * sh as u64 > limit {
            return Err(Error::TooLarge { w: sw, h: sh, cap: limit });
        }
        (img, sw, sh)
    };
    checkpoint(45)?;

    let (tw, th) = fit_dims(sw, sh, mw, mh);
    // WebP 的宽高字段只有 14 位，单边超 16383 编码器直接报错。
    // 在缩放之前夹住，让同一趟重采样把尺寸一次降到位，不必二次缩放。
    let (tw, th) = if out_fmt == OutFormat::Webp {
        clamp_webp_dims(tw, th)
    } else {
        (tw, th)
    };

    // 有损输出用 Lanczos3（细节保留好）；PNG 用 Box（面积平均）：
    // Lanczos 的振铃会在纯色边界造出渐变噪点，无损编码体积不降反升（实测到 214%）。
    let filter = if out_fmt == OutFormat::Png {
        fast_image_resize::FilterType::Box
    } else {
        fast_image_resize::FilterType::Lanczos3
    };
    let has_alpha = img.color().has_alpha();
    let mut img = resize_owned(img, tw, th, filter)?;
    img = apply_orientation(img, orientation);
    let (w, h) = (img.width(), img.height());
    checkpoint(68)?;

    // 灰度源：把色调曲线烘进像素，输出就成了 sRGB 数值。
    //
    // 与「保留 ICC」无关 —— 这一步修正的是数值，不是搬标签。不烘的话，GRAY
    // profile 会被贴到三通道文件上（WebP 根本没有灰度模式，一定是 RGB），
    // 通道数与声明对不上，解码端建不出 transform 只能整个丢弃，图就偏暗了。
    let is_luma = matches!(img, DynamicImage::ImageLuma8(_) | DynamicImage::ImageLumaA8(_));
    let mut baked = false;
    if is_luma {
        if let Some(lut) = icc::extract(input, in_fmt).and_then(|p| icc::gray_to_srgb_lut(&p)) {
            img = bake_gray_curve(img, &lut);
            baked = true;
        }
    }

    // 输入的 ICC 只在开启时才提，省一次段扫描
    let mut profile = if opts.keep_icc { icc::extract(input, in_fmt) } else { None };
    // GRAY 标签只在「没烘曲线 + 输出仍是单通道」时才有意义
    if let Some(p) = profile.as_deref() {
        if icc::is_gray_space(p) && (baked || out_fmt == OutFormat::Webp) {
            profile = None;
        }
    }

    match out_fmt {
        OutFormat::Jpeg => {
            checkpoint(78)?;
            let fff = needs_full_chroma(&img);
            let (mut data, img) = encode_under_target(img, opts.target_bytes, opts.quality, |im, q| {
                let (w, h) = (im.width(), im.height());
                let raw = im.to_rgb8().into_raw();
                encode_jpeg(&raw, w, h, q, fff)
            })?;
            if let Some(p) = profile.as_deref() {
                icc::splice_jpeg(&mut data, p);
            }
            Ok(Compressed {
                data,
                width: img.width(),
                height: img.height(),
                src_width: sw,
                src_height: sh,
                ext: "jpg",
            })
        }
        OutFormat::Webp => {
            let mut c = encode_webp(img, has_alpha, sw, sh, opts)?;
            if let Some(p) = profile.as_deref() {
                c.data = icc::splice_webp(c.data, p);
            }
            Ok(c)
        }
        _ => {
            let mut c = encode_png(img, w, h, sw, sh, opts, "png")?;
            if let Some(p) = profile.as_deref() {
                c.data = icc::splice_png(c.data, p);
            }
            Ok(c)
        }
    }
}

// ---------------------------------------------------------------- 已解码像素

/// Android 侧用 ImageDecoder 解好的像素（HEIC / AVIF）。
///
/// 这两种格式没有能直接编进 so 的解码器：libheif 要拖 libde265 + C++ 工具链，
/// dav1d 要单独交叉编译，都换不来什么收益。而系统从 Android 9 / 12 起就保证能解
/// （本项目 minSdk 34，等于恒定可用），所以解码留在 Kotlin，编码仍在这里——
/// 缩放、质量搜索、目标体积二分、ICC 回填全部复用，不必再写一遍。
pub struct Pixels {
    /// RGBA8888，行优先，长度必须 ≥ w*h*4
    pub rgba: Vec<u8>,
    pub w: u32,
    pub h: u32,
    /// 原图显示尺寸。解码时可能已按目标尺寸降采样，所以会大于 w×h
    pub src_w: u32,
    pub src_h: u32,
    /// 容器里带出来的 ICC；None 表示 Kotlin 侧已把它转成 sRGB（或本来就没有）
    pub icc: Option<Vec<u8>>,
}

pub fn compress_pixels(mut px: Pixels, opts: &Options) -> Result<Compressed, Error> {
    let (w, h) = (px.w, px.h);
    if w == 0 || h == 0 {
        return Err(Error::Decode("尺寸为 0".into()));
    }
    let n = w as usize * h as usize;
    if px.rgba.len() < n * 4 {
        return Err(Error::Decode("像素缓冲区尺寸不符".into()));
    }
    let (sw, sh) = (px.src_w.max(w), px.src_h.max(h));
    // 像素已由 Kotlin 侧的解码器解好，真正的闸门在 HeifReader 的降采样阈值。
    // 这里按「实际解码尺寸」复核而不是原始 src 尺寸：200MP 的 HEIC 落到 24MP
    // 就该照常压缩，不能因为 src_w × src_h 大而被拒之门外。
    let limit = opts.limit_for(OutFormat::Jpeg);
    if limit > 0 && w as u64 * h as u64 > limit {
        return Err(Error::TooLarge { w, h, cap: limit });
    }
    checkpoint(20)?;

    // 全不透明就丢掉 alpha：三通道少 1/4 数据，JPEG 本来也存不了透明。
    // 原地压紧，不额外开一份 36MB 的缓冲。
    let has_alpha = px.rgba[..n * 4].chunks_exact(4).any(|p| p[3] != 255);
    let img = if has_alpha {
        image::RgbaImage::from_raw(w, h, px.rgba).map(DynamicImage::ImageRgba8)
    } else {
        let mut j = 0usize;
        for i in 0..n {
            let s = i * 4;
            let (r, g, b) = (px.rgba[s], px.rgba[s + 1], px.rgba[s + 2]);
            px.rgba[j] = r;
            px.rgba[j + 1] = g;
            px.rgba[j + 2] = b;
            j += 3;
        }
        px.rgba.truncate(j);
        image::RgbImage::from_raw(w, h, px.rgba).map(DynamicImage::ImageRgb8)
    }
    .ok_or_else(|| Error::Decode("像素缓冲区尺寸不符".into()))?;
    checkpoint(45)?;

    // HEIC/AVIF 本身没有输出编码器，选「原格式」只能落到通用格式。
    // 照片场景 JPEG 兼容性最好，色深也是 8bit，不会像 PNG 那样体积失控。
    let out_fmt = match opts.format {
        TargetFormat::Original | TargetFormat::Jpeg => OutFormat::Jpeg,
        TargetFormat::Png => OutFormat::Png,
        TargetFormat::Webp => OutFormat::Webp,
    };
    let filter = if out_fmt == OutFormat::Png {
        fast_image_resize::FilterType::Box
    } else {
        fast_image_resize::FilterType::Lanczos3
    };
    let (tw, th) = fit_dims(w, h, opts.max_w, opts.max_h);
    let (tw, th) = if out_fmt == OutFormat::Webp {
        clamp_webp_dims(tw, th)
    } else {
        (tw, th)
    };
    let img = resize_owned(img, tw, th, filter)?;
    let (ow, oh) = (img.width(), img.height());
    checkpoint(68)?;

    // HEIC 的 EXIF 在 iinf/iloc 里，没有解析，所以这条路径不带拍摄信息；
    // ICC 是从容器 colr 盒取出来的，仍按「只搬不转」原样贴回去。
    let profile = if opts.keep_icc { px.icc } else { None };

    match out_fmt {
        OutFormat::Jpeg => {
            checkpoint(78)?;
            let fff = needs_full_chroma(&img);
            let (mut data, img) =
                encode_under_target(img, opts.target_bytes, opts.quality, |im, q| {
                    let (w, h) = (im.width(), im.height());
                    let raw = im.to_rgb8().into_raw();
                    encode_jpeg(&raw, w, h, q, fff)
                })?;
            if let Some(p) = profile.as_deref() {
                icc::splice_jpeg(&mut data, p);
            }
            Ok(Compressed {
                data,
                width: img.width(),
                height: img.height(),
                src_width: sw,
                src_height: sh,
                ext: "jpg",
            })
        }
        OutFormat::Webp => {
            let mut c = encode_webp(img, has_alpha, sw, sh, opts)?;
            if let Some(p) = profile.as_deref() {
                c.data = icc::splice_webp(c.data, p);
            }
            Ok(c)
        }
        _ => {
            let mut c = encode_png(img, ow, oh, sw, sh, opts, "png")?;
            if let Some(p) = profile.as_deref() {
                c.data = icc::splice_png(c.data, p);
            }
            Ok(c)
        }
    }
}

/// 在体积上限内找尽量高的质量。
///
/// 先按请求质量编码；超了就二分降质量（下限 10）。连下限都超时返回下限结果，
/// 由上层决定是否继续缩尺寸——降质量比把图缩成马赛克更可接受，所以质量优先。
fn encode_with_target<F>(target: u64, quality: u8, mut enc: F) -> Result<Vec<u8>, Error>
where
    F: FnMut(u8) -> Result<Vec<u8>, Error>,
{
    let q = quality.clamp(1, 100);
    let base = enc(q)?;
    if target == 0 || base.len() as u64 <= target || q <= 10 {
        return Ok(base);
    }

    let mut best: Option<Vec<u8>> = None;
    let mut lo: u8 = 10;
    let mut hi: u8 = q - 1;
    let mut steps = 0;
    while lo <= hi && steps < 6 {
        // 二分编码可能连跑六七轮，这里是「跳过」最能被感知到的检查点
        if SKIP.load(Ordering::Relaxed) {
            return Err(Error::Skipped);
        }
        steps += 1;
        let mid = lo + (hi - lo) / 2;
        let d = enc(mid)?;
        if (d.len() as u64) <= target {
            best = Some(d);
            lo = mid.saturating_add(1);
        } else {
            if mid == 0 {
                break;
            }
            hi = mid - 1;
        }
    }
    match best {
        Some(d) => Ok(d),
        None => enc(10),
    }
}

/// 质量降到下限仍超标时，按面积比例缩尺寸再压，最多 3 轮。
///
/// 3000×2000 即使 q=10 也有 200KB 以上，想压到 100KB 只能减像素——
/// 这也是 1.9「最大文件大小」真正能达到的原因。
fn encode_under_target<F>(
    mut img: DynamicImage,
    target: u64,
    quality: u8,
    mut enc: F,
) -> Result<(Vec<u8>, DynamicImage), Error>
where
    F: FnMut(&DynamicImage, u8) -> Result<Vec<u8>, Error>,
{
    let mut data: Vec<u8> = Vec::new();
    for round in 0..3 {
        if SKIP.load(Ordering::Relaxed) {
            return Err(Error::Skipped);
        }
        data = encode_with_target(target, quality, |q| enc(&img, q))?;
        if target == 0 || (data.len() as u64) <= target || round == 2 {
            return Ok((data, img));
        }
        let (w, h) = (img.width(), img.height());
        // 边长与 sqrt(面积) 成正比，留 4% 余量避免贴线反复
        let ratio = (target as f64 / data.len() as f64).sqrt() * 0.96;
        let nw = ((w as f64 * ratio) as u32).max(16);
        let nh = ((h as f64 * ratio) as u32).max(16);
        if nw >= w || nh >= h {
            return Ok((data, img));
        }
        img = resize_owned(img, nw, nh, fast_image_resize::FilterType::Lanczos3)?;
    }
    Ok((data, img))
}

/// WebP 用 libwebp 编码：image crate 只支持无损且参数不可控，对照片会放大体积。
/// 有损模式带透明也能保留（alpha 平面单独无损压缩）；无损模式像素完全一致。
fn encode_webp(
    img: DynamicImage,
    has_alpha: bool,
    sw: u32,
    sh: u32,
    opts: &Options,
) -> Result<Compressed, Error> {
    // 用 encode_advanced 手动装配 WebPConfig，各模式共用一条编码路径：
    //   0 有损      lossless=0 + quality=q（+ sharp_yuv 开关）
    //   1 近无损    lossless=1 + near_lossless=q（q 越大越接近无损，与 quality 同向）
    //   2 无损      lossless=1，near_lossless 保持默认 100（off），像素完全一致
    //   3 自动      按内容判别：图形/截图→近无损，照片→有损（见 is_graphic_for_webp）
    // method 与 sharp_yuv 已拆成两个独立旋钮：method 只认 4/6 两档，
    // sharp_yuv 由用户单独开，且只有有损档才真正生效（近无损/无损 libwebp 会忽略）。
    let requested = opts.webp_mode.min(3);
    // 自动模式在这里落定实际模式；注意 sharp_yuv 依赖最终 mode，所以要在判别之后算。
    let mode = if requested == 3 {
        if is_graphic_for_webp(&img) { 1 } else { 0 }
    } else {
        requested
    };
    // 只认 4 / 6 两档：>=6 取 6，其余取 4（= libwebp 默认）
    let method = if opts.webp_method >= 6 { 6 } else { 4 };
    let sharp_yuv = if opts.sharp_yuv && mode == 0 { 1 } else { 0 };

    let (mut data, img) = if mode == 2 {
        // 纯无损：质量和体积上限都不参与，交给 libwebp 预测器/熵编码找最优解。
        // 仍走 advanced 是为了让强力压缩的 method 也生效。
        checkpoint(80)?;
        let d = encode_webp_advanced(&img, has_alpha, method, 0, 1, 75.0, 100)?;
        (d, img)
    } else {
        checkpoint(80)?;
        encode_under_target(img, opts.target_bytes, opts.quality, |im, q| {
            // 近无损：near_lossless 用 q（越大越接近无损，与 encode_under_target 降 q 缩体积同向）；
            // 有损：quality 用 q。两者互斥。
            let (lossless, quality, near) = if mode == 1 {
                (1i32, 75.0f32, q.clamp(1, 100) as i32)
            } else {
                (0i32, q.clamp(1, 100) as f32, 100i32)
            };
            encode_webp_advanced(im, has_alpha, method, sharp_yuv, lossless, quality, near)
        })?
    };

    // 自动模式护栏：判别判成「图形→近无损」后，再编一次有损基线比体积。
    // 若近无损反而更大（典型是含大片渐变的照片被误判成图形），回退到有损结果。
    // 只对自动档生效，手动选近无损时不干预用户决定。
    if requested == 3 && mode == 1 {
        checkpoint(92)?;
        let lossy = encode_webp_advanced(
            &img,
            has_alpha,
            method,
            sharp_yuv,
            0,
            opts.quality.clamp(1, 100) as f32,
            100,
        )?;
        if lossy.len() < data.len() {
            data = lossy;
        }
    }

    Ok(Compressed {
        data,
        width: img.width(),
        height: img.height(),
        src_width: sw,
        src_height: sh,
        ext: "webp",
    })
}

/// 装配 WebPConfig 编码一张图，统一走 encode_advanced 以暴露 libwebp 的全部旋钮。
/// 参数：method 0..6、sharp_yuv 0/1、lossless 0/1、quality f32、near_lossless 0..100。
fn encode_webp_advanced(
    im: &DynamicImage,
    has_alpha: bool,
    method: i32,
    sharp_yuv: i32,
    lossless: i32,
    quality: f32,
    near: i32,
) -> Result<Vec<u8>, Error> {
    let (w, h) = (im.width(), im.height());
    let mut cfg = libwebp_sys::WebPConfig::new()
        .map_err(|_| Error::Encode("WebPConfig::new 失败".into()))?;
    cfg.lossless = lossless;
    cfg.quality = quality;
    cfg.method = method;
    cfg.use_sharp_yuv = sharp_yuv;
    cfg.near_lossless = near;
    // libwebp 内部多线程：手机 4 核，大图有损编码能明显提速。
    // 我们这边是逐张串行处理（进度/取消都按单张设计），不会和它抢核超订。
    cfg.thread_level = 1;
    // 无损/近无损时保留透明区域的实际 RGB。默认 0 会把全透明像素的 RGB 清零，
    // 半透明边缘再次合成时容易出现色边。有损模式该项无效。
    cfg.exact = if lossless != 0 { 1 } else { 0 };
    // encoder 借用 rgba/rgb 缓冲，必须与缓冲在同一作用域内立即编码，不能先存变量
    let d = if has_alpha {
        let rgba = im.to_rgba8();
        crate::webp_enc::encode(rgba.as_raw(), true, w, h, &cfg)
    } else {
        let rgb = im.to_rgb8();
        crate::webp_enc::encode(rgb.as_raw(), false, w, h, &cfg)
    }
    .map_err(Error::Encode)?;
    Ok(d)
}

fn encode_png(
    img: DynamicImage,
    w: u32,
    h: u32,
    sw: u32,
    sh: u32,
    opts: &Options,
    ext: &'static str,
) -> Result<Compressed, Error> {
    let mut buf = Cursor::new(Vec::new());
    // 开了 oxipng 就先快速编码：滤波器选择和 deflate 参数全交给它，
    // 这里用 Best + Adaptive 等于白算一遍
    let (ctype, ftype) = if opts.opt_png {
        (image::codecs::png::CompressionType::Fast, image::codecs::png::FilterType::NoFilter)
    } else {
        (image::codecs::png::CompressionType::Best, image::codecs::png::FilterType::Adaptive)
    };
    let enc = image::codecs::png::PngEncoder::new_with_quality(&mut buf, ctype, ftype);
    img.write_with_encoder(enc)
        .map_err(|e| Error::Encode(e.to_string()))?;

    let mut data = buf.into_inner();
    if opts.opt_png {
        checkpoint(87)?;
        // 失败或没变小时保留原结果：优化只是加分项，不能把图弄丢
        if let Some(better) = optimize_png(&data) {
            if better.len() < data.len() {
                data = better;
            }
        }
    }

    Ok(Compressed {
        data,
        width: w,
        height: h,
        src_width: sw,
        src_height: sh,
        ext,
    })
}

/// oxipng 二次无损优化。预设 3 是「滤波器全试 + libdeflater 默认档」，
/// 12MP 图约 0.3~1s；带 15s 超时兜底，超大图不会把一批任务拖住。
/// 对已压缩过的数据再压也只能省几个百分点，但对截图类收益明显。
fn optimize_png(data: &[u8]) -> Option<Vec<u8>> {
    let mut o = oxipng::Options::from_preset(3);
    o.timeout = Some(std::time::Duration::from_secs(15));
    o.max_decompressed_size = Some(256 * 1024 * 1024);
    oxipng::optimize_from_memory(data, &o).ok()
}

// ---------------------------------------------------------------- 入口

pub fn compress_bytes(input: &[u8], opts: &Options) -> Result<Compressed, Error> {
    checkpoint(3)?;
    let r = compress_inner(input, opts);
    stage(if r.is_ok() { 100 } else { 0 });
    r
}

fn compress_inner(input: &[u8], opts: &Options) -> Result<Compressed, Error> {
    let in_fmt = sniff(input).ok_or(Error::Unsupported)?;
    let out_fmt = match opts.format {
        TargetFormat::Original => in_fmt,
        TargetFormat::Jpeg => OutFormat::Jpeg,
        TargetFormat::Png => OutFormat::Png,
        TargetFormat::Webp => OutFormat::Webp,
    };
    // 输入输出同为 JPEG 时走 DCT 缩放路径（1/2、1/4、1/8）：108MP 也只需 71MB 峰值
    let mut c = if in_fmt == OutFormat::Jpeg && out_fmt == OutFormat::Jpeg {
        compress_jpeg(input, opts)?
    } else {
        compress_generic(input, in_fmt, out_fmt, opts)?
    };

    // 压完反而更大：这张要么已经压到极限，要么原图本来就是更优的编码参数。
    // 直接用原图，别让用户越压越大。三个前提缺一不可——
    // 格式没变（转格式是明确意图，变大也得转）、尺寸没变（缩了尺寸另说）、
    // 不是主动要求 WebP 无损（无损本来就可能比有损原图大）。
    let same_fmt = in_fmt == out_fmt;
    let same_size = c.width == c.src_width && c.height == c.src_height;
    // 近无损/无损是用户主动选的高质量模式，输出可能比原图大，不该回退成原图
    let lossless = out_fmt == OutFormat::Webp && opts.webp_mode >= 1;
    if same_fmt && same_size && !lossless && c.data.len() >= input.len() {
        c.data = input.to_vec();
    }
    Ok(c)
}

#[allow(dead_code)]
fn _assert_encoder_trait<T: ImageEncoder>() {}
