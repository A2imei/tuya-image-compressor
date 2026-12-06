package cc.tpys

import android.graphics.Bitmap
import android.graphics.BitmapFactory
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
        val icc: ByteArray?,
        /** 容器里的 TIFF/EXIF（不含 "Exif\0\0" 前缀）；null 表示没有或结构不完整 */
        val exif: ByteArray? = null
    )

    /** 解码后的像素上限：24MP 的 RGBA 是 96MB，再往上就该先缩再解 */
    private const val MAX_DECODE_PIXELS = 24_000_000

    private val HEIF_BRANDS = setOf(
        "heic", "heix", "heim", "heis", "hevc", "hevx", "heif", "hevm", "hevs",
        "mif1", "msf1", "avif", "avis"
    )

    /**
     * 只读文件头判断是不是 HEIF 家族（含 AVIF）。
     *
     * 不能只看偏移 8 的主 brand：手机厂商（小米等）会把主 brand 写成自家标记，
     * 真正的 heic/mif1 只出现在 compatible brands 里。这里把 ftyp 里所有 brand
     * 都拿出来比对，任一命中就算，避免「明明能解却被当成未知格式」。
     */
    fun matches(head: ByteArray): Boolean {
        if (head.size < 12) return false
        val brands = ftypBrands(head)
        if (brands.isEmpty()) return false
        return brands.any { it in HEIF_BRANDS }
    }

    /** ftyp 里的主 brand + 兼容 brand 列表；不是 ISOBMFF 时返回空。 */
    private fun ftypBrands(d: ByteArray): List<String> {
        // ftyp 正常在偏移 4；个别非标文件前面垫了字节，前 32 字节内找一次
        var typeAt = -1
        val scan = minOf(d.size - 4, 32)
        for (i in 0..scan) {
            if (d[i] == 'f'.code.toByte() && d[i + 1] == 't'.code.toByte() &&
                d[i + 2] == 'y'.code.toByte() && d[i + 3] == 'p'.code.toByte()
            ) {
                typeAt = i
                break
            }
        }
        if (typeAt < 4) return emptyList()
        val start = typeAt - 4
        val size = u32(d, start)
        var end = if (size in 16..d.size.toLong()) (start + size).toInt() else d.size
        // size 不可信时按兼容 brand 常见的 8 个兜个上限，别把整个文件当 brand 表
        if (end > start + 4 + 4 + 8 + 4 * 16) end = minOf(d.size, start + 4 + 4 + 8 + 4 * 16)
        val out = ArrayList<String>(6)
        out.add(String(d, typeAt + 4, 4, Charsets.US_ASCII))
        var p = typeAt + 12
        while (p + 4 <= end) {
            val b = String(d, p, 4, Charsets.US_ASCII)
            if (b.all { it.code in 0x20..0x7E }) out.add(b) else break
            p += 4
        }
        return out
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
        val exif = exifTiff(bytes)
        if (exif == null && p.keepExif) AppLog.d("HEIF", "未取到 EXIF（${bytes.size} B）")
        val source = ImageDecoder.createSource(ByteBuffer.wrap(bytes))

        var srcW = 0
        var srcH = 0
        val decoded: Bitmap = try {
            ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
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
        } catch (e: Throwable) {
            // 非标容器（部分厂商导出、带私有 item 的 HEIC）ImageDecoder 会直接拒收。
            // BitmapFactory 是另一条解码路径，能救回来的就救；救不回来抛原异常，
            // 让调用方按「解码失败」记一条，而不是在这层吞掉原因。
            decodeFallback(bytes, p) ?: throw e
        }

        // 兜底路径拿不到 info.size，用解出来的像素尺寸顶上
        if (srcW <= 0 || srcH <= 0) {
            srcW = decoded.width
            srcH = decoded.height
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

        return Decoded(rgba, w, h, srcW, srcH, icc, exif)
    }

    /**
     * 兜底解码：ImageDecoder 拒绝时换 BitmapFactory。
     *
     * 不走容器里的私有 item，只按主图像解码——正是我们想要的主像素。
     * BitmapFactory 不处理 HEIF 的 irot/imir，方向以解码器给的原样为准。
     */
    private fun decodeFallback(bytes: ByteArray, p: Params): Bitmap? {
        val raw = runCatching { BitmapFactory.decodeByteArray(bytes, 0, bytes.size) }
            .getOrNull() ?: return null
        val s = scaleFor(raw.width, raw.height, p.resolve(raw.width, raw.height))
        if (s >= 1.0) return raw
        val w = (raw.width * s).roundToInt().coerceAtLeast(1)
        val h = (raw.height * s).roundToInt().coerceAtLeast(1)
        val scaled = runCatching { Bitmap.createScaledBitmap(raw, w, h, true) }.getOrNull()
        if (scaled == null || scaled === raw) return raw
        raw.recycle()
        return scaled
    }

    /** 缩放系数：先按最大宽高，再按像素闸门兜一次 */
    private fun scaleFor(w: Int, h: Int, p: Params): Double {        if (w <= 0 || h <= 0) return 1.0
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

    // ------------------------------------------------------------ EXIF 提取

    /**
     * 取 HEIF 里的 EXIF（TIFF 结构，不含 "Exif\0\0" 前缀）。
     *
     * 容器里的 Exif item 有两种常见写法：Apple 是「4 字节 TIFF 偏移 + TIFF」，
     * 部分安卓机直接是「Exif\0\0 + TIFF」；两种都能靠找 "Exif\0\0" 命中。
     * 命中后按 TIFF 的 IFD 链量出真实长度 —— 只靠猜长度会把后面的 box 一起搬走，
     * 生成一张带垃圾数据的 EXIF，比不保留更糟，所以结构不完整就返回 null。
     */
    fun exifTiff(bytes: ByteArray): ByteArray? {
        val marker = "Exif\u0000\u0000".toByteArray(Charsets.US_ASCII)
        // 「Exif」这个词在容器里出现两次：meta 的 iinf 里是 item_type 字符串（后面是 box 数据），
        // 真正的 EXIF 数据块在 mdat 里（meta 之后或文件尾部）。所以命中后必须验 TIFF 头再收，
        // 不是就继续往后找 —— 第一版只认第一次命中，结果每次都拿到 item_type 那一段，
        // 校验不过直接返回 null，等于「EXIF 一条都取不到」。
        val head = arrayOf(0, minOf(bytes.size, 2 * 1024 * 1024))
        val tail = arrayOf(maxOf(0, bytes.size - 2 * 1024 * 1024), bytes.size)
        for ((from, to) in listOf(head, tail)) {
            val limit = minOf(to, bytes.size) - marker.size
            var i = maxOf(0, from)
            while (i <= limit) {
                if (matchesAt(bytes, i, marker)) {
                    val at = i + marker.size
                    if (isTiffHead(bytes, at)) {
                        val len = tiffExtent(bytes, at)
                        if (len != null && len > 8 && len <= (1 shl 20)) {
                            return bytes.copyOfRange(at, at + len)
                        }
                    }
                }
                i++
            }
        }
        return null
    }

    /** "II*\0" 或 "MM\0*"：只有这种开头才是可解析的 TIFF。 */
    private fun isTiffHead(d: ByteArray, at: Int): Boolean {
        if (at + 8 > d.size) return false
        val le = d[at] == 'I'.code.toByte() && d[at + 1] == 'I'.code.toByte()
        val be = d[at] == 'M'.code.toByte() && d[at + 1] == 'M'.code.toByte()
        if (!le && !be) return false
        return (if (le) u16le(d, at + 2) else u16be(d, at + 2)) == 42
    }

    private fun matchesAt(d: ByteArray, at: Int, pat: ByteArray): Boolean {
        if (at + pat.size > d.size) return false
        for (k in pat.indices) if (d[at + k] != pat[k]) return false
        return true
    }

    /** 按 TIFF 结构量出这段 EXIF 的真实长度（含 8 字节头）；结构不完整返回 null。 */
    private fun tiffExtent(d: ByteArray, base: Int): Int? {
        if (base + 8 > d.size) return null
        val le = when {
            d[base] == 'I'.code.toByte() && d[base + 1] == 'I'.code.toByte() -> true
            d[base] == 'M'.code.toByte() && d[base + 1] == 'M'.code.toByte() -> false
            else -> return null
        }
        val magic = if (le) u16le(d, base + 2) else u16be(d, base + 2)
        if (magic != 42) return null
        val span = d.size - base
        var maxEnd = 8
        val visited = HashSet<Int>()
        val queue = ArrayDeque<Int>()
        queue.add(if (le) u32le(d, base + 4) else u32(d, base + 4).toInt())
        var guard = 0
        while (queue.isNotEmpty() && guard++ < 16) {
            val off = queue.removeFirst()
            if (off <= 0 || off + 2 > span) return null
            if (!visited.add(off)) continue
            val p = base + off
            val n = if (le) u16le(d, p) else u16be(d, p)
            if (n <= 0 || n > 512) return null
            val ifdEnd = off + 2 + n * 12 + 4
            if (p + 2 + n * 12 + 4 > d.size) return null
            if (ifdEnd > maxEnd) maxEnd = ifdEnd
            for (k in 0 until n) {
                val e = p + 2 + k * 12
                val tag = if (le) u16le(d, e) else u16be(d, e)
                val type = if (le) u16le(d, e + 2) else u16be(d, e + 2)
                val count = (if (le) u32le(d, e + 4) else u32(d, e + 4).toInt()).toLong() and 0xFFFFFFFFL
                val unit = when (type) {
                    1, 2, 6, 7 -> 1
                    3, 8 -> 2
                    4, 9, 11 -> 4
                    5, 10, 12 -> 8
                    else -> 0
                }
                if (unit == 0) continue
                val size = count * unit
                if (size > 4) {
                    val vo = if (le) u32le(d, e + 8) else u32(d, e + 8).toInt()
                    if (vo <= 0 || vo.toLong() + size > span.toLong()) return null
                    val ve = (vo + size).toInt()
                    if (ve > maxEnd) maxEnd = ve
                }
                // 子 IFD：ExifIFD / GPS / Interop
                if (tag == 0x8769 || tag == 0x8825 || tag == 0xA005) {
                    val vo = if (le) u32le(d, e + 8) else u32(d, e + 8).toInt()
                    if (vo > 0) queue.add(vo)
                }
            }
        }
        if (base + maxEnd > d.size) return null
        return maxEnd
    }

    private fun u16be(d: ByteArray, i: Int): Int =
        ((d[i].toInt() and 0xFF) shl 8) or (d[i + 1].toInt() and 0xFF)

    private fun u16le(d: ByteArray, i: Int): Int =
        (d[i].toInt() and 0xFF) or ((d[i + 1].toInt() and 0xFF) shl 8)

    private fun u32le(d: ByteArray, i: Int): Int =
        (d[i].toInt() and 0xFF) or ((d[i + 1].toInt() and 0xFF) shl 8) or
            ((d[i + 2].toInt() and 0xFF) shl 16) or ((d[i + 3].toInt() and 0xFF) shl 24)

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
