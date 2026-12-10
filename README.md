# 图压 · Tuya Image Compressor

一个完全离线的 Android 批量图片压缩工具。应用不声明 `INTERNET` 权限，图片只在本机处理。

> 当前版本 **2.6.1**，`minSdk 31`，仅提供 `arm64-v8a`。

## 双管齐下：传统处理（主页）+ 2.6 新式原地流程（文件页）

2.6 **没有替换掉原来的用法**。两条路共用同一套 Rust 压缩核心和参数面板，按场景选：

- **主页 · 传统处理流程**：选文件或文件夹，设输出格式、质量、最大尺寸，压缩到设置里的输出目录。原图不动，适合导出分享、留原片、按固定规格出图。
- **文件页 · 2.6 新式原地流程**：像文件管理器一样浏览全盘，右滑多选，直接写回源文件所在目录。压完即整理完，适合清库存、压相册。

主页仍是完整入口，传统流程没有被隐藏，也没有被降级成“兼容模式”；文件页只是多出来的一种批量整理方式。

| 环节 | 主页 · 传统处理 | 文件页 · 2.6 新式原地 |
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
<p align="center"><sub>左：主页的传统处理，原图不动、输出到指定目录　右：2.6 文件页，浏览目录后原地替换</sub></p>

## 2.6 文件页：压缩不再制造“第二堆文件”

传统处理流程的问题是整理成本：从相册挑图、等它压到另一个目录、回相册和输出目录来回对照、再手动覆盖或删原图。压缩十秒，整理十分钟。

文件页把这段顺序倒了过来：**先在一个像文件管理器的界面里把图选好，压缩直接写回原目录。压完的那一刻，整理也结束了。** 目录层级没变，文件不用搬家，也不会凭空多出一批待收拾的副本。

### 文件页：把 MT 管理器的肌肉记忆搬进压缩器

- 从内部存储或存储卡根目录开始，逐层进入；顶部有面包屑、目录树、刷新和缩略图开关。
- **右滑选中**一项进入多选，再点其他项增删选择；对另一项再右滑，直接做区间选择。
- 选择**跨目录保留**：可以返回上级、进入子目录继续勾选，已选项不会丢。
- 选中文件夹会递归展开里面的全部图片；`全选` / `反选` 只作用于当前目录。
- 文件夹永远排在文件前面；排序切换、逆向排序都不会把文件排到文件夹上面。
- 底部“文件”页再点一次，和主页一样在**列表顶部 / 底部**之间跳转，长目录不用一路滑。

### 原地替换：不是“覆盖一下”那么简单

文件页的“开始压缩”不是把图复制到输出目录，而是对每张图执行一次小型事务：

1. 在源文件同目录写临时文件，完整写入后 `fsync`；
2. 校验新文件确实能解码，坏字节绝不换进原图；
3. 在应用私有目录落一条事务日志；
4. 优先用 `ATOMIC_MOVE` 改名到目标文件（系统不支持时退回普通改名），成功后才删除源文件；
5. 清除日志。

因此：

- 压缩失败、被小图 / 动态图 / HDR 保护规则挡下，或按原格式压缩后反而更大时，**原图保持不动**。
- 目标文件命中另一个已存在文件时直接失败并提示，**不会覆盖没有选中的文件**，也不会自动生成 `(1)(2)` 副本。
- 进程在中途被杀，下次启动会按日志收尾：成品已落地就删掉残留源文件，没写完就回退源图，尽量保证目录里最终只剩正确的一份。
- 写回目录与源文件相同；文件名仍按输出命名规则生成。开启“保留原扩展名”后，可以在原文件名上直接替换内容。

### 排序：根目录按日期找文件夹，进去后仍按名称看文件

2.6.1 的排序弹窗是四档 2×2 布局：`按名称` / `按日期` / `按大小` / `按类型`，外加“逆向排序”。

更关键的是 **“仅应用在该文件夹”**：

- 勾选后，这套排序只记住当前目录；
- 不勾选，则写入全局排序，并清空之前所有目录的独立设置；
- 很适合“根目录按日期倒序，快速找到最近改过的文件夹；进入文件夹后仍按名称升序看图片”的用法。

排序按目录绝对路径持久化，强制停止、重启应用后仍然保留；重新打开排序弹窗时，“仅应用在该文件夹”的勾选状态也会正确恢复。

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

## 2.6.0 / 2.6.1 更新摘要

**2.6.0**

- 新增“文件”页：全盘目录浏览、面包屑、目录树、缩略图开关。
- 右滑多选、区间选择、跨目录保留选择、全选 / 反选。
- 新增原地批量压缩：同目录临时文件、图片头校验、原子替换、事务日志与启动恢复。
- 排序改为文件夹优先的四档排序，支持逆向排序。

**2.6.1**

- 文件页底栏再次点击，在列表顶部 / 底部之间切换。
- 排序弹窗改为 2×2 布局。
- 新增“仅应用在该文件夹”，支持按目录保存独立排序。
- 重新打开排序弹窗时，会正确回显当前目录的独立排序状态。

## 核心能力

- 批量选择图片或整个文件夹，队列式压缩
- 主页传统处理与文件页原地批量压缩双管齐下，共用同一套编码参数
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
