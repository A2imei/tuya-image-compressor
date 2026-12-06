package cc.tpys

/**
 * Rust 核心库的唯一入口。
 *
 * 跨语言边界只暴露必要方法，参数全是基本类型与字节数组，
 * 避免在 JNI 层构造/回收对象（那是崩溃与泄漏的高发区）。
 */
object ImageBridge {

    /**
     * 解码像素上限。0 = 交给核心库按输入格式分档：
     *
     * - JPEG 120MP。mozjpeg 能按 1/2、1/4、1/8 缩放解码，1 亿像素缩到 800 宽
     *   只要 14MB 峰值，原尺寸压缩 300MB，108MP 机型吃得下。
     * - PNG / WebP 40MP。这两个格式必须先整幅解出来再缩，峰值按 4 字节/像素算，
     *   1 亿像素实测 1.0GB / 1.16GB，瓶颈在内存而不是参数。
     *
     * 具体数字见 Rust 侧 `compress::pixel_cap`，改一处两边同步。
     */
    const val MAX_PIXELS = 0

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
        /** [note] 出图成功但有代价时的补充说明（例如 EXIF 太大没能写入） */
        data class Ok(val bytes: ByteArray, val ext: String, val note: String? = null) : Outcome
        data class Fail(val reason: String) : Outcome
        /** 用户点了「跳过本张」，不是错误 */
        object Skip : Outcome
    }

    /** 与 Rust 侧 Error::Skipped 的文案保持一致 */
    private const val SKIP_MESSAGE = "已跳过"

    private external fun nativeVersion(): String
    private external fun nativeLibs(): String
    private external fun nativeLastError(): String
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
        keepIcc: Int
    ): ByteArray?

    /**
     * HEIC / AVIF：像素已经在 Kotlin 侧解好，这里只做缩放与编码。
     *
     * 与字节版分开是必然的——核心库没有这两种格式的解码器，
     * 而系统解码器又只存在于 Java 侧。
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
        keepIcc: Int
    ): ByteArray?

    /** 当前这张图的处理进度 0-100，仅在压缩线程调用期间有意义 */
    private external fun nativeProgress(): Int

    fun progress(): Int = if (loaded) runCatching { nativeProgress() }.getOrDefault(0) else 0

    /** 请求跳过正在处理的这张图。只能在别的线程调，核心会在阶段边界退出 */
    private external fun nativeRequestSkip()

    /** 每张开始前清掉跳过标志，防止上一次的请求误伤下一张 */
    private external fun nativeClearSkip()

    fun requestSkip() {
        if (loaded) runCatching { nativeRequestSkip() }
    }

    fun clearSkip() {
        if (loaded) runCatching { nativeClearSkip() }
    }

    /** 自检串，用于确认 so 已加载及架构信息 */
    fun version(): String =
        if (loaded) {
            runCatching { nativeVersion() }.getOrElse { "call-failed: ${it.message}" }
        } else {
            "so-load-failed: $loadError"
        }

    /**
     * 编进本 so 的所有库版本与构建日期。
     * 版本号由 build.rs 从 Cargo.lock 提取后编译期烘进二进制，与实际依赖一致。
     */
    fun libs(): String =
        if (loaded) {
            runCatching { nativeLibs() }.getOrElse { "call-failed: ${it.message}" }
        } else {
            "so-load-failed: $loadError"
        }

    /**
     * 压缩单张图片。
     *
     * 失败时会带回具体原因（图片过大 / 解码失败 / 格式不支持），
     * 便于列表里逐张显示，而不是笼统的「失败」。
     */
    fun compress(input: ByteArray, p: Params): Outcome {
        if (!loaded) return Outcome.Fail("核心库未加载")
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
                if (p.keepIcc) 1 else 0
            )
            if (arr == null) {
                val msg = nativeLastError().ifBlank { "压缩失败" }
                if (msg == SKIP_MESSAGE) Outcome.Skip else Outcome.Fail(msg)
            } else {
                Outcome.Ok(arr, nativeLastExt().ifBlank { "jpg" })
            }
        }.getOrElse { Outcome.Fail(it.message ?: "调用核心库失败") }
    }

    /** 压缩已解码的 HEIC / AVIF 像素。语义与 [compress] 完全一致。 */
    fun compressPixels(d: HeifReader.Decoded, p: Params): Outcome {
        if (!loaded) return Outcome.Fail("核心库未加载")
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
                if (p.keepIcc) 1 else 0
            )
            if (arr == null) {
                val msg = nativeLastError().ifBlank { "压缩失败" }
                if (msg == SKIP_MESSAGE) Outcome.Skip else Outcome.Fail(msg)
            } else {
                val ext = nativeLastExt().ifBlank { "jpg" }
                // HEIC/AVIF 的 EXIF 只能在 Kotlin 侧补：核心拿到的是像素，没有原始字节。
                // 装不下或结构不对时原样输出，不因为「想保 EXIF」把图弄坏。
                val pair = if (p.keepExif && ext.equals("jpg", true) && d.exif != null) {
                    val spliced = runCatching { JpegExif.splice(arr, d.exif) }.getOrNull()
                    if (spliced != null) {
                        spliced to "EXIF 已随图写回"
                    } else {
                        // APP1 段上限 64KB，超过就塞不下；说清楚比静默丢掉好
                        arr to "EXIF 过大（${d.exif.size / 1024}KB，上限 64KB），本次未写入"
                    }
                } else {
                    val why: String? = when {
                        !p.keepExif -> null
                        !ext.equals("jpg", true) -> "输出 ${ext.uppercase()} 不带 EXIF"
                        else -> "原图没有 EXIF"
                    }
                    arr to why
                }
                Outcome.Ok(pair.first, ext, pair.second)
            }
        }.getOrElse { Outcome.Fail(it.message ?: "调用核心库失败") }
    }
}
