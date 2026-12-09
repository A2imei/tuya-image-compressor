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
import java.io.FileOutputStream
import java.io.IOException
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
    /** suffixMode=3 时的命名模板，支持 {name} {w} {h} {date} {time} {ext} */
    val template: String = "",
    val overwrite: Boolean = true,
    /** 伪装后缀：实际按目标格式编码，输出却保留原扩展名，便于原地替换原文件 */
    val keepOriginalExt: Boolean = false
)

/**
 * 批量压缩：按像素分档的有界并行。
 *
 * 并发度用「槽位」表示，总槽位默认 4：
 * - <5MP（截图/插画）占 1 个 → 该档最多 4 张同时跑；
 * - 5~12MP（普通照片）占 2 个 → 该档最多 2 张同时跑；
 * - >12MP（大图）占满 → 该档串行。
 *
 * 档位之间是**分段串行**：小图档全部跑完才进中图档，中图跑完才进大图档。
 * 同档内每张图只占 1 个槽、槽数固定，所以许可不会被拆成「每张各拿一半」——
 * 那正是 2.4.9 之前 68 张 5.6MP 图停在 2/68 的死锁成因。
 * 代价是大图要等小图批次结束；换来的是任意时刻的并发度与内存峰值都可预测。
 *
 * 内存为什么这样分：实测单张编码峰值约 30MB/MP（含 libwebp 工作内存，
 * 解码只占很小一部分）。5MP×4 路≈660MB，`totalPermits` 会按设备总内存
 * 把总槽位降到 3/2/1，避免中低端机 native 内存被系统回收。
 */
object Compressor {

    /** 转 WebP 时的「小图」阈值：原 JPG/PNG 小于它就不转，原样复制 */
    private const val SMALL_WEBP_BYTES = 50 * 1024

    /** 并行总槽位上限：小图 1（4 路）/ 中图 2（2 路）/ 大图占满（串行） */
    private const val MAX_PERMITS = 4

    /**
     * 批次级中止信号。
     *
     * 协程取消（`job.cancel()`）只能打断挂起点，而读文件、解码、编码、写文件
     * 全是阻塞调用，一旦进去就会跑到底。所以另设一个可见标志：点中止时置位，
     * 调度层在「开工前 / 写文件前 / 回写列表前」三处检查，保证不会出现
     * 「已经点了中止，列表还在变、输出目录还在长文件」。
     *
     * 只由主线程（VM.cancel）置位、调度线程只读，`@Volatile` 足够。
     */
    @Volatile
    private var abortRequested = false

    /** 是否已请求中止；VM 与 onItem 回调都读它，避免中止后又写回状态 */
    val aborting: Boolean get() = abortRequested

    /** 请求中止：不再派新任务，在途任务在下一个检查点收手 */
    fun requestAbort() {
        abortRequested = true
    }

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
    /**
     * 这批会不会真的出现「两张以上同时跑」。
     *
     * UI 用它来同步交互：并发时「跳过本张」和逐张进度都不再成立
     * ——它们背后是进程级的单一 PROGRESS/SKIP 全局量，多张同时跑会互相踩。
     *
     * 判定必须按档位模拟：只看「有没有小图」会把「1 张小图 + 多张大图」
     * 误判成并行，那种批次实际是「小图档单张跑 → 大图档串行」，
     * 全程并发度只有 1，却白白禁用了跳过和逐张进度。
     */
    fun willRunParallel(context: Context, items: List<Item>, allowParallel: Boolean = true): Boolean {
        val total = totalPermits(context, allowParallel)
        if (total <= 1) return false
        return items.filter { !it.gated }
            .groupBy { permitsFor(it, total) }
            .any { (permits, group) ->
                group.size >= 2 && (total / permits).coerceAtLeast(1) >= 2
            }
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
        /** 智能规则：逐张判断，只应用第一条命中的；空列表 = 关 */
        rules: List<Rule> = emptyList(),
        /**
         * 原地替换：每张图写回自己的目录，成功后删掉源文件。
         * 此模式下 outDir / batchDir 不参与写盘，只为兼容调用方保留。
         */
        inPlace: Boolean = false,
        onItem: (index: Int, Item) -> Unit
    ): Result = withContext(Dispatchers.IO) {
        // 新批次复位中止标志：上一批的请求不能漏到这一批
        abortRequested = false

        // 开了批次子目录就整批写同一个目录，建一次就够。
        // 原地模式每张各写自己的父目录，不创建任何输出目录。
        val writeDir = if (!inPlace && batchDir) batchDirOf(outDir, retry) else outDir
        if (!inPlace && !writeDir.exists()) writeDir.mkdirs()

        // 多路并行共享的一切都在这把锁里更新：计数、去重集合、首输出、
        // onItem 回调（它背后是 Compose 状态，必须串行写）。
        val mutex = Mutex()
        var done = 0
        var skipped = 0
        var failed = 0
        var saved = 0L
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
                if (abortRequested) break
                val lanes = (total / permits).coerceAtLeast(1)
                val sem = Semaphore(lanes)
                group.map { (index, item) ->
                    async {
                        // 导入阶段就被判定为不处理的（动图 / Ultra HDR）保持原样，不喂给核心。
                        // 但仍回调一次 onItem：进度分母是 items.size，不回调这整批就会
                        // 永远差这几张，顶栏 X/Y 与结果卡也会对不上。
                        if (item.gated) {
                            mutex.withLock {
                                skipped++
                                onItem(index, item)
                            }
                            return@async
                        }
                        // 已请求中止：不再开工新的
                        if (abortRequested) return@async

                        sem.withPermit {
                            try {
                                // 拿到槽位后、开工前再确认没被中止
                                if (abortRequested || !coroutineContext.isActive) return@withPermit
                                // 立刻把这一行标成「处理中」，让 UI 有反馈
                                mutex.withLock {
                                    if (abortRequested) return@withLock
                                    onItem(index, item.copy(state = ItemState.Running, note = null))
                                }
                                // null = 途中被中止：这张不算结果，也不回写列表
                                val stat = processOne(context, item, p, out, writeDir, usedNames, mutex, rules, inPlace)
                                    ?: return@withPermit
                                // 单张结果汇总到共享计数，并把最终状态写回列表
                                mutex.withLock {
                                    if (abortRequested) return@withLock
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
                                // 兜底：单张意外异常不拖垮整批；已中止就不必再写状态
                                if (abortRequested) return@withPermit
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
            firstOutput = firstOutput,
            elapsedMs = System.currentTimeMillis() - t0,
            srcBytes = srcBytes,
            outBytes = outBytes
        )
    }

    /**
     * 处理单张。写文件、生成文件名都在 [mutex] 里做，
     * 避免两路同时算出同名、或同时写同一目标。
     *
     * 编码本身（nativeCompressBytes / SystemCodec）在锁外并行跑。
     *
     * 返回 `null` 表示**途中被中止**：这张不产出结果，也不回写列表。
     * 阻塞式解码/编码无法被协程取消打断，所以只能在阶段边界收手——
     * 读文件后、解码前、编码后写盘前各设一个检查点，尽量少做无用功。
     */
    private suspend fun processOne(
        context: Context,
        item: Item,
        p: Params,
        out: OutOptions,
        writeDir: File,
        usedNames: MutableSet<String>,
        mutex: Mutex,
        rules: List<Rule> = emptyList(),
        inPlace: Boolean = false
    ): Item? {
        // 上一张的「跳过」请求不能漏到这一张。并行时 UI 已隐藏「跳过本张」，
        // SKIP 保持 false，这里清一遍只是维持串行路径的既有语义，无害。
        ImageBridge.clearSkip()

        val srcFile = item.path?.let(::File)
        val srcMtime = srcFile?.lastModified() ?: 0L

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

        // 读大文件本身就要几百毫秒，读完发现已中止就别再往下解码了
        if (abortRequested) return null

        val isHeif = HeifReader.matches(src)

        // 智能规则：命中第一条就把整张图的参数换掉；没命中用全局参数。
        // 放在「小图保护」之前，规则把格式改成 WebP 时这一档同样生效。
        // 命中的规则名写进日志，便于事后核对"这张为什么是这个结果"。
        val (pEff, hitRule) = RuleEngine.apply(p, rules, item)
        if (hitRule != null) {
            AppLog.d("RULE", "${item.name} 命中「${hitRule.name.ifBlank { hitRule.id }}」→ ${hitRule.summary()}")
        }
        // 之后整条链路都用 pEff，避免"规则改了格式、下面还按旧格式判断"的半生效

        // 转 WebP 时的「小图保护」：原 JPG/PNG 本就被高度压缩，再转 WebP
        // 只会二次损失、体积也没优势。开关打开时跳过编码，把原图字节原样
        // 复制到输出目录（保留原扩展名、走同一套命名/去重/覆盖规则）。
        if (pEff.skipSmallWebp && pEff.format == 3 && !isHeif &&
            (item.format == "JPG" || item.format == "PNG") &&
            src.size < SMALL_WEBP_BYTES
        ) {
            val f = try {
                mutex.withLock {
                    // 写盘前最后一道闸：中止了就不落文件
                    if (abortRequested) return null
                    // 原图原样复制：尺寸没变，模板里的 {w}/{h} 用源尺寸
                    val raw = Storage.outputName(
                        item.name, null, out.suffixMode, out.template, item.width, item.height
                    )
                    val target = if (inPlace) {
                        inPlaceTarget(item, raw)
                    } else {
                        val fileName = Storage.uniqueInBatch(raw, usedNames)
                        Storage.target(writeDir, fileName, out.overwrite)
                    }
                    if (!inPlace || target.absolutePath != srcFile?.absolutePath) {
                        writeOne(context, srcFile, target, src, srcMtime, inPlace)
                    }
                    if (!inPlace) usedNames.add(target.name)
                    target
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                return item.copy(state = ItemState.Failed, note = "复制失败：${e.message}")
            }
            runCatching {
                val paths = buildList {
                    add(f.absolutePath)
                    if (inPlace && srcFile != null && !srcFile.exists()) add(srcFile.absolutePath)
                }
                MediaScannerConnection.scanFile(context, paths.toTypedArray(), null, null)
            }
            return item.copy(
                state = ItemState.Skipped,
                outSize = f.length(),
                outPath = f.absolutePath,
                note = "原图小于50KB，已原样复制（跳过转WebP）"
            )
        }

        // HEIC / AVIF 必须先在系统侧解码（核心库没有这两种解码器），
        // 解出的像素再交回核心编码，缩放 / 质量搜索 / ICC 回填仍然复用同一条链路。
        val rp = pEff.resolve(item.width, item.height)

        // 解码 / 编码前再确认一次：这两步是整条链路最耗时的部分
        if (abortRequested) return null

        // 引擎分流：0=图压(Rust 核心) / 1=系统(Android 原生 ImageDecoder+Bitmap.compress)
        val outcome: ImageBridge.Outcome = if (pEff.engine == 1) {
            when (val r = SystemCodec.compress(src, item.width, item.height, pEff, item.format)) {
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
                if (pEff.format == 0 && !isHeif && outcome.bytes.size >= src.size) {
                    return item.copy(
                        state = ItemState.Skipped,
                        outSize = src.size.toLong(),
                        note = "压缩后更大，未写出"
                    )
                }
                val f = try {
                    mutex.withLock {
                        // 写盘前最后一道闸：中止了就不落文件
                        if (abortRequested) return null
                        // 伪装后缀开启时 extOverride 传 null → 保留原扩展名，内容仍是新格式
                        val ext = if (out.keepOriginalExt) null else outcome.ext
                        // 模板里的 {w}/{h} 用「缩放后」的尺寸，不是原图尺寸
                        val outSz = rp.outSize(item.width, item.height)
                        val raw = Storage.outputName(
                            item.name, ext, out.suffixMode, out.template, outSz[0], outSz[1]
                        )
                        val target = if (inPlace) {
                            inPlaceTarget(item, raw)
                        } else {
                            val fileName = Storage.uniqueInBatch(raw, usedNames)
                            Storage.target(writeDir, fileName, out.overwrite)
                        }
                        writeOne(context, srcFile, target, outcome.bytes, srcMtime, inPlace)
                        if (!inPlace) usedNames.add(target.name)
                        target
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Throwable) {
                    return item.copy(state = ItemState.Failed, note = "写入失败：${e.message}")
                }
                // 直接写文件不会让图库自己发现新图，补一次扫描；原地换名时旧路径也要扫掉
                runCatching {
                    val paths = buildList {
                        add(f.absolutePath)
                        if (inPlace && srcFile != null && !srcFile.exists()) add(srcFile.absolutePath)
                    }
                    MediaScannerConnection.scanFile(context, paths.toTypedArray(), null, null)
                }
                item.copy(
                    state = ItemState.Done,
                    outSize = f.length(),
                    outPath = f.absolutePath,
                    note = if (isHeif) {
                        when {
                            outcome.note != null -> outcome.note
                            outcome.ext.equals("jpg", true) && pEff.keepExif ->
                                "EXIF 已随图写回；相册的可逆编辑记录不保留"
                            else -> "HEIC/AVIF 已转成主像素，EXIF 与编辑记录都没有保留"
                        }
                    } else {
                        // 手机相册（小米等）的「覆盖原图可回退」把编辑记录放在私有段/尾部，
                        // 重新编码后不保留：图能正常用，但相册里的「反悔」到此为止。
                        JpegInfo.scan(src)?.takeIf { it.hasExtras }?.let {
                            "原图带相册私有数据，转换后编辑历史不可回退"
                        }
                    }
                )
            }
        }
    }

    /**
     * 原地模式的目标：必须落在源文件所在目录。
     * 目标与源同名（真正原地覆盖）可以；命中别的已存在文件则直接失败，
     * 绝不覆盖用户没选中的文件，也不靠 (1)(2) 多造一份。
     */
    private fun inPlaceTarget(item: Item, fileName: String): File {
        val source = item.path?.let(::File)
            ?: throw IOException("原地处理缺少源路径")
        val dir = source.parentFile ?: throw IOException("源文件没有上级目录")
        val target = File(dir, fileName)
        if (target.absolutePath != source.absolutePath && target.exists()) {
            throw IOException("目标同名文件已存在，未覆盖：${target.name}")
        }
        return target
    }

    private fun writeOne(
        context: Context,
        source: File?,
        target: File,
        bytes: ByteArray,
        mtime: Long,
        inPlace: Boolean
    ) {
        if (inPlace) {
            val src = source ?: throw IOException("原地处理缺少源路径")
            commitInPlace(context, src, target, bytes, mtime)
        } else {
            writeAtomic(target, bytes)
        }
    }

    /**
     * 原地事务：完整写到同目录临时文件 → 校验图片头 → 落日志 → 原子改名 → 删源。
     *
     * 任何一步失败，源文件都还在；只有新文件完整落地后才删源。
     * 若改名成功但删源失败，日志故意保留，下次启动继续删，最终仍只剩一份。
     */
    private fun commitInPlace(
        context: Context,
        source: File,
        target: File,
        bytes: ByteArray,
        mtime: Long
    ) {
        val dir = source.parentFile ?: throw IOException("源文件没有上级目录")
        val free = runCatching { dir.usableSpace }.getOrDefault(0L)
        // 8MB 余量给文件系统元数据与日志，宁可不做也不要写半张
        if (free in 1L until bytes.size.toLong() + 8L * 1024 * 1024) {
            throw IOException("目录剩余空间不足：需要约 ${bytes.size / 1024 / 1024 + 8}MB")
        }
        val tmp = File(dir, ".tuya_replace_${System.nanoTime()}_${Thread.currentThread().id}.tmp")
        var job: File? = null
        try {
            FileOutputStream(tmp).use { out ->
                out.write(bytes)
                out.fd.sync()
            }
            // 编码器出错时宁可保留原图，也不要把坏字节换进去
            if (!isDecodableImage(tmp)) throw IOException("新文件校验失败，已保留原图")
            job = InPlaceJournal.prepare(context, source, target, tmp, bytes.size.toLong(), mtime)
            InPlaceJournal.move(tmp, target)
            if (target.absolutePath != source.absolutePath && source.exists()) {
                if (!source.delete()) {
                    // 成品已落地、源没删掉：日志留着，下次启动重试删源
                    throw IOException("新文件已写入，但原文件删除失败；重启后会继续清理")
                }
            }
            if (mtime > 0) target.setLastModified(mtime)
            InPlaceJournal.clear(job)
        } finally {
            if (tmp.exists()) tmp.delete()
        }
    }

    private fun isDecodableImage(f: File): Boolean {
        val o = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
        runCatching { android.graphics.BitmapFactory.decodeFile(f.absolutePath, o) }
        return o.outWidth > 0 && o.outHeight > 0
    }

    /**
     * 原子写：先写同目录的 `.<name>.tmp`，成功后再 rename 覆盖目标。
     *
     * 直接 `writeBytes` 到目标路径时，进程被杀、中止后进程被回收、或存储写满，
     * 都会在输出目录留下一张**名字合法但内容截断**的图——图库扫描后就是一张
     * 打不开的坏图，而且看起来像「压缩成功了」。
     * 同目录 rename 在 Linux 上是原子的：要么旧文件还在，要么完整新文件。
     */
    private fun writeAtomic(target: File, bytes: ByteArray) {
        val parent = target.parentFile ?: throw IllegalStateException("输出目录不存在")
        val tmp = File(parent, ".${target.name}.tmp")
        try {
            tmp.writeBytes(bytes)
            if (!tmp.renameTo(target)) {
                // 个别文件系统不允许覆盖式 rename，退回「删旧 + rename」，最后再兜一次拷贝
                target.delete()
                if (!tmp.renameTo(target)) {
                    tmp.copyTo(target, overwrite = true)
                }
            }
        } finally {
            if (tmp.exists()) tmp.delete()
        }
    }
}
