//! Extraction and re-insertion of ICC color profiles.
//!
//! Why hand rolled: mozjpeg only converts YCbCr to RGB numerically and ignores ICC. A Display P3
//! photo decoded that way yields P3 R'G'B' values in a file that declares no profile, so viewers
//! interpret them as sRGB and colors turn gray and dull. Copying the ICC segment keeps values and
//! profile paired, so colors stay right and the wide gamut survives.
//!
//! Copy only, never convert: real sRGB conversion needs lcms2, megabytes of dependency for less.
//!
//! The one exception is a **gray profile** (see [`gray_to_srgb_lut`]): its space is GRAY while
//! the output JPEG/PNG/WebP is three-channel RGB, so the profile contradicts the channel count,
//! decoders cannot build a transform and drop it, which makes copying pointless. The neutral axis
//! of gray is one dimensional anyway, so a 256 entry lookup table bakes it into pixels.

use crate::compress::OutFormat;

const ICC_TAG: &[u8] = b"ICC_PROFILE\0";

/// Extracts the ICC profile from an input file; each format uses its own container.
pub fn extract(input: &[u8], kind: OutFormat) -> Option<Vec<u8>> {
    match kind {
        OutFormat::Jpeg => jpeg_icc(input),
        OutFormat::Webp => webp_icc(input),
        OutFormat::Png => png_icc(input),
    }
}

// ---------------------------------------------------------------- JPEG

/// An APP2 ICC payload may be split across segments (64 KB each); stitch them back by sequence.
fn jpeg_icc(d: &[u8]) -> Option<Vec<u8>> {
    if d.len() < 4 || d[0] != 0xFF || d[1] != 0xD8 {
        return None;
    }
    let mut parts: Vec<(u8, Vec<u8>)> = Vec::new();
    let mut i = 2usize;
    while i + 4 <= d.len() {
        if d[i] != 0xFF {
            break;
        }
        let m = d[i + 1];
        // After SOS comes entropy coded data with no segment structure
        if m == 0xDA || m == 0xD9 {
            break;
        }
        let len = u16::from_be_bytes([d[i + 2], d[i + 3]]) as usize;
        if len < 2 || i + 2 + len > d.len() {
            break;
        }
        let body = &d[i + 4..i + 2 + len];
        if m == 0xE2 && body.len() > 14 && body.starts_with(ICC_TAG) {
            let seq = body[12];
            parts.push((seq, body[14..].to_vec()));
        }
        i += 2 + len;
    }
    if parts.is_empty() {
        return None;
    }
    parts.sort_by_key(|p| p.0);
    let mut out = Vec::new();
    for (_, p) in parts {
        out.extend_from_slice(&p);
    }
    (!out.is_empty()).then_some(out)
}

/// Inserted after SOI and before other segments per the ICC spec; profiles above 64 KB split.
pub fn splice_jpeg(out: &mut Vec<u8>, icc: &[u8]) {
    if icc.is_empty() || out.len() < 2 {
        return;
    }
    const MAX_CHUNK: usize = 65517; // 65533 (length field limit) - 16 (segment header)
    let chunks: Vec<&[u8]> = icc.chunks(MAX_CHUNK).collect();
    let total = chunks.len().min(255) as u8;
    let mut seg = Vec::with_capacity(icc.len() + chunks.len() * 18);
    for (idx, c) in chunks.iter().enumerate().take(255) {
        seg.extend_from_slice(&[0xFF, 0xE2]);
        let len = (16 + c.len()) as u16; // length field: 2 self + 12 tag + 1 seq + 1 total + data
        seg.extend_from_slice(&len.to_be_bytes());
        seg.extend_from_slice(ICC_TAG);
        seg.push(idx as u8 + 1);
        seg.push(total);
        seg.extend_from_slice(c);
    }
    let mut merged = Vec::with_capacity(out.len() + seg.len());
    merged.extend_from_slice(&out[..2]);
    merged.extend_from_slice(&seg);
    merged.extend_from_slice(&out[2..]);
    *out = merged;
}

// ---------------------------------------------------------------- WebP

fn rd32(d: &[u8], at: usize) -> u32 {
    u32::from_le_bytes([d[at], d[at + 1], d[at + 2], d[at + 3]])
}

fn wr32(v: u32) -> [u8; 4] {
    v.to_le_bytes()
}

fn webp_icc(d: &[u8]) -> Option<Vec<u8>> {
    if d.len() < 12 || &d[0..4] != b"RIFF" || &d[8..12] != b"WEBP" {
        return None;
    }
    let mut off = 12usize;
    while off + 8 <= d.len() {
        let id = &d[off..off + 4];
        let size = rd32(d, off + 4) as usize;
        if off + 8 + size > d.len() {
            break;
        }
        if id == b"ICCP" {
            return Some(d[off + 8..off + 8 + size].to_vec());
        }
        off += 8 + size + (size & 1);
    }
    None
}

/// Repacks the WebP container so ICCP follows VP8X.
///
/// libwebp only emits VP8X when alpha or animation is present; a no-alpha image is plain
/// "RIFF + VP8", so ICC requires upgrading to the extended format with canvas size from VP8/VP8L.
pub fn splice_webp(d: Vec<u8>, icc: &[u8]) -> Vec<u8> {
    if icc.is_empty() || d.len() < 12 || &d[0..4] != b"RIFF" || &d[8..12] != b"WEBP" {
        return d;
    }

    let mut chunks: Vec<(&[u8], usize, usize)> = Vec::new(); // (id, data offset, length)
    let mut off = 12usize;
    while off + 8 <= d.len() {
        let size = rd32(&d, off + 4) as usize;
        if off + 8 + size > d.len() {
            break;
        }
        chunks.push((&d[off..off + 4], off + 8, size));
        off += 8 + size + (size & 1);
    }
    if chunks.is_empty() || chunks.iter().any(|c| c.0 == b"ICCP") {
        return d;
    }

    let mut body: Vec<u8> = Vec::with_capacity(d.len() + icc.len() + 32);

    // VP8X already present: set the ICC flag and keep every other byte as is
    let has_vp8x = chunks[0].0 == b"VP8X" && chunks[0].2 >= 10;
    if has_vp8x {
        let (_, s, n) = chunks[0];
        let mut vp8x = d[s..s + n].to_vec();
        vp8x[0] |= 0x20; // ICC profile flag
        push_chunk(&mut body, b"VP8X", &vp8x);
    } else {
        // Fill the canvas size from the bitstream header (VP8X stores value-1 in 24 bits)
        let main = chunks.iter().find(|c| c.0 == b"VP8 " || c.0 == b"VP8L");
        let (w, h) = match main.and_then(|c| {
            let s = c.1;
            let n = c.2;
            parse_vp8_dim(&d[s..s + n], c.0)
        }) {
            Some(v) => v,
            None => return d,
        };
        let mut vp8x = Vec::with_capacity(10);
        vp8x.push(0x20); // ICC
        if chunks.iter().any(|c| c.0 == b"ALPH") {
            vp8x[0] |= 0x10; // alpha
        }
        vp8x.extend_from_slice(&[0, 0, 0]);
        vp8x.extend_from_slice(&u24(w.saturating_sub(1)));
        vp8x.extend_from_slice(&u24(h.saturating_sub(1)));
        push_chunk(&mut body, b"VP8X", &vp8x);
    }

    push_chunk(&mut body, b"ICCP", icc);

    for (id, s, n) in &chunks {
        if *id == b"VP8X" {
            continue;
        }
        push_chunk(&mut body, id, &d[*s..*s + *n]);
    }

    let mut out = Vec::with_capacity(body.len() + 12);
    out.extend_from_slice(b"RIFF");
    out.extend_from_slice(&wr32((body.len() + 4) as u32));
    out.extend_from_slice(b"WEBP");
    out.extend_from_slice(&body);
    out
}

fn u24(v: u32) -> [u8; 3] {
    [(v & 0xFF) as u8, ((v >> 8) & 0xFF) as u8, ((v >> 16) & 0xFF) as u8]
}

fn push_chunk(out: &mut Vec<u8>, id: &[u8], data: &[u8]) {
    out.extend_from_slice(id);
    out.extend_from_slice(&wr32(data.len() as u32));
    out.extend_from_slice(data);
    if data.len() & 1 == 1 {
        out.push(0);
    }
}

fn parse_vp8_dim(d: &[u8], id: &[u8]) -> Option<(u32, u32)> {
    if id == b"VP8L" {
        if d.len() < 5 || d[0] != 0x2F {
            return None;
        }
        let bits = rd32(d, 1);
        let w = (bits & 0x3FFF) + 1;
        let h = ((bits >> 14) & 0x3FFF) + 1;
        return Some((w, h));
    }
    // VP8 keyframe: 3 byte frame tag + 3 byte start code, then two 14 bit dimensions
    if d.len() < 10 || d[3] != 0x9D || d[4] != 0x01 || d[5] != 0x2A {
        return None;
    }
    let w = (u16::from_le_bytes([d[6], d[7]]) & 0x3FFF) as u32;
    let h = (u16::from_le_bytes([d[8], d[9]]) & 0x3FFF) as u32;
    Some((w, h))
}

// ---------------------------------------------------------------- PNG

fn png_icc(d: &[u8]) -> Option<Vec<u8>> {
    if d.len() < 8 || &d[1..4] != b"PNG" {
        return None;
    }
    let mut off = 8usize;
    while off + 8 <= d.len() {
        let len = u32::from_be_bytes([d[off], d[off + 1], d[off + 2], d[off + 3]]) as usize;
        let id = &d[off + 4..off + 8];
        if off + 12 + len > d.len() {
            break;
        }
        if id == b"iCCP" {
            let body = &d[off + 8..off + 8 + len];
            // name\0 + compression method (1) + zlib data
            let zero = body.iter().position(|b| *b == 0)?;
            if body.len() < zero + 2 || body[zero + 1] != 0 {
                return None;
            }
            return inflate(&body[zero + 2..]);
        }
        if id == b"IDAT" || id == b"IEND" {
            break;
        }
        off += 12 + len;
    }
    None
}

/// Inserts iCCP after IHDR (PNG requires it before PLTE/IDAT).
pub fn splice_png(d: Vec<u8>, icc: &[u8]) -> Vec<u8> {
    if icc.is_empty() || d.len() < 33 || &d[1..4] != b"PNG" {
        return d;
    }
    let ihdr_len = u32::from_be_bytes([d[8], d[9], d[10], d[11]]) as usize;
    let at = 8 + 12 + ihdr_len;
    if at > d.len() || &d[12..16] != b"IHDR" {
        return d;
    }
    let Some(z) = deflate(icc) else { return d };

    let name = b"ICC Profile\0";
    let mut body = Vec::with_capacity(name.len() + 2 + z.len());
    body.extend_from_slice(name);
    body.push(0); // compression method: deflate
    body.extend_from_slice(&z);

    let mut chunk = Vec::with_capacity(body.len() + 12);
    chunk.extend_from_slice(&(body.len() as u32).to_be_bytes());
    chunk.extend_from_slice(b"iCCP");
    chunk.extend_from_slice(&body);
    let mut crc_data = Vec::with_capacity(4 + body.len());
    crc_data.extend_from_slice(b"iCCP");
    crc_data.extend_from_slice(&body);
    chunk.extend_from_slice(&crc32(&crc_data).to_be_bytes());

    let mut out = Vec::with_capacity(d.len() + chunk.len());
    out.extend_from_slice(&d[..at]);
    out.extend_from_slice(&chunk);
    out.extend_from_slice(&d[at..]);
    out
}

fn inflate(src: &[u8]) -> Option<Vec<u8>> {
    let mut out = vec![0u8; 4 * 1024 * 1024];
    let n = libdeflater::Decompressor::new()
        .zlib_decompress(src, &mut out)
        .ok()?;
    out.truncate(n);
    Some(out)
}

fn deflate(src: &[u8]) -> Option<Vec<u8>> {
    let lvl = libdeflater::CompressionLvl::new(9).ok()?;
    let mut c = libdeflater::Compressor::new(lvl);
    let mut out = vec![0u8; c.zlib_compress_bound(src.len())];
    let n = c.zlib_compress(src, &mut out).ok()?;
    out.truncate(n);
    Some(out)
}

fn crc32(data: &[u8]) -> u32 {
    let mut c = 0xFFFF_FFFFu32;
    for b in data {
        c ^= *b as u32;
        for _ in 0..8 {
            c = if c & 1 != 0 { 0xEDB8_8320 ^ (c >> 1) } else { c >> 1 };
        }
    }
    c ^ 0xFFFF_FFFF
}

// ---------------------------------------------------------------- gray curve

/// Whether the profile data color space is gray.
///
/// A GRAY profile only fits single-channel files; once the output is RGB (WebP always is)
/// the tag cannot attach, and keeping it only makes decoders fail the transform and ignore it.
pub fn is_gray_space(profile: &[u8]) -> bool {
    profile.len() >= 20 && &profile[16..20] == b"GRAY"
}

/// Tone curve of a gray profile: stored value -> encoded value to show on an sRGB display.
///
/// Why one table suffices for gray: the GRAY PCS is XYZ and the neutral axis has X = Xn*Y,
/// Z = Zn*Y, which after D50 to D65 adaptation stays on the white axis, so R = G = B and the
/// mapping collapses to "curve to linear luminance, then the sRGB transfer". Within 2 levels of lcms.
///
/// Returns `None` in three cases, all handled as "leave untouched":
/// - not a gray profile (RGB wide gamut needs a 3x3 matrix, out of scope here)
/// - curve missing or of an unknown type
/// - the result equals identity (already sRGB, so a table adds nothing)
pub fn gray_to_srgb_lut(profile: &[u8]) -> Option<[u8; 256]> {
    // 128 byte header + tag count; data color space must declare GRAY
    if profile.len() < 132 || &profile[16..20] != b"GRAY" {
        return None;
    }
    let curve = curve_of(profile, b"kTRC")?;
    let mut lut = [0u8; 256];
    let mut identity = true;
    for (v, slot) in lut.iter_mut().enumerate() {
        let y = curve.eval(v as f32 / 255.0).clamp(0.0, 1.0);
        let s = srgb_encode(y);
        *slot = s;
        if s != v as u8 {
            identity = false;
        }
    }
    (!identity).then_some(lut)
}

/// Returns tag data by signature (including the 4 byte type).
fn tag<'a>(profile: &'a [u8], sig: &[u8; 4]) -> Option<&'a [u8]> {
    let n = u32::from_be_bytes([profile[128], profile[129], profile[130], profile[131]]) as usize;
    for k in 0..n {
        let at = 132 + k * 12;
        if at + 12 > profile.len() {
            return None;
        }
        if &profile[at..at + 4] != sig {
            continue;
        }
        let off = u32::from_be_bytes([
            profile[at + 4], profile[at + 5], profile[at + 6], profile[at + 7],
        ]) as usize;
        let len = u32::from_be_bytes([
            profile[at + 8], profile[at + 9], profile[at + 10], profile[at + 11],
        ]) as usize;
        // Length must at least hold the type and reserved fields
        if len < 8 || off.checked_add(len)? > profile.len() {
            return None;
        }
        return Some(&profile[off..off + len]);
    }
    None
}

fn curve_of(profile: &[u8], sig: &[u8; 4]) -> Option<ToneCurve> {
    parse_curve(tag(profile, sig)?)
}

/// The three ICC curve encodings (curv / para) behind one evaluation interface.
enum ToneCurve {
    Gamma(f32),
    Table(Vec<f32>),
    Para { ty: u16, p: [f32; 7] },
}

impl ToneCurve {
    /// Takes a stored value in 0..1 and returns linear luminance in 0..1.
    fn eval(&self, x: f32) -> f32 {
        match self {
            ToneCurve::Gamma(g) => x.powf(*g),
            ToneCurve::Table(t) => {
                if t.is_empty() {
                    return x;
                }
                // The table holds linear luminance in 0..1; interpolate by position
                let pos = x * (t.len() - 1) as f32;
                let i = pos as usize;
                if i + 1 >= t.len() {
                    return t[t.len() - 1];
                }
                let f = pos - i as f32;
                t[i] * (1.0 - f) + t[i + 1] * f
            }
            ToneCurve::Para { ty, p } => {
                let g = p[0];
                match ty {
                    0 => x.powf(g),
                    1 => (p[1] * x + p[2]).max(0.0).powf(g),
                    2 => {
                        let v = p[1] * x + p[2];
                        if v <= 0.0 { p[3] } else { v.powf(g) + p[3] }
                    }
                    3 => {
                        if x >= p[4] {
                            (p[1] * x + p[2]).max(0.0).powf(g)
                        } else {
                            p[3] * x
                        }
                    }
                    _ => {
                        if x >= p[4] {
                            (p[1] * x + p[2]).max(0.0).powf(g) + p[5]
                        } else {
                            p[3] * x + p[6]
                        }
                    }
                }
            }
        }
    }
}

fn parse_curve(d: &[u8]) -> Option<ToneCurve> {
    if d.len() < 12 {
        return None;
    }
    match &d[0..4] {
        b"curv" => {
            let n = u32::from_be_bytes([d[8], d[9], d[10], d[11]]) as usize;
            match n {
                0 => Some(ToneCurve::Gamma(1.0)),
                1 => {
                    // u8Fixed8: 255.0 means gamma 1.0
                    if d.len() < 14 {
                        return None;
                    }
                    let g = u16::from_be_bytes([d[12], d[13]]) as f32 / 256.0;
                    (g > 0.0).then_some(ToneCurve::Gamma(g))
                }
                _ => {
                    if d.len() < 12 + n * 2 {
                        return None;
                    }
                    let t = (0..n)
                        .map(|i| {
                            u16::from_be_bytes([d[12 + i * 2], d[13 + i * 2]]) as f32 / 65535.0
                        })
                        .collect();
                    Some(ToneCurve::Table(t))
                }
            }
        }
        b"para" => {
            let ty = u16::from_be_bytes([d[8], d[9]]);
            let cnt = match ty {
                0 => 1,
                1 => 3,
                2 => 4,
                3 => 5,
                4 => 7,
                _ => return None,
            };
            if d.len() < 12 + cnt * 4 {
                return None;
            }
            let mut p = [0f32; 7];
            for (i, slot) in p.iter_mut().enumerate().take(cnt) {
                let at = 12 + i * 4;
                // s15Fixed16
                *slot =
                    i32::from_be_bytes([d[at], d[at + 1], d[at + 2], d[at + 3]]) as f32 / 65536.0;
            }
            Some(ToneCurve::Para { ty, p })
        }
        _ => None,
    }
}

/// Linear luminance -> sRGB encoded value (the piecewise OETF of IEC 61966-2-1).
fn srgb_encode(y: f32) -> u8 {
    let v = if y <= 0.003_130_8 {
        12.92 * y
    } else {
        1.055 * y.powf(1.0 / 2.4) - 0.055
    };
    (v * 255.0 + 0.5).clamp(0.0, 255.0) as u8
}

