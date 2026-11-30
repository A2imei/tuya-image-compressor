//! 命令行验证工具：不经 Android，直接在桌面上跑压缩链路，
//! 用于和图片压缩 1.9 对比画质与体积。
//!
//! 用法: tuya-cli <输入> <输出> [质量=80] [最大宽=0] [最大高=0]
//!                [保留EXIF=0] [像素上限=0(按格式)] [格式=0] [目标KB=0]
//!                [oxipng=1] [webpMode=0] [webpMethod=4] [sharpYuv=0] [保留ICC=0]
//!
//! 格式: 0=跟随输入 1=JPG 2=PNG 3=WEBP
//! webpMode(第12参数): 0=有损 1=近无损 2=无损 3=自动(按内容判别)
//! webpMethod(第13参数): 4=均衡 6=最强搜索；sharpYuv(第14参数): 0/1，仅有损档生效
//! 元数据/ICC 默认都不保留（0），可明显缩小体积（元数据是体积大头之一）。
//! 宽/高为 0 表示不限（不缩放）。

use tuya_core::compress::{compress_bytes, compress_pixels, probe, Options, Pixels, TargetFormat};

/// `--raw` 模式：输入是 Android 侧解码好的 RGBA 裸像素，用来复现 HEIC/AVIF 链路。
///
/// 用法: tuya-cli --raw <输入.rgba> <输出> <宽> <高> <icc文件|-> [质量] [最大宽]
///                [最大高] [格式] [目标KB] [oxipng] [WebP无损]
fn run_raw(args: &[String]) {
    if args.len() < 7 {
        eprintln!("用法: tuya-cli --raw <输入.rgba> <输出> <宽> <高> <icc|-> [质量] ...");
        std::process::exit(1);
    }
    let rgba = std::fs::read(&args[2]).expect("读取像素失败");
    let w: u32 = args[4].parse().expect("宽");
    let h: u32 = args[5].parse().expect("高");
    let icc = if args[6] == "-" {
        None
    } else {
        Some(std::fs::read(&args[6]).expect("读取 ICC 失败"))
    };
    let opts = Options {
        quality: args.get(7).and_then(|s| s.parse().ok()).unwrap_or(80),
        max_w: args.get(8).and_then(|s| s.parse().ok()).unwrap_or(0),
        max_h: args.get(9).and_then(|s| s.parse().ok()).unwrap_or(0),
        format: TargetFormat::from_code(args.get(10).and_then(|s| s.parse().ok()).unwrap_or(1)),
        target_bytes: args.get(11).and_then(|s| s.parse::<u64>().ok()).unwrap_or(0) * 1024,
        opt_png: args.get(12).map(|s| s != "0").unwrap_or(true),
        // 第 14 个参数直接给 WebP 模式整数：0有损/1近无损/2无损/3自动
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
            std::fs::write(&args[3], &r.data).expect("写入失败");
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
            eprintln!("压缩失败: {e}");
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
            "用法: tuya-cli <输入> <输出> [质量=80] [最大宽=0] [最大高=0] \
             [保留EXIF=1] [像素上限=0(按格式)] [格式=0] [目标KB=0]"
        );
        std::process::exit(1);
    }

    let input = std::fs::read(&args[1]).expect("读取输入失败");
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
    };

    if let Some((w, h, fmt)) = probe(&input) {
        eprintln!("探测: {w}×{h} · {fmt:?}");
    }

    let t0 = std::time::Instant::now();
    let r = match compress_bytes(&input, &opts) {
        Ok(v) => v,
        Err(e) => {
            eprintln!("压缩失败: {e}");
            std::process::exit(2);
        }
    };
    let ms = t0.elapsed().as_millis();

    std::fs::write(&args[2], &r.data).expect("写入输出失败");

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
