package cc.tpys

import android.app.ActivityManager
import android.content.Context
import android.media.MediaScannerConnection
import android.net.Uri
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.isActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.coroutines.coroutineContext

/**
 * 把系统解码器的底层报错翻成人话，并在括号里保留原文供复制排障。
 *
 * 不做「友善但不准」的猜测：只对已知的几种失败模式给行动建议，
 * 其余一律原样透传，避免把文件损坏误说成位深问题。
 */
private fun friendlyDecodeError(raw: String?): String {
    val msg = raw.orEmpty()
    val low = msg.lowercase()
    val hint = when {
        "getpixels" in low || "invalid input" in low || "videoframe" in low ||
            "nullptr" in low || "failed to decode" in low ->
            "系统解不出此 AVIF/HEIC 的像素（多为 10-bit 或编码器特性本机不支持）"
        "out of memory" in low || " oom" in low || "bitmap" in low ->
            "解码内存不足，试试降低「最大尺寸」后重试"
        else -> "解码失败，该文件可能已损坏或编码格式不受本机支持"
    }
    return if (msg.isBlank()) hint else "$hint（原：$msg）"
}

enum class ItemState { Pending, Running, Done, Skipped, Failed }

data class Item(
    /** 相册选择来的内容 Uri；从文件夹导入时为 null */
    val uri: Uri? = null,
    /** 文件夹导入时的绝对路径 */
    val path: String? = null,
    val name: String,
    val srcSize: Long,
    val state: ItemState = ItemState.Pending,
    val outSize: Long = 0L,
    val note: String? = null,
    /** 原图像素尺寸（读文件头得到，不解码像素）；0 表示没读到 */
    val width: Int = 0,
    val height: Int = 0,
    /** 原图格式：JPG / PNG / WEBP / GIF / HEIF … */
    val format: String = "",
    /** 输出文件绝对路径，供预览对比用 */
    val outPath: String? = null,
    /** 导入时就被判定为不处理（动图）：重压也不会变，永远跳过 */
    val gated: Boolean = false
) {
    /** 去重键：相册用 Uri，文件夹用路径 */
    val key: String
        get() = path ?: uri?.toString().orEmpty()

    val ratio: Int
        get() = if (srcSize > 0 && outSize > 0) (outSize * 100 / srcSize).toInt() else 0

    /** 「4000×3000 · JPG」，读不到尺寸时只显示格式 */
    val metaLabel: String
        get() = when {
            width > 0 && height > 0 && format.isNotEmpty() -> "${width}×${height} · $format"
            width > 0 && height > 0 -> "${width}×${height}"
            format.isNotEmpty() -> format
            else -> ""
        }

    /** 每像素字节数，用来判断是不是截图/图形类（PNG 截图通常 < 1） */
    val bytesPerPixel: Double
        get() = if (width > 0 && height > 0) srcSize.toDouble() / (width.toLong() * height) else 0.0

    /** 像素数（MP），按它决定并发档位 */
    val megapixels: Double
        get() = if (width > 0 && height > 0) width.toLong() * height / 1_000_000.0 else 0.0
}

data class Result(
    val done: Int,
    val skipped: Int,
    val failed: Int,
    val savedBytes: Long,
    val outDir: String,
    val cancelled: Boolean = false,
    /** 第一张成功写出的文件路径，供「压缩后打开」用 */
    val firstOutput: String? = null,
    /** 本批耗时（毫秒），用于结果报告 */
    val elapsedMs: Long = 0,
    /** 本批处理过的原图总字节 / 输出总字节 */
    val srcBytes: Long = 0,
    val outBytes: Long = 0
) {
    /** 平均压缩率，0 表示没有可比的样本 */
    val ratioPct: Int
        get() = if (srcBytes > 0) (outBytes * 100 / srcBytes).toInt() else 0
}

/** 与压缩算法无关的输出规则：文件名后缀模式、是否覆盖同名 */
data class OutOptions(
    val suffixMode: Int = 0,
    val overwrite: Boolean = true,
    /** 伪装后缀：实际按目标格式编码，输出却保留原扩展名，便于原地替换原文件 */
    val keepOriginalExt: Boolean = false
)

/**
 * 批量压缩：按像素分档的有界并行。
 *
 * 并发度用「许可」表示，总许可默认 4：
 * - <5MP（截图/插画）占 1 个 → 最多 4 张同时跑；
 * - 5~12MP（普通照片）占 2 个 → 最多 2 张同时跑；
 * - >12MP（大图）占满 → 独占，等价串行。
 * 混合批次按许可自动平衡（大图独占、小图填满空隙）。
 *
 * 内存为什么这样分：实测单张编码峰值约 30MB/MP（含 libwebp 工作内存，
 * 解码只占很小一部分）。5MP×4 路≈660MB，`totalPermits` 会按设备总内存
 * 把总许可降到 3/2/1，避免中低端机 native 内存被系统回收。
 */
object Compressor {

    /** 转 WebP 时的「小图」阈值：原 JPG/PNG 小于它就不转，原样复制 */
    private const val SMALL_WEBP_BYTES = 50 * 1024

    /** 并行总许可上限：小图 1（4 路）/ 中图 2（2 路）/ 大图占满（串行） */
    private const val MAX_PERMITS = 4

    /**
     * 这张图占几个并发许可（已按设备总许可封顶）。
     * 尺寸未知时按串行处理——宁可慢，也不让未知大图挤爆内存。
     */
    private fun permitsFor(item: Item, total: Int): Int {
        if (item.width <= 0 || item.height <= 0) return total
        val want = when {
            item.megapixels < 5.0 -> 1
            item.megapixels <= 12.0 -> 2
            else -> MAX_PERMITS
        }
        return want.coerceAtMost(total)
    }

    /**
     * 设备可用的总许可。按总内存保守分档，给并行加一道内存安全网：
     * 低端机降档、旗舰机才跑满 4 路。
     *
     * `allowParallel=false`（设置里关了并行加速）时直接给 1，
     * 于是每张图都占满许可，全局退化成逐张串行。
     */
    private fun totalPermits(context: Context, allowParallel: Boolean): Int {
        if (!allowParallel) return 1
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
            ?: return 2
        val mi = ActivityManager.MemoryInfo()
        runCatching { am.getMemoryInfo(mi) }
        val gb = mi.totalMem.toDouble() / (1024.0 * 1024.0 * 1024.0)
        return when {
            gb >= 7.0 -> 4
            gb >= 5.0 -> 3
            gb >= 3.0 -> 2
            else -> 1
        }
    }

    /**
     * 这批会不会真的并发（存在占许可 < 总数的图）。
     *
     * UI 用它来同步交互：并发时「跳过本张」和逐张进度都不再成立
     * ——它们背后是进程级的单一 PROGRESS/SKIP 全局量，多张同时跑会互相踩。
     */
    fun willRunParallel(context: Context, items: List<Item>, allowParallel: Boolean = true): Boolean {
        val total = totalPermits(context, allowParallel)
        if (total <= 1) return false
        return items.any { !it.gated && permitsFor(it, total) < total }
    }

    /**
     * 批次子目录：精确到秒，重试批带 `_retry` 后缀。
     *
     * 重试不是「继续上一批」，而是新起一批，必须能和原批次区分开，
     * 否则同一秒内重试会撞进原目录，两批文件混在一起。
     * 同一秒连点两次这种极端情况再追加 -2、-3。
     */
    private fun batchDirOf(outDir: File, retry: Boolean): File {
        val stamp = java.text.SimpleDateFormat("yyyyMMdd_HHmmss", java.util.Locale.US)
            .format(java.util.Date()) + if (retry) "_retry" else ""
        var dir = File(outDir, stamp)
        var n = 2
        while (dir.exists()) {
            dir = File(outDir, "$stamp-$n")
            n++
        }
        return dir
    }

    suspend fun run(
        context: Context,
        /** 待处理项带上它在 items 里的真实下标：重试失败项时列表是子集，不能按下标推算 */
        targets: List<Pair<Int, Item>>,
        outDir: File,
        p: Params,
        out: OutOptions,
        batchDir: Boolean,
        /** 重试批：目录名加 _retry，避免和原批次混淆 */
        retry: Boolean = false,
        /** 设置里的「并行加速」开关；关掉后总许可为 1，整批退化为串行 */
        allowParallel: Boolean = true,
        onItem: (index: Int, Item) -> Unit
    ): Result = withContext(Dispatchers.IO) {
        // 开了批次子目录就整批写同一个目录，建一次就够
        val writeDir = if (batchDir) batchDirOf(outDir, retry) else outDir
        if (!writeDir.exists()) writeDir.mkdirs()

        // 多路并行共享的一切都在这把锁里更新：计数、去重集合、首输出、
        // onItem 回调（它背后是 Compose 状态，必须串行写）。
        val mutex = Mutex()
        var done = 0
        var skipped = 0
        var failed = 0
        var saved = 0L
        var cancelled = false
        var firstOutput: String? = null
        var srcBytes = 0L
        var outBytes = 0L
        // 同一批次里出现重名（不同源目录的同名文件）时不能再静默覆盖
        val usedNames = mutableSetOf<String>()
        val t0 = System.currentTimeMillis()

        val total = totalPermits(context, allowParallel)

        // 按「占几个许可」分档，同档内每张图只占 1 个槽（槽数 = total / 档位）。
        // 旧版用一个 Semaphore 让每张图 while 循环逐个 acquire 多个许可，release 时
        // 许可是一个一个交给队首的：68 张 5.6MP 图（各要 2 个）同时排队时，会出现
        // 「每张各拿 1 个、谁都不够 2 个」，前 2 张跑完后就全体卡死（实测停在 2/68）。
        // 分档后每张图只需 1 个槽，许可不会被拆散，从根上消除死锁。
        // 档位按需量升序（小图→中图→大图）：先把张数多、单张快的小图消化掉。
        coroutineScope {
            for ((permits, group) in targets.groupBy { permitsFor(it.second, total) }.toSortedMap()) {
                val lanes = (total / permits).coerceAtLeast(1)
                val sem = Semaphore(lanes)
                group.map { (index, item) ->
                    async {
                        // 导入阶段就被判定为不处理的（动图）保持原样，不喂给核心。
                        if (item.gated) {
                            mutex.withLock { skipped++ }
                            return@async
                        }

                        sem.withPermit {
                            try {
                                // 拿到槽位后、开工前再确认没被中止
                                if (!coroutineContext.isActive) {
                                    mutex.withLock { cancelled = true }
                                    return@withPermit
                                }
                                // 立刻把这一行标成「处理中」，让 UI 有反馈
                                mutex.withLock {
                                    onItem(index, item.copy(state = ItemState.Running, note = null))
                                }
                                val stat = processOne(context, item, p, out, writeDir, usedNames, mutex)
                                // 单张结果汇总到共享计数，并把最终状态写回列表
                                mutex.withLock {
                                    when (stat.state) {
                                        ItemState.Done -> {
                                            done++
                                            srcBytes += item.srcSize
                                            outBytes += stat.outSize
                                            saved += (item.srcSize - stat.outSize).coerceAtLeast(0)
                                            if (firstOutput == null) firstOutput = stat.outPath
                                        }
                                        ItemState.Skipped -> skipped++
                                        ItemState.Failed -> failed++
                                        else -> {}
                                    }
                                    onItem(index, stat)
                                }
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Throwable) {
                                // 兜底：单张意外异常不拖垮整批
                                mutex.withLock {
                                    failed++
                                    onItem(
                                        index,
                                        item.copy(state = ItemState.Failed, note = e.message ?: "处理异常")
                                    )
                                }
                            }
                        }
                    }
                }.awaitAll()
            }
        }

        Result(
            done = done,
            skipped = skipped,
            failed = failed,
            savedBytes = saved,
            outDir = writeDir.absolutePath,
            cancelled = cancelled,
            firstOutput = firstOutput,
            elapsedMs = System.currentTimeMillis() - t0,
            srcBytes = srcBytes,
            outBytes = outBytes
        )
    }

    /**
     * 处理单张，返回最终状态。写文件、生成文件名都在 [mutex] 里做，
     * 避免两路同时算出同名、或同时写同一目标。
     *
     * 编码本身（nativeCompressBytes / SystemCodec）在锁外并行跑。
     */
    private suspend fun processOne(
        context: Context,
        item: Item,
        p: Params,
        out: OutOptions,
        writeDir: File,
        usedNames: MutableSet<String>,
        mutex: Mutex
    ): Item {
        // 上一张的「跳过」请求不能漏到这一张。并行时 UI 已隐藏「跳过本张」，
        // SKIP 保持 false，这里清一遍只是维持串行路径的既有语义，无害。
        ImageBridge.clearSkip()

        val src = runCatching {
            val direct = item.path
            if (direct != null) {
                File(direct).readBytes()
            } else {
                context.contentResolver.openInputStream(item.uri!!)?.use { it.readBytes() }
                    ?: error("无法读取文件")
            }
        }.getOrElse { e ->
            return item.copy(state = ItemState.Failed, note = e.message ?: "读取失败")
        }

        if (src.isEmpty()) return item.copy(state = ItemState.Failed, note = "空文件")

        val isHeif = HeifReader.matches(src)

        // 转 WebP 时的「小图保护」：原 JPG/PNG 本就被高度压缩，再转 WebP
        // 只会二次损失、体积也没优势。开关打开时跳过编码，把原图字节原样
        // 复制到输出目录（保留原扩展名、走同一套命名/去重/覆盖规则）。
        if (p.skipSmallWebp && p.format == 3 && !isHeif &&
            (item.format == "JPG" || item.format == "PNG") &&
            src.size < SMALL_WEBP_BYTES
        ) {
            val written = runCatching {
                mutex.withLock {
                    val raw = Storage.outputName(item.name, null, out.suffixMode)
                    val fileName = Storage.uniqueInBatch(raw, usedNames)
                    val target = Storage.target(writeDir, fileName, out.overwrite)
                    target.writeBytes(src)
                    usedNames.add(target.name)
                    target
                }
            }
            return written.fold(
                onSuccess = { f ->
                    val outSize = f.length()
                    runCatching {
                        MediaScannerConnection.scanFile(
                            context, arrayOf(f.absolutePath), null, null
                        )
                    }
                    item.copy(
                        state = ItemState.Skipped,
                        outSize = outSize,
                        outPath = f.absolutePath,
                        note = "原图小于50KB，已原样复制（跳过转WebP）"
                    )
                },
                onFailure = { e -> item.copy(state = ItemState.Failed, note = "复制失败：${e.message}") }
            )
        }

        // HEIC / AVIF 必须先在系统侧解码（核心库没有这两种解码器），
        // 解出的像素再交回核心编码，缩放 / 质量搜索 / ICC 回填仍然复用同一条链路。
        val rp = p.resolve(item.width, item.height)

        // 引擎分流：0=图压(Rust 核心) / 1=系统(Android 原生 ImageDecoder+Bitmap.compress)
        val outcome: ImageBridge.Outcome = if (p.engine == 1) {
            when (val r = SystemCodec.compress(src, item.width, item.height, p, item.format)) {
                is SystemCodec.Outcome.Ok -> ImageBridge.Outcome.Ok(r.bytes, r.ext)
                is SystemCodec.Outcome.Fail -> ImageBridge.Outcome.Fail(r.reason)
            }
        } else if (isHeif) {
            // AVIF 位深预检：系统 ImageDecoder 只保证 8-bit，10/12-bit 在多数机型
            // HeifDecoderImpl 取不到 AV1 帧，必然失败。解码前挡下来给可操作提示。
            val depth = HeifReader.avifBitDepth(src)
            if (depth >= 10) {
                return item.copy(
                    state = ItemState.Failed,
                    note = "${depth}-bit AVIF 本机不支持（系统仅保证 8-bit），" +
                        "请用电脑转成 JPG 后导入"
                )
            }
            val decoded = runCatching { HeifReader.decode(src, rp) }.getOrElse { e ->
                return item.copy(
                    state = ItemState.Failed,
                    note = friendlyDecodeError(e.message)
                )
            }
            ImageBridge.compressPixels(decoded, rp)
        } else {
            ImageBridge.compress(src, rp)
        }

        return when (outcome) {
            is ImageBridge.Outcome.Skip ->
                item.copy(state = ItemState.Skipped, note = "已跳过")

            is ImageBridge.Outcome.Fail ->
                item.copy(state = ItemState.Failed, note = outcome.reason)

            is ImageBridge.Outcome.Ok -> {
                // 压完反而更大（小图、已高度压缩的图）就别写了，原文件本来就更优。
                // 但用户显式指定输出格式时是有意转换，变大也照写；HEIC/AVIF 同理。
                if (p.format == 0 && !isHeif && outcome.bytes.size >= src.size) {
                    return item.copy(
                        state = ItemState.Skipped,
                        outSize = src.size.toLong(),
                        note = "压缩后更大，未写出"
                    )
                }
                val written = runCatching {
                    mutex.withLock {
                        // 伪装后缀开启时 extOverride 传 null → 保留原扩展名，内容仍是新格式
                        val ext = if (out.keepOriginalExt) null else outcome.ext
                        val raw = Storage.outputName(item.name, ext, out.suffixMode)
                        val fileName = Storage.uniqueInBatch(raw, usedNames)
                        val target = Storage.target(writeDir, fileName, out.overwrite)
                        target.writeBytes(outcome.bytes)
                        usedNames.add(target.name)
                        target
                    }
                }
                written.fold(
                    onSuccess = { f ->
                        val outSize = f.length()
                        // 直接写文件不会让图库自己发现新图，补一次扫描
                        runCatching {
                            MediaScannerConnection.scanFile(
                                context, arrayOf(f.absolutePath), null, null
                            )
                        }
                        item.copy(
                            state = ItemState.Done,
                            outSize = outSize,
                            outPath = f.absolutePath
                        )
                    },
                    onFailure = { e ->
                        item.copy(state = ItemState.Failed, note = "写入失败：${e.message}")
                    }
                )
            }
        }
    }
}
