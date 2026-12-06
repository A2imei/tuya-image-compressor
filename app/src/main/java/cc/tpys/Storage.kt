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

/** 存储与权限：全盘访问、默认输出目录。 */
object Storage {

    /** MANAGE_EXTERNAL_STORAGE 是否已授予 */
    fun hasAllFilesAccess(): Boolean = Environment.isExternalStorageManager()

    /** 跳到系统「所有文件访问权限」页面 */
    fun openAllFilesSettings(context: Context) {
        val intent = Intent(
            Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
            Uri.parse("package:${context.packageName}")
        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { context.startActivity(intent) }
            .onFailure {
                // 个别 ROM 没有该页面，退到应用详情
                runCatching {
                    context.startActivity(
                        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
                            .setData(Uri.parse("package:${context.packageName}"))
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    )
                }
            }
    }

    /** 默认输出目录：Pictures/图压 */
    fun defaultOutDir(): File =
        File(
            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES),
            "图压"
        )

    /** 确保目录存在（多层一起建），返回目录对象 */
    fun ensureDir(path: String): File {
        val f = File(path)
        if (!f.exists()) f.mkdirs()
        return f
    }

    /** 从 Uri 取可读文件名，取不到时用时间戳兜底 */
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
     * 按「输出文件名」设置生成文件名（不含目录）。
     * [suffixMode]：0 沿用源名 / 1 追加 4 位随机字符 / 2 追加日期时间 / 3 按模板。
     * [extOverride] 非空时替换原扩展名（例如统一输出 WebP）。
     * [template] 仅 suffixMode=3 使用，支持 {name} {w} {h} {date} {time} {ext}；
     *            未写扩展名占位符且模板里没有正确后缀时自动补一次。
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
            // 文件名非法字符统一换成下划线；结尾的点在 Windows/Android 上都不合法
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
     * 同一批次内避免重名：两个不同目录都有 IMG_0001.jpg 时，
     * 「覆盖同名」开启会让后一张静默冲掉前一张，这里一律加序号。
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

    /** 目标文件：覆盖模式下直接同名，否则加 (1)(2)… 避免冲掉已有文件 */    fun target(dir: File, fileName: String, overwrite: Boolean): File {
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

    /** 用系统图库打开一张输出图。走 FileProvider，Android 7 起 file:// 不能再直接外传 */
    fun openImage(context: Context, file: File) {
        val uri = runCatching {
            FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        }.getOrNull() ?: return
        val intent = Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, "image/*")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { context.startActivity(intent) }
    }

    /** 目录内容统计：文件数与总字节 */
    data class DirStat(val files: Int, val bytes: Long)

    /** 递归统计目录下的文件数与总大小。符号链接不跟随，避免绕到别的分区 */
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
     * 清空前的硬保护：输出目录落在相册根、下载根、存储根上时一律拒绝。
     *
     * 输出目录是纯文本输入框，手一滑就能改成 `/storage/emulated/0/Pictures`，
     * 那时「清空输出文件夹」等于一键删光所有照片。这不是误触能防住的，
     * 必须在执行层挡下来。
     */
    fun isSafeToClear(dir: File): Boolean {
        val p = runCatching { dir.canonicalPath }.getOrNull()?.trimEnd('/') ?: return false
        // 至少要在内部存储下再深一层（/storage/emulated/0/xxx）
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

    /** 删除目录下的全部内容，保留目录本身。返回是否每一条都删成功 */
    fun clearDir(dir: File): Boolean {
        if (!isSafeToClear(dir)) return false
        if (!dir.isDirectory) return true
        var ok = true
        dir.listFiles()?.forEach { if (!it.deleteRecursively()) ok = false }
        return ok
    }

    /** 是否已加入电池优化白名单（未加时后台容易被系统掐掉） */    fun isIgnoringBatteryOptimizations(context: Context): Boolean {
        val pm = context.getSystemService(PowerManager::class.java) ?: return true
        return pm.isIgnoringBatteryOptimizations(context.packageName)
    }

    /** 跳转系统「忽略电池优化」授权页 */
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
