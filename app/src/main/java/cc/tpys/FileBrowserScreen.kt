package cc.tpys

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.abs

/**
 * 文件页：MT 管理器式目录浏览 + 多选。
 *
 * 交互：
 * - 点文件夹：进入；点图片：交给系统图查看；点非图片：只提示不可处理。
 * - 向右滑：选中该项并进入多选；再点其他项：增删选；对另一项再右滑：
 *   与上次右滑项做区间选择。锚点只对当前目录有效，换目录后重新起锚。
 * - 多选态下，文件夹行右侧出现「进入」，点行本身只负责勾选，不影响继续向内走。
 */
@Composable
fun FileBrowserScreen(
    prefs: Prefs,
    listState: LazyListState,
    compactMode: Boolean
) {
    val context = LocalContext.current
    val vm: FileBrowserViewModel = viewModel()
    var showThumb by remember { mutableStateOf(prefs.showThumb) }
    var treeOpen by remember { mutableStateOf(false) }
    var sortOpen by remember { mutableStateOf(false) }
    var confirmStart by remember { mutableStateOf(false) }
    val report = vm.report
    val risk = InPlaceJournal.lastRecover

    LaunchedEffect(Unit) { vm.init() }

    // 不允许在压缩/扫描中误触硬件返回；多选态先退选择，否则回上级目录
    BackHandler(enabled = vm.isSelecting() || vm.currentDir.parentFile != null) {
        if (vm.isSelecting()) vm.clearSelection() else vm.goUp()
    }

    LaunchedEffect(vm.message) {
        vm.message?.let {
            Toast.makeText(context, it, Toast.LENGTH_LONG).show()
            vm.message = null
        }
    }

    if (confirmStart) {
        val p = prefs.params().copy(
            engine = prefs.engine,
            keepExif = prefs.keepExif,
            optPng = prefs.optPng,
            webpMode = prefs.webpMode,
            webpMethod = prefs.webpMethod,
            sharpYuv = prefs.sharpYuv,
            keepIcc = prefs.keepIcc
        )
        AlertDialog(
            onDismissRequest = { confirmStart = false },
            title = { Text("原地替换所选图片？") },
            text = {
                Column {
                    Text("已选 ${vm.selected.size} 项（文件夹会展开处理里面的全部图片）")
                    Spacer(Modifier.height(8.dp))
                    Text(
                        "${p.formatLabel} · ${p.quality} · ${p.sizeLabel}" +
                            if (p.targetKB > 0) " · ≤${p.targetKB}KB" else "",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(
                        "每张图写回原目录，成功后替换源文件，不额外留副本。" +
                            "写入失败、压缩后更大或被保护规则挡下时，原图保持不动。" +
                            "若中途进程被杀，下次启动会按日志收尾。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    confirmStart = false
                    vm.startInPlace()
                }) { Text("开始") }
            },
            dismissButton = {
                TextButton(onClick = { confirmStart = false }) { Text("取消") }
            }
        )
    }

    if (report != null) {
        AlertDialog(
            onDismissRequest = { vm.clearReport() },
            title = {
                Text(if (report.cancelled) "已中止" else "原地处理完成")
            },
            text = {
                Column {
                    Text(
                        "完成 ${report.done} · 跳过 ${report.skipped} · 失败 ${report.failed}"
                    )
                    if (report.srcBytes > 0 && report.outBytes > 0) {
                        Text(
                            "${fmtSize(report.srcBytes)} → ${fmtSize(report.outBytes)}" +
                                "（${report.ratioPct}%）· 省 ${fmtSize(report.savedBytes)}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    if (report.elapsedMs > 0) {
                        Text(
                            "耗时 ${String.format("%.1f", report.elapsedMs / 1000.0)} 秒",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    if (report.failures.isNotEmpty()) {
                        Spacer(Modifier.height(8.dp))
                        Text("失败项（最多列 5 条）", style = MaterialTheme.typography.labelMedium)
                        report.failures.take(5).forEach {
                            Text(
                                it,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    vm.clearReport()
                    vm.refresh()
                }) { Text("知道了") }
            }
        )
    }

    if (treeOpen) {
        DirectoryTreeDialog(vm = vm, onDismiss = { treeOpen = false })
    }

    if (sortOpen) {
        SortDialog(
            initial = vm.sortMode,
            initialReverse = vm.sortReverse,
            initialLocalOnly = vm.hasFolderSort(),
            onDismiss = { sortOpen = false },
            onApply = { mode, reverse, localOnly ->
                vm.setSort(mode, reverse, localOnly)
                sortOpen = false
            }
        )
    }

    Column(Modifier.fillMaxSize()) {
        if (!Storage.hasAllFilesAccess()) {
            Surface(color = MaterialTheme.colorScheme.errorContainer) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        "没有「所有文件访问权限」，目录可能读不全",
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.weight(1f)
                    )
                    TextButton(onClick = { Storage.openAllFilesSettings(context) }) {
                        Text("去授权")
                    }
                }
            }
        }

        if (risk != null && risk.unresolved > 0) {
            Text(
                "上次原地处理有 ${risk.unresolved} 项没收尾，已留在应用日志目录待查",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)
            )
        }

        PathHeader(
            vm = vm,
            showThumb = showThumb,
            onToggleThumb = {
                showThumb = !showThumb
                prefs.showThumb = showThumb
            },
            onTree = { treeOpen = true },
            onSort = { sortOpen = true },
            sortLabel = vm.sortLabel()
        )
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

        if (vm.scanning || vm.running) {
            BatchStatus(vm)
        }

        Box(Modifier.weight(1f)) {
            when {
                vm.listError != null -> Column(
                    Modifier.fillMaxSize().padding(24.dp),
                    verticalArrangement = Arrangement.Center
                ) {
                    Text(vm.listError!!, color = MaterialTheme.colorScheme.error)
                    TextButton(onClick = { vm.goUp() }) { Text("返回上级") }
                }
                vm.loading && vm.entries.isEmpty() -> Text(
                    "正在读取目录…",
                    modifier = Modifier.padding(24.dp),
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                vm.entries.isEmpty() -> Column(
                    Modifier.fillMaxSize().padding(24.dp),
                    verticalArrangement = Arrangement.Center
                ) {
                    Text("此目录是空的", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(
                        "多选时可以继续返回上级或进入子文件夹，已选项会保留",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                else -> LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(bottom = 8.dp)
                ) {
                    items(vm.entries, key = { it.path }) { e ->
                        FileRow(
                            entry = e,
                            selected = e.path in vm.selected,
                            selecting = vm.isSelecting(),
                            showThumb = showThumb,
                            onOpenDir = { vm.openDir(e.file) },
                            onToggle = { vm.toggle(e) },
                            onSwipe = { vm.swipeSelect(e) },
                            onPreview = { Storage.openImage(context, e.file) }
                        )
                    }
                }
            }
        }

        FileActionBar(
            vm = vm,
            compact = compactMode,
            onStart = {
                if (vm.selected.isEmpty()) {
                    Toast.makeText(context, "先右滑选中文件或文件夹", Toast.LENGTH_SHORT).show()
                } else {
                    confirmStart = true
                }
            }
        )
    }
}

@Composable
private fun PathHeader(
    vm: FileBrowserViewModel,
    showThumb: Boolean,
    onToggleThumb: () -> Unit,
    onTree: () -> Unit,
    onSort: () -> Unit,
    sortLabel: String
) {
    val scroll = rememberScrollState()
    Column(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(
                onClick = { vm.goUp() },
                contentPadding = PaddingValues(horizontal = 6.dp)
            ) { Text("↑", style = MaterialTheme.typography.titleLarge) }

            Row(
                Modifier.weight(1f).horizontalScroll(scroll),
                verticalAlignment = Alignment.CenterVertically
            ) {
                val crumbs = vm.breadcrumbs()
                crumbs.forEachIndexed { i, f ->
                    if (i > 0) {
                        Text(
                            "›",
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 2.dp)
                        )
                    }
                    Text(
                        if (i == 0) vm.rootLabel(f) else f.name,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (f.absolutePath == vm.currentDir.absolutePath) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.onSurface
                        },
                        maxLines = 1,
                        modifier = Modifier
                            .clip(RoundedCornerShape(4.dp))
                            .clickable { vm.openDir(f) }
                            .padding(horizontal = 4.dp, vertical = 6.dp)
                    )
                }
            }
            TextButton(
                onClick = onTree,
                contentPadding = PaddingValues(horizontal = 6.dp)
            ) { Text("目录树", style = MaterialTheme.typography.labelMedium) }
            TextButton(
                onClick = { vm.refresh() },
                contentPadding = PaddingValues(horizontal = 6.dp)
            ) { Text("刷新", style = MaterialTheme.typography.labelMedium) }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                if (vm.isSelecting()) "已选 ${vm.selected.size} 项 · 跨目录保留"
                else "当前 ${vm.entries.size} 项 · 右滑选中",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f)
            )
            TextButton(
                onClick = onSort,
                contentPadding = PaddingValues(horizontal = 4.dp)
            ) {
                Text(
                    "排序 · $sortLabel",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            TextButton(
                onClick = onToggleThumb,
                contentPadding = PaddingValues(horizontal = 4.dp)
            ) {
                Text(
                    if (showThumb) "缩略图：开" else "缩略图：关",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun BatchStatus(vm: FileBrowserViewModel) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
        if (vm.scanning || vm.running) {
            if (vm.running && vm.total > 0) {
                LinearProgressIndicator(
                    progress = { vm.finished.toFloat() / vm.total },
                    modifier = Modifier.fillMaxWidth().height(3.dp)
                )
            } else {
                LinearProgressIndicator(Modifier.fillMaxWidth().height(3.dp))
            }
        }
        Text(
            when {
                vm.scanning && vm.phase.startsWith("正在读取") ->
                    "${vm.phase} ${vm.probed}/${vm.found}"
                vm.scanning -> "${vm.phase} · 已找到 ${vm.found} 张"
                else -> "${vm.phase} ${vm.finished}/${vm.total}" +
                    if (vm.currentName.isNotBlank()) " · ${vm.currentName}" else ""
            },
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 4.dp)
        )
    }
}

@Composable
private fun FileRow(
    entry: FileEntry,
    selected: Boolean,
    selecting: Boolean,
    showThumb: Boolean,
    onOpenDir: () -> Unit,
    onToggle: () -> Unit,
    onSwipe: () -> Unit,
    onPreview: () -> Unit
) {
    val haptic = LocalHapticFeedback.current
    val threshold = with(LocalDensity.current) { 56.dp.toPx() }
    val bg = if (selected) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)
    else MaterialTheme.colorScheme.surface

    Row(
        Modifier
            .fillMaxWidth()
            .background(bg)
            .pointerInput(entry.path, selecting) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    var dx = 0f
                    var dy = 0f
                    var swiping = false
                    while (true) {
                        val event = awaitPointerEvent()
                        val change = event.changes.firstOrNull { it.id == down.id } ?: break
                        dx += change.positionChange().x
                        dy += change.positionChange().y
                        if (!swiping && dx > threshold && dx > abs(dy) * 1.5f) {
                            swiping = true
                        }
                        if (swiping) change.consume()
                        if (!change.pressed) break
                    }
                    if (swiping && dx > threshold && entry.selectable) {
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        onSwipe()
                    }
                }
            }
            .clickable {
                when {
                    selecting -> if (entry.selectable) onToggle() else Unit
                    entry.isDir -> onOpenDir()
                    entry.isImage -> onPreview()
                    else -> Unit
                }
            }
            .alpha(if (entry.selectable) 1f else 0.5f)
            .padding(start = 10.dp, end = 6.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (selecting || selected) {
            Box(
                Modifier
                    .size(22.dp)
                    .clip(CircleShape)
                    .background(
                        if (selected) MaterialTheme.colorScheme.primary
                        else MaterialTheme.colorScheme.surface
                    )
                    .border(
                        1.dp,
                        if (selected) MaterialTheme.colorScheme.primary
                        else MaterialTheme.colorScheme.outline,
                        CircleShape
                    ),
                contentAlignment = Alignment.Center
            ) {
                if (selected) Text("✓", color = MaterialTheme.colorScheme.onPrimary)
            }
            Spacer(Modifier.width(8.dp))
        }

        FileThumb(entry = entry, showThumb = showThumb)

        Column(Modifier.weight(1f).padding(start = 10.dp)) {
            Text(
                entry.file.name,
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                when {
                    entry.isDir -> "文件夹"
                    entry.isImage -> "${fmtSize(entry.file.length())} · ${extLabel(entry.file)}"
                    else -> "${fmtSize(entry.file.length())} · 不支持"
                },
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1
            )
        }

        if (entry.isDir && selecting) {
            TextButton(
                onClick = onOpenDir,
                contentPadding = PaddingValues(horizontal = 8.dp)
            ) {
                Text("进入", style = MaterialTheme.typography.labelMedium)
            }
        }
    }
}

@Composable
private fun FileThumb(entry: FileEntry, showThumb: Boolean) {
    val context = LocalContext.current
    val thumbItem = remember(entry.path, entry.file.lastModified(), entry.file.length()) {
        Item(
            path = entry.path,
            name = entry.file.name,
            srcSize = entry.file.length(),
            format = extLabel(entry.file)
        )
    }
    val key = remember(entry.path, entry.file.lastModified(), entry.file.length()) {
        "${entry.path}|${entry.file.lastModified()}|${entry.file.length()}"
    }
    var bmp by remember(key, showThumb) {
        mutableStateOf<ImageBitmap?>(null)
    }

    LaunchedEffect(key, showThumb) {
        if (showThumb && entry.isImage && bmp == null) {
            bmp = withContext(Dispatchers.IO) {
                decodeThumb(context, thumbItem, 44.dp, key)
            }
        }
    }

    Box(
        Modifier
            .size(44.dp)
            .clip(RoundedCornerShape(6.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant),
        contentAlignment = Alignment.Center
    ) {
        val image = bmp
        if (showThumb && entry.isImage && image != null) {
            Image(
                bitmap = image,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
        } else {
            Icon(
                painterResource(
                    if (entry.isDir) R.drawable.ic_folder else R.drawable.ic_image_file
                ),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(if (entry.isDir) 30.dp else 24.dp)
            )
        }
    }
}

@Composable
private fun SortDialog(
    initial: FileSort,
    initialReverse: Boolean,
    initialLocalOnly: Boolean,
    onDismiss: () -> Unit,
    onApply: (FileSort, Boolean, Boolean) -> Unit
) {
    var mode by remember { mutableStateOf(initial) }
    var reverse by remember { mutableStateOf(initialReverse) }
    var localOnly by remember { mutableStateOf(initialLocalOnly) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("排序方式") },
        text = {
            Column {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Column(Modifier.weight(1f)) {
                        SortOption("按名称", FileSort.Name, mode) { mode = it }
                        SortOption("按日期", FileSort.Date, mode) { mode = it }
                    }
                    Column(Modifier.weight(1f)) {
                        SortOption("按大小", FileSort.Size, mode) { mode = it }
                        SortOption("按类型", FileSort.Type, mode) { mode = it }
                    }
                }
                Spacer(Modifier.height(4.dp))
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(6.dp))
                        .clickable { reverse = !reverse }
                        .padding(vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Checkbox(checked = reverse, onCheckedChange = { reverse = it })
                    Text("逆向排序", style = MaterialTheme.typography.bodyMedium)
                }
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(6.dp))
                        .clickable { localOnly = !localOnly }
                        .padding(vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Checkbox(checked = localOnly, onCheckedChange = { localOnly = it })
                    Text("仅应用在该文件夹", style = MaterialTheme.typography.bodyMedium)
                }
                Text(
                    "勾选后只记住当前目录；不勾选则应用到全部文件夹",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    "文件夹始终在前；逆向只反转同组内的顺序",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { onApply(mode, reverse, localOnly) }) { Text("应用") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        }
    )
}

@Composable
private fun SortOption(label: String, value: FileSort, current: FileSort, onPick: (FileSort) -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(6.dp))
            .clickable { onPick(value) }
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        RadioButton(selected = current == value, onClick = { onPick(value) })
        Text(label, style = MaterialTheme.typography.bodyMedium, maxLines = 1)
    }
}

@Composable
private fun DirectoryTreeDialog(vm: FileBrowserViewModel, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val roots = remember { FileScan.volumes(context.applicationContext as android.app.Application) }
    val crumbs = vm.breadcrumbs()

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("目录树") },
        text = {
            Column(Modifier.heightIn(max = 460.dp)) {
                Text(
                    "存储卷",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                roots.forEach { (label, f) ->
                    TreeRow(
                        label = label,
                        path = f.absolutePath,
                        current = f.absolutePath == vm.currentDir.absolutePath
                    ) {
                        vm.openDir(f); onDismiss()
                    }
                }
                HorizontalDivider(Modifier.padding(vertical = 8.dp))
                Text(
                    "当前路径",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                crumbs.forEach { f ->
                    val isRoot = f.absolutePath == crumbs.first().absolutePath
                    TreeRow(
                        label = if (isRoot) vm.rootLabel(f) else f.name,
                        path = f.absolutePath,
                        current = f.absolutePath == vm.currentDir.absolutePath
                    ) {
                        vm.openDir(f); onDismiss()
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("关闭") }
        }
    )
}

@Composable
private fun TreeRow(label: String, path: String, current: Boolean, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(6.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 8.dp, horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            painterResource(R.drawable.ic_folder),
            contentDescription = null,
            tint = if (current) MaterialTheme.colorScheme.primary
            else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(20.dp)
        )
        Column(Modifier.weight(1f).padding(start = 10.dp)) {
            Text(
                label,
                style = MaterialTheme.typography.bodyMedium,
                color = if (current) MaterialTheme.colorScheme.primary
                else MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                path,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.MiddleEllipsis
            )
        }
    }
}

@Composable
private fun FileActionBar(
    vm: FileBrowserViewModel,
    compact: Boolean,
    onStart: () -> Unit
) {
    Surface(color = MaterialTheme.colorScheme.surface, tonalElevation = 0.dp) {
        Column(Modifier.fillMaxWidth()) {
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
                if (vm.running || vm.scanning) {
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        OutlinedButton(
                            onClick = { vm.stop() },
                            enabled = !vm.stopping,
                            modifier = Modifier.weight(1f).height(40.dp)
                        ) { Text(if (vm.stopping) "中止中…" else "中止") }
                        if (vm.running && !vm.stopping && !vm.parallelEnabled) {
                            OutlinedButton(
                                onClick = { vm.skipCurrent() },
                                modifier = Modifier.weight(1f).height(40.dp)
                            ) { Text("跳过本张") }
                        }
                    }
                } else {
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(
                            modifier = Modifier
                                .weight(1f)
                                .height(40.dp)
                                .clip(RoundedCornerShape(percent = 50))
                                .border(
                                    1.dp,
                                    MaterialTheme.colorScheme.outline,
                                    RoundedCornerShape(percent = 50)
                                ),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(
                                Modifier
                                    .weight(1f)
                                    .fillMaxHeight()
                                    .clickable { vm.selectAllCurrent() },
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    "全选",
                                    style = MaterialTheme.typography.labelLarge,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                            Box(
                                Modifier
                                    .width(1.dp)
                                    .fillMaxHeight()
                                    .background(MaterialTheme.colorScheme.outline)
                            )
                            Box(
                                Modifier
                                    .weight(1f)
                                    .fillMaxHeight()
                                    .clickable { vm.invertCurrent() },
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    "反选",
                                    style = MaterialTheme.typography.labelLarge,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                        }
                        Button(
                            onClick = onStart,
                            enabled = vm.selected.isNotEmpty(),
                            modifier = Modifier.weight(1f).height(40.dp)
                        ) { Text("开始压缩") }
                    }
                    if (!compact) {
                        Text(
                            "原地替换：不新建副本；参数取主页/设置，输出目录不参与",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(top = 6.dp)
                        )
                    }
                }
            }
        }
    }
}

private fun extLabel(f: File): String =
    f.name.substringAfterLast('.', "").uppercase().ifBlank { "图片" }

