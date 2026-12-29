# 图压 · Tuya Image Compressor

**简体中文** | [English](README.en.md)

一个完全离线的 Android 批量图片压缩工具：不声明 `INTERNET` 权限，图片只在本机处理。`minSdk 31`，仅提供 `arm64-v8a`；中英文案同一安装包，可在应用内切换。

版本更新见 [Releases](https://github.com/A2imei/tuya-image-compressor/releases)。

## 两种用法：传统处理（主页）与原地直处理（文件页）

两条路共用同一套 Rust 压缩核心和参数面板，按场景选：

- **主页 · 传统处理**：选文件或文件夹，设输出格式、质量、最大尺寸，压缩到设置里的输出目录。原图不动，适合导出分享、留原片、按固定规格出图。
- **文件页 · 原地直处理**：像文件管理器一样浏览全盘，右滑多选，直接写回源文件所在目录。压完即整理完，适合清库存、压相册。

| 环节 | 主页 · 传统处理 | 文件页 · 原地直处理 |
| --- | --- | --- |
| 选图 | 底部“文件 / 文件夹”，或从系统选择器导入 | 全盘目录浏览，右滑多选，跨目录保留选择 |
| 参数 | 格式、质量、最大尺寸、WebP 模式、预设 | 同一套参数面板，规则完全一致 |
| 结果 | 输出到设置里的输出目录，保留原图 | 写回源文件所在目录，原子替换原图 |
| 收尾 | 自己去输出目录取图 | 成功即替换，失败保留原图 |
| 排序 | 全局一套规则 | 文件夹始终在前，每个目录可单独记排序 |

<p align="center">
  <img src="docs/screenshots/home.webp" width="230" alt="主页：传统参数流程">
  &nbsp;&nbsp;&nbsp;&nbsp;
  <img src="docs/screenshots/files.webp" width="230" alt="文件页：目录浏览与原地压缩">
</p>
<p align="center"><sub>左：主页的传统处理，原图不动、输出到指定目录　右：文件页，浏览目录后原地替换</sub></p>

## 文件页 · 原地直处理

**选择方式照搬 MT 管理器**：

- 从内部存储或存储卡根目录开始逐层进入；顶部有面包屑、目录树、刷新和缩略图开关；到存储根目录为止，不再往上越界。
- **右滑选中**一项进入多选，再点其他项增删选择；对另一项再右滑，直接做区间选择。按下片刻整行变灰，右划时整行跟手、左侧渐显对勾，过阈值轻震，松手才真正选中。
- 选择**跨目录保留**：返回上级、进入子目录继续勾选，已选项不会丢。
- 选中文件夹会递归展开里面的全部图片；`全选` / `反选` / `按类型` 只作用于当前目录（「按类型」列出当前目录实际存在的图片类型与数量，勾选搭配即可选中）。
- 文件夹永远排在文件前面；再点一次底部“文件”页，在**列表顶部 / 底部**之间跳转。
- 出错页可点“刷新”重试当前目录。

**原地替换不是“覆盖一下”**，而是对每张图执行一次小型事务：

1. 在源文件同目录写临时文件，完整写入后 `fsync`；
2. 校验新文件确实能解码，坏字节绝不换进原图；
3. 在应用私有目录落一条事务日志；
4. 优先用 `ATOMIC_MOVE` 改名到目标文件（系统不支持时退回普通改名），成功后才删除源文件；
5. 清除日志。

因此：

- 压缩失败、被小图 / 动态图 / HDR 保护规则挡下，或按原格式压缩后反而更大时，**原图保持不动**。
- 目标文件命中另一个已存在文件时直接失败并提示，**不会覆盖没有选中的文件**，也不会自动生成 `(1)(2)` 副本。
- 进程在中途被杀，下次启动会按日志收尾：成品已落地就删掉残留源文件，没写完就回退源图，尽量保证目录里最终只剩正确的一份。
- 写回目录与源文件相同；文件名仍按输出命名规则生成，开启“保留原扩展名”后可在原文件名上直接替换内容。

**排序**为四档 2×2 布局（`按名称` / `按日期` / `按大小` / `按类型`）外加“逆向排序”；勾选“仅应用在该文件夹”只记住当前目录，不勾选写全局并清空之前各目录的独立设置。排序按目录绝对路径持久化，强制停止、重启后仍保留。

## 设置与图片处理

三张设置页对应三种取舍：输出怎么落盘、列表怎么显示、编码器怎么跑。

<p align="center">
  <img src="docs/screenshots/settings.webp" width="180" alt="设置：输出目录、命名与色彩">
  &nbsp;&nbsp;
  <img src="docs/screenshots/settings-interface.webp" width="200" alt="界面：列表、预览与预设">
  &nbsp;&nbsp;
  <img src="docs/screenshots/settings-processing.webp" width="200" alt="图片处理：跳过、性能与 WebP 编码">
</p>
<p align="center"><sub>左：设置总览　中：界面与列表行为　右：图片处理与编码参数</sub></p>

- **输出**：输出目录可改可清空；可勾选“按批次建子目录”，几百张不会混在一起；文件名支持源文件名、随机字符、日期时间、模板；关闭“覆盖同名文件”时自动加 `(1)(2)`。
- **色彩**：EXIF 默认关闭以缩小体积，需要拍摄时间 / 机型 / GPS 时再开；ICC 默认保留，Display P3 等广色域照片不会发灰。
- **界面**：底栏可切“图标 + 文字”或“仅图标”；缩略图、尺寸格式、点击预览、预览对比、长按多选删除、单张处理进度、简洁模式都可单独关；1280 / 1920 两个预设按钮可编辑。
- **跳过**：默认跳过 GIF / 动态 WebP 和 HDR 照片，避免重编码只剩第一帧或丢掉 HDR 层。
- **性能**：小图最多 4 张并行；m4 均衡 / m6 强力两档，m6 更小但慢约 7 倍，适合少量大图慢慢压。
- **编码**：WebP 支持有损 / 近无损 / 无损 / 自动按内容；PNG 输出后再跑 oxipng 二次无损优化；`sharp_yuv` 改善彩色文字和细线边缘；小于 50 KB 的图可跳过转 WebP，避免二次损失。

## 双语界面与配色

- 界面文案由 Kotlin 的 `Strings` 接口加 `StringsZh` / `StringsEn` 两张表承载：漏译编译不过，英文不可能悄悄回退成中文；长英文文案自动换行，不会被挤成竖条。
- 设置 → 语言：`跟随系统` / `中文` / `English`，立即生效；界面、提示、通知、常驻服务统一跟随同一份选择，不会界面中文、通知英文（启动器应用名仍随系统语言）。
- 9 套配色网格排满三行，最后两格是 `自定义 1` / `自定义 2`：选一个主色，再用色相 / 饱和度 / 明度三条滑杆微调并实时预览，浅色容器、深色主色、深色容器和次要色由它混白混黑自动派生，保存后立刻换肤并记住。

## 核心能力

- 批量选择图片或整个文件夹，队列式压缩
- 主页传统处理与文件页原地直处理双管齐下，共用同一套编码参数
- 中文与 English 双语界面，单包内置，可在应用内切换
- 9 套配色方案，其中 2 套可自定义，深浅模式各自成立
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

JKS 与口令一律不入仓库、不进聊天记录；各构建机在本地放置同一份 `tuya.jks`
（或由 CI 从 `TUYA_KEYSTORE_BASE64` 解码）。

### GitHub Releases

`.github/workflows/release.yml` 会在推送 `v*` tag 时构建签名 APK，并上传到 Releases。需要在仓库 `Settings → Secrets and variables → Actions` 配置：

- `TUYA_KEYSTORE_BASE64`：`tuya.jks` 的 Base64 字符串（不要带换行）
- `TUYA_STORE_PASSWORD`
- `TUYA_KEY_ALIAS`
- `TUYA_KEY_PASSWORD`

发一个版本的顺序：

1. 改 `app/build.gradle.kts` 里的 `versionCode` / `versionName`；
2. 新建 `release-notes/v<versionName>.md`（文件名与 tag 同名，CI 直接拿它当 Release 正文，例如 tag `v1.2.3` 对应 `release-notes/v1.2.3.md`）；
3. 提交并推到 `main` 后打 tag 再推：`git tag v<versionName>` → `git push origin v<versionName>`；
4. Actions 会编译 Rust 核心、构建签名 APK、用 `apksigner` 核对签名，并把 APK、`.sha256` 和那份 notes 发布成 Release（标题为「图压 v<versionName>」）。

发布后如果只改了 `release-notes/*.md` 并推到 `main`，`.github/workflows/sync-release-notes.yml` 会把对应 Release 的正文刷新成文件内容，不用手动编辑网页。

PowerShell 生成 Base64：

```powershell
[Convert]::ToBase64String([IO.File]::ReadAllBytes(".\tuya.jks")) | Set-Clipboard
```

签名建议：如果希望已安装的旧版能直接覆盖升级，必须继续使用同一把 release key；换新 key 会导致旧版无法覆盖安装，只能卸载重装。若不需要升级兼容，建议为公开 release 单独生成一把专用 key，并离线备份。

## 项目结构

```text
app/        Android UI、文件页、原地批处理、前台服务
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