package cc.tpys

import android.content.Context
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.UUID

/**
 * Transaction journal for in place replacement.
 *
 * The crash window of an in place batch is not a corrupt result but a new file already written while the old one is not deleted yet:
 * at best a duplicate appears in the folder, at worst the user believes the source is gone. So a journal entry is written before the rewrite
 * and removed after the rename or delete finishes; if the process is killed the next launch finishes the work from the journal:
 *
 * - target fully written: delete the source that still exists so exactly one copy remains;
 * - target not written: delete the temporary file and keep the source untouched;
 * - only a temporary file left with both target and source gone: rename it back to the target to rescue the result.
 *
 * The journal lives in the app private folder so the gallery stays clean, and it stores absolute paths without following symlinks.
 */
object InPlaceJournal {

    private const val DIR_NAME = "inplace_journal"

    data class Report(val completed: Int, val rolledBack: Int, val unresolved: Int)

    @Volatile
    var lastRecover: Report? = null
        private set

    private fun dir(context: Context) = File(context.filesDir, DIR_NAME)

    /** Writes the journal entry and fsyncs before touching bytes. The returned File must be cleared when the transaction ends. */
    fun prepare(
        context: Context,
        src: File,
        dst: File,
        tmp: File,
        expectedSize: Long,
        mtime: Long
    ): File {
        val d = dir(context).apply { mkdirs() }
        val j = File(d, "job_${UUID.randomUUID()}.json")
        val json = JSONObject().apply {
            put("src", src.absolutePath)
            put("dst", dst.absolutePath)
            put("tmp", tmp.absolutePath)
            put("size", expectedSize)
            put("mtime", mtime)
        }.toString()
        FileOutputStream(j).use { out ->
            out.write(json.toByteArray(Charsets.UTF_8))
            out.fd.sync()
        }
        return j
    }

    fun clear(job: File?) {
        runCatching { job?.delete() }
    }

    /** Atomic rename; on failure the temporary file is still there and the source is never deleted early. */
    fun move(temp: File, target: File) {
        try {
            Files.move(
                temp.toPath(), target.toPath(),
                StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING
            )
        } catch (_: java.nio.file.AtomicMoveNotSupportedException) {
            Files.move(temp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
    }

    /**
     * Startup cleanup. Only uncleared entries in the private folder are handled, no full scan.
     * The counts feed the log and the UI: completed means the result landed, rolledBack means the source was restored.
     */
    fun recover(context: Context): Report {
        val d = dir(context)
        if (!d.isDirectory) {
            lastRecover = Report(0, 0, 0)
            return lastRecover!!
        }
        var completed = 0
        var rolledBack = 0
        var unresolved = 0

        d.listFiles()?.forEach { job ->
            val o = runCatching { JSONObject(job.readText(Charsets.UTF_8)) }.getOrNull()
            if (o == null) {
                // A broken journal entry never touches user files; only the bad entry is removed so the same warning is not reported on every launch
                job.delete()
                return@forEach
            }
            val src = File(o.optString("src"))
            val dst = File(o.optString("dst"))
            val tmp = File(o.optString("tmp"))
            val size = o.optLong("size", -1L)
            val mtime = o.optLong("mtime", 0L)
            val same = src.absolutePath == dst.absolutePath

            val ok = runCatching {
                when {
                    // The target exists completely, so the result landed. Delete the source when it differs from the target so one copy remains.
                    dst.isFile && (size <= 0 || dst.length() == size) -> {
                        if (!same && src.exists() && !src.delete()) {
                            false
                        } else {
                            tmp.delete()
                            if (mtime > 0) dst.setLastModified(mtime)
                            completed++
                            true
                        }
                    }
                    // The target is missing and the source is still there, so the interruption came before writing. The source is intact, only the temporary file is cleared.
                    src.exists() -> {
                        tmp.delete()
                        rolledBack++
                        true
                    }
                    // The source is gone too and only the temporary result remains, so rename it back to the target to rescue a complete image.
                    tmp.isFile && (size <= 0 || tmp.length() == size) -> {
                        move(tmp, dst)
                        if (mtime > 0) dst.setLastModified(mtime)
                        completed++
                        true
                    }
                    else -> {
                        unresolved++
                        false
                    }
                }
            }.getOrDefault(false)
            if (ok) job.delete()
        }
        if (completed > 0 || rolledBack > 0 || unresolved > 0) {
            AppLog.w(
                "RECOVER",
            "in-place batch recovery: completed $completed · source restored $rolledBack · needs review $unresolved",
            )
        }
        val r = Report(completed, rolledBack, unresolved)
        lastRecover = r
        return r
    }
}
