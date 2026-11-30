//! 编译期生成版本清单。
//!
//! 版本来自实际参与编译的 Cargo.lock，日期来自构建时刻；
//! 二者烘进 so，运行时经 nativeLibs() 读出，保证「关于」弹窗显示的就是
//! 这个 APK 里真正编进去的东西，而不是另写一份会过时的常量。

use std::env;
use std::fs;
use std::process::Command;

fn main() {
    // Cargo.lock 变化就重跑，确保版本清单跟着依赖升级走
    println!("cargo:rerun-if-changed=Cargo.lock");

    // 构建日期：优先 SOURCE_DATE_EPOCH（可复现构建），否则取系统 UTC 时间。
    // build.rs 跑在主机上，date 一定存在；失败也不让构建挂掉，回退成 unknown。
    let date = if let Ok(epoch) = env::var("SOURCE_DATE_EPOCH") {
        Command::new("date")
            .args(["-u", "-d", &format!("@{}", epoch), "+%Y-%m-%d %H:%M UTC"])
            .output()
            .ok()
            .and_then(|o| String::from_utf8(o.stdout).ok())
            .map(|s| s.trim().to_string())
            .unwrap_or_else(|| format!("epoch {}", epoch))
    } else {
        Command::new("date")
            .args(["-u", "+%Y-%m-%d %H:%M UTC"])
            .output()
            .ok()
            .and_then(|o| String::from_utf8(o.stdout).ok())
            .map(|s| s.trim().to_string())
            .unwrap_or_else(|| "unknown".to_string())
    };
    println!("cargo:rustc-env=TUYA_BUILD_DATE={}", date);

    // 从 Cargo.lock 提取关注 crate 的精确版本。
    // lock 里 name 与紧随其后的 version 成对出现，逐行扫描即可，无需 toml 依赖。
    let lock = fs::read_to_string("Cargo.lock").unwrap_or_default();
    let keys = [
        "jni",
        "mozjpeg",
        "mozjpeg-sys",
        "image",
        "fast_image_resize",
        "libwebp-sys",
        "oxipng",
        "libdeflater",
    ];
    let mut current = String::new();
    for line in lock.lines() {
        let line = line.trim();
        if let Some(rest) = line.strip_prefix("name = ") {
            let name = rest.trim().trim_matches('"');
            current = if keys.contains(&name) { name.to_string() } else { String::new() };
        } else if let Some(rest) = line.strip_prefix("version = ") {
            if !current.is_empty() {
                let ver = rest.trim().trim_matches('"');
                let key = format!("TUYA_VER_{}", current.replace('-', "_").to_uppercase());
                println!("cargo:rustc-env={}={}", key, ver);
                current.clear();
            }
        }
    }
}
