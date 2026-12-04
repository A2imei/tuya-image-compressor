package cc.tpys

import android.os.Environment
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import java.io.File

/**
 * 可导入的扩展名。
 *
 * HEIC/AVIF 自本条起支持：系统解码（Android 9 / 12 起保证）后交核心编码，
 * 所以不再排除。这里仍是白名单而不是「除了视频都收」——
 * 目录里混着 .nomedia、缩略图缓存、工程文件的概率很高。
 */
private val IMAGE_EXT = setOf(
    "jpg", "jpeg", "png", "webp", "bmp", "gif", "jfif",
    "heic", "heif", "avif", "hif"
)

/** 一次导入的上限，和相册多选的 200 张对齐不必太小，但防止误选整个相册卡死 */
private const val MAX_IMPORT = 2000

/** 目录浏览的最大递归深度，防止符号链接绕圈 */
private const val MAX_DEPTH = 8

/**
 * 文件夹导入：自绘目录浏览器。
 *
 * 有全盘权限后不需要 SAF 的 tree Uri，直接读文件系统即可，
 * 这样不引 documentfile 依赖，选完能拿到真实路径，读取也不再经过 ContentResolver。
 */
@Composable
fun FolderPickerDialog(
    startDir: File?,
    onDismiss: () -> Unit,
    onPick: (List<File>, File) -> Unit
) {
    val root = remember { Environment.getExternalStorageDirectory() }
    // 记住上次导入的目录，直接落在那里；权限失效或目录被删则退回存储根目录
    val start = remember {
        val s = startDir
        if (s != null && s.isDirectory && s.canRead()) s else root
    }
    var current by remember { mutableStateOf(start) }
    var children by remember { mutableStateOf(listDirs(start)) }
    var hint by remember { mutableStateOf<String?>(null) }

    fun open(dir: File) {
        current = dir
        children = listDirs(dir)
        hint = null
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("选择文件夹") },
        text = {
            Column {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        current.absolutePath,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.MiddleEllipsis,
                        modifier = Modifier.weight(1f)
                    )
                    if (current.absolutePath != root.absolutePath) {
                        TextButton(onClick = { open(root) }) { Text("根目录") }
                    }
                }
                HorizontalDivider(
                    Modifier.padding(vertical = 8.dp),
                    color = MaterialTheme.colorScheme.outlineVariant
                )
                LazyColumn(Modifier.fillMaxWidth().heightIn(max = 300.dp)) {
                    val parent = current.parentFile
                    if (parent != null && parent.absolutePath != current.absolutePath) {
                        item { DirRow("上一级", true) { open(parent) } }
                    }
                    items(children, key = { it.absolutePath }) { d ->
                        DirRow(d.name, false) { open(d) }
                    }
                    if (children.isEmpty()) {
                        item {
                            Text(
                                "此目录下没有子文件夹",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(vertical = 12.dp)
                            )
                        }
                    }
                }
                hint?.let {
                    Text(
                        it,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.padding(top = 8.dp)
                    )
                }
            }
        },
        confirmButton = {
            Button(onClick = {
                val files = collectImages(current)
                if (files.isEmpty()) {
                    hint = "该文件夹及其子目录里没有可处理的图片"
                } else {
                    onPick(files, current)
                }
            }) { Text("导入此文件夹") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        }
    )
}

@Composable
private fun DirRow(name: String, isParent: Boolean, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            painterResource(R.drawable.ic_folder),
            contentDescription = null,
            modifier = Modifier.size(18.dp),
            tint = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(
            name,
            style = MaterialTheme.typography.bodyMedium,
            color = if (isParent) {
                MaterialTheme.colorScheme.primary
            } else {
                MaterialTheme.colorScheme.onSurface
            },
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(start = 10.dp)
        )
    }
}

/**
 * 自然排序：连续数字段按数值比较，其余按字典序。
 * 避免 file10 因字典序插到 file2 前面（file2 < file10 < file100）。
 * 调用方已 lowercase，这里按大小写敏感比较即可。
 */
internal fun naturalCompare(a: String, b: String): Int {
    var i = 0
    var j = 0
    while (i < a.length && j < b.length) {
        val ca = a[i]
        val cb = b[j]
        if (ca in '0'..'9' && cb in '0'..'9') {
            var ea = i
            while (ea < a.length && a[ea] in '0'..'9') ea++
            var eb = j
            while (eb < b.length && b[eb] in '0'..'9') eb++
            val na = a.substring(i, ea).trimStart('0').ifEmpty { "0" }
            val nb = b.substring(j, eb).trimStart('0').ifEmpty { "0" }
            if (na.length != nb.length) return na.length.compareTo(nb.length)
            if (na != nb) return na.compareTo(nb)
            // 数值相同则前导零少的在前（file1 < file01）
            if (ea - i != eb - j) return (ea - i).compareTo(eb - j)
            i = ea
            j = eb
        } else {
            if (ca != cb) return ca.compareTo(cb)
            i++
            j++
        }
    }
    return (a.length - i).compareTo(b.length - j)
}

private fun listDirs(dir: File): List<File> =
    runCatching {
        (dir.listFiles() ?: emptyArray())
            .filter { it.isDirectory && !it.name.startsWith(".") }
            .sortedWith { a, b -> naturalCompare(a.name.lowercase(), b.name.lowercase()) }
    }.getOrDefault(emptyList())

/** 广度优先收集图片，超出上限即停 */
private fun collectImages(dir: File): List<File> {
    val out = ArrayList<File>()
    val queue = ArrayDeque<Pair<File, Int>>()
    queue.addLast(dir to 0)

    while (queue.isNotEmpty() && out.size < MAX_IMPORT) {
        val (d, depth) = queue.removeFirst()
        val entries = runCatching { d.listFiles() }.getOrNull() ?: continue
        for (f in entries) {
            if (out.size >= MAX_IMPORT) break
            if (f.isDirectory) {
                if (depth < MAX_DEPTH && !f.name.startsWith(".")) queue.addLast(f to depth + 1)
            } else if (f.extension.lowercase() in IMAGE_EXT && f.length() > 0) {
                out.add(f)
            }
        }
    }
    return out.sortedWith { a, b ->
        naturalCompare(a.absolutePath.lowercase(), b.absolutePath.lowercase())
    }
}
