package cc.tpys

import android.content.Context
import android.net.Uri
import java.io.File

/**
 * 只读文件头判断「这张图能不能压、压了会不会出问题」。
 *
 * 只做一件事：识别动图（GIF / 动态 WebP / APNG / AVIF 序列）——
 * 解码只取第一帧，压完动画就没了。
 *
 * HEIF/HEIC/AVIF 静态图自 Android 9 / 12 起由系统保证解码，
 * 已不再是「不支持的格式」，这里放行，交给 HeifReader 解码。
 *
 * 判断基于容器结构而不是扩展名：改名后的文件和扩展名不符的情况很常见，
 * 而读前 64KB 足够覆盖这几种格式的头部。
 */
object MediaProbe {

    enum class Kind { Normal, Animated }

    /**
     * 一次文件头扫描能拿到的全部结论。
     *
     * [ultraHdr] 单列出来是因为它和动图不一样：动图重编码会「少帧」，
     * Ultra HDR 重编码是「整个 HDR 层没了」，在 HDR 屏上是塌成平光的破坏。
     */
    data class Info(val kind: Kind, val ultraHdr: Boolean = false)

    /** 读文件头 64KB；读不到就当正常，交给核心库去报错 */
    private const val HEAD_BYTES = 64 * 1024

    fun inspect(path: String): Info = runCatching {
        File(path).inputStream().use { info(readHead(it)) }
    }.getOrDefault(Info(Kind.Normal))

    fun inspect(context: Context, uri: Uri): Info = runCatching {
        context.contentResolver.openInputStream(uri)?.use { info(readHead(it)) }
    }.getOrNull() ?: Info(Kind.Normal)

    private fun info(d: ByteArray): Info = Info(sniff(d), ultraHdr(d))

    private fun readHead(input: java.io.InputStream): ByteArray {
        val buf = ByteArray(HEAD_BYTES)
        var n = 0
        while (n < buf.size) {
            val r = input.read(buf, n, buf.size - n)
            if (r <= 0) break
            n += r
        }
        return if (n == buf.size) buf else buf.copyOf(n)
    }

    private fun sniff(d: ByteArray): Kind {
        if (d.size < 16) return Kind.Normal
        return when {
            // ISO BMFF：ftyp 后面跟品牌
            d[4] == 'f'.code.toByte() && d[5] == 't'.code.toByte() &&
                d[6] == 'y'.code.toByte() && d[7] == 'p'.code.toByte() -> brand(d)
            startsWith(d, "GIF8") -> if (gifFrames(d) > 1) Kind.Animated else Kind.Normal
            d[0] == 0xFF.toByte() && d[1] == 0xD8.toByte() -> Kind.Normal
            isPng(d) -> if (pngAnimated(d)) Kind.Animated else Kind.Normal
            startsWith(d, "RIFF") && d.size > 12 && String(d, 8, 4) == "WEBP" ->
                if (findAscii(d, "ANIM")) Kind.Animated else Kind.Normal
            else -> Kind.Normal
        }
    }

    private fun startsWith(d: ByteArray, s: String): Boolean {
        if (d.size < s.length) return false
        return s.indices.all { d[it] == s[it].code.toByte() }
    }

    private fun isPng(d: ByteArray): Boolean =
        d.size > 8 && d[1] == 'P'.code.toByte() && d[2] == 'N'.code.toByte() &&
            d[3] == 'G'.code.toByte()

    /** ftyp 品牌决定这是不是 HEIF/AVIF 家族。静态图放行，序列（avis）按动图处理 */
    private fun brand(d: ByteArray): Kind {
        if (d.size < 12) return Kind.Normal
        return if (String(d, 8, 4, Charsets.US_ASCII) == "avis") Kind.Animated else Kind.Normal
    }

    /** APNG 的 acTL 块出现在 IDAT 之前 */
    private fun pngAnimated(d: ByteArray): Boolean = findAscii(d, "acTL")

    /**
     * Ultra HDR / HDR gainmap：Android 14 起相机默认输出的 JPEG 格式。
     *
     * 主图仍是普通 SDR，真正的 HDR 信息在 APP2 段的增益图里，靠这四个标记之一声明：
     * Google 用 XMP 的 hdrgm 版本号、GContainer 目录或 ISO 21496 的 URN；
     * Apple 的 gainmap JPEG 走 HDRGainMap 命名空间。只认标记不做解析——
     * 检测到就不动它，比解析错要好。
     */
    private fun ultraHdr(d: ByteArray): Boolean =
        findAscii(d, "hdrgm:Version") ||
            findAscii(d, "GContainer") ||
            findAscii(d, "urn:iso:std:iso:ts:21496") ||
            findAscii(d, "HDRGainMap")

    private fun findAscii(d: ByteArray, tag: String): Boolean {
        val t = tag.toByteArray()
        outer@ for (i in 0..d.size - t.size) {
            for (j in t.indices) if (d[i + j] != t[j]) continue@outer
            return true
        }
        return false
    }

    /**
     * 数 GIF 的图像块数量。
     *
     * 只要数到 2 个就够判定动图，不必解析完整文件——大 GIF 几百帧，
     * 全扫一遍纯属浪费。子块链按 GIF89a 规范跳（每块首字节是长度）。
     */
    private fun gifFrames(d: ByteArray): Int {
        var i = 6
        if (d.size < 13) return 1
        val packed = d[10].toInt() and 0xFF
        i += 7
        if (packed and 0x80 != 0) i += 3 * (1 shl ((packed and 0x07) + 1))

        var frames = 0
        while (i < d.size) {
            when (d[i].toInt() and 0xFF) {
                0x3B -> return frames // trailer
                0x21 -> { // 扩展块：标签 1 字节 + 子块链
                    i += 2
                    i = skipSubBlocks(d, i)
                }
                0x2C -> { // 图像描述符
                    frames++
                    if (frames > 1) return frames
                    if (i + 10 > d.size) return frames
                    val pk = d[i + 9].toInt() and 0xFF
                    i += 10
                    if (pk and 0x80 != 0) i += 3 * (1 shl ((pk and 0x07) + 1))
                    i += 1 // LZW 最小码长
                    i = skipSubBlocks(d, i)
                }
                else -> return frames.coerceAtLeast(1)
            }
        }
        return frames.coerceAtLeast(1)
    }

    private fun skipSubBlocks(d: ByteArray, start: Int): Int {
        var i = start
        while (i < d.size) {
            val n = d[i].toInt() and 0xFF
            i += 1
            if (n == 0) return i
            i += n
        }
        return i
    }
}
