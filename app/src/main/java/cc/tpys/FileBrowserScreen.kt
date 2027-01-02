package cc.tpys

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.interaction.MutableInteractionSource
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
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.abs

/**
 * Files tab: MT Manager style folder browsing with multi select.
 *
 * Interaction:
 * - Tap a folder to enter it; tap an image to open the system viewer; tapping a non image only reports that it cannot be processed.
 * - Swipe right to select the row and enter multi select; tapping other rows then adds or removes them; swiping right on
 *   another row extends the range from the anchor. The anchor belongs to the current folder and is reset after a folder change.
 * - In multi select mode a folder row shows "Open" on the right; tapping the row itself only toggles the check and keeps navigation available.
 */
@Composable
fun FileBrowserScreen(
    prefs: Prefs,
    listState: LazyListState,
    compactMode: Boolean,
    homeVm: MainViewModel
) {
    val s = LocalStrings.current
    val messenger = LocalMessenger.current
    val context = LocalContext.current
    val vm: FileBrowserViewModel = viewModel()
    var showThumb by remember { mutableStateOf(prefs.showThumb) }
    var treeOpen by remember { mutableStateOf(false) }
    var sortOpen by remember { mutableStateOf(false) }
    var typeOpen by remember { mutableStateOf(false) }
    var confirmStart by remember { mutableStateOf(false) }
    var inPlaceApplyBrightness by remember { mutableStateOf(false) }
    var showBusySpinner by remember { mutableStateOf(false) }
    var inPlaceOnlyCurrentDir by remember { mutableStateOf(true) }
    var externalViewerOpened by remember { mutableStateOf(false) }
    var previewItem by remember { mutableStateOf<Item?>(null) }
    var previewBrightness by remember { mutableStateOf(prefs.brightness) }
    val lifecycleOwner = LocalLifecycleOwner.current
    val report = vm.report

    // Refresh once after returning from an external image viewer, reusing the shared busy guard
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME && externalViewerOpened) {
                if (vm.refresh()) externalViewerOpened = false
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    val risk = InPlaceJournal.lastRecover

    LaunchedEffect(Unit) { vm.init() }
    // Never let hardware back cancel a running batch; in multi select mode leave the selection first, otherwise go up one
    // folder. At a volume root the key must fall through to the system instead of being swallowed.
    BackHandler(enabled = vm.isSelecting() || vm.canGoUp()) {
        if (vm.isSelecting()) vm.clearSelection() else vm.goUp()
    }

    LaunchedEffect(vm.message) {
        vm.message?.let {
            messenger.post(it)
            vm.message = null
        }
    }

    // Show a centered progress spinner only when a browse/page operation takes longer than 200 ms
    LaunchedEffect(vm.pageBusy) {
        if (vm.pageBusy) {
            delay(200)
            showBusySpinner = true
        } else {
            showBusySpinner = false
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
        val curDirAbs = vm.currentDir.absolutePath
        val localCount = vm.selected.count { File(it).parentFile?.absolutePath == curDirAbs }
        val otherCount = vm.selected.size - localCount
        AlertDialog(
            onDismissRequest = { confirmStart = false },
            title = { Text(s.inPlaceConfirmTitle) },
            text = {
                Column {
                    Text(s.inPlaceConfirmBody(vm.selected.size))
                    if (otherCount > 0) {
                        Text(
                            s.inPlaceDirSplit(localCount, otherCount),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                            modifier = Modifier.padding(top = 4.dp)
                        )
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .clickable { inPlaceOnlyCurrentDir = !inPlaceOnlyCurrentDir }
                        ) {
                            Checkbox(
                                checked = inPlaceOnlyCurrentDir,
                                onCheckedChange = { inPlaceOnlyCurrentDir = it }
                            )
                            Text(s.inPlaceOnlyCurrentDir(otherCount), style = MaterialTheme.typography.bodySmall)
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    Text(
                        "${p.formatLabel(s)} · ${p.quality} · ${p.sizeLabel(s)}" +
                            (if (p.targetKB > 0) " · ≤${p.targetKB}KB" else "") +
                            (if (inPlaceApplyBrightness && prefs.showBrightness && prefs.brightness != 0) {
                                " · ${s.brightnessTitle} ${fmtBrightness(prefs.brightness)}"
                            } else ""),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (prefs.showBrightness && prefs.brightness != 0) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .clickable { inPlaceApplyBrightness = !inPlaceApplyBrightness }
                                .padding(top = 4.dp)
                        ) {
                            Checkbox(
                                checked = inPlaceApplyBrightness,
                                onCheckedChange = { inPlaceApplyBrightness = it }
                            )
                            Text(
                                s.inPlaceBrightnessApply(fmtBrightness(prefs.brightness)),
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                    }
                    if (prefs.keepOriginalExt && p.format != 0) {
                        Text(
                            s.inPlaceDisguiseWarn(p.formatLabel(s)),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                            modifier = Modifier.padding(top = 6.dp)
                        )
                    }
                    Spacer(Modifier.height(8.dp))
                    Text(
                        s.inPlaceNote1 +
                            s.inPlaceNote2 +
                            s.inPlaceNote3,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            },
            confirmButton = {
                TextButton(
                    enabled = !(inPlaceOnlyCurrentDir && otherCount > 0 && localCount == 0),
                    onClick = {
                        confirmStart = false
                        vm.startInPlace(
                            applyBrightness = inPlaceApplyBrightness,
                            onlyCurrentDir = inPlaceOnlyCurrentDir
                        )
                    }
                ) { Text(s.startBtn) }
            },
            dismissButton = {
                TextButton(onClick = { confirmStart = false }) { Text(s.cancel) }
            }
        )
    }

    if (report != null) {
        AlertDialog(
            onDismissRequest = { vm.clearReport() },
            title = {
                Text(if (report.cancelled) s.abortedLabel else s.inPlaceDone)
            },
            text = {
                Column {
                    Text(
                        s.reportCounts(report.done, report.skipped, report.failed)
                    )
                    if (report.srcBytes > 0 && report.outBytes > 0) {
                        Text(
                            "${fmtSize(report.srcBytes)} → ${fmtSize(report.outBytes)}" +
                                s.reportRatio(report.ratioPct, fmtSize(report.savedBytes)),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    if (report.elapsedMs > 0) {
                        Text(
                            s.elapsedText(String.format("%.1f", report.elapsedMs / 1000.0)),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    if (report.failures.isNotEmpty()) {
                        Spacer(Modifier.height(8.dp))
                        Text(s.failuresTitle, style = MaterialTheme.typography.labelMedium)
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
                }) { Text(s.gotIt) }
            }
        )
    }

    if (treeOpen) {
        DirectoryTreeDialog(vm = vm, onDismiss = { treeOpen = false })
    }

    if (typeOpen) {
        TypeSelectDialog(vm = vm, onDismiss = { typeOpen = false })
    }

    if (sortOpen) {
        SortDialog(
            initial = vm.sortMode,
            initialReverse = vm.sortReverse,
            initialLocalOnly = vm.hasFolderSort(),
            onDismiss = { sortOpen = false },
            onApply = { mode, reverse, localOnly ->
                if (vm.setSort(mode, reverse, localOnly)) sortOpen = false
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
                        s.noAllFiles,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.weight(1f)
                    )
                    TextButton(onClick = { Storage.openAllFilesSettings(context) }) {
                        Text(s.grantAccess)
                    }
                }
            }
        }

        if (risk != null && risk.unresolved > 0) {
            Text(
                s.journalPending(risk.unresolved),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)
            )
        }

        vm.pageBanner?.let { banner ->
            Surface(color = MaterialTheme.colorScheme.primaryContainer) {
                Row(
                    Modifier.fillMaxWidth()
                        .clickable { vm.dismissPageBanner() }
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        banner,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }

        previewItem?.let { item ->
            PreviewDialog(
                item = item,
                compare = false,
                brightness = previewBrightness,
                brightnessEnabled = prefs.showBrightness,
                onBrightnessChange = { v ->
                    val nv = v.coerceIn(BrightnessAdjust.MIN, BrightnessAdjust.MAX)
                    previewBrightness = nv
                    prefs.brightness = nv
                },
                onDismiss = { previewItem = null }
            )
        }

        PathHeader(
            vm = vm,
            showThumb = showThumb,
            onToggleThumb = {
                showThumb = !showThumb
                prefs.showThumb = showThumb
            },
            onTree = { if (!vm.pageBusy) treeOpen = true },
            onSort = { if (!vm.pageBusy) sortOpen = true },
            sortLabel = vm.sortLabel(),
            busy = vm.pageBusy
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
                    Row {
                        TextButton(onClick = { vm.refresh() }) { Text(s.refresh) }
                        if (vm.canGoUp()) {
                            TextButton(onClick = { vm.goUp() }) { Text(s.goUp) }
                        }
                    }
                }
                // While the first folder is loading show a clean blank; the delayed spinner overlay appears after 200 ms
                vm.loading && vm.entries.isEmpty() -> Box(Modifier.fillMaxSize())
                vm.entries.isEmpty() -> Column(
                    Modifier.fillMaxSize().padding(24.dp),
                    verticalArrangement = Arrangement.Center
                ) {
                    Text(s.emptyDir, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(
                        s.emptyDirHint,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                else -> LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = if (vm.selected.isNotEmpty()) PaddingValues(bottom = 80.dp)
                        else PaddingValues(bottom = 8.dp)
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
                            onPreview = {
                                previewBrightness = prefs.brightness
                                previewItem = Item(
                                    path = e.file.absolutePath,
                                    name = e.file.name,
                                    srcSize = e.file.length()
                                )
                            },
                            onOpenExternal = {
                                if (!vm.pageBusy) {
                                    externalViewerOpened = true
                                    Storage.openImage(context, e.file)
                                }
                            }
                        )
                    }
                }
            }

            if (vm.selected.isNotEmpty() && !vm.running && !vm.scanning) {
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary,
                    shadowElevation = 6.dp,
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(end = 16.dp, bottom = 16.dp)
                        .size(48.dp)
                        .semantics { contentDescription = s.addToHomeCd }
                        .clip(CircleShape)
                        .clickable(enabled = !vm.pageBusy) { vm.addSelectedToHome(homeVm) }
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        if (vm.pageOpBusy) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(22.dp),
                                color = MaterialTheme.colorScheme.onPrimary,
                                strokeWidth = 2.dp
                            )
                        } else {
                            Text(
                                "+",
                                style = MaterialTheme.typography.headlineMedium,
                                modifier = Modifier.padding(bottom = 3.dp)
                            )
                        }
                    }
                }
            }

            // Delayed busy overlay: centered spinner after 200 ms and a light scrim swallowing stray touches
            if (showBusySpinner && vm.pageBusy) {
                Box(
                    Modifier
                        .fillMaxSize()
                        .background(Color.Black.copy(alpha = 0.10f))
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null
                        ) {},
                    contentAlignment = Alignment.Center
                ) {
                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.surface,
                        tonalElevation = 4.dp,
                        shadowElevation = 8.dp,
                        modifier = Modifier.size(80.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(40.dp),
                                strokeWidth = 3.dp
                            )
                        }
                    }
                }
            }
        }

        FileActionBar(
            vm = vm,
            compact = compactMode,
            onByType = { if (!vm.pageBusy) typeOpen = true },
            onStart = {
                if (vm.pageBusy) return@FileActionBar
                if (BatchGate.homeRunning) {
                    // 主页队列批正在跑：与原地批共用全局中止标记/native 状态/保活服务，不能同时开
                    messenger.post(s.busyHomeRunning)
                    return@FileActionBar
                }
                if (vm.selected.isEmpty()) {
                    messenger.post(s.swipeHint)
                } else {
                    inPlaceApplyBrightness = false
                    val curAbs = vm.currentDir.absolutePath
                    inPlaceOnlyCurrentDir = vm.selected.any { File(it).parentFile?.absolutePath == curAbs }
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
    sortLabel: String,
    busy: Boolean = false
) {
    val s = LocalStrings.current
    val scroll = rememberScrollState()
    Column(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (vm.canGoUp()) {
                TextButton(
                    onClick = { vm.goUp() },
                    enabled = !busy,
                    contentPadding = PaddingValues(horizontal = 6.dp)
                ) { Text("↑", style = MaterialTheme.typography.titleLarge) }
            }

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
                            .clickable(enabled = !busy) { vm.openDir(f) }
                            .padding(horizontal = 4.dp, vertical = 6.dp)
                    )
                }
            }
            TextButton(
                onClick = onTree,
                enabled = !busy,
                contentPadding = PaddingValues(horizontal = 6.dp)
            ) { Text(s.dirTree, style = MaterialTheme.typography.labelMedium) }
            TextButton(
                onClick = { vm.refresh() },
                enabled = !busy,
                contentPadding = PaddingValues(horizontal = 6.dp)
            ) { Text(s.refresh, style = MaterialTheme.typography.labelMedium) }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                if (vm.isSelecting()) s.selectedCount(vm.selected.size)
                else s.entriesCount(vm.entries.size),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f)
            )
            TextButton(
                onClick = onSort,
                enabled = !busy,
                contentPadding = PaddingValues(horizontal = 4.dp)
            ) {
                Text(
                    s.sortLabelText(sortLabel),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            TextButton(
                onClick = onToggleThumb,
                contentPadding = PaddingValues(horizontal = 4.dp)
            ) {
                Text(
                    if (showThumb) s.thumbOn else s.thumbOff,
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
    val s = LocalStrings.current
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
                vm.scanning && vm.phase.startsWith(s.reading) ->
                    "${vm.phase} ${vm.probed}/${vm.found}"
                vm.scanning -> s.phaseFound(vm.phase, vm.found)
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

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun FileRow(
    entry: FileEntry,
    selected: Boolean,
    selecting: Boolean,
    showThumb: Boolean,
    onOpenDir: () -> Unit,
    onToggle: () -> Unit,
    onSwipe: () -> Unit,
    onPreview: () -> Unit,
    onOpenExternal: () -> Unit
) {
    val s = LocalStrings.current
    val haptic = LocalHapticFeedback.current
    val threshold = with(LocalDensity.current) { 56.dp.toPx() }
    val maxDrag = with(LocalDensity.current) { 96.dp.toPx() }
    val startDrag = with(LocalDensity.current) { 6.dp.toPx() }

    // MT Manager style feedback: the row turns gray the moment the finger lands (touch is "caught"),
    // slides along with the finger while swiping right (the gesture "follows"), and the selection is
    // committed on release once the threshold is passed.
    var pressed by remember(entry.path) { mutableStateOf(false) }
    // The gray tint waits 230 ms before showing, otherwise a fast vertical scroll lights up every row it passes. The
    // drag itself still follows the finger from the first pixel.
    var pressTint by remember(entry.path) { mutableStateOf(false) }
    LaunchedEffect(pressed) {
        if (pressed) {
            delay(230)
            if (pressed) pressTint = true
        } else {
            pressTint = false
        }
    }
    var dragging by remember(entry.path) { mutableStateOf(false) }
    var rawDrag by remember(entry.path) { mutableFloatStateOf(0f) }
    val dragX by animateFloatAsState(
        targetValue = if (dragging) rawDrag else 0f,
        animationSpec = if (dragging) snap() else spring(stiffness = Spring.StiffnessMediumLow),
        label = "rowDragX"
    )

    val baseBg = MaterialTheme.colorScheme.surface
    val selectBg = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)
    val pressBg = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f)
    val dragRatio = (dragX / threshold).coerceIn(0f, 1f)
    val bg = when {
        selected -> selectBg
        dragRatio > 0f -> lerp(baseBg, selectBg, dragRatio)
        pressTint -> pressBg
        else -> baseBg
    }

    Box(Modifier.fillMaxWidth().background(bg)) {
        // The check fades in on the left while the row is dragged, so a followed swipe shows what it is heading to.
        Box(
            Modifier
                .align(Alignment.CenterStart)
                .padding(start = 10.dp)
                .size(22.dp)
                .alpha(dragRatio)
                .border(1.dp, MaterialTheme.colorScheme.primary, CircleShape),
            contentAlignment = Alignment.Center
        ) { Text("✓", color = MaterialTheme.colorScheme.primary) }

        Row(
            Modifier
                .fillMaxWidth()
                .graphicsLayer { translationX = dragX }
                .background(bg)
                .pointerInput(entry.path, selecting) {
                    val slop = viewConfiguration.touchSlop
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        pressed = true
                        var dx = 0f
                        var dy = 0f
                        var swiping = false
                        var passed = false
                        try {
                            while (true) {
                                val event = awaitPointerEvent()
                                val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                dx += change.positionChange().x
                                dy += change.positionChange().y
                                if (!swiping) {
                                    if (entry.selectable && dx > startDrag && dx > abs(dy) * 1.5f) {
                                        swiping = true
                                        dragging = true
                                    } else if (abs(dy) > slop) {
                                        // Vertical movement means the list is being scrolled, not a touch on this row.
                                        pressed = false
                                    }
                                }
                                if (swiping) {
                                    change.consume()
                                    rawDrag = dx.coerceIn(0f, maxDrag)
                                    if (!passed && dx >= threshold) {
                                        passed = true
                                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                    }
                                }
                                if (!change.pressed) break
                            }
                            if (swiping && dx >= threshold) onSwipe()
                        } finally {
                            pressed = false
                            dragging = false
                            rawDrag = 0f
                        }
                    }
                }
                .combinedClickable(
                    onClick = {
                        when {
                            selecting -> if (entry.selectable) onToggle() else Unit
                            entry.isDir -> onOpenDir()
                            entry.isImage -> onPreview()
                            else -> Unit
                        }
                    },
                    onLongClick = {
                        if (!selecting && entry.isImage) onOpenExternal()
                    }
                )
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
                        entry.isDir -> s.folderLabel
                        entry.isImage -> "${fmtSize(entry.file.length())} · ${extLabel(entry.file, s)}"
                        else -> s.unsupportedSize(fmtSize(entry.file.length()))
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
                    Text(s.enter, style = MaterialTheme.typography.labelMedium)
                }
            }
        }
    }
}

@Composable
private fun FileThumb(entry: FileEntry, showThumb: Boolean) {
    val s = LocalStrings.current
    val messenger = LocalMessenger.current
    val context = LocalContext.current
    val thumbItem = remember(entry.path, entry.file.lastModified(), entry.file.length()) {
        Item(
            path = entry.path,
            name = entry.file.name,
            srcSize = entry.file.length(),
            format = extLabel(entry.file, s)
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
private fun TypeSelectDialog(vm: FileBrowserViewModel, onDismiss: () -> Unit) {
    val s = LocalStrings.current
    val types = remember(vm.entries) { vm.currentTypes() }
    var checked by remember(types) { mutableStateOf(types.map { it.first }.toSet()) }
    val count = types.filter { it.first in checked }.sumOf { it.second }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(s.byTypeTitle) },
        text = {
            if (types.isEmpty()) {
                Text(s.byTypeEmpty, color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else {
                Column {
                    types.forEach { (type, n) ->
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(6.dp))
                                .clickable {
                                    checked = if (type in checked) checked - type else checked + type
                                }
                                .padding(vertical = 2.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Checkbox(
                                checked = type in checked,
                                onCheckedChange = { on ->
                                    checked = if (on) checked + type else checked - type
                                }
                            )
                            Text(type, style = MaterialTheme.typography.bodyMedium)
                            Spacer(Modifier.width(8.dp))
                            Text(
                                n.toString(),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    Spacer(Modifier.height(4.dp))
                    Text(
                        s.byTypeHint,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = count > 0,
                onClick = {
                    vm.selectByTypes(checked)
                    onDismiss()
                }
            ) { Text(s.byTypeConfirm(count)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(s.cancel) }
        }
    )
}

@Composable
private fun SortDialog(
    initial: FileSort,
    initialReverse: Boolean,
    initialLocalOnly: Boolean,
    onDismiss: () -> Unit,
    onApply: (FileSort, Boolean, Boolean) -> Unit
) {
    val s = LocalStrings.current
    var mode by remember { mutableStateOf(initial) }
    var reverse by remember { mutableStateOf(initialReverse) }
    var localOnly by remember { mutableStateOf(initialLocalOnly) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(s.sortModeTitle) },
        text = {
            Column {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Column(Modifier.weight(1f)) {
                        SortOption(s.sortByName, FileSort.Name, mode) { mode = it }
                        SortOption(s.sortByDate, FileSort.Date, mode) { mode = it }
                    }
                    Column(Modifier.weight(1f)) {
                        SortOption(s.sortBySize, FileSort.Size, mode) { mode = it }
                        SortOption(s.sortByType, FileSort.Type, mode) { mode = it }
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
                    Text(s.sortReverse, style = MaterialTheme.typography.bodyMedium)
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
                    Text(s.sortLocalOnly, style = MaterialTheme.typography.bodyMedium)
                }
                Text(
                    s.sortLocalOnlyHint,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    s.sortReverseHint,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { onApply(mode, reverse, localOnly) }) { Text(s.apply) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(s.cancel) }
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
    val s = LocalStrings.current
    val messenger = LocalMessenger.current
    val context = LocalContext.current
    val roots = remember { FileScan.volumes(context.applicationContext as android.app.Application) }
    val crumbs = vm.breadcrumbs()

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(s.dirTree) },
        text = {
            Column(Modifier.heightIn(max = 460.dp)) {
                Text(
                    s.volumes,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                roots.forEach { (label, f) ->
                    TreeRow(
                        label = label,
                        path = f.absolutePath,
                        current = f.absolutePath == vm.currentDir.absolutePath
                    ) {
                        if (vm.openDir(f)) onDismiss()
                    }
                }
                HorizontalDivider(Modifier.padding(vertical = 8.dp))
                Text(
                    s.currentPath,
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
                        if (vm.openDir(f)) onDismiss()
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(s.close) }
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
    onByType: () -> Unit,
    onStart: () -> Unit
) {
    val s = LocalStrings.current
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
                        ) { Text(if (vm.stopping) s.stoppingEn else s.stopBtn) }
                        if (vm.running && !vm.stopping && !vm.parallelEnabled) {
                            OutlinedButton(
                                onClick = { vm.skipCurrent() },
                                modifier = Modifier.weight(1f).height(40.dp)
                            ) { Text(s.skipThis) }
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
                                    s.selectAllShort,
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
                                    s.invertSel,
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
                                    .clickable(enabled = !vm.pageBusy, onClick = onByType),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    s.byType,
                                    style = MaterialTheme.typography.labelLarge,
                                    color = MaterialTheme.colorScheme.primary.copy(alpha = if (vm.pageBusy) 0.4f else 1f)
                                )
                            }
                        }
                        Button(
                            onClick = onStart,
                            enabled = vm.selected.isNotEmpty() && !vm.pageBusy && !BatchGate.homeRunning,
                            modifier = Modifier.weight(1f).height(40.dp)
                        ) { Text(s.startCompress) }
                    }
                    if (!compact) {
                        Text(
                            s.inPlaceFooter,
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

private fun extLabel(f: File, s: Strings): String =
    f.name.substringAfterLast('.', "").uppercase().ifBlank { s.imageLabel }

