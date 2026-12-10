package cc.tpys

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Environment
import android.os.PowerManager
import android.provider.Settings
import androidx.core.content.FileProvider
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Storage and permissions: all-files access, default output folder, naming. */
object Storage {

    /** Whether MANAGE_EXTERNAL_STORAGE has been granted. */
    fun hasAllFilesAccess(): Boolean = Environment.isExternalStorageManager()

    /** Opens the system "all files access" page for this app. */
    fun openAllFilesSettings(context: Context) {
        val intent = Intent(
            Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
            Uri.parse("package:${context.packageName}")
        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { context.startActivity(intent) }
            .onFailure {
                // Some ROMs lack that page; fall back to the app details screen.
                runCatching {
                    context.startActivity(
                        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
                            .setData(Uri.parse("package:${context.packageName}"))
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    )
                }
            }
    }

    /**
     * Default output folder: `Pictures/<brand>`.
     *
     * The folder name follows the interface language so an English user never sees
     * a Chinese directory, while existing Chinese installs keep their old path.
     */
    fun defaultOutDir(s: Strings): File =
        File(
            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES),
            s.outputFolderName
        )

    /** Creates the directory tree if needed and returns it. */
    fun ensureDir(path: String): File {
        val f = File(path)
        if (!f.exists()) f.mkdirs()
        return f
    }

    /** Reads a display name from a content Uri, falling back to a timestamp. */
    fun displayName(context: Context, uri: Uri): String {
        val name = runCatching {
            context.contentResolver.query(uri, null, null, null, null)?.use { c ->
                val idx = c.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
                if (idx >= 0 && c.moveToFirst()) c.getString(idx) else null
            }
        }.getOrNull()
        return name?.takeIf { it.isNotBlank() } ?: "image_${System.currentTimeMillis()}"
    }

    /**
     * Builds the output file name (no directory) from the "output name" setting.
     *
     * [suffixMode]: 0 keep source name / 1 append 4 random chars / 2 append date-time /
     * 3 use [template]. [extOverride] replaces the source extension when non-null
     * (for example when everything is converted to WebP). The template supports
     * `{name} {w} {h} {date} {time} {ext}` and gets the extension appended once when
     * it does not already end with the right suffix.
     */
    fun outputName(
        name: String,
        extOverride: String?,
        suffixMode: Int,
        template: String = "",
        outW: Int = 0,
        outH: Int = 0
    ): String {
        val base = name.substringBeforeLast('.', name)
        val ext = extOverride ?: name.substringAfterLast('.', "")
        if (suffixMode == 3) {
            val raw = template.ifBlank { "{name}" }
            val now = Date()
            val hasExtSlot = raw.contains("{ext}")
            var s = raw
                .replace("{name}", base)
                .replace("{w}", if (outW > 0) "$outW" else "")
                .replace("{h}", if (outH > 0) "$outH" else "")
                .replace("{date}", SimpleDateFormat("yyyyMMdd", Locale.US).format(now))
                .replace("{time}", SimpleDateFormat("HHmmss", Locale.US).format(now))
                .replace("{ext}", ext)
            // Characters that are illegal on Android or Windows collapse to "_";
            // a trailing dot is invalid on both.
            s = s.replace(Regex("""[\\/:*?"<>|\r\n\t]"""), "_").trim().trimEnd('.').take(120)
            if (s.isBlank()) s = base
            return when {
                ext.isEmpty() -> s
                hasExtSlot -> s
                s.endsWith(".$ext", ignoreCase = true) -> s
                else -> "$s.$ext"
            }
        }
        val tail = when (suffixMode) {
            1 -> "_" + (1..4).map { RANDOM_CHARS.random() }.joinToString("")
            2 -> "_" + SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
            else -> ""
        }
        val stem = base + tail
        return if (ext.isEmpty()) stem else "$stem.$ext"
    }

    /**
     * Avoids collisions inside one batch: two different folders may both hold
     * `IMG_0001.jpg`, and with overwrite enabled the second would silently replace
     * the first. Every duplicate gets a numeric suffix here.
     */
    fun uniqueInBatch(fileName: String, used: Set<String>): String {
        if (fileName !in used) return fileName
        val base = fileName.substringBeforeLast('.', fileName)
        val ext = fileName.substringAfterLast('.', "")
        var i = 1
        while (true) {
            val next = if (ext.isEmpty()) "$base($i)" else "$base($i).$ext"
            if (next !in used) return next
            i++
        }
    }

    /** Target file: same name when overwriting, otherwise `(1)(2)…` to keep existing files. */
    fun target(dir: File, fileName: String, overwrite: Boolean): File {
        val direct = File(dir, fileName)
        if (overwrite || !direct.exists()) return direct

        val base = fileName.substringBeforeLast('.', fileName)
        val ext = fileName.substringAfterLast('.', "")
        var i = 1
        var next = File(dir, if (ext.isEmpty()) "$base($i)" else "$base($i).$ext")
        while (next.exists()) {
            i++
            next = File(dir, if (ext.isEmpty()) "$base($i)" else "$base($i).$ext")
        }
        return next
    }

    /** Opens an output image with the system gallery through FileProvider. */
    fun openImage(context: Context, file: File) {
        val uri = runCatching {
            FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        }.getOrNull() ?: return
        val intent = Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, "image/*")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { context.startActivity(intent) }
    }

    /** File count and total bytes of a directory. */
    data class DirStat(val files: Int, val bytes: Long)

    /** Recursively counts files and bytes. Symbolic links are not followed. */
    fun dirStat(dir: File): DirStat {
        if (!dir.isDirectory) return DirStat(0, 0)
        var files = 0
        var bytes = 0L
        dir.walkTopDown().forEach {
            if (it.isFile) {
                files++
                bytes += runCatching { it.length() }.getOrDefault(0L)
            }
        }
        return DirStat(files, bytes)
    }

    /**
     * Hard guard before clearing: refuse when the output directory is the gallery
     * root, the download root or the storage root itself.
     *
     * The output path is a free-text field, and one typo turns "clear output folder"
     * into deleting every photo on the device. This cannot be left to the user's
     * care; the check has to live in the execution layer.
     */
    fun isSafeToClear(dir: File): Boolean {
        val p = runCatching { dir.canonicalPath }.getOrNull()?.trimEnd('/') ?: return false
        // Must be at least one level below internal storage (/storage/emulated/0/xxx).
        if (p.isEmpty() || p.count { it == '/' } < 4) return false
        val banned = listOf(
            Environment.getExternalStorageDirectory(),
            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES),
            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DCIM),
            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MUSIC),
            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MOVIES),
            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOCUMENTS),
            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_SCREENSHOTS),
            File("/storage"),
            File("/sdcard"),
            File("/")
        )
        return banned.none { runCatching { it.canonicalPath.trimEnd('/') }.getOrNull() == p }
    }

    /** Deletes everything inside a directory, keeping the directory itself. */
    fun clearDir(dir: File): Boolean {
        if (!isSafeToClear(dir)) return false
        if (!dir.isDirectory) return true
        var ok = true
        dir.listFiles()?.forEach { if (!it.deleteRecursively()) ok = false }
        return ok
    }

    /** Whether the app is exempt from battery optimization. */
    fun isIgnoringBatteryOptimizations(context: Context): Boolean {
        val pm = context.getSystemService(PowerManager::class.java) ?: return true
        return pm.isIgnoringBatteryOptimizations(context.packageName)
    }

    /** Opens the system battery optimization exemption request. */
    fun requestIgnoreBatteryOptimizations(context: Context) {
        val intent = Intent(
            Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
            Uri.parse("package:${context.packageName}")
        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { context.startActivity(intent) }.onFailure {
            runCatching {
                context.startActivity(
                    Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            }
        }
    }

    private const val RANDOM_CHARS = "abcdefghjkmnpqrstuvwxyz23456789"
}
