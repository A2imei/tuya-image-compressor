package cc.tpys

import android.content.Context
import org.json.JSONObject
import java.io.File
import kotlin.math.roundToInt

/** Compression parameters: the format, quality, max size and max file size of the main screen. */
data class Params(
    /** Encoding engine: 0 = Tuya core (Rust), 1 = system (Android platform APIs). */
    val engine: Int = 0,
    val quality: Int = 80,
    /** Max width, 0 = unlimited. */
    val maxW: Int = 0,
    /** Max height, 0 = unlimited. */
    val maxH: Int = 0,
    /** Target file size in KB, 0 = unlimited. Lossy formats only. */
    val targetKB: Int = 0,
    /** 0 follow input / 1 JPG / 2 PNG / 3 WebP (WebP by default: smallest at equal quality). */
    val format: Int = 3,
    /** Keep EXIF metadata; off by default, which matches the browser canvas path and saves size. */
    val keepExif: Boolean = false,
    /** Run oxipng as a second lossless pass over PNG output. */
    val optPng: Boolean = true,
    /** WebP encoding mode: 0 lossy(quality) / 1 near-lossless / 2 lossless / 3 auto. */
    val webpMode: Int = 0,
    /** WebP effort: 4 = balanced, 6 = strongest search (about 7x slower, 4% smaller). */
    val webpMethod: Int = 4,
    /** sharp_yuv: more accurate RGB to YUV, better edges, possibly larger; lossy only. */
    val sharpYuv: Boolean = false,
    /** Keep the ICC profile; off by default because metadata is a large share of the size. */
    val keepIcc: Boolean = false,
    /** Size mode: 0 width x height / 1 long edge / 2 short edge / 3 percentage. */
    val edgeMode: Int = 0,
    /** Long edge, short edge value or percentage (1-99). Used only when edgeMode != 0. */
    val edgeValue: Int = 0,
    /** Skip converting JPG or PNG under 50 KB to WebP: they are already squeezed hard. */
    val skipSmallWebp: Boolean = false,
    /** Linear brightness offset -60..60, 0 = no change. Only applies when the caller enables the brightness bar. */
    val brightness: Int = 0
) {
    fun formatLabel(s: Strings): String = when (format) {
        1 -> "JPG"
        2 -> if (optPng) "PNG·oxipng" else "PNG"
        3 -> when (webpMode) {
            2 -> s.webpLossless
            1 -> s.webpNearLossless
            // Auto mode classifies per image, and screenshots take near-lossless, which
            // ignores sharp_yuv, so "sharp" is not shown here: it would claim an effect
            // that does not happen (measured: identical output hash either way).
            3 -> buildString {
                append(s.webpAuto)
                if (webpMethod >= 6) append("·m6")
            }
            else -> buildString {
                append("WEBP")
                if (webpMethod >= 6) append("·m6")
                if (sharpYuv) append(s.sharpSuffix)
            }
        }
        else -> s.formatFollowInput
    }

    fun sizeLabel(s: Strings): String = when (edgeMode) {
        1 -> if (edgeValue > 0) s.sizeLongEdge(edgeValue) else s.sizeOriginal
        2 -> if (edgeValue > 0) s.sizeShortEdge(edgeValue) else s.sizeOriginal
        3 -> if (edgeValue in 1..100) s.sizePercent(edgeValue) else s.sizeOriginal
        else -> when {
            maxW > 0 && maxH > 0 -> s.sizeBox(maxW, maxH)
            maxW > 0 -> s.sizeWidth(maxW)
            maxH > 0 -> s.sizeHeight(maxH)
            else -> s.sizeOriginal
        }
    }

    /**
     * Turns "long edge / short edge / percentage" into the width and height caps the
     * core understands.
     *
     * The long edge mode needs no source size: after a proportional downscale,
     * "long edge <= v" equals "width <= v and height <= v". The short edge and
     * percentage modes need the source dimensions, so they resolve per image, which
     * is what those two modes mean: a landscape and a portrait image each scale
     * against their own shape.
     */
    fun resolve(srcW: Int, srcH: Int): Params {
        if (edgeMode == 0) return this
        // Without a readable size, treat it as unlimited: no resize beats a wrong one
        if (srcW <= 0 || srcH <= 0) return copy(maxW = 0, maxH = 0)
        return when (edgeMode) {
            1 -> if (edgeValue > 0) copy(maxW = edgeValue, maxH = edgeValue) else copy(maxW = 0, maxH = 0)

            2 -> {
                val short = minOf(srcW, srcH)
                if (edgeValue <= 0 || short <= edgeValue) {
                    copy(maxW = 0, maxH = 0)
                } else {
                    val r = edgeValue.toDouble() / short
                    copy(
                        maxW = (srcW * r).roundToInt().coerceAtLeast(1),
                        maxH = (srcH * r).roundToInt().coerceAtLeast(1)
                    )
                }
            }

            else -> {
                if (edgeValue in 1..100) {
                    copy(
                        maxW = (srcW.toLong() * edgeValue / 100).toInt().coerceAtLeast(1),
                        maxH = (srcH.toLong() * edgeValue / 100).toInt().coerceAtLeast(1)
                    )
                } else {
                    copy(maxW = 0, maxH = 0)
                }
            }
        }
    }

    /**
     * Computes the size after resizing for the {w} and {h} placeholders of the output
     * name. Matches the core rules: apply the edge mode, then shrink proportionally to
     * the width and height caps. An unknown source size returns 0,0 so the template
     * leaves the field empty instead of inventing a number.
     */
    fun outSize(srcW: Int, srcH: Int): IntArray {
        if (srcW <= 0 || srcH <= 0) return intArrayOf(0, 0)
        val r = resolve(srcW, srcH)
        var w = srcW
        var h = srcH
        if (r.maxW > 0 && w > r.maxW) {
            h = (h.toLong() * r.maxW / w).toInt().coerceAtLeast(1)
            w = r.maxW
        }
        if (r.maxH > 0 && h > r.maxH) {
            w = (w.toLong() * r.maxH / h).toInt().coerceAtLeast(1)
            h = r.maxH
        }
        return intArrayOf(w, h)
    }

    fun summary(s: Strings): String =
        buildString {
            append(formatLabel(s))
            // Only pure lossless (mode 2) ignores both quality and the size limit;
            // near-lossless still uses quality.
            val lossless = format == 3 && webpMode == 2
            if (!lossless) append(s.summaryQuality(quality))
            append(" · ")
            append(sizeLabel(s))
            if (targetKB > 0 && !lossless) append(s.summaryTarget(targetKB))
        }
}

/** Preset: a button name plus a full parameter set; tapping it replaces the current one. */
data class Preset(
    val name: String,
    val quality: Int = 80,
    val maxW: Int = 0,
    val maxH: Int = 0,
    val targetKB: Int = 0,
    val format: Int = 3
) {
    /** A preset describes parameters only, so it is shown without global switches. */
    fun summary(s: Strings): String =
        Params(quality = quality, maxW = maxW, maxH = maxH, targetKB = targetKB, format = format, optPng = false).summary(s)

    /** Applies the preset, keeping global switches such as EXIF. Presets use size mode 0. */
    fun applyTo(base: Params): Params = base.copy(
        quality = quality,
        maxW = maxW,
        maxH = maxH,
        targetKB = targetKB,
        format = format,
        edgeMode = 0,
        edgeValue = 0
    )
}

val DEFAULT_PRESET_1 = Preset("1280", maxW = 1280)
val DEFAULT_PRESET_2 = Preset("1920", maxW = 1920)

/** Setting storage. Key names follow the old semantics so a migration stays simple. */
class Prefs(context: Context) {

    private val appContext = context.applicationContext
    private val sp = context.getSharedPreferences("tuya", Context.MODE_PRIVATE)

    init {
        // The old build had a single "max edge" that becomes two independent fields
        if (sp.contains(KEY_MAX_EDGE) && !sp.contains(KEY_MAX_W)) {
            val v = sp.getInt(KEY_MAX_EDGE, 0)
            sp.edit()
                .putInt(KEY_MAX_W, v)
                .putInt(KEY_MAX_H, v)
                .remove(KEY_MAX_EDGE)
                .apply()
        }
        // The old build persisted the format; drop it so a restart starts from WebP again
        if (sp.contains(KEY_FORMAT)) sp.edit().remove(KEY_FORMAT).apply()
        // The old build had one quality value; split it into JPG and WebP from that value
        if (sp.contains(KEY_QUALITY) && !sp.contains(KEY_Q_JPG)) {
            val q = sp.getInt(KEY_QUALITY, 80).coerceIn(1, 100)
            sp.edit().putInt(KEY_Q_JPG, q).putInt(KEY_Q_WEBP, q).apply()
        }
        // The old lossless boolean becomes the three level mode: true maps to mode 2
        if (sp.contains(KEY_WEBP_LOSSLESS) && !sp.contains(KEY_WEBP_MODE)) {
            val wasLossless = sp.getBoolean(KEY_WEBP_LOSSLESS, false)
            sp.edit().putInt(KEY_WEBP_MODE, if (wasLossless) 2 else 0).apply()
        }
    }

    /** Quality for JPG and any lossy output other than PNG. */
    var qualityJpeg: Int
        get() = sp.getInt(KEY_Q_JPG, 80)
        set(v) = sp.edit().putInt(KEY_Q_JPG, v.coerceIn(1, 100)).apply()

    /** Quality for WebP: the same number looks different from JPG, so it is stored apart. */
    var qualityWebp: Int
        get() = sp.getInt(KEY_Q_WEBP, 80)
        set(v) = sp.edit().putInt(KEY_Q_WEBP, v.coerceIn(1, 100)).apply()

    /** Quality for an output format. PNG is lossless and "original" follows the input, so both use JPG. */
    fun qualityFor(format: Int): Int = if (format == 3) qualityWebp else qualityJpeg

    fun setQuality(format: Int, v: Int) {
        if (format == 3) qualityWebp = v else qualityJpeg = v
    }

    var quality: Int
        get() = qualityFor(format)
        set(v) = setQuality(format, v)

    /** Size mode: 0 width x height / 1 long edge / 2 short edge / 3 percentage. */
    var edgeMode: Int
        get() = sp.getInt(KEY_EDGE_MODE, 0)
        set(v) = sp.edit().putInt(KEY_EDGE_MODE, v.coerceIn(0, 3)).apply()

    var edgeValue: Int
        get() = sp.getInt(KEY_EDGE_VALUE, 0)
        set(v) = sp.edit().putInt(KEY_EDGE_VALUE, v.coerceAtLeast(0)).apply()

    var maxW: Int
        get() = sp.getInt(KEY_MAX_W, 0)
        set(v) = sp.edit().putInt(KEY_MAX_W, v.coerceAtLeast(0)).apply()

    var maxH: Int
        get() = sp.getInt(KEY_MAX_H, 0)
        set(v) = sp.edit().putInt(KEY_MAX_H, v.coerceAtLeast(0)).apply()

    var targetKB: Int
        get() = sp.getInt(KEY_TARGET_KB, 0)
        set(v) = sp.edit().putInt(KEY_TARGET_KB, v.coerceAtLeast(0)).apply()

    /**
     * Output format, deliberately not persisted: every cold start returns to WebP.
     * This is a one tap tool where the format is a standing default, so a temporary
     * switch to "original" must not stick to the next launch.
     */
    var format: Int
        get() = sessionFormat
        set(v) {
            sessionFormat = v.coerceIn(0, 3)
        }

    /** Output name mode: 0 keep the source name / 1 random suffix / 2 time stamp / 3 template. */
    var suffixMode: Int
        get() = sp.getInt(KEY_SUFFIX, 0)
        set(v) = sp.edit().putInt(KEY_SUFFIX, v.coerceIn(0, 3)).apply()

    /** Custom naming template: {name} {w} {h} {date} {time} {ext}, used when suffixMode is 3. */
    var outNameTemplate: String
        get() = sp.getString(KEY_OUT_TEMPLATE, "") ?: ""
        set(v) = sp.edit().putString(KEY_OUT_TEMPLATE, v).apply()

    /** Smart rules as a JSON array. An empty list disables them and matches the plain path. */
    var rules: List<Rule>
        get() = RuleStore.decode(sp.getString(KEY_RULES, null))
        set(v) = sp.edit().putString(KEY_RULES, RuleStore.encode(v)).apply()

    /** Overwrite same named files in the output folder; when off, (1)(2) is appended. */
    var overwrite: Boolean
        get() = sp.getBoolean(KEY_OVERWRITE, true)
        set(v) = sp.edit().putBoolean(KEY_OVERWRITE, v).apply()

    /**
     * Disguised extension: encode the target format but keep the original extension,
     * so a .jpg stays .jpg. Used to replace files in place with converted content.
     */
    var keepOriginalExt: Boolean
        get() = sp.getBoolean(KEY_KEEP_ORIGINAL_EXT, false)
        set(v) = sp.edit().putBoolean(KEY_KEEP_ORIGINAL_EXT, v).apply()

    /** Thumbnails on the left of each row. Off makes the list denser and skips decoding. */
    var showThumb: Boolean
        get() = sp.getBoolean(KEY_SHOW_THUMB, true)
        set(v) = sp.edit().putBoolean(KEY_SHOW_THUMB, v).apply()

    /**
     * Parallel acceleration for batch compression, on by default.
     *
     * On: up to four small images encode at once, measured about 3x faster, tiered
     * small, medium, large with tiers running serially, so large images wait for the
     * small batch. The price is a multiplied memory peak, near 30 MB per megapixel per
     * lane, and the per image progress and "skip this one" disappear while two or more
     * images really run together.
     * Off: strictly serial, least memory, most predictable, slow images can be skipped.
     * Turn it off on memory constrained or crash prone devices.
     */
    var parallel: Boolean
        get() = sp.getBoolean(KEY_PARALLEL, true)
        set(v) = sp.edit().putBoolean(KEY_PARALLEL, v).apply()

    /** Tapping a row opens the source image full screen. */
    var tapPreview: Boolean
        get() = sp.getBoolean(KEY_TAP_PREVIEW, true)
        set(v) = sp.edit().putBoolean(KEY_TAP_PREVIEW, v).apply()

    /** Long pressing a row starts multi select deletion. */
    var multiSelect: Boolean
        get() = sp.getBoolean(KEY_MULTI_SELECT, true)
        set(v) = sp.edit().putBoolean(KEY_MULTI_SELECT, v).apply()

    /** Show progress and elapsed time inside a row once an image runs longer than three seconds. */
    var itemProgress: Boolean
        get() = sp.getBoolean(KEY_ITEM_PROGRESS, true)
        set(v) = sp.edit().putBoolean(KEY_ITEM_PROGRESS, v).apply()

    /** Run oxipng over PNG output as a second lossless pass. */
    var optPng: Boolean
        get() = sp.getBoolean(KEY_OPT_PNG, true)
        set(v) = sp.edit().putBoolean(KEY_OPT_PNG, v).apply()

    /** WebP mode: 0 lossy / 1 near-lossless / 2 lossless / 3 auto (content based). */
    var webpMode: Int
        get() = sp.getInt(KEY_WEBP_MODE, 0)
        set(v) = sp.edit().putInt(KEY_WEBP_MODE, v.coerceIn(0, 3)).apply()

    /** Encoding engine: 0 = Tuya core (Rust), 1 = system (Android platform). Core by default. */
    var engine: Int
        get() = if (sp.getInt(KEY_ENGINE, 0) == 1) 1 else 0
        set(v) = sp.edit().putInt(KEY_ENGINE, if (v == 1) 1 else 0).apply()

    /**
     * WebP effort: 4 balanced, 6 strongest search; only those two exist.
     * Migration: users of the old "strong compression" switch map to 6.
     */
    var webpMethod: Int
        get() = if (sp.contains(KEY_WEBP_METHOD)) {
            if (sp.getInt(KEY_WEBP_METHOD, 4) >= 6) 6 else 4
        } else if (sp.getBoolean(KEY_STRONG_COMPRESS, false)) 6 else 4
        set(v) = sp.edit().putInt(KEY_WEBP_METHOD, if (v >= 6) 6 else 4).apply()

    /** sharp_yuv: better edges, possibly larger output, lossy only. Old strong users map to on. */
    var sharpYuv: Boolean
        get() = if (sp.contains(KEY_SHARP_YUV)) {
            sp.getBoolean(KEY_SHARP_YUV, false)
        } else {
            sp.getBoolean(KEY_STRONG_COMPRESS, false)
        }
        set(v) = sp.edit().putBoolean(KEY_SHARP_YUV, v).apply()

    /**
     * When converting to WebP, a JPG or PNG under 50 KB is copied instead of converted.
     * Such images are already squeezed, so re-encoding only loses quality. On by default.
     */
    var skipSmallWebp: Boolean
        get() = sp.getBoolean(KEY_SKIP_SMALL_WEBP, true)
        set(v) = sp.edit().putBoolean(KEY_SKIP_SMALL_WEBP, v).apply()

    /** Show the source dimensions and format in the list. */
    var showMeta: Boolean
        get() = sp.getBoolean(KEY_SHOW_META, true)
        set(v) = sp.edit().putBoolean(KEY_SHOW_META, v).apply()

    /** Compact mode: hide explanatory small print on the home screen, keeping actions and data. */
    var compactMode: Boolean
        get() = sp.getBoolean(KEY_COMPACT_MODE, false)
        set(v) = sp.edit().putBoolean(KEY_COMPACT_MODE, v).apply()

    /** Compare source and output side by side in the preview. */
    var comparePreview: Boolean
        get() = sp.getBoolean(KEY_COMPARE, true)
        set(v) = sp.edit().putBoolean(KEY_COMPARE, v).apply()

    /** Write into an output folder per batch time. */
    var batchDir: Boolean
        get() = sp.getBoolean(KEY_BATCH_DIR, false)
        set(v) = sp.edit().putBoolean(KEY_BATCH_DIR, v).apply()

    /** Suggest a format from the image kind: screenshots and graphics lossless, photos lossy. */
    var smartSuggest: Boolean
        get() = sp.getBoolean(KEY_SMART_SUGGEST, true)
        set(v) = sp.edit().putBoolean(KEY_SMART_SUGGEST, v).apply()

    /** Post a notification when a batch finishes; on by default to keep the old behaviour. */
    var notifyDone: Boolean
        get() = sp.getBoolean(KEY_NOTIFY_DONE, true)
        set(v) = sp.edit().putBoolean(KEY_NOTIFY_DONE, v).apply()

    /** Ask for the notification permission once instead of on every start. */
    var notifAsked: Boolean
        get() = sp.getBoolean(KEY_NOTIF_ASKED, false)
        set(v) = sp.edit().putBoolean(KEY_NOTIF_ASKED, v).apply()

    /** Keep the ICC profile: wide gamut photos look washed out without it. */
    var keepIcc: Boolean
        get() = sp.getBoolean(KEY_KEEP_ICC, false)
        set(v) = sp.edit().putBoolean(KEY_KEEP_ICC, v).apply()

    /** Skip animated images (GIF, animated WebP) at import: re-encoding keeps one frame. */
    var skipAnimated: Boolean
        get() = sp.getBoolean(KEY_SKIP_ANIM, true)
        set(v) = sp.edit().putBoolean(KEY_SKIP_ANIM, v).apply()

    /** Skip Ultra HDR and gainmap photos at import: re-encoding drops the whole HDR layer. */
    var skipHdr: Boolean
        get() = sp.getBoolean(KEY_SKIP_HDR, true)
        set(v) = sp.edit().putBoolean(KEY_SKIP_HDR, v).apply()

    var outDir: String
        get() = sp.getString(KEY_OUT_DIR, null)
            ?: Storage.defaultOutDir(AppStrings.of(appContext)).absolutePath
        set(v) = sp.edit().putString(KEY_OUT_DIR, v).apply()

    var keepAlive: Boolean
        get() = sp.getBoolean(KEY_KEEP_ALIVE, true)
        set(v) = sp.edit().putBoolean(KEY_KEEP_ALIVE, v).apply()

    /** Keep capture info (time, model, GPS). Turning it off saves a little more size. */
    var keepExif: Boolean
        get() = sp.getBoolean(KEY_KEEP_EXIF, false)
        set(v) = sp.edit().putBoolean(KEY_KEEP_EXIF, v).apply()

    /** Bottom bar labels: true shows icon and text, false shows icons only. */
    var barLabel: Boolean
        get() = sp.getBoolean(KEY_BAR_LABEL, true)
        set(v) = sp.edit().putBoolean(KEY_BAR_LABEL, v).apply()

    /** Theme mode: 0 follow system / 1 light / 2 dark. */
    var themeMode: Int
        get() = sp.getInt(KEY_THEME_MODE, THEME_SYSTEM)
        set(v) = sp.edit().putInt(KEY_THEME_MODE, v.coerceIn(0, 2)).apply()

    /** Palette id, "classic" by default, which is the original look. */
    var paletteId: String
        get() = sp.getString(KEY_PALETTE_ID, "classic") ?: "classic"
        set(v) = sp.edit().putString(KEY_PALETTE_ID, v).apply()

    /**
     * In-app language: [LANG_SYSTEM] follows the system, [LANG_ZH] and [LANG_EN]
     * pin one table regardless of the system settings.
     */
    var appLang: String
        get() = sp.getString(KEY_APP_LANG, LANG_SYSTEM) ?: LANG_SYSTEM
        set(v) = sp.edit().putString(KEY_APP_LANG, v).apply()

    /** Accent color of the first user colored palette, stored as ARGB. */
    var custom1: Int
        get() = sp.getInt(KEY_CUSTOM_1, DEFAULT_CUSTOM_1)
        set(v) = sp.edit().putInt(KEY_CUSTOM_1, v).apply()

    /** Accent color of the second user colored palette, stored as ARGB. */
    var custom2: Int
        get() = sp.getInt(KEY_CUSTOM_2, DEFAULT_CUSTOM_2)
        set(v) = sp.edit().putInt(KEY_CUSTOM_2, v).apply()

    /** Writes the accent of a customizable palette by its palette id. */
    fun setCustomAccent(paletteId: String, argb: Int) {
        if (paletteId == CUSTOM_PALETTE_1) custom1 = argb else custom2 = argb
    }

    /** Home brightness value (-60..60); kept even while the slider is hidden in settings. */
    var brightness: Int
        get() = sp.getInt(KEY_BRIGHTNESS, 0).coerceIn(-60, 60)
        set(v) = sp.edit().putInt(KEY_BRIGHTNESS, v.coerceIn(-60, 60)).apply()

    /** Whether the home brightness bar is shown; hiding it also makes compression ignore brightness. */
    var showBrightness: Boolean
        get() = sp.getBoolean(KEY_SHOW_BRIGHTNESS, true)
        set(v) = sp.edit().putBoolean(KEY_SHOW_BRIGHTNESS, v).apply()

    fun params(): Params =
        Params(
            engine = engine,
            quality = qualityFor(format),
            maxW = maxW,
            maxH = maxH,
            targetKB = targetKB,
            format = format,
            keepExif = keepExif,
            optPng = optPng,
            webpMode = webpMode,
            webpMethod = webpMethod,
            sharpYuv = sharpYuv,
            keepIcc = keepIcc,
            edgeMode = edgeMode,
            edgeValue = edgeValue,
            skipSmallWebp = skipSmallWebp,
            brightness = brightness.coerceIn(-60, 60)
        )

    fun saveParams(p: Params) {
        format = p.format
        setQuality(p.format, p.quality)
        sp.edit()
            .putInt(KEY_MAX_W, p.maxW.coerceAtLeast(0))
            .putInt(KEY_MAX_H, p.maxH.coerceAtLeast(0))
            .putInt(KEY_TARGET_KB, p.targetKB.coerceAtLeast(0))
            .putBoolean(KEY_KEEP_EXIF, p.keepExif)
            .putInt(KEY_EDGE_MODE, p.edgeMode.coerceIn(0, 3))
            .putInt(KEY_EDGE_VALUE, p.edgeValue.coerceAtLeast(0))
            .putInt(KEY_BRIGHTNESS, p.brightness.coerceIn(-60, 60))
            .apply()
    }

    /** Folder of the last import, so the next directory browse opens there. */
    var inputDir: String?
        get() = sp.getString(KEY_INPUT_DIR, null)
        set(v) = sp.edit().putString(KEY_INPUT_DIR, v).apply()

    /** The two preset buttons of the compression panel. */
    var preset1: Preset
        get() = decodePreset(sp.getString(KEY_PRESET_1, null), DEFAULT_PRESET_1)
        set(v) = sp.edit().putString(KEY_PRESET_1, encodePreset(v)).apply()

    var preset2: Preset
        get() = decodePreset(sp.getString(KEY_PRESET_2, null), DEFAULT_PRESET_2)
        set(v) = sp.edit().putString(KEY_PRESET_2, encodePreset(v)).apply()

    fun outDirFile(): File = File(outDir)

    companion object {
        /** Format choice of this run; a killed process returns to WebP. */
        private var sessionFormat = 3

        const val KEY_QUALITY = "quality"
        const val KEY_Q_JPG = "quality_jpg"
        const val KEY_Q_WEBP = "quality_webp"
        const val KEY_EDGE_MODE = "edge_mode"
        const val KEY_EDGE_VALUE = "edge_value"
        const val KEY_MAX_W = "max_w"
        const val KEY_MAX_H = "max_h"
        const val KEY_MAX_EDGE = "max_edge"
        const val KEY_TARGET_KB = "target_kb"
        const val KEY_BRIGHTNESS = "brightness"
        const val KEY_SHOW_BRIGHTNESS = "show_brightness_bar"
        const val KEY_OUT_TEMPLATE = "out_name_template"
        const val KEY_RULES = "smart_rules"
        const val KEY_FORMAT = "format"
        const val KEY_OUT_DIR = "out_dir"
        const val KEY_INPUT_DIR = "input_dir"
        const val KEY_KEEP_ALIVE = "keep_alive"
        const val KEY_KEEP_EXIF = "keep_exif"
        const val KEY_BAR_LABEL = "bar_label"
        const val KEY_THEME_MODE = "theme_mode"
        const val KEY_PALETTE_ID = "palette"
        const val KEY_APP_LANG = "app_lang"
        const val KEY_CUSTOM_1 = "custom_accent_1"
        const val KEY_CUSTOM_2 = "custom_accent_2"

        /** Language choices: follow the system, or pin Chinese or English. */
        const val LANG_SYSTEM = "system"
        const val LANG_ZH = "zh"
        const val LANG_EN = "en"

        /** Factory accents of the two customizable palettes: amber and rose. */
        const val DEFAULT_CUSTOM_1 = 0xFFB26A00.toInt()
        const val DEFAULT_CUSTOM_2 = 0xFFB3355A.toInt()
        const val KEY_SUFFIX = "suffix_mode"
        const val KEY_OVERWRITE = "overwrite"
        const val KEY_KEEP_ORIGINAL_EXT = "keep_original_ext"
        const val KEY_SHOW_THUMB = "show_thumb"
        const val KEY_PARALLEL = "parallel_batch"
        const val KEY_TAP_PREVIEW = "tap_preview"
        const val KEY_MULTI_SELECT = "multi_select"
        const val KEY_ITEM_PROGRESS = "item_progress"
        const val KEY_OPT_PNG = "opt_png"
        // Legacy boolean, migrated into webpMode; kept so an old value can still be read
        const val KEY_WEBP_LOSSLESS = "webp_lossless"
        const val KEY_WEBP_MODE = "webp_mode"
        const val KEY_ENGINE = "engine"
        const val KEY_WEBP_METHOD = "webp_method"
        const val KEY_SHARP_YUV = "sharp_yuv"
        // Legacy strong compression switch, migrated into webp_method and sharp_yuv
        const val KEY_STRONG_COMPRESS = "strong_compress"
        const val KEY_SKIP_SMALL_WEBP = "skip_small_webp"
        const val KEY_SHOW_META = "show_meta"
        const val KEY_COMPACT_MODE = "compact_mode"
        const val KEY_COMPARE = "compare_preview"
        const val KEY_BATCH_DIR = "batch_dir"
        const val KEY_SMART_SUGGEST = "smart_suggest"
        const val KEY_KEEP_ICC = "keep_icc"
        const val KEY_NOTIF_ASKED = "notif_asked"
        const val KEY_NOTIFY_DONE = "notify_done"
        const val KEY_SKIP_ANIM = "skip_anim"
        const val KEY_SKIP_HDR = "skip_hdr"
        const val KEY_PRESET_1 = "preset_1"
        const val KEY_PRESET_2 = "preset_2"
    }
}

private fun encodePreset(p: Preset): String = JSONObject().apply {
    put("n", p.name)
    put("q", p.quality)
    put("w", p.maxW)
    put("h", p.maxH)
    put("k", p.targetKB)
    put("f", p.format)
}.toString()

private fun decodePreset(raw: String?, def: Preset): Preset {
    if (raw.isNullOrEmpty()) return def
    return runCatching {
        val o = JSONObject(raw)
        Preset(
            name = o.optString("n", def.name).ifBlank { def.name },
            quality = o.optInt("q", def.quality).coerceIn(1, 100),
            maxW = o.optInt("w", def.maxW).coerceAtLeast(0),
            maxH = o.optInt("h", def.maxH).coerceAtLeast(0),
            targetKB = o.optInt("k", def.targetKB).coerceAtLeast(0),
            format = o.optInt("f", def.format).coerceIn(0, 3)
        )
    }.getOrDefault(def)
}
