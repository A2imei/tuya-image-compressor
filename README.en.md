# Tuya · Tuya Image Compressor

[简体中文](README.md) | **English**

An entirely offline batch image compressor for Android. The app does not declare the `INTERNET` permission: every image is processed on the device. The interface ships with both Chinese and English text in a single package, switchable from inside the app.

> Current version **2.6.6** (versionCode 84), `minSdk 31`, `arm64-v8a` only.

## Two paths: the classic home flow and the 2.6 in-place flow on the Files tab

2.6 **does not replace** the original workflow. Both paths share the same Rust core and the same parameter panel; pick the one that fits the job:

- **Home · classic flow**: pick files or folders, set format, quality and max size, compress into the output folder from settings. Originals stay untouched, which suits exports, sharing and fixed-spec output.
- **Files tab · 2.6 in-place flow**: browse the whole device like a file manager, swipe to multi-select, and write results back into the source folder. The moment compression ends, the tidying is done too.

The home screen is still a complete entry point; the classic flow is neither hidden nor demoted to a "compatibility mode". The Files tab is simply another way to batch-organize.

| Step | Home · classic | Files tab · 2.6 in-place |
| --- | --- | --- |
| Pick | "Files / Folder" at the bottom, or the system picker | Whole-device browsing, swipe to multi-select, selection kept across folders |
| Params | Format, quality, max size, WebP mode, presets | The same panel, identical rules |
| Result | Written to the configured output folder, originals kept | Written back to the source folder, original replaced atomically |
| Finish | You go and collect the output | Replaced on success, original kept on failure |
| Sorting | One global rule | Folders always first, per-folder sorting supported |

<p align="center">
  <img src="docs/screenshots/home.webp" width="230" alt="Home: the classic parameter flow">
  &nbsp;&nbsp;&nbsp;&nbsp;
  <img src="docs/screenshots/files.webp" width="230" alt="Files tab: browsing and in-place compression">
</p>
<p align="center"><sub>Left: the classic home flow, originals untouched, output to a chosen folder　Right: the 2.6 Files tab, browse then replace in place</sub></p>

## Files tab: compression stops creating a second pile of files

The classic flow has an organizing cost: pick from the gallery, wait for output in another folder, compare gallery against output back and forth, then overwrite or delete originals by hand. Ten seconds of compression, ten minutes of tidying.

The Files tab inverts that order: **choose the images in a file-manager-like view first, and compression writes straight back into the same folder. The moment it finishes, the tidying is finished as well.** The folder tree is unchanged, files never move, and no extra copies appear waiting to be cleaned up.

### Muscle memory from MT Manager, inside a compressor

- Start from internal storage or SD card root and descend level by level; breadcrumbs, a folder tree, refresh and a thumbnail toggle sit at the top.
- **Swipe right** on an item to enter multi-select, tap other items to add or remove, swipe right on another item to select a range. The row turns gray a moment after the finger lands, slides along with a rightward swipe while a check fades in on the left, and only commits on release.
- Selection is **kept across folders**: go up, descend elsewhere, tick more, nothing is lost.
- Selecting a folder expands every image inside recursively; `Select all` / `Invert` / `Type` only apply to the current folder.
- Folders always sort before files, and reverse sorting only flips order inside each group.
- Tapping the Files tab again jumps between the top and the bottom of the list, same as the home tab, so long folders need no scrolling marathon.

### In-place replace is not just "overwrite"

"Start" on the Files tab does not copy images to the output folder; it runs a small transaction per image:

1. write a temporary file in the source folder and `fsync` it after a complete write;
2. verify the new file really decodes, so bad bytes never replace a good image;
3. write a transaction journal into app-private storage;
4. rename over the target, preferring `ATOMIC_MOVE` and falling back to a plain rename; delete the source only after that succeeds;
5. clear the journal.

Consequently:

- when compression fails, is blocked by the small-image / animated / HDR guards, or grows the file at the original format, **the original stays untouched**;
- when the target collides with another existing file it fails with a message, **never overwriting an unselected file** and never inventing `(1)(2)` copies;
- if the process is killed midway, the next launch finishes the job from the journal: a completed output removes the leftover source, an unfinished one rolls back to the source, so the folder ends up with exactly one correct copy;
- the output folder equals the source folder; file names still follow the output naming rules, and with "keep original extension" the content can be replaced under the original name.

### Sorting: date order at the root, name order inside a folder

The 2.6.1 sort dialog is a 2×2 layout: `By name` / `By date` / `By size` / `By type`, plus "Reverse order".

What matters more is **"Only in this folder"**:

- checked, the order is remembered for the current folder only;
- unchecked, it becomes the global order and clears every per-folder override;
- it enables the common pattern of "date descending at the root to find recently changed folders, name ascending inside them to read images".

Sorting persists per absolute folder path and survives force-stop and relaunch; reopening the dialog restores both the order and the checkbox state of the current folder.

## Settings and processing

The three settings pages map to three trade-offs: where output lands, how lists look, and how the encoder runs.

<p align="center">
  <img src="docs/screenshots/settings.webp" width="180" alt="Settings: output, naming, color">
  &nbsp;&nbsp;
  <img src="docs/screenshots/settings-interface.webp" width="200" alt="Interface: lists, preview, presets">
  &nbsp;&nbsp;
  <img src="docs/screenshots/settings-processing.webp" width="200" alt="Processing: skips, performance, WebP">
</p>
<p align="center"><sub>Left: settings overview　Middle: interface and list behavior　Right: processing and encoding</sub></p>

- **Output**: the folder can be changed or cleared; "subfolder per batch" keeps hundreds of images apart; names can come from the source, random characters, a timestamp or a template; with "overwrite same name" off, `(1)(2)` suffixes are added.
- **Color**: EXIF is off by default to save bytes, turn it on when capture time, model or GPS matter; ICC is kept by default so wide-gamut shots such as Display P3 do not go gray.
- **Interface**: the bottom bar shows icon plus text or icons only; thumbnails, size format, tap to preview, preview comparison, long-press multi-select delete, per-item progress and compact mode each toggle independently; the 1280 and 1920 preset buttons are editable.
- **Skips**: animated GIF / WebP and HDR photos are skipped by default, so re-encoding cannot leave only the first frame or drop the HDR layer.
- **Performance**: up to four small images in parallel; m4 is balanced, m6 searches harder — about seven times slower and a few percent smaller, which suits a handful of large images.
- **Encoding**: WebP supports lossy, near-lossless, lossless and automatic per content; PNG output optionally runs a second oxipng lossless pass; `sharp_yuv` improves colored text and thin edges; images under 50 KB can skip the WebP conversion to avoid a second generation loss.

## Bilingual interface and palettes (2.6.2 / 2.6.3)

Since 2.6.2 the interface text no longer relies on `values-en` resources but on a Kotlin `Strings` interface with `StringsZh` and `StringsEn` tables: a missing translation fails the build, so English can never quietly fall back to Chinese.

Since 2.6.3 the language is chosen inside the app, with no trip to the system "App languages" screen:

- Settings → Language: `Follow system` / `中文` / `English`, applied immediately;
- the choice is stored in app preferences and shared by the interface, messages, notifications and the foreground service, so Chinese screens with English notifications cannot happen;
- the launcher label still follows the system language, which the app cannot override.

The palette list grew from seven to nine and now fills three full rows. The last two cards are **custom palettes**:

- select `Custom 1` / `Custom 2` and an "Adjust color" entry appears under the grid; it opens hue, saturation and brightness sliders with a live preview of light primary, dark backdrop and dark primary;
- one accent is enough: light container, dark primary, dark container and secondary tones are derived from it by mixing with white or black, so there are no six values to fill in;
- saving repaints and remembers the palette for the next launch.

## Changelog 2.6.0 – 2.6.6

**2.6.0**

- New Files tab: whole-device browsing, breadcrumbs, folder tree, thumbnail toggle.
- Swipe multi-select, range selection, selection kept across folders, select all / invert.
- New in-place batch compression: same-folder temp file, header verification, atomic replace, journal and startup recovery.
- Sorting became folder-first with four orders and reverse support.

**2.6.1**

- Tapping the Files tab again jumps between list top and bottom.
- Sort dialog reworked into a 2×2 layout.
- New "Only in this folder" with per-folder persisted sorting.
- Reopening the sort dialog restores the per-folder state.

**2.6.2**

- Fully bilingual interface in one package, with both tables enforced at compile time.
- Chip rows that could not hold long English labels now wrap instead of turning into vertical strips.
- Messages moved from Toast to Snackbar: Android 12 caps toasts at two lines and truncated long translations.
- Missing spaces at English string joins fixed.

**2.6.3**

- Palettes extended to nine and the grid is now full; two of them are user-colored (hue / saturation / brightness sliders, one accent deriving the whole scheme).
- The default marker on the Classic card became a muted label on the same line as its name instead of a stray second line.
- New in-app language setting: follow system / Chinese / English, applied instantly, independent of the system app-language screen.

**2.6.4**

- New `Type` selection on the Files tab: lists the image types actually present in the current folder with counts (JPG groups jpg / jpeg / jfif, HEIF groups heic / heif / hif); pick any combination to select those files. It only rewrites image picks in the current folder.
- Swipe-to-select got live feedback: the row turns gray on press, follows the finger while a check fades in on the left, ticks once at the threshold, commits on release, and springs back below it.
- Vertical scrolling no longer flashes gray or drags rows.

**2.6.5**

- The gray press tint now waits 230 ms after the finger lands, so fast scrolling no longer lights up every row; swiping still follows the finger from the first pixel.
- Folder boundary fixes: container paths such as `/`, `/storage` and `/storage/emulated` can no longer be entered or restored from history; the up arrow is hidden at a volume root and the back key goes back to the system there.
- The error page gained a Refresh action, and tapping the folder you are already in from the folder tree reloads it instead of doing nothing.

**2.6.6**

- Messages moved from a bottom Snackbar to a top banner, so they no longer cover the action row (Open file / Open folder, and Select all / Invert / Type / Start).
- A message closes itself after four seconds and can also be dismissed at once from its Close button; long text keeps wrapping freely.

## Core features

- Batch-select images or whole folders with a queued pipeline
- Classic home flow and in-place Files flow sharing one parameter set
- Chinese and English interface in one package, switchable in app
- Nine palettes, two of them custom, each working in light and dark
- Output JPEG / WebP with quality, longest edge and target file size
- WebP lossy / near-lossless / lossless encoding
- Optional EXIF and ICC profile retention
- Optional PNG optimization and skipping WebP conversion for images under 50 KB
- HEIC / AVIF read through system decoders, limited by device bit depth and encoder support
- Animated and HDR images skipped by default so originals are never damaged
- Foreground service keeps long batches alive
- Built-in presets plus your own saved parameters

## Build

Requirements:

- JDK 21
- Android SDK with `compileSdk 37`
- Android NDK `28.2.x`
- Rust stable with the `aarch64-linux-android` target
- `cargo-ndk`

```bash
rustup target add aarch64-linux-android
cargo install cargo-ndk

export ANDROID_NDK_HOME=/path/to/android-ndk
./gradlew assembleDebug
```

On Windows use `gradlew.bat` and point `ANDROID_NDK_HOME` at the NDK folder first.

The Rust core compiles into `app/src/main/jniLibs/arm64-v8a` during `preBuild`; no `.so` artifacts are committed.

### Release signing

The repository stores no signing key. Provide them through environment variables:

```bash
export TUYA_KEYSTORE=/absolute/path/to/tuya.jks
export TUYA_STORE_PASSWORD=...
export TUYA_KEY_ALIAS=imagecompressor
export TUYA_KEY_PASSWORD=...
./gradlew assembleRelease
```

Without these variables `assembleRelease` still builds, but the output is unsigned.

### Signing consistency, the prerequisite for in-place upgrades

The repository is public, but **every build machine must use the same `tuya.jks`** (alias `imagecompressor`), otherwise a new package cannot upgrade an installed one. Certificate fingerprints are public information and make a quick check easy:

- SHA-256: `8b1043d33c829268bc74313be053b7145f6124887003b5e699ab633bb85f9459`
- SHA-1: `9f4c2f08e16b469abe0b96e6c4addbc2ac3ece96`

Before the first release build on a new machine, compare the keystore fingerprint:

```bash
keytool -list -v -keystore tuya.jks | grep SHA-256
apksigner verify --print-certs app-release.apk   # check the artifact as well
```

The JKS file and its passwords never enter the repository or a chat log; each machine keeps the same `tuya.jks` locally, or CI decodes it from `TUYA_KEYSTORE_BASE64`.

### GitHub Releases

`.github/workflows/release.yml` builds a signed APK when a `v*` tag is pushed and uploads it to Releases. Configure under `Settings → Secrets and variables → Actions`:

- `TUYA_KEYSTORE_BASE64`: the Base64 string of `tuya.jks` (single line)
- `TUYA_STORE_PASSWORD`
- `TUYA_KEY_ALIAS`
- `TUYA_KEY_PASSWORD`

Cutting a release:

1. bump `versionCode` / `versionName` in `app/build.gradle.kts`;
2. add `release-notes/v<versionName>.md` (the file name matches the tag; CI uses it as the release body, so `v2.6.6.md` goes with tag `v2.6.6`);
3. commit and push `main`, then tag and push the tag: `git tag v<versionName>` → `git push origin v<versionName>`;
4. Actions builds the Rust core, assembles the signed APK, verifies the signature with `apksigner`, and publishes the APK, its `.sha256` and that notes file as a Release titled "图压 v<versionName>".

After a release, editing `release-notes/*.md` on `main` is enough: `.github/workflows/sync-release-notes.yml` refreshes the release body from the file, no manual web editing needed.

Generate the Base64 in PowerShell:

```powershell
[Convert]::ToBase64String([IO.File]::ReadAllBytes("C:\ak\keys\tuya.jks")) | Set-Clipboard
```

Signing advice: upgrading an installed copy in place requires the same release key; a new key forces an uninstall and reinstall. If upgrade compatibility does not matter, generate a dedicated key for public releases and back it up offline.

## Project layout

```text
app/        Android UI, Files tab, in-place pipeline, foreground service
rust/       Rust image decode/encode core (cdylib)
```

## Permissions

- `MANAGE_EXTERNAL_STORAGE`: to read and write any folder the user picks without routing through MediaStore or SAF. Store distribution usually needs extra review; this project is a local tool.
- `FOREGROUND_SERVICE` / `FOREGROUND_SERVICE_DATA_SYNC`: keeps large batches alive.
- `POST_NOTIFICATIONS`: shows compression progress.
- `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS`: offers a battery allowlist so long jobs are not killed.
- No `INTERNET` declaration, so the app cannot reach the network.

## License

MIT License, see [LICENSE](LICENSE).
