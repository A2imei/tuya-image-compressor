package cc.tpys

import android.app.Application
import android.graphics.BitmapFactory
import android.os.Environment
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import org.json.JSONObject

/** 文件页排序：文件夹始终在前，卷内按这里的键排。 */
enum class FileSort(val label: String) {
    Name("按名称"),
    Size("按大小"),
    Date("按日期"),
    Type("按类型")
}

private data class SortChoice(val mode: FileSort, val reverse: Boolean)

/** 文件页的一条：目录或文件。非图片文件可以看见，但不能被选中处理。 */
data class FileEntry(
    val file: File,
    val isDir: Boolean,
    val isImage: Boolean
) {
    val path: String get() = file.absolutePath
    val selectable: Boolean get() = isDir || isImage
}

/** 原地批处理结果。失败明细只留前若干条，避免万图失败时把内存吃满。 */
data class InPlaceReport(
    val done: Int,
    val skipped: Int,
    val failed: Int,
    val savedBytes: Long,
    val srcBytes: Long,
    val outBytes: Long,
    val elapsedMs: Long,
    val cancelled: Boolean,
    val failures: List<String>
) {
    val ratioPct: Int
        get() = if (srcBytes > 0) (outBytes * 100 / srcBytes).toInt() else 0
}

/** 全盘目录浏览 + 多选 + 原地压缩。列表不预热全盘，只在进入目录时读当层。 */
class FileBrowserViewModel(app: Application) : AndroidViewModel(app) {

    private val ctx get() = getApplication<Application>()
    private val prefs = Prefs(app)
    private val browseSp = app.getSharedPreferences("tuya_file_browser", 0)

    private val startDir = initialDir()
    private var folderSorts: MutableMap<String, SortChoice> = readFolderSorts()

    var sortMode by mutableStateOf(
        folderSorts[startDir.absolutePath]?.mode ?: readGlobalSort().mode
    )
        private set
    var sortReverse by mutableStateOf(
        folderSorts[startDir.absolutePath]?.reverse ?: readGlobalSort().reverse
    )
        private set

    var currentDir by mutableStateOf(startDir)
        private set
    var entries by mutableStateOf<List<FileEntry>>(emptyList())
        private set
    var listError by mutableStateOf<String?>(null)
        private set
    var loading by mutableStateOf(false)
        private set

    /** 跨目录保留的选中集合；文件夹与单文件都按绝对路径记。 */
    var selected by mutableStateOf<Set<String>>(emptySet())
        private set

    /** 上一次「右滑选中」的项，只对当前目录有效；换目录后重新起锚。 */
    var anchor by mutableStateOf<String?>(null)
        private set

    var scanning by mutableStateOf(false)
        private set
    var running by mutableStateOf(false)
        private set
    var stopping by mutableStateOf(false)
        private set
    var phase by mutableStateOf("")
        private set
    var currentName by mutableStateOf("")
        private set
    var total by mutableIntStateOf(0)
        private set
    var finished by mutableIntStateOf(0)
        private set
    var found by mutableIntStateOf(0)
        private set
    var probed by mutableIntStateOf(0)
        private set
    var parallelEnabled by mutableStateOf(false)
        private set
    var message by mutableStateOf<String?>(null)
    var report by mutableStateOf<InPlaceReport?>(null)
        private set

    private var scanJob: Job? = null
    private var runJob: Job? = null
    private var pulseJob: Job? = null

    private val atomFinished = AtomicInteger(0)
    private val atomDone = AtomicInteger(0)
    private val atomSkipped = AtomicInteger(0)
    private val atomFailed = AtomicInteger(0)
    private val atomSaved = AtomicLong(0)
    private val atomSrc = AtomicLong(0)
    private val atomOut = AtomicLong(0)
    private val atomFound = AtomicInteger(0)
    private val atomProbed = AtomicInteger(0)
    private val failureNotes = mutableListOf<String>()

    private fun initialDir(): File {
        val saved = browseSp.getString("last_dir", null)?.let(::File)
        if (saved != null && saved.isDirectory && saved.canRead()) return saved
        return Environment.getExternalStorageDirectory()
    }

    /** 全局排序：没有目录覆盖时，所有新进入的目录都用它。 */
    private fun readGlobalSort(): SortChoice {
        val mode = runCatching {
            FileSort.valueOf(browseSp.getString("sort", FileSort.Name.name) ?: FileSort.Name.name)
        }.getOrDefault(FileSort.Name)
        return SortChoice(mode, browseSp.getBoolean("sort_reverse", false))
    }

    /** 只对某些目录生效的排序，按绝对路径保存。 */
    private fun readFolderSorts(): MutableMap<String, SortChoice> {
        val out = mutableMapOf<String, SortChoice>()
        val raw = browseSp.getString("folder_sorts", null) ?: return out
        val obj = runCatching { JSONObject(raw) }.getOrNull() ?: return out
        val keys = obj.keys()
        while (keys.hasNext()) {
            val path = keys.next()
            val item = obj.optJSONObject(path) ?: continue
            val mode = runCatching {
                FileSort.valueOf(item.optString("m", FileSort.Name.name))
            }.getOrNull() ?: continue
            out[path] = SortChoice(mode, item.optBoolean("r", false))
        }
        return out
    }

    private fun persistFolderSorts() {
        val obj = JSONObject()
        folderSorts.forEach { (path, choice) ->
            obj.put(path, JSONObject().put("m", choice.mode.name).put("r", choice.reverse))
        }
        browseSp.edit().putString("folder_sorts", obj.toString()).apply()
    }

    private fun sortFor(dir: File): SortChoice =
        folderSorts[dir.absolutePath] ?: readGlobalSort()

    /** 当前目录是否有独立排序；排序弹窗用它决定「仅应用在该文件夹」的初始勾选。 */
    fun hasFolderSort(): Boolean = folderSorts.containsKey(currentDir.absolutePath)

    fun init() {
        if (entries.isEmpty() && listError == null) load(currentDir)
    }

    fun load(dir: File = currentDir) {
        if (loading) return
        val choice = sortFor(dir)
        viewModelScope.launch {
            loading = true
            val result = withContext(Dispatchers.IO) {
                runCatching { FileScan.list(dir, choice.mode, choice.reverse) }
            }
            loading = false
            result.onSuccess {
                sortMode = choice.mode
                sortReverse = choice.reverse
                currentDir = dir
                entries = it
                listError = null
                // 目录变了，区间锚点不能跨目录沿用，否则会从看不见的项开始连选
                anchor = null
                browseSp.edit().putString("last_dir", dir.absolutePath).apply()
            }.onFailure {
                listError = "打不开 ${dir.absolutePath}：${it.message ?: "没有权限"}"
            }
        }
    }

    fun openDir(dir: File) {
        if (!dir.isDirectory) return
        if (dir.absolutePath == currentDir.absolutePath) return
        load(dir)
    }

    fun goUp() {
        val p = currentDir.parentFile ?: return
        if (p.absolutePath == currentDir.absolutePath) return
        load(p)
    }

    fun refresh() = load(currentDir)

    /**
     * @param localOnly true 时只记住当前目录；false 时写入全局并清掉所有目录覆盖，
     *                  保证“应用到全部文件夹”的语义。
     */
    fun setSort(mode: FileSort, reverse: Boolean, localOnly: Boolean) {
        if (localOnly) {
            folderSorts[currentDir.absolutePath] = SortChoice(mode, reverse)
            persistFolderSorts()
        } else {
            browseSp.edit().putString("sort", mode.name).putBoolean("sort_reverse", reverse).apply()
            if (folderSorts.isNotEmpty()) {
                folderSorts.clear()
                persistFolderSorts()
            }
        }
        sortMode = mode
        sortReverse = reverse
        load(currentDir)
    }

    fun sortLabel(): String = "${sortMode.label} ${if (sortReverse) "↓" else "↑"}"

    fun breadcrumbs(): List<File> {
        val root = FileScan.volumeRootOf(currentDir) ?: File("/")
        val out = mutableListOf<File>()
        var f: File? = currentDir
        while (f != null) {
            out.add(f)
            if (f.absolutePath == root.absolutePath) break
            f = f.parentFile
        }
        if (out.lastOrNull()?.absolutePath != root.absolutePath) out.add(root)
        return out.asReversed()
    }

    fun rootLabel(f: File): String {
        val roots = FileScan.volumes(ctx)
        roots.firstOrNull { it.second.absolutePath == f.absolutePath }?.let { return it.first }
        return if (f.absolutePath == "/") "根" else f.name
    }

    fun isSelecting(): Boolean = selected.isNotEmpty()

    fun swipeSelect(entry: FileEntry) {
        if (!entry.selectable) {
            message = "这个文件不是图片，不能加入压缩"
            return
        }
        val path = entry.path
        if (selected.isEmpty()) {
            selected = setOf(path)
            anchor = path
            return
        }
        val a = anchor
        val ai = entries.indexOfFirst { it.path == a }
        val bi = entries.indexOfFirst { it.path == path }
        if (a == null || ai < 0 || bi < 0) {
            // 跨目录或锚点已不在当前列表：这一项成为新的锚
            selected = selected + path
            anchor = path
            return
        }
        val range = if (ai <= bi) entries.subList(ai, bi + 1) else entries.subList(bi, ai + 1)
        selected = selected + range.filter { it.selectable }.map { it.path }
        anchor = path
    }

    fun toggle(entry: FileEntry) {
        if (!entry.selectable) {
            message = "这个文件不是图片，不能加入压缩"
            return
        }
        val p = entry.path
        selected = if (p in selected) {
            selected - p
        } else {
            selected + p
        }
        if (selected.isEmpty()) anchor = null
    }

    fun selectAllCurrent() {
        val add = entries.filter { it.selectable }.map { it.path }.toSet()
        if (add.isEmpty()) {
            message = "当前目录没有可选中的图片或文件夹"
            return
        }
        selected = selected + add
        if (anchor == null) anchor = add.first()
    }

    fun invertCurrent() {
        val all = entries.filter { it.selectable }.map { it.path }.toSet()
        if (all.isEmpty()) return
        selected = (selected - all) + (all - selected)
        if (selected.isEmpty()) anchor = null
    }

    fun clearSelection() {
        selected = emptySet()
        anchor = null
    }

    fun clearReport() {
        report = null
    }

    fun startInPlace() {
        if (scanning || running || stopping) return
        val picked = selected
        if (picked.isEmpty()) return

        report = null
        message = null
        failureNotes.clear()
        atomFinished.set(0); atomDone.set(0); atomSkipped.set(0); atomFailed.set(0)
        atomSaved.set(0); atomSrc.set(0); atomOut.set(0); atomFound.set(0); atomProbed.set(0)
        total = 0; finished = 0; found = 0; probed = 0
        scanning = true
        phase = "正在展开所选文件夹"
        parallelEnabled = prefs.parallel

        scanJob = viewModelScope.launch {
            val files = withContext(Dispatchers.IO) {
                FileScan.expand(picked) { n -> atomFound.set(n) }
            }
            if (!isActive) return@launch
            if (files.isEmpty()) {
                scanning = false
                phase = ""
                pulseJob?.cancel()
                message = "所选项目里没有可处理的图片"
                return@launch
            }

            phase = "正在读取图片信息"
            val items = withContext(Dispatchers.IO) {
                FileScan.probeAll(files, prefs) { n -> atomProbed.set(n) }
            }
            if (!isActive) return@launch
            if (items.isEmpty()) {
                scanning = false
                phase = ""
                pulseJob?.cancel()
                message = "图片都已失效或无法读取"
                return@launch
            }

            total = items.size
            scanning = false
            running = true
            phase = "正在原地处理"
            startPulse()

            val p = prefs.params().copy(
                engine = prefs.engine,
                keepExif = prefs.keepExif,
                optPng = prefs.optPng,
                webpMode = prefs.webpMode,
                webpMethod = prefs.webpMethod,
                sharpYuv = prefs.sharpYuv,
                keepIcc = prefs.keepIcc
            )
            val out = OutOptions(
                suffixMode = prefs.suffixMode,
                template = prefs.outNameTemplate,
                overwrite = true,
                keepOriginalExt = prefs.keepOriginalExt
            )
            if (prefs.keepAlive) KeepAliveService.start(ctx, items.size)
            AppLog.i("FILEBATCH", "原地批次：${items.size} 张 · 引擎=${p.engine} · ${p.formatLabel}")

            runJob = viewModelScope.launch {
                val result = runCatching {
                    Compressor.run(
                        context = ctx,
                        targets = items.mapIndexed { i, item -> i to item },
                        // 原地模式不写这个目录，只作为兼容参数
                        outDir = items.first().path?.let { File(it).parentFile } ?: currentDir,
                        p = p,
                        out = out,
                        batchDir = false,
                        allowParallel = prefs.parallel,
                        rules = prefs.rules,
                        inPlace = true
                    ) { _, item ->
                        if (item.state == ItemState.Running) {
                            currentName = item.name
                        }
                        if (item.state == ItemState.Done ||
                            item.state == ItemState.Skipped ||
                            item.state == ItemState.Failed
                        ) {
                            atomFinished.incrementAndGet()
                            when (item.state) {
                                ItemState.Done -> {
                                    atomDone.incrementAndGet()
                                    atomSrc.addAndGet(item.srcSize)
                                    atomOut.addAndGet(item.outSize)
                                    atomSaved.addAndGet((item.srcSize - item.outSize).coerceAtLeast(0))
                                }
                                ItemState.Skipped -> atomSkipped.incrementAndGet()
                                ItemState.Failed -> {
                                    atomFailed.incrementAndGet()
                                    synchronized(failureNotes) {
                                        if (failureNotes.size < 30) {
                                            failureNotes.add("${item.name}：${item.note ?: "处理失败"}")
                                        }
                                    }
                                }
                                else -> Unit
                            }
                        }
                    }
                }
                result.onSuccess { r ->
                    report = InPlaceReport(
                        done = r.done,
                        skipped = r.skipped,
                        failed = r.failed,
                        savedBytes = r.savedBytes,
                        srcBytes = r.srcBytes,
                        outBytes = r.outBytes,
                        elapsedMs = r.elapsedMs,
                        cancelled = r.cancelled,
                        failures = synchronized(failureNotes) { failureNotes.toList() }
                    )
                    if (prefs.notifyDone) Notifier.done(ctx, r)
                    AppLog.i(
                        "FILEBATCH",
                        "原地批次结束：完成=${r.done} 跳过=${r.skipped} 失败=${r.failed} " +
                            "省=${r.savedBytes}B 耗时=${r.elapsedMs}ms"
                    )
                }.onFailure {
                    if (it is kotlinx.coroutines.CancellationException) {
                        AppLog.i("FILEBATCH", "批次已取消")
                    } else {
                        AppLog.e("FILEBATCH", "批次异常：${it.message}")
                        message = "批次异常：${it.message ?: it.javaClass.simpleName}"
                    }
                }
                KeepAliveService.stop(ctx)
                running = false
                stopping = false
                phase = ""
                currentName = ""
                pulseJob?.cancel()
                // 进度收尾到最终值，避免最后一次 tick 没跑到
                publishProgress()
                // 原地替换可能改名/删源，刷新当前目录并清掉选择，避免点到已不存在的行
                clearSelection()
                load(currentDir)
            }
        }
        startPulse()
    }

    private fun startPulse() {
        if (pulseJob?.isActive == true) return
        pulseJob = viewModelScope.launch {
            while (isActive) {
                publishProgress()
                delay(120)
            }
        }
    }

    private fun publishProgress() {
        found = atomFound.get()
        probed = atomProbed.get()
        finished = atomFinished.get()
    }

    fun stop() {
        if (!running && !scanning) return
        stopping = true
        Compressor.requestAbort()
        scanJob?.cancel()
        runJob?.cancel()
        if (scanning && !running) {
            scanning = false
            stopping = false
            phase = ""
            pulseJob?.cancel()
            message = "已取消扫描"
        }
    }

    fun skipCurrent() {
        if (running && !stopping && !parallelEnabled) ImageBridge.requestSkip()
    }

    override fun onCleared() {
        Compressor.requestAbort()
        KeepAliveService.stop(ctx)
        super.onCleared()
    }
}

/** 目录与图片探测的纯 IO 部分，放到 ViewModel 外便于单独核对。 */
object FileScan {

    val IMAGE_EXT = setOf(
        "jpg", "jpeg", "png", "webp", "bmp", "gif", "jfif",
        "heic", "heif", "avif", "hif"
    )

    private val SKIP_DIR = setOf(".thumbnails", ".trashed", ".pending")

    fun isImage(f: File): Boolean {
        if (!f.isFile) return false
        val ext = f.name.substringAfterLast('.', "").lowercase()
        return ext in IMAGE_EXT
    }

    fun list(dir: File, sort: FileSort = FileSort.Name, reverse: Boolean = false): List<FileEntry> {
        val raw = dir.listFiles() ?: throw IOException("目录不可读")
        return raw.asSequence()
            .filterNot { it.name.startsWith(".tuya_replace_") }
            .map { f ->
                val isDir = f.isDirectory
                FileEntry(f, isDir, !isDir && isImage(f))
            }
            .sortedWith { a, b ->
                // 文件夹永远在前；逆向只反转同一组内部的顺序，避免文件跑到文件夹上面
                if (a.isDir != b.isDir) {
                    if (a.isDir) -1 else 1
                } else {
                    val base = when (sort) {
                        FileSort.Name ->
                            naturalCompare(a.file.name.lowercase(), b.file.name.lowercase())
                        FileSort.Size -> a.file.length().compareTo(b.file.length())
                        FileSort.Date -> a.file.lastModified().compareTo(b.file.lastModified())
                        FileSort.Type -> {
                            val ea = a.file.name.substringAfterLast('.', "").lowercase()
                            val eb = b.file.name.substringAfterLast('.', "").lowercase()
                            when {
                                ea.isEmpty() && eb.isNotEmpty() -> -1
                                ea.isNotEmpty() && eb.isEmpty() -> 1
                                else -> ea.compareTo(eb)
                            }
                        }
                    }.let { if (reverse) -it else it }
                    if (base != 0) base else naturalCompare(
                        a.file.name.lowercase(), b.file.name.lowercase()
                    )
                }
            }
            .toList()
    }

    fun volumes(context: Application): List<Pair<String, File>> {
        val primary = Environment.getExternalStorageDirectory()
        val out = mutableListOf<Pair<String, File>>()
        out.add("内部存储" to primary)
        runCatching {
            context.getExternalFilesDirs(null).filterNotNull().forEach { appDir ->
                val root = volumeRootOf(appDir) ?: return@forEach
                if (out.none { it.second.absolutePath == root.absolutePath }) {
                    out.add("存储卡 ${root.name}" to root)
                }
            }
        }
        return out
    }

    /** 从 app 专属目录向上找到 /storage/<volume> 这一级；找不到返回 null。 */
    fun volumeRootOf(f: File): File? {
        var cur: File? = f
        while (cur != null) {
            val parent = cur.parentFile ?: return null
            if (parent.absolutePath == "/storage") return cur
            // /storage/emulated/0 比 /storage/emulated 才是真正的存储卷根
            if (parent.absolutePath == "/storage/emulated" && cur.name.all { it.isDigit() }) return cur
            cur = parent
            if (cur.absolutePath == "/") return null
        }
        return null
    }

    /**
     * 展开选中的文件/文件夹，只收图片。文件夹递归但不跟随符号链接绕圈；
     * 隐藏缓存目录（.thumbnails/.trashed/.pending）跳过，避免压到相册缩略图。
     */
    fun expand(paths: Set<String>, onFound: (Int) -> Unit): List<File> {
        val out = LinkedHashSet<String>()
        val visited = HashSet<String>()
        var lastReport = 0
        var truncated = false

        fun addFile(f: File) {
            if (!f.isFile || !isImage(f)) return
            if (out.size >= 100_000) {
                truncated = true
                return
            }
            out.add(f.absolutePath)
            if (out.size - lastReport >= 200) {
                lastReport = out.size
                onFound(out.size)
            }
        }

        fun walk(dir: File, depth: Int) {
            if (depth > 32 || truncated) return
            val canon = runCatching { dir.canonicalPath }.getOrDefault(dir.absolutePath)
            if (!visited.add(canon)) return
            val list = runCatching { dir.listFiles() }.getOrNull() ?: return
            for (f in list) {
                if (f.name.startsWith(".tuya_replace_")) continue
                if (f.isDirectory) {
                    if (f.name in SKIP_DIR) continue
                    // canonical 与 absolute 不同说明是符号链接，目录不跟
                    val fc = runCatching { f.canonicalPath }.getOrDefault(f.absolutePath)
                    if (fc != f.absolutePath) continue
                    walk(f, depth + 1)
                } else {
                    addFile(f)
                }
            }
        }

        for (p in paths) {
            if (truncated) break
            val f = File(p)
            if (f.isDirectory) walk(f, 0) else addFile(f)
        }
        onFound(out.size)
        val sorted = out.map(::File).sortedWith { a, b ->
            naturalCompare(a.absolutePath.lowercase(), b.absolutePath.lowercase())
        }
        if (truncated) AppLog.w("FILESCAN", "图片超过 10 万张，已截断")
        return sorted
    }

    /**
     * 只读文件头取尺寸/格式，并沿用主页的动图、Ultra HDR 保护。
     * 万图时并行跑 8 路，避免逐张同步读头把开始按钮按下去后等半天。
     */
    fun probeAll(files: List<File>, prefs: Prefs, onProbe: (Int) -> Unit): List<Item> {
        val chunk = 256
        val results = ArrayList<Item>(files.size)
        var n = 0
        for (part in files.chunked(chunk)) {
            val arr = kotlinx.coroutines.runBlocking {
                kotlinx.coroutines.coroutineScope {
                    val sem = Semaphore(8)
                    part.map { f ->
                        async(Dispatchers.IO) {
                            sem.withPermit { probe(f, prefs) }
                        }
                    }.map { it.await() }
                }
            }
            results.addAll(arr.filterNotNull())
            n += part.size
            onProbe(n)
        }
        return results
    }

    private fun probe(f: File, prefs: Prefs): Item? {
        if (!f.isFile) return null
        val info = MediaProbe.inspect(f.absolutePath)
        val base = Item(
            path = f.absolutePath,
            name = f.name,
            srcSize = f.length(),
            format = formatOf(null, f.name)
        )
        if (info.kind == MediaProbe.Kind.Animated && prefs.skipAnimated) {
            return base.copy(state = ItemState.Skipped, note = "动图，已跳过", gated = true)
        }
        if (info.ultraHdr && prefs.skipHdr) {
            return base.copy(
                state = ItemState.Skipped,
                note = "Ultra HDR，压了会丢 HDR",
                gated = true
            )
        }
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        runCatching { BitmapFactory.decodeFile(f.absolutePath, o) }
        return base.copy(
            width = o.outWidth.coerceAtLeast(0),
            height = o.outHeight.coerceAtLeast(0),
            format = formatOf(o.outMimeType, f.name)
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
}

