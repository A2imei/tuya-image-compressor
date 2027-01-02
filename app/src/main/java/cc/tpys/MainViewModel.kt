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

/** Format suggestion: when graphics dominate, propose lossless so photos settings do not smear text. */
data class Suggestion(val graphicCount: Int, val total: Int)

/** Auto sort modes. Names use natural order, so file2 comes before file10. */
enum class SortMode {
    NameAsc,
    NameDesc,
    SizeDesc,
    SizeAsc,
    PixelsDesc,
    PixelsAsc,
    Format;

    fun label(s: Strings): String = when (this) {
        NameAsc -> s.sortNameAsc
        NameDesc -> s.sortNameDesc
        SizeDesc -> s.sortSizeDesc
        SizeAsc -> s.sortSizeAsc
        PixelsDesc -> s.sortPixelsDesc
        PixelsAsc -> s.sortPixelsAsc
        Format -> s.sortFormat
    }
}

class MainViewModel(app: Application) : AndroidViewModel(app) {

    val items = mutableStateListOf<Item>()

    /** Home multi-select state is kept in the ViewModel so switching tabs does not drop it (same as the file browser). */
    var homeSelecting by mutableStateOf(false)
    val homeSelected = mutableStateListOf<String>()
    var homeSelectAnchor by mutableStateOf<String?>(null)

    var running by mutableStateOf(false)
        private set

    /** Processed count (done, skipped, failed), used by the progress bar. */
    var finished by mutableIntStateOf(0)
        private set

    /**
     * Whether the current batch really runs several images at once.
     *
     * In parallel mode "skip this one" and per image progress no longer hold, because
     * both depend on single process wide progress and skip flags that concurrent
     * images would overwrite, so the UI hides or disables them.
     */
    var parallelActive by mutableStateOf(false)
        private set

    /**
     * An abort in progress: stop was requested but the in-flight images are still
     * finishing.
     *
     * An abort cannot just flip [running] to false, because reads, decodes, encodes
     * and writes are blocking calls that coroutine cancellation cannot interrupt.
     * Until the wind-down completes, "start" must stay locked, otherwise the old
     * batch keeps writing into the same list as the new one.
     */
    var stopping by mutableStateOf(false)
        private set

    var lastResult by mutableStateOf<Result?>(null)
        private set

    var message by mutableStateOf<String?>(null)

    /** Format suggestion for the current list; null means nothing to suggest. */
    var suggestion by mutableStateOf<Suggestion?>(null)
        private set

    private var job: Job? = null
    private var saveJob: Job? = null
    private val sp = app.getSharedPreferences("tuya", Context.MODE_PRIVATE)
    private val prefs = Prefs(app)

    /** Count blocked at import time (animated), reported in one line at the top. */
    private var blockedAnimated = 0

    /** Count kept because of Ultra HDR, reported the same way. */
    private var blockedHdr = 0

    private val ctx get() = getApplication<Application>()

    private val s get() = AppStrings.of(ctx)

    init {
        // Restore the queue so a killed process reopens with the list still there
        viewModelScope.launch {
            val restored = withContext(Dispatchers.IO) { readQueue() }
            if (items.isEmpty() && restored.isNotEmpty()) {
                items.addAll(restored)
                finished = items.count { it.state != ItemState.Pending && it.state != ItemState.Running }
                recomputeSuggestion()
            }
        }
    }

    // ------------------------------------------------------------ intake

    fun add(uris: List<Uri>) {
        if (uris.isEmpty() || running) return
        blockedAnimated = 0
        blockedHdr = 0
        viewModelScope.launch {
            val added = withContext(Dispatchers.IO) {
                uris.mapNotNull { uri ->
                    runCatching {
                        val name = Storage.displayName(ctx, uri)
                        // The system photo picker returns content://media/picker/... with
                        // a temporary grant: takePersistableUriPermission does nothing for
                        // it, and reading after a restart or after the grant expires throws
                        // File not found, which breaks queue restore every time.
                        // Fix: copy the content into app private storage at intake and
                        // store the local path in Item. probe, MediaProbe and Compressor
                        // already support the path branch, so nothing else changes.
                        // The name uses the URI hash so repeated picks stay idempotent and
                        // the dedup key stays stable.
                        val cached = copyToCache(ctx, uri, name)
                        if (cached != null) {
                            probe(Item(path = cached.absolutePath, name = name, srcSize = cached.length()))
                        } else {
                            // Only a failed copy (dead URI, unreadable) falls back to the
                            // temporary URI, with a best effort persistent grant; that path
                            // is reliable within one session only.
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
            // Dedup: the same URI or path never enters the list twice
            val exist = items.map { it.key }.toSet()
            val fresh = added.filter { it.key !in exist }
            items.addAll(fresh)
            AppLog.i(
                "ADD", "gallery intake: picked ${uris.size} · added ${fresh.size} · " +
                    "duplicates ${added.size - fresh.size} · gated animated$blockedAnimated/hdr$blockedHdr"
            )
            if (fresh.isNotEmpty()) message = intakeMessage(fresh.size)
            recomputeSuggestion()
            scheduleSave()
        }
    }

    /**
     * Copies a gallery URI into app private storage and returns the cached file, or
     * null when it cannot be read.
     *
     * The URI string hash prefixes the name so the same image lands on the same file
     * (idempotent, stable dedup key) and different images never collide. The extension
     * comes from the display name for readability only: the real format is read from
     * the pixel header by probe.
     *
     * The cache lives in filesDir rather than cacheDir because the system must not
     * clear it when storage runs low, which keeps queue restore working. The cost is
     * space until uninstall, roughly the size of the sources, acceptable for a tool
     * that takes one batch at a time.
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

    /** Folder import: absolute paths, read directly without a ContentResolver. */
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
                "ADD", "folder intake: picked ${files.size} · added ${fresh.size} · " +
                    "duplicates ${added.size - fresh.size} · gated animated$blockedAnimated/hdr$blockedHdr"
            )
            if (fresh.isNotEmpty()) message = intakeMessage(fresh.size)
            recomputeSuggestion()
            scheduleSave()
        }
    }

    data class BrowserAddResult(
        val added: Int,
        val duplicates: Int,
        val overCap: Int,
        val runningBlocked: Boolean = false
    )

    /**
     * Adds files picked on the Files tab via the floating "+" button.
     *
     * Paths already in the home list are skipped as duplicates (same rule as other imports).
     * Each click takes at most [BrightnessAdjust.HOME_ADD_CAP] files, which matches how many
     * queue entries [writeQueue] persists. Only items entering here get the parent-folder suffix
     * on name collisions; gallery and folder-dialog imports keep their existing naming.
     */
    suspend fun addFilesFromBrowser(files: List<File>): BrowserAddResult {
        if (running) return BrowserAddResult(0, 0, 0, runningBlocked = true)
        blockedAnimated = 0
        blockedHdr = 0
        val existKeys = items.map { it.key }.toHashSet()
        val distinct = files.distinctBy { it.absolutePath }
        val notInQueue = distinct.filter { it.absolutePath !in existKeys }
        val duplicates = distinct.size - notInQueue.size
        val capped = notInQueue.take(BrightnessAdjust.HOME_ADD_CAP)
        val overCap = notInQueue.size - capped.size
        if (capped.isEmpty()) return BrowserAddResult(0, duplicates, overCap)

        val names = BrightnessAdjust.resolveSourceNames(capped, items.map { it.name })
        val added = withContext(Dispatchers.IO) {
            capped.zip(names).mapNotNull { (f, n) ->
                runCatching {
                    probe(Item(path = f.absolutePath, name = n, srcSize = f.length()))
                }.getOrNull()
            }
        }
        val existNow = items.map { it.key }.toHashSet()
        val fresh = added.filter { it.key !in existNow }
        items.addAll(fresh)
        AppLog.i(
            "ADD", "browser intake: picked ${files.size} · added ${fresh.size} · " +
                "duplicates $duplicates · overCap $overCap"
        )
        recomputeSuggestion()
        scheduleSave()
        return BrowserAddResult(fresh.size, duplicates, overCap)
    }

    fun remove(index: Int) {
        if (index in items.indices && !running) {
            items.removeAt(index)
            recomputeSuggestion()
            scheduleSave()
        }
    }

    /** Multi select removal: drops every checked item at once. */
    fun removeKeys(keys: Set<String>) {
        if (running || keys.isEmpty()) return
        val n = items.count { it.key in keys }
        if (n == 0) return
        items.removeAll { it.key in keys }
        homeSelected.removeAll { it in keys }
        if (homeSelectAnchor in keys) homeSelectAnchor = null
        if (items.isEmpty()) {
            lastResult = null
            finished = 0
            homeSelecting = false
        }
        message = s.removedCount(n)
        recomputeSuggestion()
        scheduleSave()
    }

    fun clear() {
        if (running) return
        val n = items.size
        items.clear()
        homeSelecting = false
        homeSelected.clear()
        homeSelectAnchor = null
        lastResult = null
        finished = 0
        suggestion = null
        // An empty list already says it: report through the empty state, not a toast
        message = if (n > 0) s.clearedCount(n) else null
        scheduleSave()
    }

    /** Clears the suggestion after it was accepted so it stops nagging. */
    fun clearSuggestion() {
        suggestion = null
    }

    // ------------------------------------------------------------ delete sources

    /** Gallery picks were copied into private storage, so those are not the user's originals. */
    private val importCacheRoot: String get() = File(ctx.filesDir, "import_cache").absolutePath

    /** Whether the list holds folder imported sources. Reads paths only, safe during composition. */
    fun hasOriginals(): Boolean = items.any { item ->
        val p = item.path
        p != null && !p.startsWith(importCacheRoot)
    }

    /** Sources that can really be deleted (exist and are not cache copies). */
    fun originalItems(): List<Item> = items.filter { item ->
        val p = item.path
        p != null && !p.startsWith(importCacheRoot) && File(p).exists()
    }

    /** Delete outcome: how many were removed, how much space came back, how many failed. */
    data class DeleteReport(val deleted: Int, val freed: Long, val failed: Int)

    /**
     * Deletes the folder imported sources of the list.
     *
     * Only absolute paths from folder imports are touched: gallery items are copies in
     * import_cache and deleting them would only cost the preview. Deleted items leave
     * the list, since their source is gone and they would only fail when tapped; the
     * compressed output stays in the output folder and is unaffected.
     */
    fun deleteOriginals(onDone: (DeleteReport) -> Unit = {}) {
        // 文件页原地批正在改写磁盘上的文件时删除源文件会直接打断压缩，等它结束再删
        if (running || BatchGate.browserRunning) {
            if (BatchGate.browserRunning && !running) message = s.runningWaitDelete
            return
        }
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
                "DEL", "delete sources: ok ${report.deleted} · failed ${report.failed} · " +
                    "freed ${report.freed}B"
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

    // ------------------------------------------------------------ sorting

    /**
     * Drag reorder: moves the item at [from] to [to], keeping selection and results
     * with the item. Uses removeAt + add rather than swap so items in between shift
     * one by one, which matches the drag feel.
     */
    fun moveItem(from: Int, to: Int) {
        if (running || from !in items.indices || to !in items.indices || from == to) return
        val item = items.removeAt(from)
        items.add(to, item)
        scheduleSave()
    }

    /** Auto sort: whole list, blocked while running so progress indices stay valid. */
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

    // ------------------------------------------------------------ compression

    /**
     * Runs a batch. [onlyFailed] retries just the failed items and keeps finished
     * results; [batchDir] writes into an output folder per batch time.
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
        // 文件页的原地批处理共用 Compressor 的全局状态与保活服务，不能与主页批同时跑
        if (BatchGate.browserRunning) {
            message = s.busyBrowserRunning
            AppLog.i("RUN", "start refused: in-place batch is running in the file browser")
            return
        }
        // The Tuya engine needs the Rust .so; system mode uses platform APIs only
        if (p.engine == 0 && !ImageBridge.isLoaded) {
            message = s.coreNotLoaded(ImageBridge.version())
            AppLog.e("RUN", "start failed: core not loaded ${ImageBridge.version()}")
            return
        }

        // A retry runs a subset, so it must carry real indices or progress lands on
        // the wrong rows
        val targets = if (onlyFailed) {
            items.mapIndexedNotNull { i, it ->
                if (it.state == ItemState.Failed) i to it.copy(state = ItemState.Pending, note = null)
                else null
            }
        } else {
            items.mapIndexed { i, it -> i to it }
        }
        if (targets.isEmpty()) {
            message = if (onlyFailed) s.noFailedImages else null
            return
        }

        running = true
        BatchGate.homeRunning = true
        // Whether this batch runs in parallel: enabled in settings and small images
        // exist that take fewer permits than the total. Read once, so changing the
        // setting mid batch does not alter the running one.
        val allowParallel = prefs.parallel
        parallelActive = Compressor.willRunParallel(ctx, targets.map { it.second }, allowParallel)
        AppLog.i(
            "RUN",
            "batch start: ${targets.size} items · engine=${if (p.engine == 0) "core" else "system"} · " +
                "format=${p.formatLabel(s)} · quality=${p.quality} · size=${p.maxW}x${p.maxH} · " +
                "target=${p.targetKB}KB · parallel=$parallelActive · out=$outDir · batch=$batchDir · onlyFailed=$onlyFailed"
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
                    // A retry is a new batch, so the folder name carries _retry
                    retry = onlyFailed,
                    allowParallel = allowParallel,
                    // Rules are read once at start: editing them mid batch must not split
                    // one batch into two regimes
                    rules = prefs.rules
                ) { index, updated ->
                    if (index in items.indices) items[index] = updated
                    if (updated.state == ItemState.Running) {
                        AppLog.i("BEGIN", "${updated.name} · start")
                    }
                    if (updated.state != ItemState.Pending && updated.state != ItemState.Running) {
                        finished = finished + 1
                        // Every result goes to disk: on a native crash the last "start"
                        // line names the suspect
                        when (updated.state) {
                            ItemState.Done -> AppLog.i(
                                "OK", "${updated.name} · ${updated.width}x${updated.height} · " +
                                    "${updated.srcSize}B->${updated.outSize}B (${updated.ratio}%)"
                            )
                            ItemState.Skipped -> AppLog.i(
                                "SKIP", "${updated.name} · ${updated.note?.key ?: "no-note"}"
                            )
                            ItemState.Failed -> AppLog.w(
                                "FAIL", "${updated.name} · ${updated.note?.key ?: "no-note"}"
                            )
                            else -> Unit
                        }
                    }
                    scheduleSave()
                }
                lastResult = result
                AppLog.i(
                    "RUN", "batch end: done=${result.done} skipped=${result.skipped} failed=${result.failed} · " +
                        "saved=${result.savedBytes}B elapsed=${result.elapsedMs}ms · out=${result.outDir}"
                )
                // The user has likely switched away, so the result must be recoverable
                if (prefs.notifyDone) Notifier.done(ctx, result)
                recomputeSuggestion()
            } catch (t: Throwable) {
                // Coroutine cancellation from "stop" or leaving the screen is not a crash:
                // under R8 the class name is obfuscated, the message reads "se1 was
                // cancelled" and there are no frames, so do not log it as CRASH.
                // Compressor rethrows CancellationException as is, so nothing was written.
                if (t is kotlinx.coroutines.CancellationException) {
                    AppLog.i("CANCEL", "batch coroutine cancelled · finished $finished")
                } else {
                    AppLog.e("CRASH", "batch failure: ${t.javaClass.name}: ${t.message}")
                    t.stackTrace?.take(8)?.forEach { AppLog.e("CRASH", "  at $it") }
                    message = s.batchInterrupted(t.message ?: t.javaClass.simpleName)
                }
                throw t
            } finally {
                val aborted = stopping
                running = false
                BatchGate.homeRunning = false
                parallelActive = false
                stopping = false
                KeepAliveService.stop(ctx)
                // On abort an in-flight image may still be marked running; reset it so no
                // row stays stuck forever
                resetRunningToPending()
                if (aborted) {
                    val r = snapshotResult(cancelled = true)
                    lastResult = r
                    AppLog.i("CANCEL", "batch aborted · wind down done: done ${r.done} skipped ${r.skipped} failed ${r.failed}")
                } else if (lastResult == null) {
                    // An unexpected interruption still gets a result card instead of a
                    // half empty list
                    lastResult = snapshotResult(cancelled = false)
                }
                scheduleSave()
            }
        }
    }

    /**
     * Skips the image being processed: the core exits at a stage boundary and moves
     * on. Meaningless in parallel mode, where it would hit other images too.
     */
    fun skipCurrent() {
        if (running && !parallelActive) ImageBridge.requestSkip()
    }

    /**
     * Abort: raise the cooperative abort flag first, then cancel the coroutine.
     *
     * Cancelling alone stops nothing, because reads, decodes, encodes and writes are
     * blocking calls that only break at suspension points. The abort flag makes
     * Compressor wind down at the next checkpoint without writing files or state,
     * while cancellation breaks the work still queued.
     *
     * `stopping` keeps running true (the UI shows "stopping") until the job really
     * ends: otherwise the user could start again while old native threads still write
     * into the same list.
     */
    fun cancel() {
        if (!running || stopping) return
        AppLog.i("CANCEL", "user aborted · finished $finished · waiting for in-flight work")
        stopping = true
        Compressor.requestAbort()
        job?.cancel()
    }

    /** Wind down: rows left in running state go back to pending. */
    private fun resetRunningToPending() {
        items.indices.forEach { i ->
            if (items[i].state == ItemState.Running) {
                items[i] = items[i].copy(state = ItemState.Pending)
            }
        }
    }

    /** Builds a result card from the list state, shared by abort and interruption. */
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

    // ------------------------------------------------------------ metadata

    /** Intake message, reporting gated counts so a shorter list is explained. */
    private fun intakeMessage(added: Int): String {
        val skipped = buildList {
            if (blockedAnimated > 0) add(s.countAnimated(blockedAnimated))
            if (blockedHdr > 0) add(s.countHdr(blockedHdr))
        }
        return s.intakeAdded(added, skipped.takeIf { it.isNotEmpty() }?.joinToString(s.listSeparator))
    }

    /** Reads width, height and format from the header only; failures stay empty. */
    private fun probe(item: Item): Item {
        // Check the container first: an animated image would keep only its first frame.
        // Deciding at intake shows immediately which image was skipped and why.
        // Static HEIC and AVIF pass now, since system decode plus core encode handle them.
        val info = if (item.path != null) {
            MediaProbe.inspect(item.path)
        } else {
            MediaProbe.inspect(ctx, item.uri!!)
        }
        when (info.kind) {
            // With "skip animated" off it is treated as a normal image: it compresses,
            // but only the first frame survives
            MediaProbe.Kind.Animated -> if (prefs.skipAnimated) {
                blockedAnimated++
                return item.copy(
                    state = ItemState.Skipped,
                    note = Note.of(NoteKey.GatedAnimated),
                    gated = true
                )
            }
            MediaProbe.Kind.Normal -> Unit
        }

        // The Ultra HDR gain map lives in APP2 and re-encoding keeps the base image
        // only, so the HDR layer is always lost: on an HDR screen highlights collapse
        // into flat light with no visible reason. Skipped by default, and the guard can
        // be turned off in settings.
        if (info.ultraHdr && prefs.skipHdr) {
            blockedHdr++
            return item.copy(
                state = ItemState.Skipped,
                note = Note.of(NoteKey.GatedHdr),
                gated = true
            )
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
     * Screenshot and graphic detection: PNG under one byte per pixel.
     * A photo stored as PNG runs 2 to 3 B/px, while screenshots, icons and UI mockups
     * stay between 0.1 and 0.8. Three or more are needed before suggesting, so one
     * screenshot does not trigger it.
     */
    private fun recomputeSuggestion() {
        val graphic = items.count { it.format == "PNG" && it.bytesPerPixel in 0.02..1.0 && it.width > 0 }
        suggestion = if (graphic >= 3) Suggestion(graphic, items.size) else null
    }

    // ------------------------------------------------------------ persistence

    private fun scheduleSave() {
        saveJob?.cancel()
        saveJob = viewModelScope.launch {
            delay(600)
            // Compose 状态快照必须在主线程取，后台线程只负责序列化和落盘，
            // 避免压缩回调写入列表时和这里的遍历撞出并发修改
            val snapshot = items.toList()
            withContext(Dispatchers.IO) { writeQueue(snapshot) }
        }
    }

    private fun writeQueue(source: List<Item>) {
        val arr = JSONArray()
        source.take(2000).forEach { i ->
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
                i.note?.let { n ->
                    put("nk", n.key.name)
                    val args = JSONArray()
                    n.args.forEach { args.put(it) }
                    put("na", args)
                }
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
                // Drop entries whose source was deleted or moved instead of restoring a
                // list of guaranteed failures
                if (p != null && !File(p).exists()) return@mapNotNull null
                val state = runCatching {
                    ItemState.valueOf(o.optString("st", "Pending"))
                }.getOrDefault(ItemState.Pending)
                Item(
                    uri = u?.let { Uri.parse(it) },
                    path = p,
                    name = o.optString("n", "image"),
                    srcSize = o.optLong("s", 0),
                    // An image killed mid run returns to pending after a restore
                    state = if (state == ItemState.Running) ItemState.Pending else state,
                    outSize = o.optLong("os", 0),
                    note = readNote(o),
                    width = o.optInt("w", 0),
                    height = o.optInt("h", 0),
                    format = o.optString("f", ""),
                    outPath = o.optString("op").ifBlank { null },
                    gated = o.optBoolean("g", false)
                )
            }
        }.getOrDefault(emptyList())
    }

    /** Restores a note from its key and arguments, or null when it is missing or unknown. */
    private fun readNote(o: JSONObject): Note? {
        val key = o.optString("nk").ifBlank { return null }
        val parsed = runCatching { NoteKey.valueOf(key) }.getOrNull() ?: return null
        val arr = o.optJSONArray("na")
        val args: List<Any> =
            if (arr == null) emptyList() else (0 until arr.length()).mapNotNull { arr.opt(it) }
        return Note(parsed, args)
    }

    private companion object {
        const val KEY_QUEUE = "queue_json"
    }
}

/**
 * Keys added by a right swipe on home, matching the file browser's swipe multi-select:
 * the inclusive range between [anchor] and [target], or only [target] when there is no usable anchor.
 * Selection is additive: nothing already in the selection is removed.
 */
internal fun rangeSelectKeys(all: List<String>, anchor: String?, target: String): List<String> {
    val bi = all.indexOf(target)
    if (bi < 0) return emptyList()
    val ai = anchor?.let { a -> all.indexOf(a) } ?: -1
    if (ai < 0) return listOf(target)
    val lo = minOf(ai, bi)
    val hi = maxOf(ai, bi)
    return all.subList(lo, hi + 1).distinct()
}
