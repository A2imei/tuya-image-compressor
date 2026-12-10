package cc.tpys

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ColorSpace
import android.graphics.ImageDecoder
import java.nio.ByteBuffer
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * HEIC, HEIF and AVIF decoding.
 *
 * These formats have no decoder inside the core library: libheif would drag in libde265 and a C++ toolchain,
 * and dav1d needs its own cross build, all of which costs size for little gain. System decoding is guaranteed instead,
 * with HEIF since Android 9 and AVIF since Android 12 while this project targets minSdk 31,
 * so decoding happens here, the pixels go to the Rust encoder, and scaling and ICC restore stay on the native side.
 *
 * Orientation comes for free: ImageDecoder applies the EXIF rotation, so the pixels here are already upright
 * and downstream code neither rotates again nor rotates a second unnecessary time.
 */
object HeifReader {

    class Decoded(
        /** RGBA8888, row major */
        val rgba: ByteArray,
        val w: Int,
        val h: Int,
        /** Display size of the source, which can exceed the two values above because decoding downsampled to the target size */
        val srcW: Int,
        val srcH: Int,
        /** ICC from the container colr box; null means it was converted to sRGB or never existed */
        val icc: ByteArray?,
        /** TIFF EXIF from the container without the "Exif\0\0" prefix; null means missing or structurally incomplete */
        val exif: ByteArray? = null
    )

    /** Pixel ceiling after decoding: a 24 MP RGBA image is 96 MB, and anything larger should be scaled before decoding */
    private const val MAX_DECODE_PIXELS = 24_000_000

    private val HEIF_BRANDS = setOf(
        "heic", "heix", "heim", "heis", "hevc", "hevx", "heif", "hevm", "hevs",
        "mif1", "msf1", "avif", "avis"
    )

    /**
     * Reads only the header to decide whether this is the HEIF family, AVIF included.
     *
     * The major brand at offset 8 is not enough, because vendors such as Xiaomi write their own marker there
     * and the real heic or mif1 brand only appears among the compatible brands. So every brand in ftyp
     * is compared and any match counts, which keeps a readable file from being treated as an unknown format.
     */
    fun matches(head: ByteArray): Boolean {
        if (head.size < 12) return false
        val brands = ftypBrands(head)
        if (brands.isEmpty()) return false
        return brands.any { it in HEIF_BRANDS }
    }

    /** Major brand plus compatible brands from ftyp, empty when the file is not ISOBMFF. */
    private fun ftypBrands(d: ByteArray): List<String> {
        // ftyp normally sits at offset 4, but some non standard files carry a few leading bytes, so the first 32 bytes are searched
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
        // Cap the brand table at the eight entries that compatible brands usually hold when size looks wrong, instead of reading the whole file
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
     * Decodes to RGBA. Failures throw so the caller can record a decode failure.
     *
     * Pixels are downsampled to the target size while decoding through setTargetSize:
     * a full 12 MP decode is 48 MB while most users need a 1280 or 1920 width, so scaling first saves about ninety percent of the memory.
     */
    fun decode(bytes: ByteArray, p: Params): Decoded {
        // Read the ICC first, because without it the system must do the color conversion or P3 values would be shown as sRGB
        val icc = findIcc(bytes)
        val exif = exifTiff(bytes)
    if (exif == null && p.keepExif) AppLog.d("HEIF", "no EXIF found (${bytes.size} B)")
        val source = ImageDecoder.createSource(ByteBuffer.wrap(bytes))

        var srcW = 0
        var srcH = 0
        val decoded: Bitmap = try {
            ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                // Alpha is premultiplied by default and exporting that directly darkens translucent edges, so raw data is required here
                decoder.setUnpremultipliedRequired(true)
                if (icc == null) {
                    decoder.setTargetColorSpace(ColorSpace.get(ColorSpace.Named.SRGB))
                }
                srcW = info.size.width
                srcH = info.size.height
                // The short edge and percent modes need the real size, so this step must run inside the decode callback
                val s = scaleFor(srcW, srcH, p.resolve(srcW, srcH))
                if (s < 1.0) {
                    decoder.setTargetSize(
                        (srcW * s).roundToInt().coerceAtLeast(1),
                        (srcH * s).roundToInt().coerceAtLeast(1)
                    )
                }
            }
        } catch (e: Throwable) {
            // ImageDecoder rejects non standard containers, such as some vendor exports and HEIC files with private items.
            // BitmapFactory is a second decode path that can rescue some of them, and when it cannot the original exception
            // is rethrown so the caller records a decode failure instead of the reason being swallowed here.
            decodeFallback(bytes, p) ?: throw e
        }

        // The fallback path has no info.size, so the decoded pixel size stands in
        if (srcW <= 0 || srcH <= 0) {
            srcW = decoded.width
            srcH = decoded.height
        }

        val bmp = if (decoded.config == Bitmap.Config.ARGB_8888) decoded
        else decoded.copy(Bitmap.Config.ARGB_8888, false)
        ?: throw NoteException(Note.of(NoteKey.ProcessError, "pixel format conversion failed"))

        val buf = ByteBuffer.allocate(bmp.byteCount)
        bmp.copyPixelsToBuffer(buf)
        val rgba = buf.array()
        val (w, h) = bmp.width to bmp.height
        if (bmp !== decoded) bmp.recycle()
        decoded.recycle()

        return Decoded(rgba, w, h, srcW, srcH, icc, exif)
    }

    /**
     * Fallback decoding that switches to BitmapFactory when ImageDecoder refuses.
     *
     * It ignores private items in the container and decodes the primary image, which is exactly the main pixels wanted.
     * BitmapFactory does not apply HEIF irot or imir, so the orientation stays as the decoder returns it.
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

    /** Scale factor: first by the max width and height, then checked once more against the pixel ceiling */
    private fun scaleFor(w: Int, h: Int, p: Params): Double {        if (w <= 0 || h <= 0) return 1.0
        var s = 1.0
        if (p.maxW > 0 && w > p.maxW) s = p.maxW.toDouble() / w
        if (p.maxH > 0 && h > p.maxH) s = minOf(s, p.maxH.toDouble() / h)
        val px = w.toDouble() * h * s * s
        if (px > MAX_DECODE_PIXELS) s *= sqrt(MAX_DECODE_PIXELS / px)
        return s
    }

    // ------------------------------------------------------------ ICC extraction

    /**
     * Reads the ICC from the HEIF container through meta, iprp, ipco and colr with prof or rICC.
     *
     * Apple photos store the whole ICC in prof, about 536 bytes for Display P3, which is the premise of the copy without convert
     * strategy here, since only with it can the output declare the right color space.
     * Most AVIF files only write nclx with primaries rather than an ICC, which is not available here and goes to the system sRGB conversion.
     */
    private fun findIcc(d: ByteArray): ByteArray? {
        var found: ByteArray? = null
        boxes(d, 0, d.size) { type, start, end ->
            if (found == null && type == "meta") {
                // meta is a FullBox, so the first four bytes are version and flags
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
     * Reads the AVIF coded bit depth, 8, 10 or 12, and returns 0 when unavailable or not AVIF.
     *
     * The system ImageDecoder only guarantees 8 bit AVIF, while 10 and 12 bit fail on most devices because the underlying
     * HeifDecoderImpl cannot get an AV1 frame and getPixels fails.
     * Rather than waiting for a low level English failure, the bit depth is checked up front for a clear message.
     *
     * It follows the same meta, iprp, ipco path as the ICC and prefers av1C
     * (AV1CodecConfigurationRecord: the top three bits of byte1 are seq_profile and byte2 holds
     * high_bitdepth and twelve_bit), then falls back to pixi with the bits per channel. A return of 0
     * means unknown, which neither guesses nor blocks so decoding still gets its chance and readable 8 bit files are never rejected.
     */
    fun avifBitDepth(d: ByteArray): Int {
        // Brand gate: only the AVIF family is affected. HEIC Main10 is decodable by the system,
        // and its pixi box also reports 10, so gating on bit depth alone would reject HEIC files that work fine.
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

    // ------------------------------------------------------------ EXIF extraction

    /**
     * Reads EXIF from HEIF as a TIFF structure without the "Exif\0\0" prefix.
     *
     * The Exif item is written in two common ways: Apple uses a four byte TIFF offset followed by TIFF,
     * while some Android phones write "Exif\0\0" followed by TIFF, and both are found by searching for "Exif\0\0".
     * Once found, the real length is measured through the TIFF IFD chain, because guessing would copy following boxes
     * into an EXIF block full of garbage, which is worse than keeping nothing, so an incomplete structure returns null.
     */
    fun exifTiff(bytes: ByteArray): ByteArray? {
        val marker = "Exif\u0000\u0000".toByteArray(Charsets.US_ASCII)
        // The word Exif appears twice in a container: once as the item_type string in the meta iinf box with box data after it,
        // and once as the real EXIF payload inside mdat, after meta or at the end of the file. So every hit is validated
        // against a TIFF header and the search continues otherwise. The first version took the first hit, always got the
        // item_type string, failed validation and returned null, which meant no EXIF at all.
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

    /** "II*\0" or "MM\0*", the only headers of a parsable TIFF. */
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

    /** Measures the real length of this EXIF block through the TIFF structure including the eight byte header, and returns null when incomplete. */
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
                // Child IFDs: ExifIFD, GPS and Interop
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

    /** Walks the ISOBMFF boxes inside [start, end) and reports the type and payload range */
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
