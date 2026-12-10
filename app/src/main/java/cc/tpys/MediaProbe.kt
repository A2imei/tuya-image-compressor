package cc.tpys

import android.content.Context
import android.net.Uri
import java.io.File

/**
 * Decides from the file header alone whether an image can be compressed and whether compressing it breaks something.
 *
 * It only does one job: detect animated images such as GIF, animated WebP, APNG and AVIF sequences,
 * because decoding keeps only the first frame and the animation is gone after a run.
 *
 * Static HEIF, HEIC and AVIF images have been guaranteed to decode since Android 9 and 12,
 * so they are no longer unsupported here and are passed to HeifReader.
 *
 * The decision is based on container structure instead of the extension, because renamed files rarely match their extension,
 * and reading the first 64 KB covers the header of all these formats.
 */
object MediaProbe {

    enum class Kind { Normal, Animated }

    /**
     * Everything one header scan can conclude.
     *
     * [ultraHdr] is separate because it differs from animation: re-encoding an animation loses frames,
     * while re-encoding Ultra HDR loses the whole HDR layer, which flattens the image on an HDR display.
     */
    data class Info(val kind: Kind, val ultraHdr: Boolean = false)

    /** Reads the first 64 KB, and treats a failed read as normal so the core library reports the real error */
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
            // ISO BMFF: ftyp followed by the brand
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

    /** The ftyp brand decides whether this belongs to the HEIF or AVIF family. Static images pass, sequences such as avis count as animated */
    private fun brand(d: ByteArray): Kind {
        if (d.size < 12) return Kind.Normal
        return if (String(d, 8, 4, Charsets.US_ASCII) == "avis") Kind.Animated else Kind.Normal
    }

    /** The acTL chunk of APNG appears before IDAT */
    private fun pngAnimated(d: ByteArray): Boolean = findAscii(d, "acTL")

    /**
     * Ultra HDR and HDR gain maps, the JPEG format cameras output by default since Android 14.
     *
     * The base image is plain SDR and the real HDR data sits in a gain map inside an APP2 segment, declared by one of four markers:
     * Google uses the XMP hdrgm version, a GContainer directory or the ISO 21496 URN,
     * while Apple gain map JPEGs use the HDRGainMap namespace. Markers are matched without parsing,
     * because skipping a detected file is better than misparsing it.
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
     * Counts the image blocks of a GIF.
     *
     * Two blocks are enough to call it animated, and the whole file need not be parsed since large GIFs hold hundreds of frames
     * and a full pass would be pure waste. Sub block chains are skipped per GIF89a, where the first byte of each block is its length.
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
               0x21 -> { // Extension block: one byte label plus a sub block chain
                    i += 2
                    i = skipSubBlocks(d, i)
                }
               0x2C -> { // Image descriptor
                    frames++
                    if (frames > 1) return frames
                    if (i + 10 > d.size) return frames
                    val pk = d[i + 9].toInt() and 0xFF
                    i += 10
                    if (pk and 0x80 != 0) i += 3 * (1 shl ((pk and 0x07) + 1))
                    i += 1 // LZW minimum code size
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
