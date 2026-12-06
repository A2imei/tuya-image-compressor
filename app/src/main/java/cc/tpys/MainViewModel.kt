package cc.tpys

import android.app.Application
import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** 格式建议：截图/图形类占比够多时提示换成无损，别让照片参数糟蹋文字边缘 */
data class Suggestion(val graphicCount: Int, val total: Int)

/** 自动排序方式。名称用自然序（file2 排在 file10 前），与原文件夹导入一致 */
enum class SortMode(val label: String) {
    NameAsc("名称 A→Z"),
    NameDesc("名称 Z→A"),
    SizeDesc("体积 大→小"),
    SizeAsc("体积 小→大"),
    PixelsDesc("分辨率 高→低"),
    PixelsAsc("分辨率 低→高"),
    Format("按格式分组")
}

class MainViewModel(app: Application) : AndroidViewModel(app) {

    val items = mutableStateListOf<Item>()

    var running by mutableStateOf(false)
        private set

    /** 已处理（完成/跳过/失败）张数，用于进度条 */
    var finished by mutableIntStateOf(0)
        private set

    /**
     * 当前批次是否按多路并发在跑。
     *
     * 并发时「跳过本张」与逐张进度都不成立（二者依赖核心库进程级的单一
     * 进度/跳过标志，多张同时跑会互相踩），UI 据此隐藏/关闭这两项。
     */
    var parallelActive by mutableStateOf(false)
        private set

    /**
     * 正在收尾的中止：已请求停止，但在途的那几张还没跑完。
     *
     * 中止不能只把 [running] 置 false —— 读文件/解码/编码/写文件都是阻塞调用，
     * 协程取消打断不了它们。在收尾完成前必须挡住「再次开始」，
     * 否则旧批次的线程还在跑，两批会同时往同一个列表里写状态。
     */
    var stopping by mutableStateOf(false)
        private set

    var lastResult by mutableStateOf<Result?>(null)
        private set

    var message by mutableStateOf<String?>(null)

    /** 当前列表的格式建议，为空表示不需要提示 */
    var suggestion by mutableStateOf<Suggestion?>(null)
        private set

    private var job: Job? = null
    private var saveJob: Job? = null
    private val sp = app.getSharedPreferences("tuya", Context.MODE_PRIVATE)
    private val prefs = Prefs(app)

    /** 导入时被挡下的张数（动图），用于在顶部给一句明确交代 */
    private var blockedAnimated = 0

    /** 因 Ultra HDR 被保留原图的张数，同样在顶部交代 */
    private var blockedHdr = 0

    private val ctx get() = getApplication<Application>()

    init {
        // 断点恢复：进程被杀后重新打开，列表还在，不用从头选
        viewModelScope.launch {
            val restored = withContext(Dispatchers.IO) { readQueue() }
            if (items.isEmpty() && restored.isNotEmpty()) {
                items.addAll(restored)
                finished = items.count { it.state != ItemState.Pending && it.state != ItemState.Running }
                recomputeSuggestion()
            }
        }
    }

    // ------------------------------------------------------------ 入列

    fun add(uris: List<Uri>) {
        if (uris.isEmpty() || running) return
        blockedAnimated = 0
        blockedHdr = 0
        viewModelScope.launch {
            val added = withContext(Dispatchers.IO) {
                uris.mapNotNull { uri ->
                    runCatching {
                        val name = Storage.displayName(ctx, uri)
                        // 系统照片选择器（Photo Picker）返回的 content://media/picker/... 是
                        // 临时授权 Uri：takePersistableUriPermission 对它无效，进程重启或
                        // 授权过期后再读就报 File not found（断点恢复必现）。
                        // 根治：入列时把内容复制进 App 私有缓存，Item 改存本地 path——
                        // probe / MediaProbe / Compressor 本来就支持 path 分支，无需改它们。
                        // 文件名用 uri 的 hash，保证同一张图重复选择幂等、去重键稳定。
                        val cached = copyToCache(ctx, uri, name)
                        if (cached != null) {
                            probe(Item(path = cached.absolutePath, name = name, srcSize = cached.length()))
                        } else {
                            // 复制失败（Uri 已失效 / 读不到）才退回临时 Uri 路径，
                            // 并尽力争取持久授权；这条路只在同一次会话内可靠。
                            runCatching {
                                ctx.contentResolver.takePersistableUriPermission(
                                    uri, Intent.FLAG_GRANT_READ_URI_PERMISSION
                                )
                            }
                            val size = ctx.contentResolver.openAssetFileDescriptor(uri, "r")
                                ?.use { it.length }?.takeIf { it > 0 } ?: 0L
                            probe(Item(uri = uri, name = name, srcSize = size))
                        }
                    }.getOrNull()
                }
            }
            // 去重：同一 Uri / 同一路径不重复入列
            val exist = items.map { it.key }.toSet()
            val fresh = added.filter { it.key !in exist }
            items.addAll(fresh)
            AppLog.i(
                "ADD", "相册导入：选中 ${uris.size} · 入列 ${fresh.size} · " +
                    "重复 ${added.size - fresh.size} · 挡下 动图$blockedAnimated/HDR$blockedHdr"
            )
            if (fresh.isNotEmpty()) message = intakeMessage(fresh.size)
            recomputeSuggestion()
            scheduleSave()
        }
    }

    /**
     * 把相册 Uri 的内容复制进 App 私有缓存，返回缓存文件；读不到返回 null。
     *
     * 用 uri 字符串 hash 做文件名前缀：同一张图反复选会命中同一个文件（幂等、
     * 去重键稳定），不同图互不覆盖。扩展名从显示名取，只是给人看的——实际
     * 内容格式由 probe 读像素头判断，与扩展名无关。
     *
     * 缓存目录用 filesDir（非 cacheDir）：系统不会在存储紧张时清掉它，
     * 保证断点恢复时源文件还在。代价是卸载前一直占空间，量级与原图相同；
     * 对一款「一次选一批、压完即走」的工具可以接受。
     */
    private fun copyToCache(context: Context, uri: Uri, name: String): File? = runCatching {
        val dir = File(context.filesDir, "import_cache").apply { mkdirs() }
        val ext = name.substringAfterLast('.', "").let { if (it.length in 1..8) ".$it" else "" }
        val target = File(dir, "${uri.toString().hashCode().toUInt().toString(16)}$ext")
        if (!target.exists()) {
            val tmp = File(dir, "${target.name}.tmp")
            context.contentResolver.openInputStream(uri)?.use { input ->
                tmp.outputStream().use { out -> input.copyTo(out, 64 * 1024) }
            } ?: return@runCatching null
            if (!tmp.renameTo(target)) {
                tmp.delete()
                return@runCatching null
            }
        }
        target.takeIf { it.length() > 0 }
    }.getOrNull()

    /** 文件夹导入：拿到的是绝对路径，直接读盘，不经过 ContentResolver */
    fun addFiles(files: List<File>) {
        if (files.isEmpty() || running) return
        blockedAnimated = 0
        blockedHdr = 0
        viewModelScope.launch {
            val added = withContext(Dispatchers.IO) {
                files.mapNotNull { f ->
                    runCatching {
                        probe(Item(path = f.absolutePath, name = f.name, srcSize = f.length()))
                    }.getOrNull()
                }
            }
            val exist = items.map { it.key }.toSet()
            val fresh = added.filter { it.key !in exist }
            items.addAll(fresh)
            AppLog.i(
                "ADD", "文件夹导入：选中 ${files.size} · 入列 ${fresh.size} · " +
                    "重复 ${added.size - fresh.size} · 挡下 动图$blockedAnimated/HDR$blockedHdr"
            )
            if (fresh.isNotEmpty()) message = intakeMessage(fresh.size)
            recomputeSuggestion()
            scheduleSave()
        }
    }

    fun remove(index: Int) {
        if (index in items.indices && !running) {
            items.removeAt(index)
            recomputeSuggestion()
            scheduleSave()
        }
    }

    /** 多选删除：一次移除所有勾选项 */
    fun removeKeys(keys: Set<String>) {
        if (running || keys.isEmpty()) return
        val n = items.count { it.key in keys }
        if (n == 0) return
        items.removeAll { it.key in keys }
        if (items.isEmpty()) {
            lastResult = null
            finished = 0
        }
        message = "已删除 $n 张"
        recomputeSuggestion()
        scheduleSave()
    }

    fun clear() {
        if (running) return
        val n = items.size
        items.clear()
        lastResult = null
        finished = 0
        suggestion = null
        // 清空后列表就是空的，反馈直接落在空态页上，不弹 Toast 遮界面
        message = if (n > 0) "已清空 $n 张" else null
        scheduleSave()
    }

    /** 建议被采纳后清掉，避免一直提示 */
    fun clearSuggestion() {
        suggestion = null
    }

    // ------------------------------------------------------------ 删原文件

    /** 相册选来的图入列时已复制到私有缓存，那不是用户的原图 */
    private val importCacheRoot: String get() = File(ctx.filesDir, "import_cache").absolutePath

    /** 列表里有没有「文件夹导入」的原文件。只看路径不碰磁盘，可在组合期间调用 */
    fun hasOriginals(): Boolean = items.any { item ->
        val p = item.path
        p != null && !p.startsWith(importCacheRoot)
    }

    /** 真正可以删的原文件（存在、且不是缓存副本） */
    fun originalItems(): List<Item> = items.filter { item ->
        val p = item.path
        p != null && !p.startsWith(importCacheRoot) && File(p).exists()
    }

    /** 删除结果：删掉几张、释放多少字节、几张失败 */
    data class DeleteReport(val deleted: Int, val freed: Long, val failed: Int)

    /**
     * 删除列表中来自文件夹的原文件。
     *
     * 只处理「文件夹导入」的绝对路径——相册那批是 import_cache 里的副本，删了
     * 只会让列表失去预览。删成功的项同步移出列表：它们的源文件已经没了，
     * 留着只会是一点就报错的死条目；压缩结果仍在输出目录，不受影响。
     */
    fun deleteOriginals(onDone: (DeleteReport) -> Unit = {}) {
        if (running) return
        val targets = originalItems()
        if (targets.isEmpty()) {
            onDone(DeleteReport(0, 0, 0))
            return
        }
        viewModelScope.launch {
            val done = withContext(Dispatchers.IO) {
                var n = 0
                var freed = 0L
                var failed = 0
                val gone = HashSet<String>(targets.size)
                targets.forEach { item ->
                    val f = item.path?.let(::File) ?: return@forEach
                    val len = f.length()
                    if (runCatching { f.delete() }.getOrDefault(false)) {
                        n++
                        freed += len
                        gone.add(item.key)
                    } else {
                        failed++
                    }
                }
                Pair(DeleteReport(n, freed, failed), gone)
            }
            val report = done.first
            AppLog.i(
                "DEL", "删原文件：成功 ${report.deleted} · 失败 ${report.failed} · " +
                    "释放 ${report.freed}B"
            )
            if (done.second.isNotEmpty()) {
                items.removeAll { it.key in done.second }
                finished = items.count { it.state != ItemState.Pending && it.state != ItemState.Running }
                if (items.isEmpty()) lastResult = null
                recomputeSuggestion()
                scheduleSave()
            }
            onDone(report)
        }
    }

    // ------------------------------------------------------------ 排序

    /**
     * 拖动排序：把 [from] 位置的项移动到 [to]，保持选中/结果随 item 走。
     * 用 removeAt + add 而非 swap，让中间项顺次位移（与拖动手感一致）。
     */
    fun moveItem(from: Int, to: Int) {
        if (running || from !in items.indices || to !in items.indices || from == to) return
        val item = items.removeAt(from)
        items.add(to, item)
        scheduleSave()
    }

    /** 自动排序：整批重排，压缩运行中禁止（否则进度下标会串位） */
    fun reorderBy(mode: SortMode) {
        if (running || items.size < 2) return
        val sorted = when (mode) {
            SortMode.NameAsc -> items.sortedWith { a, b ->
                naturalCompare(a.name.lowercase(), b.name.lowercase())
            }
            SortMode.NameDesc -> items.sortedWith { a, b ->
                naturalCompare(b.name.lowercase(), a.name.lowercase())
            }
            SortMode.SizeDesc -> items.sortedByDescending { it.srcSize }
            SortMode.SizeAsc -> items.sortedBy { it.srcSize }
            SortMode.PixelsDesc -> items.sortedByDescending { it.width.toLong() * it.height }
            SortMode.PixelsAsc -> items.sortedBy { it.width.toLong() * it.height }
            SortMode.Format -> items.sortedWith { a, b ->
                a.format.compareTo(b.format).let { c ->
                    if (c != 0) c else naturalCompare(a.name.lowercase(), b.name.lowercase())
                }
            }
        }
        items.clear()
        items.addAll(sorted)
        scheduleSave()
    }

    // ------------------------------------------------------------ 压缩

    /**
     * [onlyFailed] 只重跑失败项；成功后已完成的结果保持不变。
     * [batchDir] 输出到「输出目录/批次时间」子目录。
     */
    fun start(
        p: Params,
        outDir: File,
        keepAlive: Boolean,
        out: OutOptions = OutOptions(),
        batchDir: Boolean = false,
        onlyFailed: Boolean = false
    ) {
        if (running || stopping) return
        // 图压模式依赖 Rust so；系统模式全走 Android 原生 API，无需核心库
        if (p.engine == 0 && !ImageBridge.isLoaded) {
            message = "核心库未加载：${ImageBridge.version()}"
            AppLog.e("RUN", "启动失败：核心库未加载 ${ImageBridge.version()}")
            return
        }

        // 重试时列表是子集，必须带上真实下标，否则进度会写到别的行上
        val targets = if (onlyFailed) {
            items.mapIndexedNotNull { i, it ->
                if (it.state == ItemState.Failed) i to it.copy(state = ItemState.Pending, note = null)
                else null
            }
        } else {
            items.mapIndexed { i, it -> i to it }
        }
        if (targets.isEmpty()) {
            message = if (onlyFailed) "没有失败的图片" else null
            return
        }

        running = true
        // 本批是否并发：设置里开了并行、且有小图（占许可 < 总数）才会多路跑。
        // 这里只读一次快照——跑到一半去改设置不影响在途批次，避免语义中途变化。
        val allowParallel = prefs.parallel
        parallelActive = Compressor.willRunParallel(ctx, targets.map { it.second }, allowParallel)
        AppLog.i(
            "RUN",
            "批次开始：${targets.size} 张 · 引擎=${if (p.engine == 0) "图压" else "系统"} · " +
                "格式=${p.formatLabel} · 质量=${p.quality} · 尺寸=${p.maxW}x${p.maxH} · " +
                "上限=${p.targetKB}KB · 并行=$parallelActive · 输出=$outDir · 分批=$batchDir · 仅失败=$onlyFailed"
        )
        lastResult = null
        if (onlyFailed) {
            targets.forEach { (i, it) -> items[i] = it }
            finished = items.count { it.state != ItemState.Pending && it.state != ItemState.Running }
        } else {
            finished = 0
        }

        if (keepAlive) KeepAliveService.start(ctx, targets.size)

        job = viewModelScope.launch {
            try {
                val result = Compressor.run(
                    context = ctx,
                    targets = targets,
                    outDir = outDir,
                    p = p,
                    out = out,
                    batchDir = batchDir,
                    // 重试是新起一批，目录名要带 _retry 才能和原批次分开
                    retry = onlyFailed,
                    allowParallel = allowParallel,
                    // 规则在开工时读一次：批次中途改设置不会让同一批前后口径不一致
                    rules = prefs.rules
                ) { index, updated ->
                    if (index in items.indices) items[index] = updated
                    if (updated.state == ItemState.Running) {
                        AppLog.i("BEGIN", "${updated.name} · 开始处理")
                    }
                    if (updated.state != ItemState.Pending && updated.state != ItemState.Running) {
                        finished = finished + 1
                        // 每张的结果都落盘：native 崩溃时最后一条「开始」即嫌疑对象
                        when (updated.state) {
                            ItemState.Done -> AppLog.i(
                                "OK", "${updated.name} · ${updated.width}x${updated.height} · " +
                                    "${updated.srcSize}B→${updated.outSize}B (${updated.ratio}%)"
                            )
                            ItemState.Skipped -> AppLog.i(
                                "SKIP", "${updated.name} · ${updated.note ?: "无说明"}"
                            )
                            ItemState.Failed -> AppLog.w(
                                "FAIL", "${updated.name} · ${updated.note ?: "无说明"}"
                            )
                            else -> Unit
                        }
                    }
                    scheduleSave()
                }
                lastResult = result
                AppLog.i(
                    "RUN", "批次结束：完成=${result.done} 跳过=${result.skipped} 失败=${result.failed} · " +
                        "省=${result.savedBytes}B 耗时=${result.elapsedMs}ms · 输出=${result.outDir}"
                )
                // 用户多半已经切走，结果得能追回来；总开关关掉就不发
                if (prefs.notifyDone) Notifier.done(ctx, result)
                recomputeSuggestion()
            } catch (t: Throwable) {
                // 协程取消（点「中止」/页面退出）不是崩溃：R8 下类名会被混淆成
                // wa0、消息变成「se1 was cancelled」，且没有栈帧——别再记成 CRASH 吓人。
                // Compressor 内部对 CancellationException 是原样上抛的，到这里仍未写字。
                if (t is kotlinx.coroutines.CancellationException) {
                    AppLog.i("CANCEL", "批次协程已取消 · 已完成 $finished 张")
                } else {
                    AppLog.e("CRASH", "批次异常：${t.javaClass.name}: ${t.message}")
                    t.stackTrace?.take(8)?.forEach { AppLog.e("CRASH", "  at $it") }
                    message = "批次异常中断：${t.message ?: t.javaClass.simpleName}"
                }
                throw t
            } finally {
                val aborted = stopping
                running = false
                parallelActive = false
                stopping = false
                KeepAliveService.stop(ctx)
                // 中止时在途任务可能已把自己标成「处理中」，退回待处理，别留一个不会结束的行
                resetRunningToPending()
                if (aborted) {
                    val r = snapshotResult(cancelled = true)
                    lastResult = r
                    AppLog.i("CANCEL", "批次已中止 · 收尾完成：完成 ${r.done} 跳过 ${r.skipped} 失败 ${r.failed}")
                } else if (lastResult == null) {
                    // 非取消的意外中断：也给一张结果卡，别让用户对着半截列表发愣
                    lastResult = snapshotResult(cancelled = false)
                }
                scheduleSave()
            }
        }
    }

    /** 跳过正在处理的这张：核心会在阶段边界退出，接着跑下一张。并发时该操作无意义（会误伤同批其它图），忽略。 */
    fun skipCurrent() {
        if (running && !parallelActive) ImageBridge.requestSkip()
    }

    /**
     * 中止：先发协作式中止信号，再取消协程。
     *
     * 只 `cancel()` 协程是停不下来的——读文件、解码、编码、写文件全是阻塞调用，
     * 取消只能打断挂起点。所以先让 Compressor 置中止标志，在途的那几张会在
     * 下一个检查点收手（不写文件、不回写列表）；协程取消负责打断还在排队的。
     *
     * `stopping` 期间保持 running=true（UI 显示「中止中」），直到 job 真正结束才复位：
     * 否则用户能立刻再点开始，而旧批次的 native 线程还没退，两批会同时写同一个列表。
     */
    fun cancel() {
        if (!running || stopping) return
        AppLog.i("CANCEL", "用户点了中止 · 已完成 $finished 张 · 等待在途任务收手")
        stopping = true
        Compressor.requestAbort()
        job?.cancel()
    }

    /** 收尾：停在「处理中」的行退回待处理 */
    private fun resetRunningToPending() {
        items.indices.forEach { i ->
            if (items[i].state == ItemState.Running) {
                items[i] = items[i].copy(state = ItemState.Pending)
            }
        }
    }

    /** 按列表当前状态拼一张结果卡：中止与意外中断共用，数字以列表为准 */
    private fun snapshotResult(cancelled: Boolean): Result {
        var done = 0
        var skipped = 0
        var failed = 0
        var saved = 0L
        var srcBytes = 0L
        var outBytes = 0L
        var first: String? = null
        items.forEach {
            when (it.state) {
                ItemState.Done -> {
                    done++
                    saved += (it.srcSize - it.outSize).coerceAtLeast(0)
                    srcBytes += it.srcSize
                    outBytes += it.outSize
                    first = first ?: it.outPath
                }
                ItemState.Skipped -> skipped++
                ItemState.Failed -> failed++
                else -> Unit
            }
        }
        return Result(
            done = done,
            skipped = skipped,
            failed = failed,
            savedBytes = saved,
            outDir = "",
            cancelled = cancelled,
            firstOutput = first,
            srcBytes = srcBytes,
            outBytes = outBytes
        )
    }

    // ------------------------------------------------------------ 元数据

    /** 导入提示：把被挡下的张数一并说清楚，别让人对着少了几张的列表发愣 */
    private fun intakeMessage(added: Int): String = buildString {
        append("已加入 ")
        append(added)
        append(" 张")
        val kept = buildList {
            if (blockedAnimated > 0) add("$blockedAnimated 张动图")
            if (blockedHdr > 0) add("$blockedHdr 张 HDR")
        }
        if (kept.isNotEmpty()) append("（跳过 ${kept.joinToString("、")}）")
    }

    /** 只读文件头取宽高与格式，不解码像素；失败就留空，不影响其它功能 */
    private fun probe(item: Item): Item {
        // 先看容器结构：动图重编码只会留下第一帧。
        // 这一步在入列时就判定，用户能立刻看见哪张没处理、为什么。
        // HEIC/AVIF 静态图不再拦截——系统解码 + 核心编码已经能处理。
        val info = if (item.path != null) {
            MediaProbe.inspect(item.path)
        } else {
            MediaProbe.inspect(ctx, item.uri!!)
        }
        when (info.kind) {
            // 关掉「跳过动图」就按普通图处理：能压，但只会留下第一帧
            MediaProbe.Kind.Animated -> if (prefs.skipAnimated) {
                blockedAnimated++
                return item.copy(state = ItemState.Skipped, note = "动图，已跳过", gated = true)
            }
            MediaProbe.Kind.Normal -> Unit
        }

        // Ultra HDR 的增益图在 APP2 里，重编码只保主图，HDR 层必丢——
        // 在 HDR 屏上会从「有高光」塌成一片平光，而且看不出是什么原因。
        // 默认跳过，用户在设置里可以关掉这项保护。
        if (info.ultraHdr && prefs.skipHdr) {
            blockedHdr++
            return item.copy(state = ItemState.Skipped, note = "Ultra HDR，压了会丢 HDR", gated = true)
        }

        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        runCatching {
            if (item.path != null) {
                BitmapFactory.decodeFile(item.path, o)
            } else {
                ctx.contentResolver.openInputStream(item.uri!!)?.use {
                    BitmapFactory.decodeStream(it, null, o)
                }
            }
        }
        return item.copy(
            width = o.outWidth.coerceAtLeast(0),
            height = o.outHeight.coerceAtLeast(0),
            format = formatOf(o.outMimeType, item.name)
        )
    }

    private fun formatOf(mime: String?, name: String): String {
        val sub = if (mime != null && mime.contains('/')) {
            mime.substringAfter('/')
        } else {
            name.substringAfterLast('.', "")
        }.lowercase()
        return when (sub) {
            "jpeg", "jpg", "pjpeg" -> "JPG"
            "png" -> "PNG"
            "webp" -> "WEBP"
            "gif" -> "GIF"
            "bmp", "x-ms-bmp" -> "BMP"
            "heic", "heif" -> "HEIF"
            "avif" -> "AVIF"
            else -> sub.uppercase()
        }
    }

    /**
     * 截图/图形判定：PNG 且每像素不到 1 字节。
     * 照片存 PNG 通常 2~3 B/px，截图、图标、UI 稿一般在 0.1~0.8 之间。
     * 有 3 张以上才提示，免得一张截图就弹建议。
     */
    private fun recomputeSuggestion() {
        val graphic = items.count { it.format == "PNG" && it.bytesPerPixel in 0.02..1.0 && it.width > 0 }
        suggestion = if (graphic >= 3) Suggestion(graphic, items.size) else null
    }

    // ------------------------------------------------------------ 持久化

    private fun scheduleSave() {
        saveJob?.cancel()
        saveJob = viewModelScope.launch {
            delay(600)
            withContext(Dispatchers.IO) { writeQueue() }
        }
    }

    private fun writeQueue() {
        val arr = JSONArray()
        items.take(2000).forEach { i ->
            arr.put(JSONObject().apply {
                i.uri?.let { put("u", it.toString()) }
                i.path?.let { put("p", it) }
                put("n", i.name)
                put("s", i.srcSize)
                put("w", i.width)
                put("h", i.height)
                put("f", i.format)
                put("st", i.state.name)
                put("os", i.outSize)
                i.note?.let { put("no", it) }
                i.outPath?.let { put("op", it) }
                if (i.gated) put("g", true)
            })
        }
        sp.edit().putString(KEY_QUEUE, arr.toString()).apply()
    }

    private fun readQueue(): List<Item> {
        val raw = sp.getString(KEY_QUEUE, null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            (0 until arr.length()).mapNotNull { idx ->
                val o = arr.optJSONObject(idx) ?: return@mapNotNull null
                val u = o.optString("u").ifBlank { null }
                val p = o.optString("p").ifBlank { null }
                if (u == null && p == null) return@mapNotNull null
                // 源文件已被删/移走的直接丢掉，不恢复一堆必然失败的项
                if (p != null && !File(p).exists()) return@mapNotNull null
                val state = runCatching {
                    ItemState.valueOf(o.optString("st", "Pending"))
                }.getOrDefault(ItemState.Pending)
                Item(
                    uri = u?.let { Uri.parse(it) },
                    path = p,
                    name = o.optString("n", "image"),
                    srcSize = o.optLong("s", 0),
                    // 上次跑到一半被杀的那张，恢复后回到待处理
                    state = if (state == ItemState.Running) ItemState.Pending else state,
                    outSize = o.optLong("os", 0),
                    note = o.optString("no").ifBlank { null },
                    width = o.optInt("w", 0),
                    height = o.optInt("h", 0),
                    format = o.optString("f", ""),
                    outPath = o.optString("op").ifBlank { null },
                    gated = o.optBoolean("g", false)
                )
            }
        }.getOrDefault(emptyList())
    }

    private companion object {
        const val KEY_QUEUE = "queue_json"
    }
}
