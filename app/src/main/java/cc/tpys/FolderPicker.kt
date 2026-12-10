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
 * Importable extensions.
 *
 * HEIC and AVIF are supported since this version: the system decodes them, which is
 * guaranteed from Android 9 and 12, and the core encodes the pixels, so they are no
 * longer excluded. The list stays a whitelist rather than "anything but video",
 * because folders are full of .nomedia files, thumbnail caches and project files.
 */
private val IMAGE_EXT = setOf(
    "jpg", "jpeg", "png", "webp", "bmp", "gif", "jfif",
    "heic", "heif", "avif", "hif"
)

/** Per import limit, aligned with the 200 gallery picks and high enough to avoid mistakes. */
private const val MAX_IMPORT = 2000

/** Recursion depth cap so symbolic links cannot loop. */
private const val MAX_DEPTH = 8

/**
 * Folder import: a self drawn directory browser.
 *
 * With full storage access the SAF tree URI is unnecessary and the filesystem can be
 * read directly, which avoids the documentfile dependency and yields real paths that
 * later reads use without a ContentResolver round trip.
 */
@Composable
fun FolderPickerDialog(
    startDir: File?,
    onDismiss: () -> Unit,
    onPick: (List<File>, File) -> Unit
) {
    val s = LocalStrings.current
    val root = remember { Environment.getExternalStorageDirectory() }
    // Open the last import folder; when access was lost or it was deleted, fall back
    // to the storage root
    val start = remember {
        val d = startDir
        if (d != null && d.isDirectory && d.canRead()) d else root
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
        title = { Text(s.pickerTitle) },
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
                        TextButton(onClick = { open(root) }) { Text(s.pickerRoot) }
                    }
                }
                HorizontalDivider(
                    Modifier.padding(vertical = 8.dp),
                    color = MaterialTheme.colorScheme.outlineVariant
                )
                LazyColumn(Modifier.fillMaxWidth().heightIn(max = 300.dp)) {
                    val parent = current.parentFile
                    if (parent != null && parent.absolutePath != current.absolutePath) {
                        item { DirRow(s.pickerUp, true) { open(parent) } }
                    }
                    items(children, key = { it.absolutePath }) { d ->
                        DirRow(d.name, false) { open(d) }
                    }
                    if (children.isEmpty()) {
                        item {
                            Text(
                                s.pickerNoSubdirs,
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
                    hint = s.pickerNoImages
                } else {
                    onPick(files, current)
                }
            }) { Text(s.pickerImport) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(s.cancel) }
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
 * Natural ordering: digit runs compare by value, everything else by code point, so
 * file10 does not sort before file2 (file2 < file10 < file100). Callers lowercase
 * already, so a case sensitive comparison is fine here.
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
            // Equal value: fewer leading zeros wins, so file1 < file01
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

/** Collects images breadth first and stops at the limit. */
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
