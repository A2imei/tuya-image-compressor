package cc.tpys

import android.content.Context
import android.os.Build
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Lightweight runtime log kept in app-private storage for "Settings → Run log".
 *
 * Design notes:
 * - Private files only: no network, no storage permission. The user can export the
 *   whole thing and hand it to whoever is debugging.
 * - Every line is appended and flushed immediately, so a killed process still
 *   leaves the last event on disk.
 * - Ring segments: run.log (current) / run.log.1 / .2 / .3, 512 KB each, 2 MB total.
 *   A full segment is rotated as a whole instead of rewriting half a megabyte.
 * - A global UncaughtExceptionHandler records Java crashes, then defers to the
 *   platform handler. Native crashes are not catchable, but every image writes a
 *   line before it starts, so the last line points at the suspect.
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

    /** Session start used for exported file names. */
    private val sessionStamp = stamp.format(Date())

    private fun seg(i: Int): File? {
        val d = dir ?: return null
        return if (i == 0) File(d, BASE_NAME) else File(d, "$BASE_NAME.$i")
    }

    /** Rotates segments: drop the oldest, shift the rest, start a fresh run.log. */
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

    /** Concatenates all segments from oldest to newest. */
    private fun readLocked(): String {
        val sb = StringBuilder()
        for (i in SEG_COUNT - 1 downTo 0) {
            val f = seg(i) ?: continue
            if (!f.exists()) continue
            runCatching { sb.append(f.readText(Charsets.UTF_8)) }
        }
        return sb.toString()
    }

    /** Call once at startup; repeated calls are idempotent. */
    fun install(context: Context) {
        if (installed) return
        synchronized(lock) {
            if (installed) return
            try {
                val d = File(context.applicationContext.filesDir, "logs")
                if (!d.exists()) d.mkdirs()
                dir = d
                val f = File(d, BASE_NAME).also { logFile = it }
                // Older builds wrote a single unbounded file; rotate it out first so
                // the new session does not truncate history.
                var guard = 0
                while (f.exists() && f.length() > SEG_BYTES && guard < SEG_COUNT) {
                    rotateLocked()
                    guard++
                }
                if (f.exists()) {
                    f.appendText("---- previous session ended ${fmt.format(Date())} ----\n", Charsets.UTF_8)
                }
                line("I", "APP", "session start · ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE}) · " +
                    "Android ${Build.VERSION.RELEASE} SDK${Build.VERSION.SDK_INT} · ${Build.SUPPORTED_ABIS.firstOrNull().orEmpty()} · " +
                    "core ${runCatching { ImageBridge.version() }.getOrDefault("not-loaded")}")
                installed = true
                val prev = Thread.getDefaultUncaughtExceptionHandler()
                Thread.setDefaultUncaughtExceptionHandler { t, e ->
                    runCatching {
                        line("E", "CRASH", "uncaught thread=${t.name} · ${e.javaClass.name}: ${e.message}")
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
                // Logging must never crash the app: degrade to no log on failure.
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

    /** Full log for display, oldest to newest. */
    fun read(s: Strings): String = synchronized(lock) {
        if (dir == null) return@synchronized s.logNotInitialized
        val text = try { readLocked() } catch (_: Throwable) { s.logReadFailed }
        if (text.isEmpty()) s.logEmpty else text
    }

    /** Bytes currently on disk across all segments. */
    fun usedBytes(): Long = synchronized(lock) {
        var n = 0L
        for (i in 0 until SEG_COUNT) n += seg(i)?.takeIf { it.exists() }?.length() ?: 0L
        n
    }

    fun file(): File? = logFile

    /** Default export name: `tuya-log-20261204_050351.txt`. */
    fun exportName(s: Strings): String = s.logExportName(sessionStamp)

    /** Clears every segment, then writes a marker so an export is never empty. */
    fun clear() {
        synchronized(lock) {
            runCatching {
                for (i in 1 until SEG_COUNT) seg(i)?.delete()
                val f = seg(0) ?: return
                f.writeText("", Charsets.UTF_8)
                f.appendText("${fmt.format(Date())} I/APP log cleared manually\n", Charsets.UTF_8)
            }
        }
    }
}
