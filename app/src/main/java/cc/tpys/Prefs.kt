package cc.tpys

import android.content.Context
import org.json.JSONObject
import java.io.File
import kotlin.math.roundToInt

/** 压缩参数。对应 1.9 主界面上的四项：格式、质量、最大尺寸、最大文件大小。 */
data class Params(
    /** 编码引擎：0=图压(Rust 自处理) / 1=系统(Android 原生 API) */
    val engine: Int = 0,
    val quality: Int = 80,
    /** 最大宽度，0 = 不限 */
    val maxW: Int = 0,
    /** 最大高度，0 = 不限 */
    val maxH: Int = 0,
    /** 目标体积上限 KB，0 = 不限。仅对有损格式生效 */
    val targetKB: Int = 0,
    /** 0 跟随输入 / 1 JPG / 2 PNG / 3 WEBP（默认 WEBP：同画质下体积最小） */
    val format: Int = 3,
    /** 保留 EXIF 元数据，默认关：与浏览器 canvas 编码路径一致，体积更小 */
    val keepExif: Boolean = false,
    /** PNG 输出后跑 oxipng 二次无损压缩 */
    val optPng: Boolean = true,
    /** WebP 编码模式：0 有损(quality) / 1 近无损(near-lossless) / 2 无损 */
    val webpMode: Int = 0,
    /** WebP 编码力度：4=均衡 / 6=最强搜索（实测慢约 7 倍，体积约再小 4%）。与 sharpYuv 独立 */
    val webpMethod: Int = 4,
    /** sharp_yuv：RGB→YUV 更精确、画质更好，体积可能略增；仅有损档生效 */
    val sharpYuv: Boolean = false,
    /** 保留 ICC 色彩配置，默认关：去元数据是省体积大头；广色域照片需手动开 */
    val keepIcc: Boolean = false,
    /** 尺寸模式：0 宽×高 / 1 长边 / 2 短边 / 3 百分比 */
    val edgeMode: Int = 0,
    /** 长边、短边的像素值，或百分比（1–99）。只在 edgeMode != 0 时使用 */
    val edgeValue: Int = 0,
    /** 转 WebP 时，原 JPG/PNG 小于 50KB 就跳过：原图已被压得很狠，再转只会二次损失 */
    val skipSmallWebp: Boolean = false
) {
    val formatLabel: String
        get() = when (format) {
            1 -> "JPG"
            2 -> if (optPng) "PNG·oxipng" else "PNG"
            3 -> when (webpMode) {
                2 -> "WEBP 无损"
                1 -> "WEBP 近无损"
                // 自动档逐张判别，截图/插图会走近无损而忽略 sharp_yuv，
                // 所以这里不显示「锐」——否则会让人误以为它生效了（实测开关哈希相同）
                3 -> buildString {
                    append("WEBP 自动")
                    if (webpMethod >= 6) append("·m6")
                }
                else -> buildString {
                    append("WEBP")
                    if (webpMethod >= 6) append("·m6")
                    if (sharpYuv) append("·锐")
                }
            }
            else -> "跟随输入"
        }

    val sizeLabel: String
        get() = when (edgeMode) {
            1 -> if (edgeValue > 0) "长边 ≤$edgeValue" else "原尺寸"
            2 -> if (edgeValue > 0) "短边 ≤$edgeValue" else "原尺寸"
            3 -> if (edgeValue in 1..100) "$edgeValue%" else "原尺寸"
            else -> when {
                maxW > 0 && maxH > 0 -> "≤${maxW}×${maxH}"
                maxW > 0 -> "宽 ≤$maxW"
                maxH > 0 -> "高 ≤$maxH"
                else -> "原尺寸"
            }
        }

    /**
     * 把「长边 / 短边 / 百分比」换算成核心库认识的宽高上限。
     *
     * 长边模式不必看原图：等比缩放后长边 ≤v 等价于宽 ≤v 且 高 ≤v。
     * 短边与百分比要先知道原图尺寸，所以按每张图各自算——
     * 同一套参数下，横图竖图各缩各的，这才是这两个模式的本来意思。
     */
    fun resolve(srcW: Int, srcH: Int): Params {
        if (edgeMode == 0) return this
        // 读不到尺寸就别瞎猜，按不限处理（宁可不动也不要缩错）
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
     * 按当前参数推算「缩放后」的像素尺寸，仅用于输出文件名的 {w}/{h} 占位符。
     * 与核心库缩放规则一致：先套边模式，再按宽/高上限等比收；
     * 读不到源尺寸时返回 0,0，模板里对应位置留空而不是瞎编一个数。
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

    fun summary(): String =
        buildString {
            append(formatLabel)
            // 只有纯无损(模式2)下质量与体积上限都不起作用；近无损仍吃质量
            val lossless = format == 3 && webpMode == 2
            if (!lossless) {
                append(" · 质量 ")
                append(quality)
            }
            append(" · ")
            append(sizeLabel)
            if (targetKB > 0 && !lossless) append(" · ≤${targetKB}KB")
        }
}

/** 参数预设：按钮名 + 一整套压缩参数，点按钮就整体覆盖当前参数 */
data class Preset(
    val name: String,
    val quality: Int = 80,
    val maxW: Int = 0,
    val maxH: Int = 0,
    val targetKB: Int = 0,
    val format: Int = 3
) {
    /** 预设只描述参数本身，无损开关是全局设置，这里按「未开启」显示纯格式名 */
    fun summary(): String =
        Params(quality, maxW, maxH, targetKB, format, optPng = false).summary()

    /** 套用到当前参数上，保留全局的 EXIF 开关。预设固定是「宽×高」模式 */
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

/** 设置项持久化。键名与旧版语义对齐，便于日后迁移。 */
class Prefs(context: Context) {

    private val sp = context.getSharedPreferences("tuya", Context.MODE_PRIVATE)

    init {
        // 旧版只有「长边上限」，升级后搬到宽高两个独立字段
        if (sp.contains(KEY_MAX_EDGE) && !sp.contains(KEY_MAX_W)) {
            val v = sp.getInt(KEY_MAX_EDGE, 0)
            sp.edit()
                .putInt(KEY_MAX_W, v)
                .putInt(KEY_MAX_H, v)
                .remove(KEY_MAX_EDGE)
                .apply()
        }
        // 旧版把格式存过盘，清掉，避免下次启动读回「原格式」
        if (sp.contains(KEY_FORMAT)) sp.edit().remove(KEY_FORMAT).apply()
        // 旧版只有一个质量值，升级后拆成 JPG / WEBP 两份，旧值作为共同起点
        if (sp.contains(KEY_QUALITY) && !sp.contains(KEY_Q_JPG)) {
            val q = sp.getInt(KEY_QUALITY, 80).coerceIn(1, 100)
            sp.edit().putInt(KEY_Q_JPG, q).putInt(KEY_Q_WEBP, q).apply()
        }
        // 旧版 WebP 无损布尔开关升级为三档模式：原 true → 模式2（纯无损）
        if (sp.contains(KEY_WEBP_LOSSLESS) && !sp.contains(KEY_WEBP_MODE)) {
            val wasLossless = sp.getBoolean(KEY_WEBP_LOSSLESS, false)
            sp.edit().putInt(KEY_WEBP_MODE, if (wasLossless) 2 else 0).apply()
        }
    }

    /** JPG（以及 PNG 以外的有损输出）用的质量 */
    var qualityJpeg: Int
        get() = sp.getInt(KEY_Q_JPG, 80)
        set(v) = sp.edit().putInt(KEY_Q_JPG, v.coerceIn(1, 100)).apply()

    /** WebP 用的质量。同数值下观感与 JPG 不同，所以单独存一份 */
    var qualityWebp: Int
        get() = sp.getInt(KEY_Q_WEBP, 80)
        set(v) = sp.edit().putInt(KEY_Q_WEBP, v.coerceIn(1, 100)).apply()

    /** 该输出格式对应的质量。PNG 无损、原格式跟随输入，都归到 JPG 这一档 */
    fun qualityFor(format: Int): Int = if (format == 3) qualityWebp else qualityJpeg

    fun setQuality(format: Int, v: Int) {
        if (format == 3) qualityWebp = v else qualityJpeg = v
    }

    var quality: Int
        get() = qualityFor(format)
        set(v) = setQuality(format, v)

    /** 尺寸模式：0 宽×高 / 1 长边 / 2 短边 / 3 百分比 */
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
     * 输出格式。刻意不持久化：每次冷启动都回到 WEBP。
     * 重写的是「一键图压」这种随手用的工具，格式是常驻默认值，
     * 上次临时改成的「原格式」不该在下次开 App 时还粘着。
     */
    var format: Int
        get() = sessionFormat
        set(v) {
            sessionFormat = v.coerceIn(0, 3)
        }

    /** 输出文件名：0 沿用源文件名 / 1 追加随机字符 / 2 追加日期时间 / 3 按模板。
     * 对应 1.9 的「输出文件名」三档，模板是后加的第四档。
     */
    var suffixMode: Int
        get() = sp.getInt(KEY_SUFFIX, 0)
        set(v) = sp.edit().putInt(KEY_SUFFIX, v.coerceIn(0, 3)).apply()

    /** 自定义命名模板：{name} {w} {h} {date} {time} {ext}，仅 suffixMode=3 使用 */
    var outNameTemplate: String
        get() = sp.getString(KEY_OUT_TEMPLATE, "") ?: ""
        set(v) = sp.edit().putString(KEY_OUT_TEMPLATE, v).apply()

    /** 智能规则（JSON 数组）。空列表 = 关闭，行为与无规则一致 */
    var rules: List<Rule>
        get() = RuleStore.decode(sp.getString(KEY_RULES, null))
        set(v) = sp.edit().putString(KEY_RULES, RuleStore.encode(v)).apply()

    /** 覆盖输出目录里的同名文件；关掉则自动加 (1)(2) */
    var overwrite: Boolean
        get() = sp.getBoolean(KEY_OVERWRITE, true)
        set(v) = sp.edit().putBoolean(KEY_OVERWRITE, v).apply()

    /**
     * 伪装后缀：实际按目标格式编码，但输出文件保留原扩展名（.jpg 仍叫 .jpg）。
     * 用于把转换后的文件原地替换回原文件夹——路径、文件名都不变，只有内容是新格式。
     */
    var keepOriginalExt: Boolean
        get() = sp.getBoolean(KEY_KEEP_ORIGINAL_EXT, false)
        set(v) = sp.edit().putBoolean(KEY_KEEP_ORIGINAL_EXT, v).apply()

    /** 列表左侧缩略图。关掉后列表更紧凑，也不再为每张图解码一次 */
    var showThumb: Boolean
        get() = sp.getBoolean(KEY_SHOW_THUMB, true)
        set(v) = sp.edit().putBoolean(KEY_SHOW_THUMB, v).apply()

    /**
     * 批量压缩并行加速，默认开。
     *
     * 开：小图最多 4 张同时编码，实测约 3 倍速；按小→中→大分档，档位之间串行
     *    （大图要等小图那批跑完）。代价是内存峰值成倍上涨（约 30MB/MP/路），
     *    且真有两张以上同时跑时，「逐张进度」「跳过本张」会被隐藏。
     * 关：逐张串行，最省内存、行为最可预期，慢图还能单独跳过。
     * 内存吃紧或遇到闪退的老机器可以关掉。
     */
    var parallel: Boolean
        get() = sp.getBoolean(KEY_PARALLEL, true)
        set(v) = sp.edit().putBoolean(KEY_PARALLEL, v).apply()

    /** 点击列表项全屏预览原图 */
    var tapPreview: Boolean
        get() = sp.getBoolean(KEY_TAP_PREVIEW, true)
        set(v) = sp.edit().putBoolean(KEY_TAP_PREVIEW, v).apply()

    /** 长按列表项进入多选删除 */
    var multiSelect: Boolean
        get() = sp.getBoolean(KEY_MULTI_SELECT, true)
        set(v) = sp.edit().putBoolean(KEY_MULTI_SELECT, v).apply()

    /** 单张处理超过 3 秒时，在行内显示进度与耗时 */
    var itemProgress: Boolean
        get() = sp.getBoolean(KEY_ITEM_PROGRESS, true)
        set(v) = sp.edit().putBoolean(KEY_ITEM_PROGRESS, v).apply()

    /** PNG 输出后用 oxipng 再压一遍（纯无损） */
    var optPng: Boolean
        get() = sp.getBoolean(KEY_OPT_PNG, true)
        set(v) = sp.edit().putBoolean(KEY_OPT_PNG, v).apply()

    /** WebP 编码模式：0 有损 / 1 近无损 / 2 无损 / 3 自动(按内容判别) */
    var webpMode: Int
        get() = sp.getInt(KEY_WEBP_MODE, 0)
        set(v) = sp.edit().putInt(KEY_WEBP_MODE, v.coerceIn(0, 3)).apply()

    /** 编码引擎：0=图压(Rust 自处理) / 1=系统(Android 原生)。默认图压 */
    var engine: Int
        get() = if (sp.getInt(KEY_ENGINE, 0) == 1) 1 else 0
        set(v) = sp.edit().putInt(KEY_ENGINE, if (v == 1) 1 else 0).apply()

    /**
     * WebP 编码力度：4=均衡 / 6=最强搜索。只认这两档。
     * 迁移：旧版开过「强力压缩」的用户首次升级时映射到 6。
     */
    var webpMethod: Int
        get() = if (sp.contains(KEY_WEBP_METHOD)) {
            if (sp.getInt(KEY_WEBP_METHOD, 4) >= 6) 6 else 4
        } else if (sp.getBoolean(KEY_STRONG_COMPRESS, false)) 6 else 4
        set(v) = sp.edit().putInt(KEY_WEBP_METHOD, if (v >= 6) 6 else 4).apply()

    /** sharp_yuv：画质更好、体积可能略增；仅有损档生效。旧强压用户首次升级映射为开。 */
    var sharpYuv: Boolean
        get() = if (sp.contains(KEY_SHARP_YUV)) {
            sp.getBoolean(KEY_SHARP_YUV, false)
        } else {
            sp.getBoolean(KEY_STRONG_COMPRESS, false)
        }
        set(v) = sp.edit().putBoolean(KEY_SHARP_YUV, v).apply()

    /**
     * 转 WebP 时，原 JPG/PNG 小于 50KB 就跳过转换、原样复制到输出目录。
     * 这么小的图本身已被高度压缩，再转只是二次损失。默认开启。
     */
    var skipSmallWebp: Boolean
        get() = sp.getBoolean(KEY_SKIP_SMALL_WEBP, true)
        set(v) = sp.edit().putBoolean(KEY_SKIP_SMALL_WEBP, v).apply()

    /** 列表项显示原图尺寸与格式 */
    var showMeta: Boolean
        get() = sp.getBoolean(KEY_SHOW_META, true)
        set(v) = sp.edit().putBoolean(KEY_SHOW_META, v).apply()
    /** 简洁模式：隐藏主页说明性小字，默认关，保留操作、状态与结果数据。 */
    var compactMode: Boolean
        get() = sp.getBoolean(KEY_COMPACT_MODE, false)
        set(v) = sp.edit().putBoolean(KEY_COMPACT_MODE, v).apply()


    /** 预览里左右对比原图与输出 */
    var comparePreview: Boolean
        get() = sp.getBoolean(KEY_COMPARE, true)
        set(v) = sp.edit().putBoolean(KEY_COMPARE, v).apply()

    /** 输出到「输出目录/批次时间」子目录 */
    var batchDir: Boolean
        get() = sp.getBoolean(KEY_BATCH_DIR, false)
        set(v) = sp.edit().putBoolean(KEY_BATCH_DIR, v).apply()

    /** 按图片类型给出格式建议（截图/图形 → 无损，照片 → 有损） */
    var smartSuggest: Boolean
        get() = sp.getBoolean(KEY_SMART_SUGGEST, true)
        set(v) = sp.edit().putBoolean(KEY_SMART_SUGGEST, v).apply()

    /** 压缩完成后是否发通知；默认开，保持原有行为。 */
    var notifyDone: Boolean
        get() = sp.getBoolean(KEY_NOTIFY_DONE, true)
        set(v) = sp.edit().putBoolean(KEY_NOTIFY_DONE, v).apply()

    /** 只问一次通知权限，别每次点开始都弹 */
    var notifAsked: Boolean
        get() = sp.getBoolean(KEY_NOTIF_ASKED, false)
        set(v) = sp.edit().putBoolean(KEY_NOTIF_ASKED, v).apply()

    /** 保留 ICC 色彩配置：广色域照片（Display P3）不加会明显发灰 */
    var keepIcc: Boolean
        get() = sp.getBoolean(KEY_KEEP_ICC, false)
        set(v) = sp.edit().putBoolean(KEY_KEEP_ICC, v).apply()

    /** 导入时跳过动图（GIF / 动态 WebP）：重编码只会留下第一帧 */
    var skipAnimated: Boolean
        get() = sp.getBoolean(KEY_SKIP_ANIM, true)
        set(v) = sp.edit().putBoolean(KEY_SKIP_ANIM, v).apply()

    /** 导入时跳过 Ultra HDR / HDR gainmap 照片：重编码会丢掉整个 HDR 层 */
    var skipHdr: Boolean
        get() = sp.getBoolean(KEY_SKIP_HDR, true)
        set(v) = sp.edit().putBoolean(KEY_SKIP_HDR, v).apply()

    var outDir: String
        get() = sp.getString(KEY_OUT_DIR, null) ?: Storage.defaultOutDir().absolutePath
        set(v) = sp.edit().putString(KEY_OUT_DIR, v).apply()

    var keepAlive: Boolean
        get() = sp.getBoolean(KEY_KEEP_ALIVE, true)
        set(v) = sp.edit().putBoolean(KEY_KEEP_ALIVE, v).apply()

    /** 保留拍摄信息（时间、机型、GPS）。关掉可再省一点体积 */
    var keepExif: Boolean
        get() = sp.getBoolean(KEY_KEEP_EXIF, false)
        set(v) = sp.edit().putBoolean(KEY_KEEP_EXIF, v).apply()

    /** 底栏是否显示文字：true = 图标+文字，false = 仅图标 */
    var barLabel: Boolean
        get() = sp.getBoolean(KEY_BAR_LABEL, true)
        set(v) = sp.edit().putBoolean(KEY_BAR_LABEL, v).apply()

    /** 主题模式：0 跟随系统 / 1 浅色 / 2 深色 */
    var themeMode: Int
        get() = sp.getInt(KEY_THEME_MODE, THEME_SYSTEM)
        set(v) = sp.edit().putInt(KEY_THEME_MODE, v.coerceIn(0, 2)).apply()

    /** 配色方案 id：默认「经典蓝」= 图压原有配色 */
    var paletteId: String
        get() = sp.getString(KEY_PALETTE_ID, "classic") ?: "classic"
        set(v) = sp.edit().putString(KEY_PALETTE_ID, v).apply()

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
            skipSmallWebp = skipSmallWebp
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
            .apply()
    }

    /** 上次导入图片的文件夹，下次打开目录浏览器直接定位过去 */
    var inputDir: String?
        get() = sp.getString(KEY_INPUT_DIR, null)
        set(v) = sp.edit().putString(KEY_INPUT_DIR, v).apply()

    /** 压缩参数面板里的两个预设按钮 */
    var preset1: Preset
        get() = decodePreset(sp.getString(KEY_PRESET_1, null), DEFAULT_PRESET_1)
        set(v) = sp.edit().putString(KEY_PRESET_1, encodePreset(v)).apply()

    var preset2: Preset
        get() = decodePreset(sp.getString(KEY_PRESET_2, null), DEFAULT_PRESET_2)
        set(v) = sp.edit().putString(KEY_PRESET_2, encodePreset(v)).apply()

    fun outDirFile(): File = File(outDir)

    private companion object {
        /** 本次运行的格式选择，进程被杀即回到 WEBP */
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
        const val KEY_SUFFIX = "suffix_mode"
        const val KEY_OVERWRITE = "overwrite"
        const val KEY_KEEP_ORIGINAL_EXT = "keep_original_ext"
        const val KEY_SHOW_THUMB = "show_thumb"
        const val KEY_PARALLEL = "parallel_batch"
        const val KEY_TAP_PREVIEW = "tap_preview"
        const val KEY_MULTI_SELECT = "multi_select"
        const val KEY_ITEM_PROGRESS = "item_progress"
        const val KEY_OPT_PNG = "opt_png"
        const val KEY_WEBP_LOSSLESS = "webp_lossless" // 旧版布尔开关，已迁移到 webpMode，保留常量仅为兼容读取
        const val KEY_WEBP_MODE = "webp_mode"
        const val KEY_ENGINE = "engine"
        const val KEY_WEBP_METHOD = "webp_method"
        const val KEY_SHARP_YUV = "sharp_yuv"
        const val KEY_STRONG_COMPRESS = "strong_compress" // 旧版强压开关，已迁移到 webp_method/sharp_yuv，保留仅为兼容读取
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
