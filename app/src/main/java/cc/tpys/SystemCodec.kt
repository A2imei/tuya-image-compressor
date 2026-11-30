package cc.tpys

import android.graphics.Bitmap
import android.graphics.ImageDecoder
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import kotlin.math.roundToInt

/**
 * 「系统模式」编解码：完全交给 Android 原生 API，不碰 app 的 Rust 核心。
 *
 * 与 [ImageBridge]（图压模式）并行的一条链路，产出同构的 [Result]。
 * 设计取舍：
 * - 解码统一走 ImageDecoder(ByteBuffer)：字节已在 Compressor 里读好，HEIF/AVIF/
 *   JPG/PNG/WEBP 系统都能解，且自动按 EXIF 转正；动图只取首帧（原本就 gated）。
 * - 编码走 Bitmap.compress：JPG→JPEG、PNG→PNG、WEBP 有损→WEBP_LOSSY、
 *   WEBP 近无损/无损→WEBP_LOSSLESS（lossless 档 quality 被系统忽略，语义一致）。
 * - 质量与最大尺寸生效；目标体积上限在系统模式忽略（系统 API 无此能力）。
 * - 没有 method / sharp_yuv / 去元数据这些细控——这正是与图压模式的对比点。
 */
object SystemCodec {

    /** 与 ImageBridge.Outcome 同构，便于 Compressor 复用同一套写出逻辑 */
    sealed interface Outcome {
        data class Ok(val bytes: ByteArray, val ext: String) : Outcome
        data class Fail(val reason: String) : Outcome
    }

    /** 解码后的像素上限（24MP RGBA≈96MB），超了先按面积降采样再解 */
    private const val MAX_DECODE_PIXELS = 24_000_000

    /**
     * 系统编解码一张图。
     *
     * @param bytes 源文件字节（uri/path 已由 Compressor 读好）
     * @param srcW/srcH 原图像素尺寸（读文件头得到），用于宽高/短边换算；0 表示未知
     * @param p 压缩参数（engine=1 时调用）
     * @param fallbackExt 输入格式，跟随原格式时用它决定输出格式
     */
    fun compress(
        bytes: ByteArray,
        srcW: Int,
        srcH: Int,
        p: Params,
        fallbackExt: String
    ): Outcome = try {
        val source = ImageDecoder.createSource(ByteBuffer.wrap(bytes))
        var decW = 0
        var decH = 0
        val bitmap = ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            decoder.setUnpremultipliedRequired(true)
            decW = info.size.width
            decH = info.size.height
            // 用 ImageDecoder 实际读到的尺寸换算；文件头尺寸(srcW/srcH)可能是 0
            val baseW = if (decW > 0) decW else srcW
            val baseH = if (decH > 0) decH else srcH
            val rp = p.resolve(baseW, baseH)
            val s = scaleFor(decW, decH, rp)
            if (s < 1.0) {
                decoder.setTargetSize(
                    (decW * s).roundToInt().coerceAtLeast(1),
                    (decH * s).roundToInt().coerceAtLeast(1)
                )
            }
        }

        val outFormat = resolveFormat(p, fallbackExt)
        val (compressFormat, quality, ext) = when (outFormat) {
            1 -> Triple(Bitmap.CompressFormat.JPEG, p.quality, "jpg")
            2 -> Triple(Bitmap.CompressFormat.PNG, 100, "png") // PNG 无损，quality 被忽略
            3 -> if (p.webpMode == 1 || p.webpMode == 2) {
                Triple(Bitmap.CompressFormat.WEBP_LOSSLESS, 100, "webp")
            } else {
                Triple(Bitmap.CompressFormat.WEBP_LOSSY, p.quality, "webp")
            }
            else -> when (fallbackExt.uppercase()) {
                "PNG" -> Triple(Bitmap.CompressFormat.PNG, 100, "png")
                "WEBP" -> Triple(Bitmap.CompressFormat.WEBP_LOSSY, p.quality, "webp")
                else -> Triple(Bitmap.CompressFormat.JPEG, p.quality, "jpg")
            }
        }

        // ARGB_8888 才能编 JPEG；系统解码可能是其它 config
        val encodable = if (compressFormat == Bitmap.CompressFormat.JPEG &&
            bitmap.config != Bitmap.Config.ARGB_8888
        ) {
            val copy = bitmap.copy(Bitmap.Config.ARGB_8888, false)
                ?: throw IllegalStateException("像素格式转换失败")
            bitmap.recycle()
            copy
        } else bitmap

        val bos = ByteArrayOutputStream()
        val ok = encodable.compress(compressFormat, quality.coerceIn(0, 100), bos)
        encodable.recycle()
        if (!ok || bos.size() == 0) {
            Outcome.Fail("系统编码失败：该格式本机不支持")
        } else {
            Outcome.Ok(bos.toByteArray(), ext)
        }
    } catch (t: Throwable) {
        val raw = t.message.orEmpty()
        val hint = when {
            raw.contains("out of memory", true) || raw.contains("oom", true) ->
                "系统解码内存不足，试试降低最大尺寸"
            else -> "系统处理失败：${raw.ifBlank { t.javaClass.simpleName }}"
        }
        Outcome.Fail(hint)
    }

    /** 输出格式码 → 系统格式。0=跟随输入由 fallbackExt 决定 */
    private fun resolveFormat(p: Params, fallbackExt: String): Int = when (p.format) {
        1 -> 1
        2 -> 2
        3 -> 3
        else -> when (fallbackExt.uppercase()) {
            "PNG" -> 2
            "WEBP" -> 3
            else -> 1
        }
    }

    /** 与 HeifReader.scaleFor 同逻辑：先按最大宽高，再按像素闸门兜底 */
    private fun scaleFor(w: Int, h: Int, p: Params): Double {
        if (w <= 0 || h <= 0) return 1.0
        var s = 1.0
        if (p.maxW > 0 && w > p.maxW) s = p.maxW.toDouble() / w
        if (p.maxH > 0 && h > p.maxH) s = minOf(s, p.maxH.toDouble() / h)
        val px = w.toDouble() * h * s * s
        if (px > MAX_DECODE_PIXELS) s *= kotlin.math.sqrt(MAX_DECODE_PIXELS / px)
        return s
    }
}
