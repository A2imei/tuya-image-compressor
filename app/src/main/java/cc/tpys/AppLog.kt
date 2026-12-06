package cc.tpys

import android.content.Context
import android.os.Build
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 轻量运行日志：把关键事件写到 App 私有目录，供「设置 → 运行日志」查看/导出。
 *
 * 设计要点：
 * - 只写私有文件，不联网、不需要任何存储权限；用户可整份导出交给排查方。
 * - 每条立即 append + flush，进程被杀也不丢（native 崩溃时最后一条就是现场）。
 * - 环形分段：run.log(当前) / run.log.1 / .2 / .3，每段 512KB，总量封顶 2MB。
 *   写满一段整段滚动，不做「读全文再截断」——避免每次溢出都读写半个兆。
 * - 全局 UncaughtExceptionHandler 捕获 Java 层崩溃，写入堆栈后再交回系统默认处理。
 *   （Rust native 崩溃 Java 捕获不到，但每张图开始前都会写一条，最后一条即嫌疑对象。）
 */
object AppLog {
    private const val SEG_BYTES = 512 * 1024
    private const val SEG_COUNT = 4
    private const val BASE_NAME = "run.log"
    private const val MAX_MSG_CHARS = 4000
    private val fmt = SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.US)
    private val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US)

    @Volatile
    private var installed = false
    private val lock = Any()
    private var dir: File? = null
    private var logFile: File? = null

    /** 会话起始时间戳，用于日志文件名 */
    private val sessionStamp = stamp.format(Date())

    private fun seg(i: Int): File? {
        val d = dir ?: return null
        return if (i == 0) File(d, BASE_NAME) else File(d, "$BASE_NAME.$i")
    }

    /** 当前段写满：删最旧、其余各段整体后移，run.log 变为新段。调用方需持有 lock */
    private fun rotateLocked() {
        val d = dir ?: return
        runCatching {
            seg(SEG_COUNT - 1)?.delete()
            for (i in SEG_COUNT - 1 downTo 1) {
                val src = seg(i - 1) ?: continue
                val dst = seg(i) ?: continue
                if (!src.exists()) continue
                dst.delete()
                if (!src.renameTo(dst)) {
                    src.copyTo(dst, overwrite = true)
                    src.delete()
                }
            }
        }
    }

    /** 按 旧 → 新 拼接全部分段 */
    private fun readLocked(): String {
        val sb = StringBuilder()
        for (i in SEG_COUNT - 1 downTo 0) {
            val f = seg(i) ?: continue
            if (!f.exists()) continue
            runCatching { sb.append(f.readText(Charsets.UTF_8)) }
        }
        return sb.toString()
    }

    /** 必须在 Application/Activity 启动时调用一次，多次调用幂等。 */
    fun install(context: Context) {
        if (installed) return
        synchronized(lock) {
            if (installed) return
            try {
                val d = File(context.applicationContext.filesDir, "logs")
                if (!d.exists()) d.mkdirs()
                dir = d
                val f = File(d, BASE_NAME).also { logFile = it }
                // 兼容旧版单文件：超过一段就先滚出去，避免新日志把旧内容整段截掉
                var guard = 0
                while (f.exists() && f.length() > SEG_BYTES && guard < SEG_COUNT) {
                    rotateLocked()
                    guard++
                }
                if (f.exists()) {
                    f.appendText("──── 旧会话结束 ${fmt.format(Date())} ────\n", Charsets.UTF_8)
                }
                line("I", "APP", "会话开始 · 图压 ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE}) · " +
                    "Android ${Build.VERSION.RELEASE} SDK${Build.VERSION.SDK_INT} · ${Build.SUPPORTED_ABIS.firstOrNull().orEmpty()} · " +
                    "核心库 ${runCatching { ImageBridge.version() }.getOrDefault("未加载")}")
                installed = true
                val prev = Thread.getDefaultUncaughtExceptionHandler()
                Thread.setDefaultUncaughtExceptionHandler { t, e ->
                    runCatching {
                        line("E", "CRASH", "未捕获崩溃 thread=${t.name} · ${e.javaClass.name}: ${e.message}")
                        e.stackTrace?.take(12)?.forEach { line("E", "CRASH", "  at $it") }
                        e.cause?.let { line("E", "CRASH", "cause=${it.javaClass.name}: ${it.message}") }
                    }
                    if (prev != null) prev.uncaughtException(t, e)
                    else {
                        android.os.Process.killProcess(android.os.Process.myPid())
                        kotlin.system.exitProcess(1)
                    }
                }
            } catch (_: Throwable) {
                // 日志本身绝不能让 App 崩：失败就静默降级为无日志
                installed = true
            }
        }
    }

    fun d(tag: String, msg: String) = line("D", tag, msg)
    fun i(tag: String, msg: String) = line("I", tag, msg)
    fun w(tag: String, msg: String) = line("W", tag, msg)
    fun e(tag: String, msg: String) = line("E", tag, msg)

    private fun line(level: String, tag: String, msg: String) {
        if (logFile == null) return
        val text = if (msg.length > MAX_MSG_CHARS) msg.take(MAX_MSG_CHARS) + "…" else msg
        synchronized(lock) {
            try {
                val f = logFile ?: return
                if (f.length() >= SEG_BYTES) rotateLocked()
                f.appendText("${fmt.format(Date())} $level/$tag $text\n", Charsets.UTF_8)
            } catch (_: Throwable) {
            }
        }
    }

    /** 供界面显示：全部分段按 旧 → 新 拼接，UTF-8 */
    fun read(): String = synchronized(lock) {
        if (dir == null) return@synchronized "（日志未初始化）"
        runCatching { readLocked() }.getOrDefault("（日志读取失败）").ifEmpty { "（暂无日志）" }
    }

    /** 当前落盘字节数（全部分段），用于界面显示占用 */
    fun usedBytes(): Long = synchronized(lock) {
        var n = 0L
        for (i in 0 until SEG_COUNT) n += seg(i)?.takeIf { it.exists() }?.length() ?: 0L
        n
    }

    fun file(): File? = logFile

    /** 导出用的默认文件名：图压-运行日志-20261204_050351.txt */
    fun exportName(): String = "图压-运行日志-$sessionStamp.txt"

    /** 清空日志（含所有旧分段）；随后写一条标记，避免导出空文件时毫无信息 */
    fun clear() {
        synchronized(lock) {
            runCatching {
                for (i in 1 until SEG_COUNT) seg(i)?.delete()
                val f = seg(0) ?: return
                f.writeText("", Charsets.UTF_8)
                f.appendText("${fmt.format(Date())} I/APP 日志已手动清空\n", Charsets.UTF_8)
            }
        }
    }
}
