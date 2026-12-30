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
 * Turns a low level system decoder error into an actionable note, keeping the raw
 * message for troubleshooting.
 *
 * No "friendly but wrong" guessing: only the known failure modes get a hint, and
 * everything else keeps the original text so a corrupt file is never blamed on
 * the bit depth.
 */
private fun friendlyDecodeError(raw: String?): Note {
    val msg = raw.orEmpty()
    val low = msg.lowercase()
    val key = when {
        "getpixels" in low || "invalid input" in low || "videoframe" in low ||
            "nullptr" in low || "failed to decode" in low -> NoteKey.DecodeUnsupported
        "out of memory" in low || " oom" in low || "bitmap" in low -> NoteKey.DecodeOom
        else -> NoteKey.DecodeFailed
    }
    return if (msg.isBlank()) Note.of(key) else Note.of(key, msg)
}

enum class ItemState { Pending, Running, Done, Skipped, Failed }

data class Item(
    /** Content URI picked from the gallery; null when imported from a folder. */
    val uri: Uri? = null,
    /** Absolute path when imported from a folder. */
    val path: String? = null,
    val name: String,
    val srcSize: Long,
    val state: ItemState = ItemState.Pending,
    val outSize: Long = 0L,
    /** Structured note, rendered in the current language at display time. */
    val note: Note? = null,
    /** Source pixel size read from the header without decoding; 0 when unknown. */
    val width: Int = 0,
    val height: Int = 0,
    /** Source format: JPG / PNG / WEBP / GIF / HEIF and so on. */
    val format: String = "",
    /** Absolute path of the output file, used by the before and after preview. */
    val outPath: String? = null,
    /** Rejected at import time (animated images): never compressed, always skipped. */
    val gated: Boolean = false
) {
    /** Deduplication key: URI for the gallery, path for folders. */
    val key: String
        get() = path ?: uri?.toString().orEmpty()

    val ratio: Int
        get() = if (srcSize > 0 && outSize > 0) (outSize * 100 / srcSize).toInt() else 0

    /** "4000x3000 / JPG"; falls back to the format alone when there is no size. */
    val metaLabel: String
        get() = when {
            width > 0 && height > 0 && format.isNotEmpty() -> "${width}×${height} · $format"
            width > 0 && height > 0 -> "${width}×${height}"
            format.isNotEmpty() -> format
            else -> ""
        }

    /** Bytes per pixel, used to spot screenshots and graphics (PNG is usually below 1). */
    val bytesPerPixel: Double
        get() = if (width > 0 && height > 0) srcSize.toDouble() / (width.toLong() * height) else 0.0

    /** Pixel count in megapixels; decides the concurrency tier. */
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
    /** Path of the first written file, for "open after compressing". */
    val firstOutput: String? = null,
    /** Wall clock time of this batch in milliseconds. */
    val elapsedMs: Long = 0,
    /** Source and output byte totals of this batch. */
    val srcBytes: Long = 0,
    val outBytes: Long = 0
) {
    /** Average ratio; 0 when no comparable pair exists. */
    val ratioPct: Int
        get() = if (srcBytes > 0) (outBytes * 100 / srcBytes).toInt() else 0
}

/** Output rules unrelated to the codec: name suffix mode and overwrite policy. */
data class OutOptions(
    val suffixMode: Int = 0,
    /** Naming template for suffixMode 3; supports {name} {w} {h} {date} {time} {ext}. */
    val template: String = "",
    val overwrite: Boolean = true,
    /** Disguised extension: encode the target format but keep the old extension. */
    val keepOriginalExt: Boolean = false
)

/**
 * Batch compression: bounded parallelism tiered by pixel count.
 *
 * Concurrency is expressed in slots, four by default:
 * - below 5 MP (screenshots, illustrations) takes 1, so four run at once;
 * - 5 to 12 MP (ordinary photos) takes 2, so two run at once;
 * - above 12 MP (large images) takes all, which means one at a time.
 *
 * Tiers run one after another: every small image finishes before the medium tier
 * starts, and the same holds before the large tier. Inside a tier each image takes
 * exactly one slot of a fixed size pool, so permits are never split into halves,
 * which is what deadlocked 68 images of 5.6 MP at 2/68 before 2.4.9.
 * The price is that large images wait for the small batch; in exchange the
 * concurrency and the memory peak are predictable at any moment.
 *
 * Why the tiers look like this: a single encode peaks near 30 MB per megapixel
 * including libwebp working memory, with decoding a small part of it. 5 MP times
 * four lanes is about 660 MB, and `totalPermits` steps down to 3, 2 or 1 according
 * to installed memory to keep the native heap from being reclaimed.
 */
object Compressor {

    /** "Small image" threshold for WebP: a JPG or PNG below it is copied untouched. */
    private const val SMALL_WEBP_BYTES = 50 * 1024

    /** Slot ceiling: small 1 (four lanes), medium 2 (two lanes), large all (serial). */
    private const val MAX_PERMITS = 4

    /**
     * Batch level abort signal.
     *
     * Coroutine cancellation only interrupts suspension points, while file reads,
     * decoding, encoding and writes are blocking calls that run to completion once
     * entered. This flag is checked at three points instead: before starting work,
     * before writing a file and before publishing a result, so "the user hit stop
     * but the list keeps changing and the folder keeps growing" cannot happen.
     *
     * Written only by the main thread (VM.cancel) and read by workers, so
     * `@Volatile` is enough.
     */
    @Volatile
    private var abortRequested = false

    /** Whether an abort was requested; read by the view model and the item callback. */
    val aborting: Boolean get() = abortRequested

    /** Requests an abort: no new work is dispatched, running work stops at the next check. */
    fun requestAbort() {
        abortRequested = true
    }

    /**
     * How many permits this image takes, capped by the device total.
     * An unknown size is treated as serial: slower, but a huge image never
     * explodes the heap just because its dimensions were unreadable.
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
     * Total permits available on this device, tiered by installed memory as a
     * safety net for parallelism: only flagships run all four lanes.
     *
     * With `allowParallel=false` (parallel acceleration turned off) this returns 1,
     * so every image takes the whole pool and the batch degenerates to serial.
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
     * Whether this batch will really run two or more images at once.
     *
     * The UI uses it to gate interaction: with parallelism, "skip this one" and the
     * per-image progress no longer hold, because both read a single process wide
     * PROGRESS and SKIP pair that concurrent images would overwrite.
     *
     * The decision is simulated per tier: only looking for small images would call
     * "one small plus several large" parallel, while that batch really runs one at a
     * time in the small tier and then serially in the large tier, so gating skip and
     * progress would be a pure loss.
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
     * Batch subfolder, precise to the second, with a `_retry` suffix for retries.
     *
     * A retry is a new batch rather than a continuation, so it must be
     * distinguishable, otherwise two attempts in the same second would share a
     * folder and mix their files. A double tap in the same second appends -2, -3.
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
        /** Items come with their real index: a retry runs a subset, never a bare order. */
        targets: List<Pair<Int, Item>>,
        outDir: File,
        p: Params,
        out: OutOptions,
        batchDir: Boolean,
        /** Retry batch: the folder name gets `_retry` so it never mixes with the original. */
        retry: Boolean = false,
        /** Parallel acceleration switch; when off the total is 1 and the batch is serial. */
        allowParallel: Boolean = true,
        /** Smart rules: first match wins per image; an empty list means off. */
        rules: List<Rule> = emptyList(),
        /**
         * In-place replacement: each image is written next to itself and the source
         * is deleted on success. `outDir` and `batchDir` are unused in this mode and
         * only kept for signature compatibility.
         */
        inPlace: Boolean = false,
        onItem: (index: Int, Item) -> Unit
    ): Result = withContext(Dispatchers.IO) {
        // Reset the abort flag for the new batch so the previous request cannot leak in
        abortRequested = false

        // With a batch subfolder the whole batch writes to one folder, created once.
        // In-place mode writes next to each source and creates nothing.
        val writeDir = if (!inPlace && batchDir) batchDirOf(outDir, retry) else outDir
        if (!inPlace && !writeDir.exists()) writeDir.mkdirs()

        // Everything shared by the lanes lives under this lock: counters, the name
        // set, the first output and the onItem callback, which touches Compose
        // state and therefore must be written serially.
        val mutex = Mutex()
        var done = 0
        var skipped = 0
        var failed = 0
        var saved = 0L
        var firstOutput: String? = null
        var srcBytes = 0L
        var outBytes = 0L
        // Two sources with the same name in one batch must not silently overwrite
        val usedNames = mutableSetOf<String>()
        val t0 = System.currentTimeMillis()

        val total = totalPermits(context, allowParallel)

        // Group by permits taken; inside a tier every image takes one slot of a
        // pool sized total / permits. The old code had one Semaphore per image
        // acquiring permits in a loop, which handed permits to the queue head one
        // at a time: 68 images of 5.6 MP needing two each would hold one permit
        // apiece, run two, then stall forever (measured at 2/68). One slot per
        // image cannot be split, which removes the deadlock at the root.
        // Tiers ascend by permits (small, medium, large) so the many fast images go
        // first.
        coroutineScope {
            for ((permits, group) in targets.groupBy { permitsFor(it.second, total) }.toSortedMap()) {
                if (abortRequested) break
                val lanes = (total / permits).coerceAtLeast(1)
                val sem = Semaphore(lanes)
                group.map { (index, item) ->
                    async {
                        // Images rejected at import time (animated, Ultra HDR) keep their
                        // state and are never fed to the core, but they still get one
                        // onItem call: the progress denominator is items.size, so
                        // skipping it would leave the batch short and desync the header
                        // and the result card.
                        if (item.gated) {
                            mutex.withLock {
                                skipped++
                                onItem(index, item)
                            }
                            return@async
                        }
                        // Abort requested: do not start new work
                        if (abortRequested) return@async

                        sem.withPermit {
                            try {
                                // Re-check right before starting, after getting a slot
                                if (abortRequested || !coroutineContext.isActive) return@withPermit
                                // Mark the row as running immediately so the UI reacts
                                mutex.withLock {
                                    if (abortRequested) return@withLock
                                    onItem(index, item.copy(state = ItemState.Running, note = null))
                                }
                                // null means aborted in flight: no result, no state write
                                val stat = processOne(context, item, p, out, writeDir, usedNames, mutex, rules, inPlace)
                                    ?: return@withPermit
                                // Fold the single result into the shared counters and publish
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
                                // Fallback: one unexpected failure never sinks the batch
                                if (abortRequested) return@withPermit
                                mutex.withLock {
                                    failed++
                                    onItem(
                                        index,
                                        item.copy(
                                            state = ItemState.Failed,
                                            note = e.toNote(NoteKey.ProcessError)
                                        )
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
     * Processes one image. File writing and name selection happen under [mutex] so
     * two lanes cannot pick the same name or write the same target.
     *
     * The encoding itself (nativeCompressBytes / SystemCodec) runs outside the lock,
     * in parallel.
     *
     * A `null` return means the batch was aborted in flight: this image produces no
     * result and no state write. Blocking decode and encode cannot be cancelled, so
     * the checkpoints sit at stage boundaries: after the read, before decoding and
     * before writing, which keeps wasted work small.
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
        // A skip request from the previous image must not leak into this one. With
        // parallelism the UI hides the skip button and SKIP stays false, so clearing
        // here only preserves the serial semantics and is harmless.
        ImageBridge.clearSkip()

        val srcFile = item.path?.let(::File)
        val srcMtime = srcFile?.lastModified() ?: 0L

        val src = runCatching {
            val direct = item.path
            if (direct != null) {
                File(direct).readBytes()
            } else {
                context.contentResolver.openInputStream(item.uri!!)?.use { it.readBytes() }
                    ?: throw NoteException(Note.of(NoteKey.ReadFailed))
            }
        }.getOrElse { e ->
            return item.copy(state = ItemState.Failed, note = e.toNote(NoteKey.ReadFailed))
        }

        if (src.isEmpty()) {
            return item.copy(state = ItemState.Failed, note = Note.of(NoteKey.EmptyFile))
        }

        // Reading a large file takes hundreds of milliseconds, so check before decoding
        if (abortRequested) return null

        val isHeif = HeifReader.matches(src)

        // Smart rules: the first match replaces the parameters for this image. This
        // runs before the small image guard so a rule switching to WebP still gets it.
        // The matched rule goes to the log so "why did this one end up like that" is
        // answerable later.
        val (pEff, hitRule) = RuleEngine.apply(p, rules, item)
        if (hitRule != null) {
            val label = hitRule.name.ifBlank { hitRule.id }
            AppLog.d("RULE", "${item.name} matched \"$label\" -> ${hitRule.summary(AppStrings.of(context))}")
        }
        // The rest of the chain uses pEff, so a rule changing the format is not
        // half applied by later checks reading the old value

        // Small image guard for WebP: a JPG or PNG is already well compressed, and
        // re-encoding to WebP only loses quality without saving space. When enabled,
        // the original bytes are copied into the output folder instead, keeping the
        // extension and going through the same naming, dedup and overwrite rules.
        if (pEff.skipSmallWebp && pEff.brightness == 0 && pEff.format == 3 && !isHeif &&
            (item.format == "JPG" || item.format == "PNG") &&
            src.size < SMALL_WEBP_BYTES
        ) {
            val f = try {
                mutex.withLock {
                    // Last gate before writing: an abort must not leave a file behind
                    if (abortRequested) return null
                    // Copy keeps the size, so {w} and {h} in the template use the source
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
                return item.copy(
                    state = ItemState.Failed,
                    note = e.toNote(NoteKey.CopyFailed)
                )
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
                note = Note.of(NoteKey.SmallWebpCopied)
            )
        }

        // HEIC and AVIF must be decoded by the system first, because the core has no
        // decoder for them; the pixels then go back to the core so resizing, quality
        // search and ICC handling stay on the same path.
        val rp = pEff.resolve(item.width, item.height)

        // Confirm once more before decode and encode, the two slowest stages
        if (abortRequested) return null

        // Engine switch: 0 = Tuya core (Rust), 1 = system (ImageDecoder + Bitmap)
        val outcome: ImageBridge.Outcome = if (pEff.engine == 1) {
            when (val r = SystemCodec.compress(src, item.width, item.height, pEff, item.format)) {
                is SystemCodec.Outcome.Ok -> ImageBridge.Outcome.Ok(r.bytes, r.ext)
                is SystemCodec.Outcome.Fail -> ImageBridge.Outcome.Fail(r.reason)
            }
        } else if (isHeif) {
            // AVIF bit depth pre-check: the system ImageDecoder only guarantees 8-bit,
            // and 10 or 12 bit files fail on most devices because HeifDecoderImpl
            // cannot fetch an AV1 frame. Reject before decoding with an actionable note.
            val depth = HeifReader.avifBitDepth(src)
            if (depth >= 10) {
                return item.copy(
                    state = ItemState.Failed,
                    note = Note.of(NoteKey.AvifBitDepth, depth)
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
                item.copy(state = ItemState.Skipped, note = Note.of(NoteKey.SkippedByUser))

            is ImageBridge.Outcome.Fail ->
                item.copy(state = ItemState.Failed, note = outcome.note)

            is ImageBridge.Outcome.Ok -> {
                // A larger result (small or already optimized files) is not written,
                // since the source is better. An explicit output format means the
                // conversion is intended, and HEIC/AVIF behave the same way.
                if (pEff.format == 0 && (inPlace || pEff.brightness == 0) && !isHeif && outcome.bytes.size >= src.size) {
                    return item.copy(
                        state = ItemState.Skipped,
                        outSize = src.size.toLong(),
                        note = Note.of(NoteKey.NotWrittenLarger)
                    )
                }
                val f = try {
                    mutex.withLock {
                        // Last gate before writing: an abort must not leave a file behind
                        if (abortRequested) return null
                        // With the disguised extension enabled, null keeps the old one
                        val ext = if (out.keepOriginalExt) null else outcome.ext
                        // {w} and {h} use the resized dimensions, not the source ones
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
                    return item.copy(
                        state = ItemState.Failed,
                        note = e.toNote(NoteKey.WriteFailed)
                    )
                }
                // Writing a file directly does not make the gallery notice it, so scan
                // once; in-place renames also need the old path scanned away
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
                                Note.of(NoteKey.HeifExifWritten)
                            else -> Note.of(NoteKey.HeifNoExif)
                        }
                    } else {
                        // Phone galleries on some vendors keep an "undo overwrite" copy in
                        // a private segment or at the tail, which re-encoding drops: the
                        // image works, but the album can no longer revert it.
                        JpegInfo.scan(src)?.takeIf { it.hasExtras }?.let {
                            Note.of(NoteKey.AlbumPrivateData)
                        }
                    }
                )
            }
        }
    }

    /**
     * Target for in-place mode: it must stay in the source folder.
     * Replacing the source under the same name is fine; hitting any other existing
     * file fails outright, so a file the user did not select is never overwritten
     * and no "(1)" copy is ever created.
     */
    private fun inPlaceTarget(item: Item, fileName: String): File {
        val source = item.path?.let(::File)
            ?: throw NoteException(Note.of(NoteKey.InPlaceNoSource))
        val dir = source.parentFile
            ?: throw NoteException(Note.of(NoteKey.NoParentDir))
        val target = File(dir, fileName)
        if (target.absolutePath != source.absolutePath && target.exists()) {
            throw NoteException(Note.of(NoteKey.TargetExists, target.name))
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
            val src = source ?: throw NoteException(Note.of(NoteKey.InPlaceNoSource))
            commitInPlace(context, src, target, bytes, mtime)
        } else {
            writeAtomic(target, bytes)
        }
    }

    /**
     * In-place transaction: write a temp file next to the target, verify the image
     * header, journal it, rename atomically, then delete the source.
     *
     * Any failure leaves the source in place; the source is only deleted after the
     * new file is complete. If the rename worked but the delete failed, the journal
     * stays behind and the next start retries, so one copy remains in the end.
     */
    private fun commitInPlace(
        context: Context,
        source: File,
        target: File,
        bytes: ByteArray,
        mtime: Long
    ) {
        val dir = source.parentFile ?: throw NoteException(Note.of(NoteKey.NoParentDir))
        val free = runCatching { dir.usableSpace }.getOrDefault(0L)
        // 8 MB headroom for filesystem metadata and the journal: better to skip than
        // to leave half an image behind
        if (free in 1L until bytes.size.toLong() + 8L * 1024 * 1024) {
            throw NoteException(Note.of(NoteKey.LowSpace, bytes.size / 1024 / 1024 + 8))
        }
        val tmp = File(dir, ".tuya_replace_${System.nanoTime()}_${Thread.currentThread().id}.tmp")
        var job: File? = null
        try {
            FileOutputStream(tmp).use { out ->
                out.write(bytes)
                out.fd.sync()
            }
            // When the encoder produced garbage, keep the original instead of swapping it in
            if (!isDecodableImage(tmp)) throw NoteException(Note.of(NoteKey.VerifyFailed))
            job = InPlaceJournal.prepare(context, source, target, tmp, bytes.size.toLong(), mtime)
            InPlaceJournal.move(tmp, target)
            if (target.absolutePath != source.absolutePath && source.exists()) {
                if (!source.delete()) {
                    // The new file is in place but the source survived: the journal stays
                    // so the next start retries the delete
                    throw NoteException(Note.of(NoteKey.DeleteSourceFailed))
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
     * Atomic write: write `.<name>.tmp` next to the target, then rename over it.
     *
     * Writing straight to the target leaves a truncated but legitimately named image
     * in the output folder when the process is killed, the batch is aborted or the
     * storage fills up. The gallery then shows a broken image that still looks like a
     * successful compression. Renaming inside one directory is atomic on Linux:
     * either the old file survives or the new one is complete.
     */
    private fun writeAtomic(target: File, bytes: ByteArray) {
        val parent = target.parentFile
            ?: throw NoteException(Note.of(NoteKey.OutDirMissing))
        val tmp = File(parent, ".${target.name}.tmp")
        try {
            tmp.writeBytes(bytes)
            if (!tmp.renameTo(target)) {
                // Some filesystems refuse an overwriting rename: delete, rename, then copy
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
