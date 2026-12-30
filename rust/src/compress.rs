//! Core image compression logic.
//!
//! Design notes:
//! - Input and output are byte slices; the filesystem is never touched. CLI and JNI share this code.
//! - JPEG goes through mozjpeg: DCT scaling on decode (1/2, 1/4, 1/8), trellis quantization on encode.
//! - Other formats go through the image crate.
//! - EXIF orientation is baked into pixels and Orientation is rewritten to 1 so nothing rotates twice.
//! - Memory gate: a decoded pixel count above the cap is rejected instead of letting OOM kill the process.

use crate::icc;
use image::{DynamicImage, ImageEncoder};
use std::io::Cursor;
use std::sync::atomic::{AtomicBool, AtomicU8, Ordering};

/// Progress of the current image (0-100), polled by Kotlin for images slower than three seconds.
///
/// Stage granularity only (decode / resize / encode). No per-row callback: it would complicate
/// the JNI boundary, and three stages are enough to tell "stuck" apart.
static PROGRESS: AtomicU8 = AtomicU8::new(0);

/// Request flag for "skip the current image".
///
/// Compression blocks on an IO thread and an in-flight JNI call cannot be interrupted, so the core
/// checks this flag between stages: after decode, after resize, after each encoding round.
/// Worst case waits one more encoding round (tens of ms; 1-2 s for a huge image).
static SKIP: AtomicBool = AtomicBool::new(false);

pub fn progress() -> u8 {
    PROGRESS.load(Ordering::Relaxed)
}

/// Asks the core to skip the current image. The caller clears it before each image.
pub fn request_skip() {
    SKIP.store(true, Ordering::Relaxed);
}

pub fn reset_skip() {
    SKIP.store(false, Ordering::Relaxed);
}

fn stage(p: u8) {
    PROGRESS.store(p, Ordering::Relaxed);
}

/// Marks a stage and honours skip requests; returns immediately when skipped.
fn checkpoint(p: u8) -> Result<(), Error> {
    stage(p);
    if SKIP.load(Ordering::Relaxed) {
        return Err(Error::Skipped);
    }
    Ok(())
}

/// Target output format. Original means "follow the input format".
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
    /// Quality 1-100 (PNG is lossless; only lossy formats use it).
    pub quality: u8,
    /// Max width, 0 = unlimited.
    pub max_w: u32,
    /// Max height, 0 = unlimited.
    pub max_h: u32,
    /// Decoded pixel cap (w*h). 0 = per-format default, see `pixel_cap`.
    /// This is the OOM gate; callers may tighten it but never exceed the format cap.
    pub max_pixels: u32,
    /// Keep the original EXIF block (capture time, model, GPS, ...).
    pub keep_exif: bool,
    /// Target size in bytes, 0 = unlimited. Lossy formats only.
    pub target_bytes: u64,
    /// Output format.
    pub format: TargetFormat,
    /// Run oxipng over PNG output (usually another 5-15% smaller, slightly slower).
    pub opt_png: bool,
    /// WebP mode: 0 lossy(quality) / 1 near-lossless / 2 lossless / 3 auto. Near-lossless keeps
    /// pixels visually identical and is far smaller than lossless, which suits screenshots and text.
    /// Auto (3) classifies content: graphics near-lossless, photos lossy, with a size fallback.
    pub webp_mode: u8,
    /// WebP method: 4 = balanced default, 6 = strongest search (slower).
    /// Independent of sharp_yuv: method trades size against speed, sharp_yuv trades chroma accuracy.
    pub webp_method: u8,
    /// sharp_yuv in lossy mode: a more accurate RGB to YUV conversion, cleaner edges, at the cost
    /// of a slightly larger file. libwebp ignores it for near-lossless and lossless.
    pub sharp_yuv: bool,
    /// Copy the input ICC profile to the output (see the icc module). Off by default: dropping it
    /// noticeably shrinks files; wide-gamut photos need it enabled by hand.
    pub keep_icc: bool,
    /// Linear brightness offset added to luma / RGB channels, -60..=60. 0 = untouched.
    /// Alpha is never modified and single-channel grayscale stays single-channel.
    pub brightness: i32,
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
            brightness: 0,
        }
    }
}

impl Options {
    /// Effective decoded pixel cap.
    ///
    /// `max_pixels` = 0 uses the per-format default; an explicit value is clamped to it.
    /// The cap is a safety valve and cannot be raised: a 100 MP PNG on a 4 GB phone is a
    /// guaranteed OOM, not something parameters can rescue.
    pub fn limit_for(&self, fmt: OutFormat) -> u64 {
        let cap = pixel_cap(fmt);
        match self.max_pixels {
            0 => cap,
            n => (n as u64).min(cap),
        }
    }
}

/// Decoded pixel caps per input format (w*h).
///
/// The limit applies to pixels actually resident after decoding, not to source pixels:
/// `compress_jpeg` picks a DCT level from the target size, so a 100 MP image shrunk to
/// 800 px wide decodes only 1/8 (about 1.5 MP, 14 MB peak) and never reaches the cap.
///
/// Peak usage is roughly 12 bytes per pixel (decode buffer, coefficients, encode input copy):
/// 50 MP is about 590 MB, 40 MP about 480 MB; above that, 8 GB devices gamble on the native heap.
///
/// - JPEG: never errors over the cap, just drops one DCT level (1/2) and the output shrinks too.
/// - PNG / WebP: no downscale while decoding, so the whole image must decode; over-cap is rejected.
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
    /// Output extension without the dot. WebP with alpha becomes PNG, so the core decides.
    pub ext: &'static str,
}

#[derive(Debug)]
pub enum Error {
    Decode(String),
    Encode(String),
    Unsupported,
    Resize(String),
    /// Decoded pixels exceed the format cap; the cap travels with the error so users see the gap.
    TooLarge { w: u32, h: u32, cap: u64 },
    /// The user asked to skip the current image.
    Skipped,
}

/// Stable error codes shared with the Kotlin layer. The UI text lives in the
/// language tables; Rust only reports what happened, never how to phrase it.
pub const ERR_DECODE: i32 = 1;
pub const ERR_ENCODE: i32 = 2;
pub const ERR_UNSUPPORTED: i32 = 3;
pub const ERR_RESIZE: i32 = 4;
pub const ERR_TOO_LARGE: i32 = 5;
pub const ERR_SKIPPED: i32 = 6;
pub const ERR_INPUT_BYTES: i32 = 7;
pub const ERR_INPUT_PIXELS: i32 = 8;
pub const ERR_RESULT_BYTES: i32 = 9;
pub const ERR_PANIC: i32 = 10;

impl Error {
    /// Machine-readable kind, consumed by `ImageBridge`.
    pub fn code(&self) -> i32 {
        match self {
            Error::Decode(_) => ERR_DECODE,
            Error::Encode(_) => ERR_ENCODE,
            Error::Unsupported => ERR_UNSUPPORTED,
            Error::Resize(_) => ERR_RESIZE,
            Error::TooLarge { .. } => ERR_TOO_LARGE,
            Error::Skipped => ERR_SKIPPED,
        }
    }

    /// Technical detail for logs and bug reports. Always English, never shown as
    /// the primary message.
    pub fn detail(&self) -> String {
        match self {
            Error::Decode(e) | Error::Encode(e) | Error::Resize(e) => e.clone(),
            _ => String::new(),
        }
    }

    /// Numeric payload: (width, height, pixel cap) for `TooLarge`, zero otherwise.
    pub fn numbers(&self) -> (u32, u32, u64) {
        match self {
            Error::TooLarge { w, h, cap } => (*w, *h, *cap),
            _ => (0, 0, 0),
        }
    }
}

impl std::fmt::Display for Error {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        match self {
            Error::Decode(e) => write!(f, "decode failed: {e}"),
            Error::Encode(e) => write!(f, "encode failed: {e}"),
            Error::Unsupported => write!(f, "unsupported format"),
            Error::Resize(e) => write!(f, "resize failed: {e}"),
            Error::TooLarge { w, h, cap } => {
                write!(f, "image too large: {w}x{h}, cap {}", cap)
            }
            Error::Skipped => write!(f, "skipped"),
        }
    }
}

/// Output format, derived from the input format.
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

/// Reads dimensions from the header only; used for UI hints and the memory gate.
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

// ---------------------------------------------------------------- resize

/// Proportional downscale to fit (max_w, max_h); never upscales. 0 means unlimited.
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

/// WebP caps a side at 16383 (libwebp stores width and height in 14 bits each).
///
/// The encoder errors out instead of warning, so the clamp must happen while resizing.
/// A flat 100 MP source (20000x5033) would hit this limit.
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

/// SIMD proportional resize that takes ownership of the buffer instead of cloning it.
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

    // Consume the pixel buffer: saves 36 MB of peak memory on a 12 MP image.
    // Gray and gray+alpha keep their channel count; expanding to RGB triples the size.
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
    out.ok_or_else(|| Error::Resize("buffer size mismatch".into()))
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

/// Finds the Orientation entry in a TIFF block; returns (little endian flag, value offset in TIFF).
///
/// No EXIF crate on purpose: camera and app EXIF often has out-of-range next-IFD pointers or
/// trailing junk that strict parsers reject wholesale, while only one SHORT in IFD0 is needed.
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

/// APP1 payload inside EXIF (starting at "Exif\0\0").
fn exif_payload(input: &[u8]) -> Option<&[u8]> {
    let (s, e) = exif_app1_range(input)?;
    let payload = input.get(s + 4..e)?;
    if payload.len() > 6 && &payload[0..6] == b"Exif\0\0" {
        Some(payload)
    } else {
        None
    }
}

/// Reads EXIF Orientation (1-8); treats unreadable values as 1.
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

/// Bakes orientation into pixels before encoding and rewrites Orientation to 1 afterwards,
/// otherwise the same file would be rotated twice.
fn apply_orientation(img: DynamicImage, o: u16) -> DynamicImage {
    match o {
        2 => img.fliph(),
        3 => img.rotate180(),
        4 => img.flipv(),
        5 => img.rotate90().fliph(),   // transpose over the main diagonal
        6 => img.rotate90(),           // the common portrait case
        7 => img.rotate270().fliph(),  // transverse over the anti-diagonal
        8 => img.rotate270(),
        _ => img,
    }
}

/// Locates the APP1/Exif segment in raw bytes; returns the whole range including markers.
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
        // Markers without a length field
        if marker == 0x01 || (0xD0..=0xD7).contains(&marker) {
            i += 2;
            continue;
        }
        if marker == 0xDA || marker == 0xD9 {
            return None; // not found before SOS/EOI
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

/// Rewrites Orientation to 1 inside APP1; only the value field of that IFD0 entry is touched.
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

/// Splices the EXIF segment back into JPEG output, right after APP0 and before the rest.
fn splice_exif(out: &mut Vec<u8>, app1: &[u8]) {
    if out.len() < 4 || app1.is_empty() {
        return;
    }
    let mut pos = 2usize; // skip SOI
    // skip the adjacent APP0 (JFIF)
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

/// Applies a linear brightness offset in place (-60..=60 pixels levels per unit).
///
/// RGB / luma channels are shifted by `value` and clamped to 0..=255; alpha channels are left
/// untouched and grayscale images keep their single channel so single-channel JPEG output
/// and PNG sizes do not inflate. `0` is a strict no-op.
pub fn apply_brightness(img: &mut DynamicImage, value: i32) {
    let value = value.clamp(-60, 60);
    if value == 0 {
        return;
    }
    #[inline]
    fn add(c: &mut u8, v: i32) {
        *c = (*c as i32 + v).clamp(0, 255) as u8;
    }
    match img {
        DynamicImage::ImageLuma8(b) => {
            for p in b.pixels_mut() {
                add(&mut p.0[0], value);
            }
        }
        DynamicImage::ImageLumaA8(b) => {
            for p in b.pixels_mut() {
                add(&mut p.0[0], value);
            }
        }
        DynamicImage::ImageRgb8(b) => {
            for p in b.pixels_mut() {
                for c in &mut p.0[..3] {
                    add(c, value);
                }
            }
        }
        DynamicImage::ImageRgba8(b) => {
            for p in b.pixels_mut() {
                for c in &mut p.0[..3] {
                    add(c, value);
                }
            }
        }
        other => *other = other.brighten(value),
    }
}

fn compress_jpeg(input: &[u8], opts: &Options) -> Result<Compressed, Error> {
    let mut dec =
        mozjpeg::Decompress::new_mem(input).map_err(|e| Error::Decode(e.to_string()))?;
    let (sw, sh) = (dec.width() as u32, dec.height() as u32);
    if sw == 0 || sh == 0 {
        return Err(Error::Decode("zero dimensions".into()));
    }
    let limit = opts.limit_for(OutFormat::Jpeg);

    // Transposed orientations (5-8) swap stored and displayed width/height, so size limits
    // must use the displayed orientation (3000x2000 with EXIF=6 limits as 2000x3000).
    let orientation = exif_orientation(input);
    let transposed = matches!(orientation, 5..=8);
    let (mw, mh) = if transposed {
        (opts.max_h, opts.max_w)
    } else {
        (opts.max_w, opts.max_h)
    };
    let (tw, th) = fit_dims(sw, sh, mw, mh);

    // Pick a DCT level: the first one from 1/8 upward whose decode still covers the target,
    // so the fewest pixels are decoded and SIMD resampling closes the gap.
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
    // After dropping levels the target must not exceed the decoded size.
    let (tw, th) = {
        let dw = (sw as u64 * n as u64 / 8).max(1) as u32;
        let dh = (sh as u64 * n as u64 / 8).max(1) as u32;
        (tw.min(dw).max(1), th.min(dh).max(1))
    };

    // 4 components = CMYK/YCCK. libjpeg cannot convert CMYK to RGB in place:
    // asking for JCS_RGB triggers JERR_CONVERSION_NOTIMPL and kills the process.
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

    // Grayscale: bake the profile curve straight into the pixels so the output is sRGB.
    // Keep a single channel: grayscale JPEG entropy codes one channel, while expanding to RGB
    // adds two constant Cb/Cr planes for roughly 2% more size.
    //
    // Independent of the "keep ICC" switch: this corrects values instead of moving tags.
    // Skipping it makes Photoshop scans (Dot Gain 15% and friends) come out too dark.
    let (img, gray_baked) = if is_gray {
        let lut = icc::extract(input, OutFormat::Jpeg).and_then(|p| icc::gray_to_srgb_lut(&p));
        let mut gray = raw;
        if let Some(l) = &lut {
            for v in gray.iter_mut() {
                *v = l[*v as usize];
            }
        }
        let g = image::GrayImage::from_raw(dw, dh, gray)
            .ok_or_else(|| Error::Decode("pixel buffer size mismatch".into()))?;
        (DynamicImage::ImageLuma8(g), lut.is_some())
    } else {
        let rgb = if is_cmyk { cmyk_to_rgb(&raw) } else { raw };
        let img = image::RgbImage::from_raw(dw, dh, rgb)
            .ok_or_else(|| Error::Decode("pixel buffer size mismatch".into()))?;
        (DynamicImage::ImageRgb8(img), false)
    };
    checkpoint(45)?;

    let img = resize_owned(img, tw, th, fast_image_resize::FilterType::Lanczos3)?;
    checkpoint(68)?;

    // Orientation correction always runs: disabling "keep EXIF" only stops metadata writes,
    // and skipping rotation too would leave portrait shots sideways with no Orientation left.
    let mut img = apply_orientation(img, orientation);
    apply_brightness(&mut img, opts.brightness);
    checkpoint(78)?;

    // Screenshots and colored text go 4:4:4, photos 4:2:0. Decided once, never during the size search.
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
                patch_orientation_to_one(&mut app1[4..]); // skip marker and length field
                splice_exif(&mut data, &app1);
            }
        }
    }
    // ICC must follow SOI, so insert it again at the very front after the EXIF splice.
    // Skip it when the gray curve was baked in: that GRAY profile describes the old values.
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
/// CMYK JPEG stores components inverted (255 = no ink) and libjpeg passes them through,
/// so the classic multiplicative model applies here: `R = C*K/255`.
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

/// Bakes a gray profile's tone curve into pixels: `stored value -> sRGB encoded value`.
///
/// Afterwards the pixels are sRGB, so the GRAY profile must be dropped, otherwise a decoder
/// would apply the print curve again and brighten the image twice.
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

/// Detects chroma-sensitive screenshot-like images: colored text, UI, charts, flat logos.
///
/// The default 4:2:0 halves chroma resolution and fringes colored edges, while 4:4:4 costs
/// only about 10% more size for a clear visual win. Photos are the opposite: few flat areas,
/// continuous chroma, so neither test passes and 4:2:0 stays the safe default.
///
/// The sampling step targets a 256 px long edge, so even a 100 MP image samples only 60k
/// points instead of rescanning everything just to classify chroma. Steps above 1 cross
/// pixel boundaries and slightly overestimate edges, affecting only images near the threshold.
/// Content sampling: returns (flat ratio, chroma edge ratio).
///
/// Shared by two callers so the sampling logic exists once:
/// - `needs_full_chroma` on the JPEG path uses 0.55 / 0.25, where a false positive costs 10% size;
/// - `is_graphic_for_webp` in WebP auto mode uses a stricter 0.65 / 0.30, because a photo
///   misread as a graphic would take near-lossless and balloon in size many times over.
fn content_scores(img: &DynamicImage) -> (f32, f32) {
    let rgb = img.to_rgb8();
    let (w, h) = (rgb.width() as usize, rgb.height() as usize);
    if w < 16 || h < 16 {
        return (0.0, 0.0);
    }
    let p = rgb.as_raw();
    let step = ((w.max(h) as f32 / 256.0).ceil() as usize).max(1);

    // Integer YCbCr. Cb/Cr scaled by 1000 to keep precision; tests only compare magnitudes.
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

/// JPEG chroma decision (loose thresholds). Measured: photos are about 22% flat,
/// UI screenshots and charts above 90%, nothing in between. 0.55 prefers missing
/// (a photo at 4:4:4 costs 10%) over misreading 4:2:0 (blurred colored text is unrecoverable).
fn needs_full_chroma(img: &DynamicImage) -> bool {
    let (flat, chroma_edge) = content_scores(img);
    flat > 0.55 && chroma_edge > 0.25
}

/// Auto-mode "graphic/screenshot" test for WebP (conservative thresholds, but graded).
///
/// Key measurement: photos keep chroma_edge below 0.1 (natural chroma edges are sparse),
/// while UI screenshots, documents and charts approach 1.0 (dense colored text and edges).
/// This axis separates content more cleanly than flatness does.
///
/// The old rule `flat>0.65 && chroma_edge>0.30` failed on dense text screenshots: at that
/// sampling step points with dy in 5..24 count as neither edge nor flat, flat drops to 0.4,
/// and a document gets treated as a photo and goes lossy, which users see as blurred text.
///
/// Grading: chroma_edge above 0.85 is almost certainly a graphic, so the flat threshold
/// relaxes to 0.30; below that flat>0.65 is still required. Photos fail both branches,
/// which keeps the near-lossless blow-up risk for misjudged graphics out of reach.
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
    // 4:2:0 is fine for photos but fringes colored text and UI edges.
    // Screenshots use 4:4:4: full chroma for about 10% more size.
    if full_chroma {
        comp.set_chroma_sampling_pixel_sizes((1, 1), (1, 1));
    }
    // Progressive: usually 3-8% smaller at the same quality, and Android 4.0+ decodes it.
    comp.set_progressive_mode();
    let mut started = comp
        .start_compress(Vec::new())
        .map_err(|e| Error::Encode(e.to_string()))?;
    started
        .write_scanlines(raw)
        .map_err(|e| Error::Encode(e.to_string()))?;
    started.finish().map_err(|e| Error::Encode(e.to_string()))
}

/// Single-channel JPEG encoding for grayscale: luma only, no constant chroma planes.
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

// ---------------------------------------------------------------- other formats

/// Decodes JPEG with mozjpeg for the "JPEG -> WebP / PNG" conversion path.
///
/// Mirrors `compress_jpeg`: pick a DCT level from the target size (1/2, 1/4, 1/8) so the
/// fewest pixels are decoded; grayscale stays single channel (about 2% smaller), CMYK goes RGB first.
/// EXIF orientation and ICC curves are not handled here; the caller does both.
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
        return Err(Error::Decode("zero dimensions".into()));
    }

    // Compute the target in display orientation, then pick the smallest level that still covers it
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

    // 4 components = CMYK/YCCK. libjpeg cannot convert CMYK to RGB in place:
    // asking for JCS_RGB triggers JERR_CONVERSION_NOTIMPL and kills the process.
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
    .ok_or_else(|| Error::Decode("pixel buffer size mismatch".into()))?;

    Ok((img, sw, sh))
}

fn compress_generic(
    input: &[u8],
    in_fmt: OutFormat,
    out_fmt: OutFormat,
    opts: &Options,
) -> Result<Compressed, Error> {
    let limit = opts.limit_for(in_fmt);
    // Only JPEG stores orientation in APP1; PNG/WebP use a different eXIf layout, not parsed yet.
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

    // JPEG conversion (to WebP / PNG) also goes through mozjpeg: it drops the zune-jpeg stack
    // from the graph (about 144 KB in the .so) and reuses DCT levels for fast, frugal decoding.
    let (img, sw, sh) = if in_fmt == OutFormat::Jpeg {
        decode_jpeg_for_convert(input, out_fmt, mw, mh, limit)?
    } else {
        let img = image::load_from_memory(input).map_err(|e| Error::Decode(e.to_string()))?;
        let (sw, sh) = (img.width(), img.height());
        // PNG / WebP must decode fully; the gate is chosen per input format
        if limit > 0 && sw as u64 * sh as u64 > limit {
            return Err(Error::TooLarge { w: sw, h: sh, cap: limit });
        }
        (img, sw, sh)
    };
    checkpoint(45)?;

    let (tw, th) = fit_dims(sw, sh, mw, mh);
    // WebP stores each side in 14 bits, so above 16383 the encoder errors out.
    // Clamp before resizing so one resample pass lands the final size; no second pass needed.
    let (tw, th) = if out_fmt == OutFormat::Webp {
        clamp_webp_dims(tw, th)
    } else {
        (tw, th)
    };

    // Lanczos3 for lossy output (keeps detail); Box (area average) for PNG:
    // Lanczos ringing adds gradient noise along flat edges and lossless output grows (up to 214%).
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

    // Grayscale source: bake the tone curve into pixels so the output is sRGB values.
    //
    // Independent of "keep ICC": this corrects values instead of moving tags. Without it a GRAY
    // profile lands on a three-channel file (WebP has no grayscale mode, always RGB),
    // channels contradict the profile, decoders drop the transform and the image darkens.
    let is_luma = matches!(img, DynamicImage::ImageLuma8(_) | DynamicImage::ImageLumaA8(_));
    let mut baked = false;
    if is_luma {
        if let Some(lut) = icc::extract(input, in_fmt).and_then(|p| icc::gray_to_srgb_lut(&p)) {
            img = bake_gray_curve(img, &lut);
            baked = true;
        }
    }

    // The input ICC is only read when enabled, saving one segment scan
    apply_brightness(&mut img, opts.brightness);

    let mut profile = if opts.keep_icc { icc::extract(input, in_fmt) } else { None };
    // The GRAY tag only matters when the curve was not baked and the output is still single channel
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

// ---------------------------------------------------------------- decoded pixels

/// Pixels decoded by Android ImageDecoder (HEIC / AVIF).
///
/// Neither format has a decoder that fits in the .so: libheif drags in libde265 and a C++ toolchain,
/// dav1d needs its own cross build, and neither pays for itself. Android has shipped decoders since
/// Android 9 / 12 (minSdk 34 here, so always available), so decoding stays in Kotlin while encoding
/// lives here: resize, quality search, target size bisection and ICC rewrite are all reused.
pub struct Pixels {
    /// RGBA8888, row major, length must be >= w*h*4
    pub rgba: Vec<u8>,
    pub w: u32,
    pub h: u32,
    /// Display size of the source. Decoding may already have downsampled, so it can exceed w x h
    pub src_w: u32,
    pub src_h: u32,
    /// ICC carried by the container; None means Kotlin already converted to sRGB (or there was none)
    pub icc: Option<Vec<u8>>,
}

pub fn compress_pixels(mut px: Pixels, opts: &Options) -> Result<Compressed, Error> {
    let (w, h) = (px.w, px.h);
    if w == 0 || h == 0 {
        return Err(Error::Decode("zero dimensions".into()));
    }
    let n = w as usize * h as usize;
    if px.rgba.len() < n * 4 {
        return Err(Error::Decode("pixel buffer size mismatch".into()));
    }
    let (sw, sh) = (px.src_w.max(w), px.src_h.max(h));
    // Pixels are already decoded in Kotlin; the real gate is the downsample limit in HeifReader.
    // Check the actual decoded size, not src size: a 200 MP HEIC scaled to 24 MP
    // must compress normally instead of being rejected for a huge src_w x src_h.
    let limit = opts.limit_for(OutFormat::Jpeg);
    if limit > 0 && w as u64 * h as u64 > limit {
        return Err(Error::TooLarge { w, h, cap: limit });
    }
    checkpoint(20)?;

    // Fully opaque: drop alpha, a third of the data, and JPEG cannot store transparency anyway.
    // Compact in place instead of allocating another 36 MB buffer.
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
    .ok_or_else(|| Error::Decode("pixel buffer size mismatch".into()))?;
    checkpoint(45)?;

    // HEIC/AVIF have no encoder here, so "original format" falls back to a general format.
    // JPEG has the best compatibility for photos and stays 8-bit, so it cannot balloon like PNG.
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
    let mut img = resize_owned(img, tw, th, filter)?;
    apply_brightness(&mut img, opts.brightness);
    let (ow, oh) = (img.width(), img.height());
    checkpoint(68)?;

    // HEIC EXIF lives in iinf/iloc and is not parsed, so this path carries no capture info;
    // ICC comes from the container colr box and is copied verbatim, never converted.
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

/// Finds the highest quality that still fits the size limit.
///
/// Encode at the requested quality first; if oversized, bisect down (floor 10). When even the
/// floor is too big, return it and shrink dimensions instead: quality beats a mosaic.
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
        // Bisection can run six or seven rounds; this is the checkpoint where skipping is felt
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

/// When quality hits the floor and size is still over, scale the area down and retry, at most 3 rounds.
///
/// 3000x2000 stays above 200 KB even at q=10, so hitting 100 KB means cutting pixels;
/// this is what makes "max file size" in 1.9 actually reachable.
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
        // Edge lengths scale with sqrt(area); keep 4% headroom so passes do not ping-pong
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

/// WebP encoding through libwebp: the image crate only does lossless with fixed knobs and
/// inflates photos. Lossy mode keeps alpha (a separate lossless plane); lossless is pixel exact.
fn encode_webp(
    img: DynamicImage,
    has_alpha: bool,
    sw: u32,
    sh: u32,
    opts: &Options,
) -> Result<Compressed, Error> {
    // Build WebPConfig by hand with encode_advanced so every mode shares one code path:
    //   0 lossy          lossless=0 + quality=q (+ sharp_yuv)
    //   1 near-lossless  lossless=1 + near_lossless=q (higher q is closer to lossless)
    //   2 lossless       lossless=1, near_lossless stays at the default 100 (off), pixel exact
    //   3 auto           classify content: graphic/screenshot -> near-lossless, photo -> lossy
    // method and sharp_yuv are two independent knobs: method only takes 4 or 6,
    // sharp_yuv is user controlled and only effective in lossy mode (libwebp ignores it elsewhere).
    let requested = opts.webp_mode.min(3);
    // Auto mode resolves the real mode here; sharp_yuv depends on it, so classify first.
    let mode = if requested == 3 {
        if is_graphic_for_webp(&img) { 1 } else { 0 }
    } else {
        requested
    };
    // Only 4 or 6: >=6 becomes 6, everything else becomes 4 (the libwebp default)
    let method = if opts.webp_method >= 6 { 6 } else { 4 };
    let sharp_yuv = if opts.sharp_yuv && mode == 0 { 1 } else { 0 };

    let (mut data, img) = if mode == 2 {
        // Pure lossless: quality and the size limit do not apply; the libwebp predictor and
        // entropy coder find the optimum. Advanced API is still used so the stronger method applies.
        checkpoint(80)?;
        let d = encode_webp_advanced(&img, has_alpha, method, 0, 1, 75.0, 100)?;
        (d, img)
    } else {
        checkpoint(80)?;
        encode_under_target(img, opts.target_bytes, opts.quality, |im, q| {
            // Near-lossless: near_lossless gets q (higher is closer to lossless, the same direction
            // as the q bisection in encode_under_target); lossy: quality gets q. Mutually exclusive.
            let (lossless, quality, near) = if mode == 1 {
                (1i32, 75.0f32, q.clamp(1, 100) as i32)
            } else {
                (0i32, q.clamp(1, 100) as f32, 100i32)
            };
            encode_webp_advanced(im, has_alpha, method, sharp_yuv, lossless, quality, near)
        })?
    };

    // Auto-mode guard: after classifying as graphic (near-lossless), also encode a lossy baseline.
    // If near-lossless came out bigger (a photo with gradients misread as a graphic), use lossy.
    // Auto mode only; a manual near-lossless choice is never overridden.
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

/// Builds a WebPConfig and encodes one image, always through encode_advanced so every libwebp
/// knob is exposed: method 0..6, sharp_yuv 0/1, lossless 0/1, quality f32, near_lossless 0..100.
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
        .map_err(|_| Error::Encode("WebPConfig::new failed".into()))?;
    cfg.lossless = lossless;
    cfg.quality = quality;
    cfg.method = method;
    cfg.use_sharp_yuv = sharp_yuv;
    cfg.near_lossless = near;
    // libwebp runs its own threads; on a 4-core phone this clearly speeds up large lossy encodes.
    // Work here is one image at a time (progress and cancel are per image), so no oversubscription.
    cfg.thread_level = 1;
    // Keep the real RGB under transparent areas in lossless/near-lossless modes. The default 0
    // zeroes RGB of fully transparent pixels, which fringes blended semi-transparent edges.
    cfg.exact = if lossless != 0 { 1 } else { 0 };
    // The encoder borrows the rgba/rgb buffer, so encode inside this scope; never store it first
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
    // With oxipng enabled, do a fast encode first: filter selection and deflate settings are its job,
    // and Best + Adaptive here would just waste time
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
        // On failure or no gain keep the original: optimization is a bonus, never lose the image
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

/// Second lossless pass with oxipng. Preset 3 tries every filter with the libdeflater default,
/// about 0.3-1 s per 12 MP image; a 15 s timeout keeps huge images from stalling a batch.
/// Recompressing compressed data saves a few percent, but screenshots gain much more.
fn optimize_png(data: &[u8]) -> Option<Vec<u8>> {
    let mut o = oxipng::Options::from_preset(3);
    o.timeout = Some(std::time::Duration::from_secs(15));
    o.max_decompressed_size = Some(256 * 1024 * 1024);
    oxipng::optimize_from_memory(data, &o).ok()
}

// ---------------------------------------------------------------- entry point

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
    // JPEG to JPEG takes the DCT scaling path (1/2, 1/4, 1/8): even 108 MP peaks at 71 MB
    let mut c = if in_fmt == OutFormat::Jpeg && out_fmt == OutFormat::Jpeg {
        compress_jpeg(input, opts)?
    } else {
        compress_generic(input, in_fmt, out_fmt, opts)?
    };

    // Bigger after compression: the source is either already optimal or has better parameters.
    // Keep the original instead of making the user's file grow. All three conditions must hold:
    // format unchanged (converting is explicit intent, even if bigger), size unchanged,
    // and not an explicit lossless WebP request (lossless can exceed a lossy source).
    let same_fmt = in_fmt == out_fmt;
    let same_size = c.width == c.src_width && c.height == c.src_height;
    // Near-lossless/lossless is an explicit high quality choice, so never revert to the original.
    let lossless = out_fmt == OutFormat::Webp && opts.webp_mode >= 1;
    if same_fmt && same_size && !lossless && c.data.len() >= input.len() {
        c.data = input.to_vec();
    }
    Ok(c)
}

#[allow(dead_code)]
fn _assert_encoder_trait<T: ImageEncoder>() {}

#[cfg(test)]
mod brightness_tests {
    use super::*;

    #[test]
    fn brightness_clamps_rgb_and_preserves_alpha() {
        let mut buf = image::RgbaImage::from_raw(2, 1, vec![10, 100, 250, 40, 250, 128, 5, 200]).unwrap();
        let mut img = DynamicImage::ImageRgba8(std::mem::take(&mut buf));
        apply_brightness(&mut img, 20);
        let px = img.to_rgba8().into_raw();
        assert_eq!(px, vec![30, 120, 255, 40, 255, 148, 25, 200]);
        apply_brightness(&mut img, -60);
        apply_brightness(&mut img, -60);
        let px = img.to_rgba8().into_raw();
        assert_eq!(px, vec![0, 0, 135, 40, 135, 28, 0, 200]);
    }

    #[test]
    fn brightness_zero_is_noop_and_keeps_grayscale_single_channel() {
        let mut img = DynamicImage::ImageLuma8(image::GrayImage::from_raw(2, 1, vec![10, 200]).unwrap());
        apply_brightness(&mut img, 0);
        assert_eq!(img.as_luma8().unwrap().as_raw(), &vec![10u8, 200]);
        apply_brightness(&mut img, 60);
        assert!(matches!(img, DynamicImage::ImageLuma8(_)));
        assert_eq!(img.as_luma8().unwrap().as_raw(), &vec![70u8, 255]);
    }

    #[test]
    fn compress_png_bytes_applies_brightness_end_to_end() {
        // Build a tiny RGB PNG in memory
        let mut raw = image::RgbImage::new(4, 4);
        for px in raw.pixels_mut() {
            *px = image::Rgb([100, 120, 140]);
        }
        let img = DynamicImage::ImageRgb8(raw);
        let mut buf = std::io::Cursor::new(Vec::new());
        img.write_to(&mut buf, image::ImageFormat::Png).unwrap();

        let mut opts = Options::default();
        opts.format = TargetFormat::Png;
        opts.opt_png = false;
        opts.brightness = 0;
        let plain = compress_bytes(&buf.into_inner(), &opts).unwrap();
        let plain_px = image::load_from_memory_with_format(&plain.data, image::ImageFormat::Png).unwrap().to_rgb8();

        let mut opts2 = opts;
        opts2.brightness = 30;
        opts2.format = TargetFormat::Png;
        opts2.opt_png = false;
        let mut inp = std::io::Cursor::new(Vec::new());
        img.write_to(&mut inp, image::ImageFormat::Png).unwrap();
        let bright = compress_bytes(&inp.into_inner(), &opts2).unwrap();
        let bright_px = image::load_from_memory_with_format(&bright.data, image::ImageFormat::Png).unwrap().to_rgb8();
        for (a, b) in plain_px.pixels().zip(bright_px.pixels()) {
            for c in 0..3 {
                assert_eq!(b.0[c] as i32 - a.0[c] as i32, 30, "expected exact +30 shift");
            }
        }
    }
}
