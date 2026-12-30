package cc.tpys

import android.graphics.Bitmap
import android.graphics.ImageDecoder
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import kotlin.math.roundToInt

/**
 * "System mode" encoding: the Android platform APIs do all the work, with the Rust
 * core left untouched.
 *
 * A second path next to [ImageBridge] (the Tuya mode) that produces the same [Result]
 * shape. Design trade-offs:
 * - Decoding goes through ImageDecoder(ByteBuffer): the bytes are read in Compressor
 *   already and the system handles HEIF, AVIF, JPG, PNG and WebP, rotating by EXIF on
 *   its own; an animated image yields its first frame, which is gated earlier anyway.
 * - Encoding goes through Bitmap.compress: JPG to JPEG, PNG to PNG, lossy WebP to
 *   WEBP_LOSSY and near-lossless or lossless WebP to WEBP_LOSSLESS, where the system
 *   ignores quality, matching the intended semantics.
 * - Quality and max size apply; the target file size does not, because the platform
 *   has no such switch.
 * - No method, sharp_yuv or metadata stripping: those fine controls are exactly what
 *   the comparison against the Tuya mode is about.
 */
object SystemCodec {

    /** Mirrors ImageBridge.Outcome so Compressor can share the same write path. */
    sealed interface Outcome {
        data class Ok(val bytes: ByteArray, val ext: String) : Outcome
        data class Fail(val reason: Note) : Outcome
    }

    /** Decoded pixel cap (24 MP RGBA is about 96 MB); larger images downsample first. */
    private const val MAX_DECODE_PIXELS = 24_000_000

    /**
     * Encodes one image with the platform APIs.
     *
     * @param bytes source bytes, already read by Compressor from the URI or path
     * @param srcW/source height from the header, used by the size modes; 0 means unknown
     * @param p compression parameters, used when engine is 1
     * @param fallbackExt input format, which decides the output when format is "follow input"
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
            // Scale from the size ImageDecoder really read; the header size may be 0
            val baseW = if (decW > 0) decW else srcW
            val baseH = if (decH > 0) decH else srcH
            val rp = p.resolve(baseW, baseH)
            val scale = scaleFor(decW, decH, rp)
            if (scale < 1.0) {
                decoder.setTargetSize(
                    (decW * scale).roundToInt().coerceAtLeast(1),
                    (decH * scale).roundToInt().coerceAtLeast(1)
                )
            }
        }

        val outFormat = resolveFormat(p, fallbackExt)
        val (compressFormat, quality, ext) = when (outFormat) {
            1 -> Triple(Bitmap.CompressFormat.JPEG, p.quality, "jpg")
            // PNG is lossless, so quality is ignored
            2 -> Triple(Bitmap.CompressFormat.PNG, 100, "png")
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

        // JPEG requires ARGB_8888; the system decoder may return another config
        val encodable = if (compressFormat == Bitmap.CompressFormat.JPEG &&
            bitmap.config != Bitmap.Config.ARGB_8888
        ) {
            val copy = bitmap.copy(Bitmap.Config.ARGB_8888, false)
                ?: throw NoteException(Note.of(NoteKey.ProcessError, "pixel format conversion failed"))
            bitmap.recycle()
            copy
        } else bitmap

        val finalBitmap = if (p.brightness != 0) {
            // Mutable ARGB_8888 copy so packed-int pixel math matches the Rust core exactly.
            val copy = encodable.copy(Bitmap.Config.ARGB_8888, true)
                ?: throw NoteException(Note.of(NoteKey.ProcessError, "pixel copy failed"))
            val arr = IntArray(copy.width * copy.height)
            copy.getPixels(arr, 0, copy.width, 0, 0, copy.width, copy.height)
            BrightnessAdjust.applyToArgbInPlace(arr, p.brightness)
            copy.setPixels(arr, 0, copy.width, 0, 0, copy.width, copy.height)
            copy
        } else {
            encodable
        }

        val bos = ByteArrayOutputStream()
        val ok = finalBitmap.compress(compressFormat, quality.coerceIn(0, 100), bos)
        if (finalBitmap !== encodable) finalBitmap.recycle()
        encodable.recycle()
        if (encodable !== bitmap) bitmap.recycle()
        if (!ok || bos.size() == 0) {
            Outcome.Fail(Note.of(NoteKey.SystemEncodeFailed))
        } else {
            Outcome.Ok(bos.toByteArray(), ext)
        }
    } catch (t: Throwable) {
        val raw = t.message.orEmpty()
        val note = when {
            raw.contains("out of memory", true) || raw.contains("oom", true) ->
                Note.of(NoteKey.SystemDecodeOom)
            else -> Note.of(NoteKey.SystemFailed, raw.ifBlank { t.javaClass.simpleName })
        }
        Outcome.Fail(note)
    }

    /** Output format code to platform format; 0 follows the input via fallbackExt. */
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

    /** Same logic as HeifReader.scaleFor: max width and height first, then the pixel gate. */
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
