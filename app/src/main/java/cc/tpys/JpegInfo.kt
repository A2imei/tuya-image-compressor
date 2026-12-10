package cc.tpys

/**
 * Lightweight JPEG check that only looks for vendor private segments or trailing data.
 *
 * Reversible gallery editing on phones, such as the Xiaomi overwrite with rollback, stores edit records in private APP segments
 * or appends a copy of the original data after EOI. Only vendor software understands that data:
 * a generic decoder sees the already merged main pixels and re-encoding drops the private segments, which is correct
 * but also means an original that could still be undone in the gallery cannot be after conversion.
 *
 * This file only detects and reports, never changes decoding and never copies those segments:
 * moving private data that cannot be parsed locally is riskier than leaving it behind.
 */
object JpegInfo {

    data class Flags(
        /** Number of APP segments that are unknown or outside the common specification */
        val privateAppSegments: Int,
        /** Bytes left after EOI for trailing data or extra images, normally zero */
        val trailingBytes: Int,
        /** A vendor marker was found in the file, for example Xiaomi or MIUI */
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
            if (m == 0xDA) break // SOS reached, entropy coded data follows
            if (m == 0x01 || m in 0xD0..0xD7) {
                i += 2
                continue
            }
            val len = ((d[i + 2].toInt() and 0xFF) shl 8) or (d[i + 3].toInt() and 0xFF)
            if (len < 2 || i + 2 + len > d.size) break
            if (m in 0xE0..0xEF && !knownApp(d, i + 4, i + 2 + len)) priv++
            i += 2 + len
        }

        // Trailing data after EOI: find the last FFD9 from the end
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

    /** Signatures of APP segments in the common specification, any match means the segment is not private. */
    private fun knownApp(d: ByteArray, from: Int, to: Int): Boolean {
        if (to - from < 4) return true // Too short to count as private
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

    /** Scans only the first 1 MB, since vendor markers live in the header, so a large image needs no full pass and no big strings. */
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
