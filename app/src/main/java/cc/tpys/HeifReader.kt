package cc.tpys

import android.graphics.Bitmap
import android.graphics.ColorSpace
import android.graphics.ImageDecoder
import java.nio.ByteBuffer
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * HEIC / HEIF / AVIF 解码。
 *
 * 这两种格式没有编进核心库的解码器：libheif 要拖 libde265 与 C++ 工具链，
 * dav1d 要单独交叉编译，体积换不来收益。而系统解码是保证可用的
 * ——HEIF 自 Android 9、AVIF 自 Android 12（本项目 minSdk 31），
 * 所以解码放在这里，像素交给 Rust 编码，缩放与 ICC 回填仍在原生侧。
 *
 * 顺带解决方向：ImageDecoder 会按 EXIF 转正，所以这里取到的像素已经是「摆正」的，
 * 下游不必再旋转，也不会重复转一次。
 */
object HeifReader {

    class Decoded(
        /** RGBA8888，行优先 */
        val rgba: ByteArray,
        val w: Int,
        val h: Int,
        /** 原图显示尺寸，可能大于上面两个值（解码时按目标尺寸降过采样） */
        val srcW: Int,
        val srcH: Int,
        /** 容器 colr 盒里的 ICC；null 表示已转 sRGB 或本来没有 */
        val icc: ByteArray?
    )

    /** 解码后的像素上限：24MP 的 RGBA 是 96MB，再往上就该先缩再解 */
    private const val MAX_DECODE_PIXELS = 24_000_000

    private val HEIF_BRANDS = setOf(
        "heic", "heix", "heim", "heis", "hevc", "hevx", "mif1", "msf1", "avif", "avis"
    )

    /** 只读文件头判断是不是 HEIF 家族（含 AVIF）。 */
    fun matches(head: ByteArray): Boolean {
        if (head.size < 12) return false
        if (!(head[4] == 'f'.code.toByte() && head[5] == 't'.code.toByte() &&
                head[6] == 'y'.code.toByte() && head[7] == 'p'.code.toByte())
        ) return false
        return String(head, 8, 4, Charsets.US_ASCII) in HEIF_BRANDS
    }

    /**
     * 解码成 RGBA。失败直接抛异常，由调用方记一条「解码失败」。
     *
     * 像素尺寸在解码时就按目标尺寸降采样（`setTargetSize`）：
     * 12MP 全解是 48MB，而多数人只要 1280/1920 宽，先缩再解能省掉九成内存。
     */
    fun decode(bytes: ByteArray, p: Params): Decoded {
        // ICC 先取：取不到就必须让系统做色彩转换，否则 P3 数值会被当 sRGB 显示
        val icc = findIcc(bytes)
        val source = ImageDecoder.createSource(ByteBuffer.wrap(bytes))

        var srcW = 0
        var srcH = 0
        val decoded = ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            // 默认是预乘 alpha，直接导出半透明边缘会发黑；这里要直通数据
            decoder.setUnpremultipliedRequired(true)
            if (icc == null) {
                decoder.setTargetColorSpace(ColorSpace.get(ColorSpace.Named.SRGB))
            }
            srcW = info.size.width
            srcH = info.size.height
            // 短边 / 百分比只有拿到真实尺寸才算得出，这一步必须在解码回调里做
            val s = scaleFor(srcW, srcH, p.resolve(srcW, srcH))
            if (s < 1.0) {
                decoder.setTargetSize(
                    (srcW * s).roundToInt().coerceAtLeast(1),
                    (srcH * s).roundToInt().coerceAtLeast(1)
                )
            }
        }

        val bmp = if (decoded.config == Bitmap.Config.ARGB_8888) decoded
        else decoded.copy(Bitmap.Config.ARGB_8888, false)
            ?: throw IllegalStateException("像素格式转换失败")

        val buf = ByteBuffer.allocate(bmp.byteCount)
        bmp.copyPixelsToBuffer(buf)
        val rgba = buf.array()
        val (w, h) = bmp.width to bmp.height
        if (bmp !== decoded) bmp.recycle()
        decoded.recycle()

        return Decoded(rgba, w, h, srcW, srcH, icc)
    }

    /** 缩放系数：先按最大宽高，再按像素闸门兜一次 */
    private fun scaleFor(w: Int, h: Int, p: Params): Double {
        if (w <= 0 || h <= 0) return 1.0
        var s = 1.0
        if (p.maxW > 0 && w > p.maxW) s = p.maxW.toDouble() / w
        if (p.maxH > 0 && h > p.maxH) s = minOf(s, p.maxH.toDouble() / h)
        val px = w.toDouble() * h * s * s
        if (px > MAX_DECODE_PIXELS) s *= sqrt(MAX_DECODE_PIXELS / px)
        return s
    }

    // ------------------------------------------------------------ ICC 提取

    /**
     * 从 HEIF 容器里取 ICC：`meta → iprp → ipco → colr(prof|rICC)`。
     *
     * Apple 的照片用 `prof` 存整份 ICC（Display P3 约 536B），这里是「只搬不转」
     * 策略的前提——拿到它，输出文件才能声明正确的色彩空间。
     * AVIF 多数只写 `nclx`（原色坐标，不是 ICC），这种取不到，交给系统转 sRGB。
     */
    private fun findIcc(d: ByteArray): ByteArray? {
        var found: ByteArray? = null
        boxes(d, 0, d.size) { type, start, end ->
            if (found == null && type == "meta") {
                // meta 是 FullBox，前 4 字节是 version + flags
                var iprp: IntArray? = null
                boxes(d, start + 4, end) { t, s, e ->
                    if (t == "iprp") iprp = intArrayOf(s, e)
                }
                val range = iprp ?: return@boxes
                boxes(d, range[0], range[1]) { t, s, e ->
                    if (t != "ipco") return@boxes
                    boxes(d, s, e) { t2, s2, e2 ->
                        if (found == null && t2 == "colr" && e2 - s2 > 4) {
                            val kind = String(d, s2, 4, Charsets.US_ASCII)
                            if (kind == "prof" || kind == "rICC") {
                                found = d.copyOfRange(s2 + 4, e2)
                            }
                        }
                    }
                }
            }
        }
        return found
    }

    /**
     * 读 AVIF 的编码位深（8 / 10 / 12），0 表示读不到或不是 AVIF。
     *
     * 系统 ImageDecoder 只保证 8-bit AVIF；10/12-bit 在多数机型上底层
     * HeifDecoderImpl 取不到 AV1 帧（videoFrame is nullptr → getPixels failed）。
     * 与其等解码失败抛底层英文，不如提前按位深挡下来给明确提示。
     *
     * 走和 ICC 相同的路径 meta → iprp → ipco，优先读 av1C
     * （AV1CodecConfigurationRecord：byte1 高 3 位 seq_profile、byte2 的
     * high_bitdepth/twelve_bit 位），其次读 pixi（每通道位数）。读不到返回 0
     * ——不猜、不拦，让解码自己试（保守，避免误杀能正常解的 8-bit 文件）。
     */
    fun avifBitDepth(d: ByteArray): Int {
        // 品牌门控：只对 AVIF 家族生效。HEIC 的 10-bit(HEVC Main10) 系统能解，
        // 而它的 pixi 盒同样会写 10，不拦品牌会误杀能正常处理的 HEIC。
        if (d.size < 12) return 0
        val brand = String(d, 8, 4, Charsets.US_ASCII)
        if (brand != "avif" && brand != "avis") return 0
        var depth = 0
        boxes(d, 0, d.size) { type, start, end ->
            if (depth != 0 || type != "meta") return@boxes
            var iprp: IntArray? = null
            boxes(d, start + 4, end) { t, s, e ->
                if (t == "iprp") iprp = intArrayOf(s, e)
            }
            val range = iprp ?: return@boxes
            boxes(d, range[0], range[1]) { t, s, e ->
                if (t != "ipco") return@boxes
                boxes(d, s, e) { t2, s2, e2 ->
                    if (depth != 0) return@boxes
                    when (t2) {
                        "av1C" -> if (e2 - s2 >= 3) {
                            val b1 = d[s2 + 1].toInt() and 0xFF
                            val b2 = d[s2 + 2].toInt() and 0xFF
                            val profile = (b1 ushr 5) and 0x07
                            val highBit = (b2 ushr 6) and 0x01
                            val twelveBit = (b2 ushr 5) and 0x01
                            depth = when {
                                profile == 2 && twelveBit == 1 -> 12
                                highBit == 1 -> 10
                                else -> 8
                            }
                        }
                        "pixi" -> if (e2 - s2 >= 2) {
                            val bpc = d[s2 + 1].toInt() and 0xFF
                            if (bpc in 1..16) depth = bpc
                        }
                    }
                }
            }
        }
        return depth
    }

    /** 遍历 [start, end) 内的 ISOBMFF box，回调给出类型与负载区间 */
    private inline fun boxes(
        d: ByteArray,
        start: Int,
        end: Int,
        each: (type: String, payloadStart: Int, payloadEnd: Int) -> Unit
    ) {
        var i = start
        while (i + 8 <= end) {
            var size = u32(d, i).toLong()
            val type = String(d, i + 4, 4, Charsets.US_ASCII)
            var head = 8
            if (size == 1L) {
                if (i + 16 > end) return
                size = u64(d, i + 8)
                head = 16
            } else if (size == 0L) {
                size = (end - i).toLong()
            }
            if (size < head) return
            val stop = (i + size).coerceAtMost(end.toLong()).toInt()
            each(type, i + head, stop)
            i = stop
        }
    }

    private fun u32(d: ByteArray, i: Int): Long =
        ((d[i].toLong() and 0xFF) shl 24) or ((d[i + 1].toLong() and 0xFF) shl 16) or
            ((d[i + 2].toLong() and 0xFF) shl 8) or (d[i + 3].toLong() and 0xFF)

    private fun u64(d: ByteArray, i: Int): Long =
        (u32(d, i) shl 32) or u32(d, i + 4)
}
