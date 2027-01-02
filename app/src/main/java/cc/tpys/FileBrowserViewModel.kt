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

/** File browser sort: folders always come first, entries inside a volume use this key. */
enum class FileSort {
    Name,
    Size,
    Date,
    Type;

    fun label(s: Strings): String = when (this) {
        Name -> s.sortByName
        Size -> s.sortBySize
        Date -> s.sortByDate
        Type -> s.sortByType
    }
}

private data class SortChoice(val mode: FileSort, val reverse: Boolean)

/** One entry of the files tab, either a folder or a file. Non image files are visible but cannot be selected for processing. */
data class FileEntry(
    val file: File,
    val isDir: Boolean,
    val isImage: Boolean
) {
    val path: String get() = file.absolutePath
    val selectable: Boolean get() = isDir || isImage

    /** Grouping key for type selection: jpg, jpeg and jfif all count as JPG. */
    val typeKey: String get() = FileScan.typeKey(file)
}

/** In place batch result. Only the first few failures are kept so a huge failing batch cannot exhaust memory. */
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

/** Whole storage browsing with multi select and in place compression. The tree is not preloaded, only the current folder is read. */
class FileBrowserViewModel(app: Application) : AndroidViewModel(app) {

    private val ctx get() = getApplication<Application>()
    private val s get() = AppStrings.of(ctx)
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

    /** Non-listing page task in progress (e.g. adding selected files to the home list via "+"). */
    var pageOpBusy by mutableStateOf(false)
        private set

    /** Single page-operation lock: directory loads and page tasks share it so rapid taps never stack jobs. */
    val pageBusy: Boolean get() = loading || pageOpBusy

    /** Top banner shown after the browser "+" action; auto-dismisses after 4 seconds. */
    var pageBanner by mutableStateOf<String?>(null)
        private set

    /** Selection kept across folders, keyed by absolute path for both folders and single files. */
    var selected by mutableStateOf<Set<String>>(emptySet())
        private set

    /** Item of the last swipe selection, valid for the current folder only and re anchored after a folder change. */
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
    private var bannerJob: Job? = null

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
        // A saved Android container (/storage/emulated and friends) reports canRead but never lists, so it is not restored
        if (saved != null && saved.isDirectory && saved.canRead() &&
            !isSystemContainer(saved) && FileScan.volumeRootOf(saved) != null
        ) {
            return saved
        }
        return Environment.getExternalStorageDirectory()
    }

    /** Global sort, used by every folder entered while no folder override exists. */
    private fun readGlobalSort(): SortChoice {
        val mode = runCatching {
            FileSort.valueOf(browseSp.getString("sort", FileSort.Name.name) ?: FileSort.Name.name)
        }.getOrDefault(FileSort.Name)
        return SortChoice(mode, browseSp.getBoolean("sort_reverse", false))
    }

    /** Sort overrides for specific folders, stored by absolute path. */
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

    /** Whether the current folder has its own sort, used by the sort dialog to set the initial state of only this folder. */
    fun hasFolderSort(): Boolean = folderSorts.containsKey(currentDir.absolutePath)

    fun init() {
        if (entries.isEmpty() && listError == null) load(currentDir)
    }

    /**
     * Starts a folder listing unless another page operation is already running.
     * The busy flag is set synchronously before launching, so same-frame double taps cannot both pass the guard.
     */
    fun load(dir: File = currentDir): Boolean {
        if (pageBusy) return false
        val choice = sortFor(dir)
        loading = true
        viewModelScope.launch {
            try {
                val result = withContext(Dispatchers.IO) {
                    runCatching { FileScan.list(dir, choice.mode, choice.reverse) }
                }
                result.onSuccess {
                    sortMode = choice.mode
                    sortReverse = choice.reverse
                    currentDir = dir
                    entries = it
                    listError = null
                    // The folder changed, so the range anchor must not carry over or the selection would start from an invisible row
                    anchor = null
                    browseSp.edit().putString("last_dir", dir.absolutePath).apply()
                }.onFailure {
                    listError = s.browserOpenFailed(
                        dir.absolutePath,
                        it.message ?: s.permissionDenied
                    )
                }
            } finally {
                loading = false
            }
        }
        return true
    }

    /** Returns true when the request is accepted or already satisfied; false when ignored because the page is busy. */
    fun openDir(dir: File): Boolean {
        if (pageBusy) return false
        if (!dir.isDirectory) return false
        // /storage and /storage/emulated only carry x permission: they list fine as a name but fail as a folder
        if (isSystemContainer(dir)) return false
        val same = dir.absolutePath == currentDir.absolutePath
        // Tapping the current folder while its listing failed is a retry, not a no-op
        if (same && listError == null) return true
        return load(dir)
    }

    /** True when the folder is a container such as / or /storage that Android will never list. */
    private fun isSystemContainer(f: File): Boolean {
        val p = f.absolutePath
        return p == "/" || p == "/storage" || p == "/storage/emulated"
    }

    /** False at a volume root (and at /storage), so the app cannot climb into a folder it has no access to. */
    fun canGoUp(): Boolean {
        if (isSystemContainer(currentDir)) return false
        val p = currentDir.parentFile ?: return false
        if (p.absolutePath == currentDir.absolutePath) return false
        return !isSystemContainer(p)
    }

    fun goUp() {
        if (pageBusy) return
        if (!canGoUp()) {
            // An unreadable listing stays on screen otherwise; the only way back is to reload the same folder
            if (listError != null) load(currentDir)
            return
        }
        val p = currentDir.parentFile ?: return
        load(p)
    }

    fun refresh(): Boolean = load(currentDir)

    /**
     * @param localOnly true remembers the current folder only, false writes the global value and clears every folder override
     *                   so that apply to every folder keeps its meaning.
     */
    fun setSort(mode: FileSort, reverse: Boolean, localOnly: Boolean): Boolean {
        if (pageBusy) return false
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
        return load(currentDir)
    }

    fun sortLabel(): String = "${sortMode.label(s)} ${if (sortReverse) "↓" else "↑"}"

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
        return if (f.absolutePath == "/") s.browserRoot else f.name
    }

    fun isSelecting(): Boolean = selected.isNotEmpty()

    fun swipeSelect(entry: FileEntry) {
        if (!entry.selectable) {
                message = s.notAnImage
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
            // The item is in another folder or the anchor is gone from the list, so this item becomes the new anchor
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
                message = s.notAnImage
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
            message = s.nothingSelectable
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

    /**
     * Image types present in the current folder with their file counts. The three common types come first in a fixed
     * order so the dialog does not shuffle its rows when the folder changes, the rest follow alphabetically.
     */
    fun currentTypes(): List<Pair<String, Int>> {
        val counts = LinkedHashMap<String, Int>()
        entries.forEach { e ->
            if (!e.isDir && e.isImage) counts[e.typeKey] = (counts[e.typeKey] ?: 0) + 1
        }
        val first = listOf("JPG", "PNG", "WEBP")
        return counts.entries
            .sortedWith(compareBy({ first.indexOf(it.key).let { i -> if (i < 0) first.size else i } }, { it.key }))
            .map { it.key to it.value }
    }

    /**
     * Selects the current folder images whose type is in [types]. Image picks inside this folder are replaced so that
     * choosing only JPG after Select all really leaves JPG only; folders and picks made in other folders are kept.
     */
    fun selectByTypes(types: Set<String>): Int {
        if (pageBusy) return 0
        val curImages = entries.filter { it.isImage }.map { it.path }.toSet()
        val matches = entries.filter { it.isImage && it.typeKey in types }
        if (matches.isEmpty()) {
            message = s.nothingSelectable
            return 0
        }
        val picked = matches.map { it.path }.toSet()
        selected = (selected - curImages) + picked
        val a = anchor
        if (a == null || a !in selected) anchor = matches.first().path
        return picked.size
    }

    fun clearSelection() {
        selected = emptySet()
        anchor = null
    }

    fun clearReport() {
        report = null
    }

    fun dismissPageBanner() {
        bannerJob?.cancel()
        pageBanner = null
    }

    private fun showPageBanner(text: String) {
        bannerJob?.cancel()
        pageBanner = text
        bannerJob = viewModelScope.launch {
            delay(4000)
            if (pageBanner == text) pageBanner = null
        }
    }

    /**
     * Expands the current cross-folder selection and adds it to the home list on a single shared busy slot.
     * While it runs (or while a folder is loading) further page operations are ignored; on success the selection
     * is cleared and a 4-second top banner reports added / duplicate / over-cap counts.
     */
    fun addSelectedToHome(homeVm: MainViewModel) {
        if (pageBusy || running || scanning || stopping) return
        val picked = selected
        if (picked.isEmpty()) return
        if (homeVm.running) {
            showPageBanner(s.browserAddRunningBusy)
            return
        }
        pageOpBusy = true
        viewModelScope.launch {
            try {
                val files = withContext(Dispatchers.IO) { FileScan.expand(picked) {} }
                if (files.isEmpty()) {
                    clearSelection()
                    showPageBanner(s.nothingToProcess)
                } else {
                    val res = homeVm.addFilesFromBrowser(files)
                    if (res.runningBlocked) {
                        showPageBanner(s.browserAddRunningBusy)
                    } else {
                        clearSelection()
                        showPageBanner(s.browserAddBanner(res.added, res.duplicates, res.overCap))
                    }
                }
            } catch (ce: kotlinx.coroutines.CancellationException) {
                throw ce
            } catch (t: Throwable) {
                AppLog.e("ADD", "browser add failed: ${t.message}")
                message = s.batchFailed(t.message ?: t.javaClass.simpleName)
            } finally {
                pageOpBusy = false
            }
        }
    }

    fun startInPlace(applyBrightness: Boolean = false, onlyCurrentDir: Boolean = false) {
        if (scanning || running || stopping || pageBusy) return
        // 主页队列批共用 Compressor 的全局状态与保活服务，不能与原地批同时跑
        if (BatchGate.homeRunning) {
            message = s.busyHomeRunning
            AppLog.i("FILEBATCH", "in-place start refused: home batch is running")
            return
        }
        val picked = if (onlyCurrentDir) {
            selected.filter { File(it).parentFile?.absolutePath == currentDir.absolutePath }.toSet()
        } else {
            selected
        }
        if (picked.isEmpty()) return

        report = null
        message = null
        failureNotes.clear()
        atomFinished.set(0); atomDone.set(0); atomSkipped.set(0); atomFailed.set(0)
        atomSaved.set(0); atomSrc.set(0); atomOut.set(0); atomFound.set(0); atomProbed.set(0)
        total = 0; finished = 0; found = 0; probed = 0
        scanning = true
        phase = s.phaseExpand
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
                message = s.nothingToProcess
                return@launch
            }

            phase = s.phaseProbe
            val items = withContext(Dispatchers.IO) {
                FileScan.probeAll(files, prefs) { n -> atomProbed.set(n) }
            }
            if (!isActive) return@launch
            if (items.isEmpty()) {
                scanning = false
                phase = ""
                pulseJob?.cancel()
                message = s.allInvalid
                return@launch
            }

            total = items.size
            scanning = false
            running = true
            BatchGate.browserRunning = true
            phase = s.phaseInPlace
            startPulse()

            val p = prefs.params().copy(
                engine = prefs.engine,
                keepExif = prefs.keepExif,
                optPng = prefs.optPng,
                webpMode = prefs.webpMode,
                webpMethod = prefs.webpMethod,
                sharpYuv = prefs.sharpYuv,
                keepIcc = prefs.keepIcc,
                brightness = if (applyBrightness && prefs.showBrightness) {
                    prefs.brightness.coerceIn(BrightnessAdjust.MIN, BrightnessAdjust.MAX)
                } else 0
            )
            val out = OutOptions(
                suffixMode = prefs.suffixMode,
                template = prefs.outNameTemplate,
                overwrite = true,
                keepOriginalExt = prefs.keepOriginalExt
            )
            if (prefs.keepAlive) KeepAliveService.start(ctx, items.size)
            AppLog.i("FILEBATCH", "in-place batch: ${items.size} items · engine=${p.engine} · ${p.formatLabel(s)}")

            runJob = viewModelScope.launch {
                try {
                    val result = runCatching {
                        Compressor.run(
                            context = ctx,
                            targets = items.mapIndexed { i, item -> i to item },
                            // In place mode this folder is not written and the value only exists for signature compatibility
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
                                                failureNotes.add(s.failureLine(item.name, item.note?.let { n -> s.note(n) } ?: s.processingFailed))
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
                            "in-place batch end: done=${r.done} skipped=${r.skipped} failed=${r.failed} " +
                                "saved=${r.savedBytes}B elapsed=${r.elapsedMs}ms"
                        )
                    }.onFailure {
                        if (it is kotlinx.coroutines.CancellationException) {
                            AppLog.i("FILEBATCH", "batch cancelled")
                        } else {
                            AppLog.e("FILEBATCH", "batch failure: ${it.message}")
                            message = s.batchFailed(it.message ?: it.javaClass.simpleName)
                        }
                    }
                } finally {
                    // 收尾必须无条件执行：Notifier/日志里任何异常都不能把 running 或
                    // BatchGate.browserRunning 留在 true，否则主页会一直拒绝开始压缩
                    KeepAliveService.stop(ctx)
                    running = false
                    BatchGate.browserRunning = false
                    stopping = false
                    phase = ""
                    currentName = ""
                    pulseJob?.cancel()
                    // Settle the progress at its final value so the last tick is not lost
                    publishProgress()
                    // Remove only the processed paths so cross-folder picks intentionally kept for later are not dropped
                    selected = selected - picked
                    if (selected.isEmpty()) anchor = null
                    load(currentDir)
                }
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
            message = s.scanCancelled
        }
    }

    fun skipCurrent() {
        if (running && !stopping && !parallelEnabled) ImageBridge.requestSkip()
    }

    override fun onCleared() {
        Compressor.requestAbort()
        BatchGate.browserRunning = false
        KeepAliveService.stop(ctx)
        super.onCleared()
    }
}

/** Pure IO part of folder and image probing, kept outside the view model so it can be verified on its own. */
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

    /** Groups extensions that mean the same format, so jpg, jpeg and jfif are one selectable type. */
    fun typeKey(f: File): String {
        val ext = f.name.substringAfterLast('.', "").lowercase()
        return when (ext) {
            "jpg", "jpeg", "jfif" -> "JPG"
            "png" -> "PNG"
            "webp" -> "WEBP"
            "gif" -> "GIF"
            "bmp" -> "BMP"
            "heic", "heif", "hif" -> "HEIF"
            "avif" -> "AVIF"
            else -> ext.uppercase()
        }
    }

    fun list(dir: File, sort: FileSort = FileSort.Name, reverse: Boolean = false): List<FileEntry> {
        val raw = dir.listFiles() ?: throw IOException()
        return raw.asSequence()
            .filterNot { it.name.startsWith(".tuya_replace_") }
            .map { f ->
                val isDir = f.isDirectory
                // Non-directory extension check avoids a second stat() syscall per entry (noticeable in 7000-item folders)
                val isImg = !isDir && f.name.substringAfterLast('.', "").lowercase() in IMAGE_EXT
                FileEntry(f, isDir, isImg)
            }
            .sortedWith { a, b ->
                // Folders always come first; reverse only flips the order inside a group so files never jump above folders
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
        val str = AppStrings.of(context)
        val primary = Environment.getExternalStorageDirectory()
        val out = mutableListOf<Pair<String, File>>()
        out.add(str.volumeInternal to primary)
        runCatching {
            context.getExternalFilesDirs(null).filterNotNull().forEach { appDir ->
                val root = volumeRootOf(appDir) ?: return@forEach
                if (out.none { it.second.absolutePath == root.absolutePath }) {
                    out.add(str.volumeSdCard(root.name) to root)
                }
            }
        }
        return out
    }

    /** Walks up from the app specific folder to /storage/<volume> and returns null when that level does not exist. */
    fun volumeRootOf(f: File): File? {
        var cur: File? = f
        while (cur != null) {
            val parent = cur.parentFile ?: return null
            if (parent.absolutePath == "/storage") return cur
            // /storage/emulated/0 is the real volume root, while /storage/emulated is not
            if (parent.absolutePath == "/storage/emulated" && cur.name.all { it.isDigit() }) return cur
            cur = parent
            if (cur.absolutePath == "/") return null
        }
        return null
    }

    /**
     * Expands the selected files and folders and keeps images only. Folders are walked recursively without following symlinks,
     * and hidden cache folders such as .thumbnails, .trashed and .pending are skipped so gallery thumbnails are never touched.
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
                    // A different canonical path means a symbolic link, so the folder is not followed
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
        if (truncated) AppLog.w("FILESCAN", "more than 100k images, truncated")
        return sorted
    }

    /**
     * Reads only the file header for size and format and reuses the animated image and Ultra HDR guards of the home tab.
     * Large batches run eight probes in parallel so the start button does not hang while headers are read one by one.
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
            return base.copy(state = ItemState.Skipped, note = Note.of(NoteKey.GatedAnimated), gated = true)
        }
        if (info.ultraHdr && prefs.skipHdr) {
            return base.copy(
                state = ItemState.Skipped,
                note = Note.of(NoteKey.GatedHdr),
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

