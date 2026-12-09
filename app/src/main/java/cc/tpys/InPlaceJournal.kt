package cc.tpys

import android.content.Context
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.UUID

/**
 * 原地替换的事务日志。
 *
 * 原地批处理的崩溃窗口不是「压坏了」，而是「新文件已经写好、旧文件还没来得及删」：
 * 轻则同一目录多出一份，重则用户以为源图没了。这里在改写前先落一条日志，
 * 改名/删除完成后再删日志；进程被杀后下次启动按日志收尾：
 *
 * - 目标已完整写出 → 删掉仍在的源文件，保证最终只有一份；
 * - 目标没写出来 → 删临时文件，源文件原样保留；
 * - 只有临时文件、目标和源都没了 → 把临时文件改回目标，尽量救回成品。
 *
 * 日志放在应用私有目录，不污染用户相册；记录绝对路径，不跟随符号链接。
 */
object InPlaceJournal {

    private const val DIR_NAME = "inplace_journal"

    data class Report(val completed: Int, val rolledBack: Int, val unresolved: Int)

    @Volatile
    var lastRecover: Report? = null
        private set

    private fun dir(context: Context) = File(context.filesDir, DIR_NAME)

    /** 写盘前落日志并 fsync。返回的 File 在事务结束后必须 clear。 */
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

    /** 原子改名；失败时临时文件仍在，源文件不会被提前删。 */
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
     * 启动时收尾。只处理私有目录里尚未清除的日志，不扫全盘。
     * 返回的数量用于日志与界面提示：completed=确认成品已落地，rolledBack=回退到源图。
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
                // 日志本身损坏时不动任何用户文件，只清掉坏日志，避免每启动都报同一处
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
                    // 目标已经完整存在：成品落地。源与目标不同则删源，最终只留一份。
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
                    // 目标不存在、源还在：写入前就中断了，源完好，仅清理临时文件。
                    src.exists() -> {
                        tmp.delete()
                        rolledBack++
                        true
                    }
                    // 源也没了，只剩临时成品：把它改回目标，尽量救回一张完整图。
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
                "原地批处理收尾：已确认成品 $completed · 回退源图 $rolledBack · 待人工检查 $unresolved"
            )
        }
        val r = Report(completed, rolledBack, unresolved)
        lastRecover = r
        return r
    }
}
