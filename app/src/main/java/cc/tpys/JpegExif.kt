package cc.tpys

/**
 * 把 EXIF 搬进编码后的 JPEG。
 *
 * HEIC / AVIF 是先解码成像素、再交给核心库编码的，这条路径上没有原始文件字节，
 * 核心侧的 keep_exif 拿不到 APP1，于是「保留 EXIF」对 HEIC 一直是空转。
 * 这里在 Kotlin 侧补一刀：编码完成后再把容器的 TIFF 段插回去，
 * GPS、镜头、拍摄时间、光圈这些信息对 HEIC 也就跟着保住了。
 *
 * 只处理 JPEG：PNG/WebP 的 EXIF 写法各不相同，宁可不写，也不写一段
 * 解析器认不出来的东西。
 */
object JpegExif {

    /** 插一串 APP1/Exif；结构不对、装不下就返回 null（调用方原样用编码结果）。 */
    fun splice(jpeg: ByteArray, tiff: ByteArray): ByteArray? {
        if (tiff.size < 8) return null
        if (jpeg.size < 4) return null
        if (jpeg[0] != 0xFF.toByte() || jpeg[1] != 0xD8.toByte()) return null

        val payload = tiff.copyOf()
        // 像素在解码时已按容器方向转正，这里的 Orientation 必须归 1，
        // 否则看图软件会再转一次，横竖颠倒。
        patchOrientation(payload)

        // APP1 = marker(2) + length(2) + "Exif\0\0"(6) + TIFF；length 含它自己
        val segLen = payload.size + 8
        if (segLen > 0xFFFF) return null
        val app1 = ByteArray(payload.size + 10)
        app1[0] = 0xFF.toByte()
        app1[1] = 0xE1.toByte()
        app1[2] = ((segLen ushr 8) and 0xFF).toByte()
        app1[3] = (segLen and 0xFF).toByte()
        "Exif\u0000\u0000".toByteArray(Charsets.US_ASCII).copyInto(app1, 4)
        payload.copyInto(app1, 10)

        // 插在 SOI 之后、APP0(JFIF) 之后，和核心侧 splice_exif 保持一致的布局
        var pos = 2
        if (jpeg.size > 6 && jpeg[2] == 0xFF.toByte() && jpeg[3] == 0xE0.toByte()) {
            val l = ((jpeg[4].toInt() and 0xFF) shl 8) or (jpeg[5].toInt() and 0xFF)
            if (2 + 2 + l <= jpeg.size) pos = 2 + 2 + l
        }

        val out = ByteArray(jpeg.size + app1.size)
        jpeg.copyInto(out, 0, 0, pos)
        app1.copyInto(out, pos)
        jpeg.copyInto(out, pos + app1.size, pos, jpeg.size)
        return out
    }

    /** 只改 IFD0 里 Orientation 的值字段，不碰其它条目。 */
    private fun patchOrientation(t: ByteArray) {
        if (t.size < 8) return
        val le = when {
            t[0] == 'I'.code.toByte() && t[1] == 'I'.code.toByte() -> true
            t[0] == 'M'.code.toByte() && t[1] == 'M'.code.toByte() -> false
            else -> return
        }
        val ifd = if (le) u32le(t, 4) else u32be(t, 4)
        if (ifd <= 0 || ifd + 2 > t.size) return
        val n = if (le) u16le(t, ifd) else u16be(t, ifd)
        if (n <= 0) return
        for (k in 0 until n) {
            val e = ifd + 2 + k * 12
            if (e + 12 > t.size) return
            val tag = if (le) u16le(t, e) else u16be(t, e)
            if (tag == 0x0112) {
                // SHORT 值占 4 字节值字段的前两字节
                if (le) {
                    t[e + 8] = 1
                    t[e + 9] = 0
                } else {
                    t[e + 8] = 0
                    t[e + 9] = 1
                }
                return
            }
        }
    }

    private fun u16be(d: ByteArray, i: Int): Int =
        ((d[i].toInt() and 0xFF) shl 8) or (d[i + 1].toInt() and 0xFF)

    private fun u16le(d: ByteArray, i: Int): Int =
        (d[i].toInt() and 0xFF) or ((d[i + 1].toInt() and 0xFF) shl 8)

    private fun u32be(d: ByteArray, i: Int): Int =
        ((d[i].toInt() and 0xFF) shl 24) or ((d[i + 1].toInt() and 0xFF) shl 16) or
            ((d[i + 2].toInt() and 0xFF) shl 8) or (d[i + 3].toInt() and 0xFF)

    private fun u32le(d: ByteArray, i: Int): Int =
        (d[i].toInt() and 0xFF) or ((d[i + 1].toInt() and 0xFF) shl 8) or
            ((d[i + 2].toInt() and 0xFF) shl 16) or ((d[i + 3].toInt() and 0xFF) shl 24)
}
