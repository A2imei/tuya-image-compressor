//! Command line verification tool: runs the compression pipeline on a desktop,
//! without Android, to compare quality and size against tools like jpegli.
//!
//! Usage: tuya-cli <in> <out> [quality=80] [max_w=0] [max_h=0]
//!                  [keep_exif=0] [max_pixels=0(per format)] [format=0] [target_kb=0]
//!                  [oxipng=1] [webp_mode=0] [webp_method=4] [sharp_yuv=0] [keep_icc=0]
//!
//! Format: 0=follow input 1=JPG 2=PNG 3=WEBP
//! webp_mode (arg 12): 0=lossy 1=near-lossless 2=lossless 3=auto (content based)
//! webp_method (arg 13): 4=balanced 6=strongest; sharp_yuv (arg 14): 0/1, lossy only
//! Metadata and ICC are dropped by default (0); both are a large share of the file size.
//! Width or height 0 means unlimited (no resize).

use tuya_core::compress::{compress_bytes, compress_pixels, probe, Options, Pixels, TargetFormat};

/// `--raw` mode: input is RGBA pixels already decoded by Android, to reproduce HEIC/AVIF paths.
///
/// Usage: tuya-cli --raw <in.rgba> <out> <w> <h> <icc_file|-> [quality] [max_w]
///                    [max_h] [format] [target_kb] [oxipng] [webp_lossless]
fn run_raw(args: &[String]) {
    if args.len() < 7 {
        eprintln!("usage: tuya-cli --raw <in.rgba> <out> <w> <h> <icc|-> [quality] ...");
        std::process::exit(1);
    }
    let rgba = std::fs::read(&args[2]).expect("read pixels failed");
    let w: u32 = args[4].parse().expect("width");
    let h: u32 = args[5].parse().expect("height");
    let icc = if args[6] == "-" {
        None
    } else {
        Some(std::fs::read(&args[6]).expect("read ICC failed"))
    };
    let opts = Options {
        quality: args.get(7).and_then(|s| s.parse().ok()).unwrap_or(80),
        max_w: args.get(8).and_then(|s| s.parse().ok()).unwrap_or(0),
        max_h: args.get(9).and_then(|s| s.parse().ok()).unwrap_or(0),
        format: TargetFormat::from_code(args.get(10).and_then(|s| s.parse().ok()).unwrap_or(1)),
        target_bytes: args.get(11).and_then(|s| s.parse::<u64>().ok()).unwrap_or(0) * 1024,
        opt_png: args.get(12).map(|s| s != "0").unwrap_or(true),
        // Arg 14 carries the WebP mode directly: 0=lossy/1=near-lossless/2=lossless/3=auto
        webp_mode: args.get(13).and_then(|s| s.parse().ok()).unwrap_or(0u8).min(3),
        webp_method: args.get(16).and_then(|s| s.parse().ok()).unwrap_or(4u8),
        sharp_yuv: args.get(17).map(|s| s != "0").unwrap_or(false),
        keep_icc: args.get(18).map(|s| s != "0").unwrap_or(false),
        ..Options::default()
    };

    let px = Pixels {
        rgba,
        w,
        h,
        src_w: w,
        src_h: h,
        icc,
    };
    let t0 = std::time::Instant::now();
    match compress_pixels(px, &opts) {
        Ok(r) => {
            std::fs::write(&args[3], &r.data).expect("write failed");
            println!(
                "raw {w}x{h} -> {}x{} | {} B | {} ms | .{}",
                r.width,
                r.height,
                r.data.len(),
                t0.elapsed().as_millis(),
                r.ext
            );
        }
        Err(e) => {
            eprintln!("compress failed: {e}");
            std::process::exit(2);
        }
    }
}

fn main() {
    let args: Vec<String> = std::env::args().collect();
    if args.get(1).map(|s| s.as_str()) == Some("--raw") {
        run_raw(&args);
        return;
    }
    if args.len() < 3 {
        eprintln!(
            "usage: tuya-cli <in> <out> [quality=80] [max_w=0] [max_h=0] \
             [keep_exif=1] [max_pixels=0(per format)] [format=0] [target_kb=0]"
        );
        std::process::exit(1);
    }

    let input = std::fs::read(&args[1]).expect("read input failed");
    let quality = args.get(3).and_then(|s| s.parse().ok()).unwrap_or(80);
    let max_w = args.get(4).and_then(|s| s.parse().ok()).unwrap_or(0);
    let max_h = args.get(5).and_then(|s| s.parse().ok()).unwrap_or(0);
    let keep_exif = args.get(6).map(|s| s != "0").unwrap_or(false);
    let max_pixels = args.get(7).and_then(|s| s.parse().ok()).unwrap_or(0);
    let format = args.get(8).and_then(|s| s.parse().ok()).unwrap_or(0);
    let target_kb: i64 = args.get(9).and_then(|s| s.parse().ok()).unwrap_or(0);
    let opt_png = args.get(10).map(|s| s != "0").unwrap_or(true);
    let webp_mode = args.get(11).and_then(|s| s.parse().ok()).unwrap_or(0u8).min(3);
    let webp_method = args.get(12).and_then(|s| s.parse().ok()).unwrap_or(4u8);
    let sharp_yuv = args.get(13).map(|s| s != "0").unwrap_or(false);
    let keep_icc = args.get(14).map(|s| s != "0").unwrap_or(false);

    let opts = Options {
        quality,
        max_w,
        max_h,
        max_pixels,
        keep_exif,
        target_bytes: target_kb.max(0) as u64 * 1024,
        format: TargetFormat::from_code(format),
        opt_png,
        webp_mode,
        webp_method,
        sharp_yuv,
        keep_icc,
        brightness: 0,
    };

    if let Some((w, h, fmt)) = probe(&input) {
        eprintln!("probe: {w}x{h} . {fmt:?}");
    }

    let t0 = std::time::Instant::now();
    let r = match compress_bytes(&input, &opts) {
        Ok(v) => v,
        Err(e) => {
            eprintln!("compress failed: {e}");
            std::process::exit(2);
        }
    };
    let ms = t0.elapsed().as_millis();

    std::fs::write(&args[2], &r.data).expect("write output failed");

    println!(
        "{}x{} -> {}x{} | {} -> {} B ({:.1}%) | {} ms | .{}",
        r.src_width,
        r.src_height,
        r.width,
        r.height,
        input.len(),
        r.data.len(),
        r.data.len() as f64 * 100.0 / input.len() as f64,
        ms,
        r.ext
    );
}
