package cc.tpys

/**
 * JPEG 的轻量体检：只看「有没有原厂私有段 / 附加数据」。
 *
 * 手机相册的可逆编辑（小米的「覆盖原图可回退」等）把编辑记录塞进私有 APP 段，
 * 或在 EOI 之后追加一份原始数据。这类数据只有原厂软件能解释：
 * 通用解码器拿到的是已经拼好的主像素，重新编码时私有段会被丢掉——**这是对的**，
 * 但也意味着「相册里还能反悔」的原图，转换之后就不能了。
 *
 * 这里只负责识别并给一句提示，不改解码、不搬这些段：
 * 搬一段本机解析不了的私有数据，比不搬更容易出问题。
 */
object JpegInfo {

    data class Flags(
        /** 不认识或不属于通用规范的 APP 段数量 */
        val privateAppSegments: Int,
        /** EOI 之后还剩多少字节（追加数据/多图），正常应为 0 */
        val trailingBytes: Int,
        /** 文件里出现了厂商标记（小米/MIUI 等） */
        val vendorTag: Boolean
    ) {
        val hasExtras: Boolean
            get() = trailingBytes > 64 || (privateAppSegments > 0 && vendorTag)
    }

    fun scan(d: ByteArray): Flags? {
        if (d.size < 4) return null
        if (d[0] != 0xFF.toByte() || d[1] != 0xD8.toByte()) return null

        var priv = 0
        var i = 2
        var eoi = -1
        while (i + 4 <= d.size) {
            if (d[i] != 0xFF.toByte()) break
            val m = d[i + 1].toInt() and 0xFF
            if (m == 0xD9) {
                eoi = i
                break
            }
            if (m == 0xDA) break // 到 SOS，后面是熵编码数据
            if (m == 0x01 || m in 0xD0..0xD7) {
                i += 2
                continue
            }
            val len = ((d[i + 2].toInt() and 0xFF) shl 8) or (d[i + 3].toInt() and 0xFF)
            if (len < 2 || i + 2 + len > d.size) break
            if (m in 0xE0..0xEF && !knownApp(d, i + 4, i + 2 + len)) priv++
            i += 2 + len
        }

        // EOI 之后的附加数据：从尾部找最后一个 FFD9
        if (eoi < 0) {
            var k = d.size - 2
            while (k >= 2) {
                if (d[k] == 0xFF.toByte() && d[k + 1] == 0xD9.toByte()) {
                    eoi = k
                    break
                }
                k--
            }
        }
        val trailing = if (eoi >= 0) (d.size - (eoi + 2)).coerceAtLeast(0) else 0

        return Flags(priv, trailing, hasVendorTag(d))
    }

    /** 通用规范里的 APP 段签名；命中就不算私有。 */
    private fun knownApp(d: ByteArray, from: Int, to: Int): Boolean {
        if (to - from < 4) return true // 太短，不当私有段计较
        val sig = String(d, from, minOf(14, to - from), Charsets.ISO_8859_1)
        return when {
            sig.startsWith("JFIF") -> true
            sig.startsWith("Exif") -> true
            sig.startsWith("http://ns.adobe.com/xap") -> true
            sig.startsWith("ICC_PROFILE") -> true
            sig.startsWith("Photoshop") -> true
            sig.startsWith("Adobe") -> true
            sig.startsWith("MPF") -> true
            sig.startsWith("Ducky") -> true
            sig.startsWith("http://ns.adobe.com/xmp") -> true
            else -> false
        }
    }

    /** 只扫前 1MB：厂商标记都写在头部，没必要为一张大图翻全文件，也不建大字符串。 */
    private fun hasVendorTag(d: ByteArray): Boolean {
        val limit = minOf(d.size, 1 shl 20)
        return asciiContainsCi(d, 0, limit, "xiaomi") ||
            asciiContainsCi(d, 0, limit, "miui") ||
            asciiContainsCi(d, 0, limit, "redmi")
    }

    private fun asciiContainsCi(d: ByteArray, from: Int, to: Int, needle: String): Boolean {
        val n = needle.length
        if (to - from < n) return false
        outer@ for (i in from..to - n) {
            for (k in 0 until n) {
                var c = d[i + k].toInt() and 0xFF
                if (c in 'A'.code..'Z'.code) c += 32
                if (c != needle[k].code) continue@outer
            }
            return true
        }
        return false
    }
}
