# 图压 · Tuya Image Compressor

一个完全离线的 Android 批量图片压缩工具。应用不声明 `INTERNET` 权限，图片只在本机处理。

> 当前为个人项目开源整理版，版本 `2.5.1`，`minSdk 31`，仅提供 `arm64-v8a`。

## 功能

- 批量选择图片或整个文件夹，队列式压缩
- 输出 JPEG / WebP，可设置质量、最长边、目标文件大小
- 支持 WebP 有损 / 近无损 / 无损编码
- 可选保留 EXIF、ICC 色彩配置
- 可选优化 PNG、跳过小于 50 KB 的小图转 WebP
- HEIC / AVIF 通过系统解码器读取（受设备位深和编码器能力限制）
- 默认跳过动态图和 HDR 图，避免压坏原图
- 压缩期间前台服务保活，适合大批量任务
- 自带常用预设，可保存自己的参数

## 构建

环境要求：

- JDK 21
- Android SDK，`compileSdk 37`
- Android NDK `28.2.x`
- Rust stable，已安装 `aarch64-linux-android` target
- `cargo-ndk`

```bash
rustup target add aarch64-linux-android
cargo install cargo-ndk

export ANDROID_NDK_HOME=/path/to/android-ndk
./gradlew assembleDebug
```

Windows 使用 `gradlew.bat`，并先把 `ANDROID_NDK_HOME` 指向 NDK 目录。

Rust 核心会在 `preBuild` 阶段自动编译到 `app/src/main/jniLibs/arm64-v8a`，仓库不提交 `.so` 产物。

### Release 签名

仓库不保存任何签名密钥。需要打 release 包时，用环境变量提供：

```bash
export TUYA_KEYSTORE=/absolute/path/to/tuya.jks
export TUYA_STORE_PASSWORD=...
export TUYA_KEY_ALIAS=imagecompressor
export TUYA_KEY_PASSWORD=...
./gradlew assembleRelease
```

未提供这些变量时，`assembleRelease` 仍可构建，但产物未签名。

### 签名一致性（覆盖安装的前提）

仓库公开，但**所有构建机必须使用同一份 `tuya.jks`**（alias `imagecompressor`），
否则新包无法覆盖已装版本。证书指纹是公开信息，可用来快速核对：

- SHA-256：`8b1043d33c829268bc74313be053b7145f6124887003b5e699ab633bb85f9459`
- SHA-1：`9f4c2f08e16b469abe0b96e6c4addbc2ac3ece96`

新机器第一次打 release 包前，先核对自己 keystore 的指纹：

```bash
keytool -list -v -keystore tuya.jks | grep SHA-256
apksigner verify --print-certs app-release.apk   # 产物侧复核
```

JKS 与口令一律不入仓库、不进聊天记录；三端各自在本地放置同一份 `tuya.jks`
（或由 CI 从 `TUYA_KEYSTORE_BASE64` 解码）。

### GitHub Releases

`.github/workflows/release.yml` 会在推送 `v*` tag 时构建签名 APK，并上传到 Releases。需要在仓库 `Settings → Secrets and variables → Actions` 配置：

- `TUYA_KEYSTORE_BASE64`：`tuya.jks` 的 Base64 字符串（不要带换行）
- `TUYA_STORE_PASSWORD`
- `TUYA_KEY_ALIAS`
- `TUYA_KEY_PASSWORD`

PowerShell 生成 Base64：

```powershell
[Convert]::ToBase64String([IO.File]::ReadAllBytes("C:\ak\keys\tuya.jks")) | Set-Clipboard
```

签名建议：如果希望已安装的旧版能直接覆盖升级，必须继续使用同一把 release key；换新 key 会导致旧版无法覆盖安装，只能卸载重装。若不需要升级兼容，建议为公开 release 单独生成一把专用 key，并离线备份。

## 项目结构

```text
app/        Android UI、压缩流程、前台服务
rust/       Rust 图片解码/压缩核心（cdylib）
```

## 权限说明

- `MANAGE_EXTERNAL_STORAGE`：为了直接读写用户选择的任意目录，不经 MediaStore/SAF 中转。上架应用商店通常需要额外审核，本项目定位为本地自用工具。
- `FOREGROUND_SERVICE` / `FOREGROUND_SERVICE_DATA_SYNC`：大批量压缩时保活。
- `POST_NOTIFICATIONS`：显示压缩进度。
- `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS`：引导加入电池白名单，避免长任务被系统中断。
- 不声明 `INTERNET`，应用无法联网。

## 许可证

MIT License，见 [LICENSE](LICENSE)。
