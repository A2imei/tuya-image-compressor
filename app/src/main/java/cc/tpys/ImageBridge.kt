package cc.tpys

/**
 * The only entry point to the Rust core library.
 *
 * The cross-language boundary exposes just what is needed, and every parameter is
 * a primitive or a byte array, so no objects are built or collected at the JNI
 * layer, which is where crashes and leaks tend to come from.
 */
object ImageBridge {

    /**
     * Decoded pixel cap. 0 lets the core pick a per-format limit:
     *
     * - JPEG 120 MP. mozjpeg decodes at 1/2, 1/4 or 1/8 scale, so a 100 MP image
     *   resized to 800 px peaks at 14 MB, while a full-size encode peaks near 300 MB.
     * - PNG and WebP 40 MP. Both must decode fully first, and peak memory runs at
     *   roughly 4 bytes per pixel: 100 MP measured at 1.0 GB to 1.16 GB, so memory
     *   is the bottleneck, not the parameters.
     *
     * The numbers live in `compress::pixel_cap` on the Rust side; keep both in sync.
     */
    const val MAX_PIXELS = 0

    /** Error codes shared with the Rust side (`compress::ERR_*`). */
    private const val ERR_DECODE = 1
    private const val ERR_ENCODE = 2
    private const val ERR_UNSUPPORTED = 3
    private const val ERR_RESIZE = 4
    private const val ERR_TOO_LARGE = 5
    private const val ERR_SKIPPED = 6
    private const val ERR_INPUT_BYTES = 7
    private const val ERR_INPUT_PIXELS = 8
    private const val ERR_RESULT_BYTES = 9
    private const val ERR_PANIC = 10

    private var loaded = false
    private var loadError: String? = null

    init {
        try {
            System.loadLibrary("tuya_core")
            loaded = true
        } catch (t: Throwable) {
            loadError = "${t.javaClass.simpleName}: ${t.message}"
        }
    }

    val isLoaded: Boolean get() = loaded

    sealed interface Outcome {
        /** [note] carries the caveat of a successful run, such as EXIF that did not fit. */
        data class Ok(val bytes: ByteArray, val ext: String, val note: Note? = null) : Outcome

        data class Fail(val note: Note) : Outcome

        /** The user asked to skip the current image; not an error. */
        object Skip : Outcome
    }

    private external fun nativeVersion(): String
    private external fun nativeLibs(): String
    private external fun nativeLastError(): String
    private external fun nativeLastErrCode(): Int
    private external fun nativeLastErrA(): Int
    private external fun nativeLastErrB(): Int
    private external fun nativeLastErrC(): Int
    private external fun nativeLastExt(): String

    private external fun nativeCompressBytes(
        input: ByteArray,
        quality: Int,
        maxW: Int,
        maxH: Int,
        maxPixels: Int,
        keepExif: Int,
        targetKB: Int,
        format: Int,
        optPng: Int,
        webpMode: Int,
        webpMethod: Int,
        sharpYuv: Int,
        keepIcc: Int,
        brightness: Int
    ): ByteArray?

    /**
     * HEIC and AVIF: the pixels are already decoded on the Kotlin side, so this
     * only resizes and encodes them.
     *
     * Separate from the byte version by necessity: the core has no decoder for
     * either format, and the system decoder only exists on the Java side.
     */
    private external fun nativeCompressPixels(
        pixels: ByteArray,
        w: Int,
        h: Int,
        srcW: Int,
        srcH: Int,
        icc: ByteArray?,
        quality: Int,
        maxW: Int,
        maxH: Int,
        maxPixels: Int,
        targetKB: Int,
        format: Int,
        optPng: Int,
        webpMode: Int,
        webpMethod: Int,
        sharpYuv: Int,
        keepIcc: Int,
        brightness: Int
    ): ByteArray?

    /** Progress of the current image, 0-100, meaningful only while compressing. */
    private external fun nativeProgress(): Int

    fun progress(): Int = if (loaded) runCatching { nativeProgress() }.getOrDefault(0) else 0

    /** Asks the core to skip the current image; it exits at the next stage boundary. */
    private external fun nativeRequestSkip()

    /** Clears the skip flag before each image so an old request cannot hit the next one. */
    private external fun nativeClearSkip()

    fun requestSkip() {
        if (loaded) runCatching { nativeRequestSkip() }
    }

    fun clearSkip() {
        if (loaded) runCatching { nativeClearSkip() }
    }

    /** Self check string: confirms the .so is loaded and reports the architecture. */
    fun version(): String =
        if (loaded) {
            runCatching { nativeVersion() }.getOrElse { "call-failed: ${it.message}" }
        } else {
            "so-load-failed: $loadError"
        }

    /**
     * Versions of every library compiled into this .so, plus the build date.
     * build.rs extracts them from Cargo.lock at compile time, so they describe
     * what is really inside this APK.
     */
    fun libs(): String =
        if (loaded) {
            runCatching { nativeLibs() }.getOrElse { "call-failed: ${it.message}" }
        } else {
            "so-load-failed: $loadError"
        }

    /** Turns the last native error code into a language-neutral note. */
    private fun lastFailure(): Outcome {
        val code = runCatching { nativeLastErrCode() }.getOrDefault(0)
        val detail = runCatching { nativeLastError() }.getOrDefault("")
        return when (code) {
            ERR_SKIPPED -> Outcome.Skip
            ERR_DECODE -> Outcome.Fail(Note.of(NoteKey.DecodeFailed, detail))
            ERR_ENCODE -> Outcome.Fail(Note.of(NoteKey.EncodeFailed, detail))
            ERR_UNSUPPORTED -> Outcome.Fail(Note.of(NoteKey.UnsupportedFormat, detail))
            ERR_RESIZE -> Outcome.Fail(Note.of(NoteKey.ResizeFailed, detail))
            ERR_TOO_LARGE -> Outcome.Fail(Note.of(NoteKey.TooLarge, detail))
            ERR_INPUT_BYTES, ERR_INPUT_PIXELS, ERR_RESULT_BYTES ->
                Outcome.Fail(Note.of(NoteKey.ProcessError, detail))
            ERR_PANIC -> Outcome.Fail(Note.of(NoteKey.CoreCallFailed, detail))
            // An unknown code means the core failed without setting one: keep the detail.
            else -> Outcome.Fail(Note.of(NoteKey.ProcessError, detail))
        }
    }

    /**
     * Compresses one image.
     *
     * Failures carry a structured note (too large, decode failed, unsupported
     * format) so the list can show a per-image reason instead of a bare "failed".
     */
    fun compress(input: ByteArray, p: Params): Outcome {
        if (!loaded) return Outcome.Fail(Note.of(NoteKey.CoreNotLoaded))
        return runCatching {
            val arr = nativeCompressBytes(
                input,
                p.quality,
                p.maxW,
                p.maxH,
                MAX_PIXELS,
                if (p.keepExif) 1 else 0,
                p.targetKB,
                p.format,
                if (p.optPng) 1 else 0,
                p.webpMode,
                p.webpMethod,
                if (p.sharpYuv) 1 else 0,
                if (p.keepIcc) 1 else 0,
                p.brightness.coerceIn(-60, 60)
            )
            if (arr == null) {
                lastFailure()
            } else {
                Outcome.Ok(arr, nativeLastExt().ifBlank { "jpg" })
            }
        }.getOrElse { Outcome.Fail(Note.of(NoteKey.CoreCallFailed)) }
    }

    /** Compresses already decoded HEIC or AVIF pixels; semantics match [compress]. */
    fun compressPixels(d: HeifReader.Decoded, p: Params): Outcome {
        if (!loaded) return Outcome.Fail(Note.of(NoteKey.CoreNotLoaded))
        return runCatching {
            val arr = nativeCompressPixels(
                d.rgba,
                d.w,
                d.h,
                d.srcW,
                d.srcH,
                if (p.keepIcc) d.icc else null,
                p.quality,
                p.maxW,
                p.maxH,
                MAX_PIXELS,
                p.targetKB,
                p.format,
                if (p.optPng) 1 else 0,
                p.webpMode,
                p.webpMethod,
                if (p.sharpYuv) 1 else 0,
                if (p.keepIcc) 1 else 0,
                p.brightness.coerceIn(-60, 60)
            )
            if (arr == null) {
                lastFailure()
            } else {
                val ext = nativeLastExt().ifBlank { "jpg" }
                // HEIC and AVIF EXIF can only be re-attached on the Kotlin side: the
                // core receives pixels, not the original bytes. When it does not fit
                // or the structure is off, the image is written without it rather
                // than corrupted for the sake of metadata.
                val pair = if (p.keepExif && ext.equals("jpg", true) && d.exif != null) {
                    val spliced = runCatching { JpegExif.splice(arr, d.exif) }.getOrNull()
                    if (spliced != null) {
                        spliced to Note.of(NoteKey.HeifExifWritten)
                    } else {
                        // APP1 caps out at 64 KB; explaining it beats dropping it silently.
                        arr to Note.of(NoteKey.ExifTooLarge, d.exif.size / 1024)
                    }
                } else {
                    val why: Note? = when {
                        !p.keepExif -> null
                        !ext.equals("jpg", true) -> Note.of(NoteKey.ExifNoExt, ext.uppercase())
                        else -> Note.of(NoteKey.NoExif)
                    }
                    arr to why
                }
                Outcome.Ok(pair.first, ext, pair.second)
            }
        }.getOrElse { Outcome.Fail(Note.of(NoteKey.CoreCallFailed)) }
    }
}
