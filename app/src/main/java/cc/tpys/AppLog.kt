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
 * - 上限 512KB，超出保留后半（丢旧不丢新）；进程启动清一次旧日志。
 * - 全局 UncaughtExceptionHandler 捕获 Java 层崩溃，写入堆栈后再交回系统默认处理。
 *   （Rust native 崩溃 Java 捕获不到，但每张图开始前都会写一条，最后一条即嫌疑对象。）
 */
object AppLog {
    private const val MAX_BYTES = 512 * 1024
    private const val KEEP_BYTES = 256 * 1024
    private const val FILE_NAME = "run.log"
    private val fmt = SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.US)

    @Volatile
    private var installed = false
    private val lock = Any()
    private var logFile: File? = null

    /** 会话起始时间戳，用于日志文件名 */
    private val sessionStamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())

    /** 必须在 Application/Activity 启动时调用一次，多次调用幂等。 */
    fun install(context: Context) {
        if (installed) return
        synchronized(lock) {
            if (installed) return
            try {
                val dir = File(context.applicationContext.filesDir, "logs")
                if (!dir.exists()) dir.mkdirs()
                val f = File(dir, FILE_NAME).also { logFile = it }
                if (f.exists() && f.length() > MAX_BYTES) {
                    // 启动时超限才裁一次，避免每写一条都做整文件 IO
                    val text = f.readText(Charsets.UTF_8)
                    f.writeText(text.takeLast(KEEP_BYTES), Charsets.UTF_8)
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
        val f = logFile ?: return
        synchronized(lock) {
            try {
                f.appendText("${fmt.format(Date())} $level/$tag $msg\n", Charsets.UTF_8)
                if (f.length() > MAX_BYTES) {
                    val text = f.readText(Charsets.UTF_8)
                    f.writeText("…（已丢弃更早日志）…\n" + text.takeLast(KEEP_BYTES), Charsets.UTF_8)
                }
            } catch (_: Throwable) {
            }
        }
    }

    /** 供界面显示：整份日志文本，UTF-8 */
    fun read(): String = synchronized(lock) {
        val f = logFile ?: return@synchronized "（日志未初始化）"
        runCatching { f.readText(Charsets.UTF_8) }.getOrDefault("（日志读取失败）")
    }

    fun file(): File? = logFile

    /** 导出用的默认文件名：图压-运行日志-20261204_050351.txt */
    fun exportName(): String = "图压-运行日志-$sessionStamp.txt"

    /** 清空日志；随后写一条标记，避免导出空文件时毫无信息 */
    fun clear() {
        val f = logFile ?: return
        synchronized(lock) {
            runCatching {
                f.writeText("", Charsets.UTF_8)
                f.appendText("${fmt.format(Date())} I/APP 日志已手动清空\n", Charsets.UTF_8)
            }
        }
    }
}
