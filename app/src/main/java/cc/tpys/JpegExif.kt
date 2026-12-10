package cc.tpys

/**
 * Moves EXIF into the encoded JPEG.
 *
 * HEIC and AVIF are decoded to pixels first and then encoded by the core, so this path never holds the original file bytes
 * and keep_exif on the core side finds no APP1, which left keep EXIF a no op for HEIC.
 * This file closes the gap on the Kotlin side by inserting the TIFF segment of the container after encoding,
 * so GPS, lens, capture time and aperture survive for HEIC as well.
 *
 * Only JPEG is handled: PNG and WebP write EXIF differently, and writing a block that parsers do not recognize
 * would be worse than writing nothing.
 */
object JpegExif {

    /** Inserts an APP1 Exif block and returns null when the structure is wrong or does not fit, so the caller keeps the encoded bytes. */
    fun splice(jpeg: ByteArray, tiff: ByteArray): ByteArray? {
        if (tiff.size < 8) return null
        if (jpeg.size < 4) return null
        if (jpeg[0] != 0xFF.toByte() || jpeg[1] != 0xD8.toByte()) return null

        val payload = tiff.copyOf()
        // Pixels were already rotated to the container orientation while decoding, so Orientation must be 1 here
        // or viewers rotate the image a second time and flip it.
        patchOrientation(payload)

        // APP1 is marker (2) plus length (2) plus "Exif\0\0" (6) plus TIFF, and length includes itself
        val segLen = payload.size + 8
        if (segLen > 0xFFFF) return null
        val app1 = ByteArray(payload.size + 10)
        app1[0] = 0xFF.toByte()
        app1[1] = 0xE1.toByte()
        app1[2] = ((segLen ushr 8) and 0xFF).toByte()
        app1[3] = (segLen and 0xFF).toByte()
        "Exif\u0000\u0000".toByteArray(Charsets.US_ASCII).copyInto(app1, 4)
        payload.copyInto(app1, 10)

        // Inserted after SOI and after APP0 JFIF to match the layout of splice_exif on the core side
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

    /** Rewrites only the value field of Orientation in IFD0 and leaves every other entry alone. */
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
                // A SHORT value occupies the first two bytes of the four byte value field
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
