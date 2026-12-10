//! Generates the version manifest at compile time.
//!
//! Versions come from the Cargo.lock actually used for this build and the date from the build
//! moment. Both are baked into the .so and read back by nativeLibs(), so the About dialog
//! reports what really went into this APK instead of a constant that goes stale.

use std::env;
use std::fs;
use std::process::Command;

fn main() {
    // Re-run whenever Cargo.lock changes so the manifest follows dependency upgrades
    println!("cargo:rerun-if-changed=Cargo.lock");

    // Build date: SOURCE_DATE_EPOCH first (reproducible builds), else system UTC time.
    // build.rs runs on the host where date exists; failures fall back to unknown, never break.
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

    // Extracts exact versions of the crates we care about from Cargo.lock.
    // name and its version appear as adjacent pairs, so a line scan avoids a toml dependency.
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
