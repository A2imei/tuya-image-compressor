package cc.tpys

import android.content.Context
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.SystemClock
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.Surface
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.zIndex
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.roundToInt
import java.io.File
import java.util.Locale

private fun formatOptions(s: Strings): List<Pair<Int, String>> = listOf(
    0 to s.fmtOriginal,
    1 to "JPG",
    2 to "PNG",
    3 to "WEBP"
)

/**
* WebP encoding mode, one of four: buttons only, no explanatory text.
* The settings page and the home tab share these buttons and colors, and a tap writes prefs.webpMode so both stay in sync.
 */
@Composable
internal fun WebpModeChips(
    selected: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    val s = LocalStrings.current
    val chipColors = FilterChipDefaults.filterChipColors(
        selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
        selectedLabelColor = MaterialTheme.colorScheme.primary
    )
    // Chips wrap onto a second row instead of shrinking: in a fixed row a long
    // translation would be squeezed into an extremely tall chip.
    FlowRow(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        FilterChip(
            selected = selected == 0,
            onClick = { onSelect(0) },
            label = { Text(s.webpLossyQuality) },
            colors = chipColors
        )
        FilterChip(
            selected = selected == 1,
            onClick = { onSelect(1) },
            label = { Text(s.nearLosslessShort) },
            colors = chipColors
        )
        FilterChip(
            selected = selected == 2,
            onClick = { onSelect(2) },
            label = { Text(s.losslessShort) },
            colors = chipColors
        )
        FilterChip(
            selected = selected == 3,
            onClick = { onSelect(3) },
            label = { Text(s.webpAutoContent) },
            colors = chipColors
        )
    }
}

/**
* Small chip that picks one of the two encoders.
* Key point: taps and long presses are handled exclusively by the outer [combinedClickable].
* FilterChip is not used because it brings its own clickable that consumes the tap first,
* so the onClick of the outer combinedClickable would never fire and the chip would look dead.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun EngineChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val s = LocalStrings.current
    val shape = RoundedCornerShape(16.dp)
    Surface(
        // clip must come before combinedClickable: the ripple is drawn by clickable,
        // and clipping first lets the rectangular ripple be cut into the rounded capsule, matching the touch feedback to the shape.
        modifier = modifier.clip(shape).combinedClickable(
            onClick = onClick,
            onLongClick = onLongClick
        ),
        shape = shape,
        color = if (selected) {
            MaterialTheme.colorScheme.primaryContainer
        } else {
            MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
        },
        border = if (selected) {
            null
        } else {
            BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
        }
    ) {
        Text(
            label,
            style = MaterialTheme.typography.labelMedium,
            color = if (selected) {
                MaterialTheme.colorScheme.primary
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            },
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 3.dp)
        )
    }
}

@Composable
fun ProcessScreen(
    vm: MainViewModel,
    prefs: Prefs,
    listState: LazyListState,
    compactMode: Boolean
) {
    val s = LocalStrings.current
    val messenger = LocalMessenger.current
    val context = LocalContext.current
    var needPermission by remember { mutableStateOf(!Storage.hasAllFilesAccess()) }
    var params by remember { mutableStateOf(prefs.params()) }
    // Encoder: 0 = Tuya (Rust core) / 1 = system (Android native). Shared with the settings page through prefs.engine
    var engine by remember { mutableStateOf(prefs.engine) }
    var showEngineInfo by remember { mutableStateOf(false) }
    // WebP encoding mode: the same prefs.webpMode as the settings page, switched right here for convenience
    var webpMode by remember { mutableStateOf(prefs.webpMode) }
    // Disguised extension: encodes to the target format but keeps the original extension in the name (.jpg stays .jpg) so results can replace the source in place
    var keepOriginalExt by remember { mutableStateOf(prefs.keepOriginalExt) }
    var showFolderPicker by remember { mutableStateOf(false) }
    var previewItem by remember { mutableStateOf<Item?>(null) }

    // Multi select delete: the selection is kept by key so it never slips when the list changes through deletes or inserts
    // Hoisted in MainViewModel so multi select survives switching tabs, matching the file browser
    var selecting by vm::homeSelecting
    val selected = vm.homeSelected

    // Multi select drag sorting: the dragged item is tracked by key and y is the accumulated offset from the start point.
    // Keys are used instead of indexes because indexes shift during a reorder while a key always points at the same item.
    var draggingKey by remember { mutableStateOf<String?>(null) }
    val dragY = remember { mutableFloatStateOf(0f) }
    val reorderStartIndex = remember { mutableIntStateOf(-1) }
    val reorderInsertGap = remember { mutableIntStateOf(-1) }
    val indicatorLineY = remember { mutableFloatStateOf(0f) }
    val listTopInWindow = remember { mutableFloatStateOf(0f) }
    // Row height is reported by item zero, since rows share one height in multi select; 0 means dragging is not available yet
    val rowHeightPx = remember { mutableFloatStateOf(0f) }
    val haptic = LocalHapticFeedback.current

    fun exitSelect() {
        selecting = false
        selected.clear()
        vm.homeSelectAnchor = null
        draggingKey = null
        dragY.floatValue = 0f
        reorderStartIndex.intValue = -1
        reorderInsertGap.intValue = -1
    }

    // Right swipe range multi-select, identical semantics to the file browser:
    // additive only, anchored at the last swiped row, gated by the multi-select switch and not while running.
    fun swipeSelectRange(key: String) {
        if (!prefs.multiSelect || vm.running) return
        if (!selecting) selecting = true
        for (k in rangeSelectKeys(vm.items.map { it.key }, vm.homeSelectAnchor, key)) {
            if (k !in selected) selected.add(k)
        }
        vm.homeSelectAnchor = key
    }

    fun toggleSelect(key: String) {
        if (!selected.remove(key)) selected.add(key)
    }

    // Back first leaves multi select while selecting, so the app is not closed by accident
    BackHandler(enabled = selecting) { exitSelect() }

    val showThumb = prefs.showThumb
    val tapPreview = prefs.tapPreview
    val multiSelect = prefs.multiSelect
    val itemProgress = prefs.itemProgress
    val showMeta = prefs.showMeta
    val comparePreview = prefs.comparePreview

    // When the list becomes empty, including the swipe up clear on the bottom bar, the selection ends as well
    LaunchedEffect(vm.items.size) {
        if (vm.items.isEmpty() && selecting) exitSelect()
        // Deleted items must not stay in the selection
        val alive = vm.items.map { it.key }.toSet()
        selected.removeAll { it !in alive }
    }

    // Starting a run leaves multi select: deleting is not allowed while running and a lingering selection would only mislead
    LaunchedEffect(vm.running) {
        if (vm.running && selecting) exitSelect()
    }

    // Needed for the finish notification; asked once on the first Start tap and never on launch
    val notifPerm = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { }

    val picker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickMultipleVisualMedia(200)
    ) { uris: List<Uri> -> vm.add(uris) }

    fun apply(p: Params) {
        // Settle the quality before switching the output format: the old format stores the current value in its own slot
        // and the new format reads its own slot. The same number looks different for JPG and WebP,
        // so sharing one value drags them around, for example switching back to JPG after WebP looks blurry.
        val next = if (p.format != params.format) {
            prefs.setQuality(params.format, params.quality)
            // Respect a quality change made by the caller through a preset or reset, otherwise take the slot of the new format
            val q = if (p.quality != params.quality) p.quality else prefs.qualityFor(p.format)
            p.copy(quality = q)
        } else {
            p
        }
        params = next
        prefs.saveParams(next)
    }

    /** Single entry point for the current settings, used by start and by retry failures only */
    fun startRun(onlyFailed: Boolean) {
        runCatching {
            if (prefs.notifyDone &&
                android.os.Build.VERSION.SDK_INT >= 33 &&
                context.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) !=
                android.content.pm.PackageManager.PERMISSION_GRANTED &&
                !prefs.notifAsked
            ) {
                prefs.notifAsked = true
                notifPerm.launch(android.Manifest.permission.POST_NOTIFICATIONS)
            }
        }
        vm.start(
            p = params.copy(
                engine = prefs.engine,
                keepExif = prefs.keepExif,
                optPng = prefs.optPng,
                webpMode = prefs.webpMode,
                webpMethod = prefs.webpMethod,
                sharpYuv = prefs.sharpYuv,
                keepIcc = prefs.keepIcc,
                brightness = if (prefs.showBrightness) params.brightness.coerceIn(-60, 60) else 0
            ),
            outDir = File(prefs.outDir),
            keepAlive = prefs.keepAlive,
            out = OutOptions(
                suffixMode = prefs.suffixMode,
                template = prefs.outNameTemplate,
                overwrite = prefs.overwrite,
                keepOriginalExt = prefs.keepOriginalExt
            ),
            batchDir = prefs.batchDir,
            onlyFailed = onlyFailed
        )
    }

    // Delete originals: 0 = off, 1 = first confirmation, 2 = second confirmation when some items are unfinished
    var deleteAsk by remember { mutableIntStateOf(0) }

    fun doDeleteOriginals() {
        deleteAsk = 0
        vm.deleteOriginals { r ->
            val msg = when {
                r.deleted == 0 && r.failed > 0 ->
                    s.deleteFail(r.failed)
                r.deleted == 0 -> s.noDeletable
                r.failed > 0 -> s.deletePartial(r.deleted, fmtSize(r.freed), r.failed)
                else -> s.deleteDone(r.deleted, fmtSize(r.freed))
            }
            messenger.post(msg)
        }
    }

    if (deleteAsk > 0) {
        // Take one snapshot when opening so the dialog does not keep reading the disk and the numbers cannot jitter
        val targets = remember(deleteAsk) { vm.originalItems() }
        val bytes = targets.sumOf { it.srcSize }
        // Only count the items really deleted now: other pending items are out of scope and need no scary numbers
        val unfinished = remember(deleteAsk) {
            targets.count { it.state == ItemState.Pending || it.state == ItemState.Running }
        }
        if (deleteAsk == 1) {
            AlertDialog(
                onDismissRequest = { deleteAsk = 0 },
                title = { Text(s.deleteAskTitle) },
                text = {
                    Column {
                        Text(s.deleteAskBody(targets.size, fmtSize(bytes)))
                        Text(
                            s.deleteAskNote,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(top = 6.dp)
                        )
                        if (!Storage.hasAllFilesAccess()) {
                            Text(
                                s.deleteNoPerm,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error,
                                modifier = Modifier.padding(top = 6.dp)
                            )
                        }
                    }
                },
                confirmButton = {
                    TextButton(onClick = {
                        if (unfinished > 0) deleteAsk = 2 else doDeleteOriginals()
                    }) { Text(s.continueBtn, color = MaterialTheme.colorScheme.error) }
                },
                dismissButton = {
                    TextButton(onClick = { deleteAsk = 0 }) { Text(s.cancel) }
                }
            )
        } else {
            AlertDialog(
                onDismissRequest = { deleteAsk = 0 },
                title = { Text(s.unfinishedTitle(unfinished)) },
                text = {
                    Column {
                        Text(
                            s.unfinishedBody(unfinished) +
                                s.unfinishedNote
                        )
                        if (targets.size > unfinished) {
                            Text(
                                s.unfinishedNote2(targets.size - unfinished),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(top = 6.dp)
                            )
                        }
                    }
                },
                confirmButton = {
                    TextButton(onClick = { doDeleteOriginals() }) {
                        Text(s.deleteAnyway, color = MaterialTheme.colorScheme.error)
                    }
                },
                dismissButton = {
                    TextButton(onClick = { deleteAsk = 0 }) { Text(s.cancel) }
                }
            )
        }
    }

    if (showFolderPicker) {
        FolderPickerDialog(            startDir = prefs.inputDir?.let { File(it) },
            onDismiss = { showFolderPicker = false },
            onPick = { files, dir ->
                prefs.inputDir = dir.absolutePath
                showFolderPicker = false
                vm.addFiles(files)
            }
        )
    }

    previewItem?.let { item ->
        PreviewDialog(
            item = item,
            compare = comparePreview && tapPreview,
            brightness = params.brightness,
            brightnessEnabled = prefs.showBrightness,
            onBrightnessChange = { v -> apply(params.copy(brightness = v.coerceIn(-60, 60))) },
            onDismiss = { previewItem = null }
        )
    }

    if (showEngineInfo) {
        AlertDialog(
            onDismissRequest = { showEngineInfo = false },
            title = { Text(s.engineInfoTitle) },
            text = {
                Column {
                    Text(s.engineAppTitle, style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.primary)
                    Text(s.engineApp1 +
                         s.engineApp2 +
                         s.engineApp3 +
                         s.engineApp4)
                    Spacer(Modifier.height(10.dp))
                    Text(s.engineSysTitle, style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.primary)
                    Text(s.engineSys1 +
                         s.engineSys2 +
                         s.engineSys3 +
                         s.engineSys4 +
                         s.engineSys5 +
                         s.engineSys6 +
                         s.engineSys7)
                    Spacer(Modifier.height(10.dp))
                    Text(s.engineHowTitle, style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.primary)
                    Text(s.engineHow1 +
                         s.engineHow2 +
                         s.engineHow3)
                    Spacer(Modifier.height(10.dp))
                    Text(s.engineInfoNote,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            },
            confirmButton = {
                TextButton(onClick = { showEngineInfo = false }) { Text(s.gotIt) }
            }
        )
    }

    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize()) {
            Header(
                vm = vm,
                compact = compactMode,
                selecting = selecting,
                selectedCount = selected.size,
                failedCount = vm.items.count { it.state == ItemState.Failed },
                onDeleteSelected = {
                    vm.removeKeys(selected.toSet())
                    exitSelect()
                },
                onSelectAll = {
                    selected.clear()
                    selected.addAll(vm.items.map { it.key })
                },
                onInvertSelect = {
                    val all = vm.items.map { it.key }
                    val next = all.filterNot { it in selected }
                    selected.clear()
                    selected.addAll(next)
                },
                onCancelSelect = { exitSelect() },
                onSort = { mode -> vm.reorderBy(mode) },
                onRetry = { startRun(onlyFailed = true) }
            )

            if (needPermission) {
                Card(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.primaryContainer
                    )
                ) {
                    Column(Modifier.padding(16.dp)) {
                        Text(s.needPermTitle, style = MaterialTheme.typography.titleSmall)
                        if (!compactMode) {
                            Text(
                                s.needPermBody,
                                style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier.padding(top = 6.dp)
                            )
                        }
                        Row(
                            Modifier.padding(top = 10.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Button(onClick = { Storage.openAllFilesSettings(context) }) { Text(s.grantAccess) }
                            OutlinedButton(onClick = { needPermission = !Storage.hasAllFilesAccess() }) {
                                Text(s.grantedLabel)
                            }
                        }
                    }
                }
            }

            val scope = rememberCoroutineScope()
            val suggestion = if (prefs.smartSuggest) vm.suggestion else null
            // The parameter area is almost a full screen tall, so the back to top button only appears once it scrolls out of view
            val showBackToTop by remember {
                derivedStateOf { listState.firstVisibleItemIndex > 0 && vm.items.isNotEmpty() }
            }

            Box(Modifier.weight(1f)) {
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize()
                    .onGloballyPositioned { listTopInWindow.floatValue = it.positionInWindow().y },
                // Leave room for the back to top button so the last row is never covered
                contentPadding = PaddingValues(bottom = 72.dp)
            ) {
                // The compression parameters stay at the top of the list and scroll away with it, with no overlay and no expand entry
                item(key = "params") {
                    Column(
                        Modifier.fillMaxWidth()
                            .padding(start = 20.dp, end = 20.dp, top = 6.dp, bottom = 14.dp)
                    ) {
                        if (suggestion != null) {
                            SuggestionBanner(
                                suggestion,
                                compact = compactMode,
                                onApply = {
                                    // Screenshots and graphics: lossless WebP is far smaller than PNG with identical pixels
                                    prefs.webpMode = 2
                                    webpMode = 2
                                    apply(params.copy(format = 3, webpMode = 2))
                                    vm.clearSuggestion()
                                }
                            )
                        }
                        ParamsBody(
                            params = params,
                            compact = compactMode,
                            presets = listOf(prefs.preset1, prefs.preset2),
                            engine = engine,
                            onEngineChange = { e ->
                                engine = e
                                prefs.engine = e
                                messenger.post(if (e == 0) s.engineDescApp else s.engineDescSystem)

                            },
                            onEngineLongClick = { showEngineInfo = true },
                            keepOriginalExt = keepOriginalExt,
                            onKeepOriginalExtChange = { on ->
                                keepOriginalExt = on
                                prefs.keepOriginalExt = on
                                if (on) {
                                    messenger.post(s.disguiseHint)

                                }
                            },
                            onDeleteOriginals = if (vm.hasOriginals()) {
                                {
                                    if (vm.running || BatchGate.browserRunning) {
                                        messenger.post(s.runningWaitDelete)

                                    } else {
                                        deleteAsk = 1
                                    }
                                }
                            } else null,
                            onBrightnessChange = if (prefs.showBrightness) {
                                { v -> apply(params.copy(brightness = v.coerceIn(-60, 60))) }
                            } else null,
                            onBrightnessPreview = if (prefs.showBrightness && vm.items.isNotEmpty()) {
                                {
                                    val target = vm.items.firstOrNull { it.key in selected } ?: vm.items.firstOrNull()
                                    if (target != null) previewItem = target
                                }
                            } else null,
                            webpMode = webpMode,
                            onWebpModeChange = { m ->
                                webpMode = m
                                prefs.webpMode = m
                                // Same as the settings page: auto mode judges content, so the manual hint is dead and gets turned off too
                                if (m == 3 && prefs.smartSuggest) prefs.smartSuggest = false
                            },
                            onApply = ::apply
                        )
                    }
                    HorizontalDivider(color = MaterialTheme.colorScheme.surfaceVariant)
                }
                if (vm.items.isEmpty()) {
                    item {
                        Column(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 32.dp, vertical = 56.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Text(s.emptyList, style = MaterialTheme.typography.titleMedium)
                            val emptyHint = vm.message
                                ?: if (compactMode) null
                                else s.emptyHintA
                            if (emptyHint != null) {
                                Text(
                                    emptyHint,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    textAlign = TextAlign.Center,
                                    modifier = Modifier.padding(top = 8.dp)
                                )
                            }
                            if (!compactMode) {
                                Text(
                                    (if (multiSelect) {
                                        s.emptyHintSortA
                                    } else {
                                        s.emptyHintSortB
                                    }) + s.emptyHintTail(if (engine == 0) s.modeTuya else s.modeSystem),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.75f),
                                    textAlign = TextAlign.Center,
                                    modifier = Modifier.padding(top = 10.dp)
                                )
                            }
                        }
                    }
                } else {
                    // Summary of the previous batch: only shown after a run, so it never takes space while running
                    if (!vm.running) {
                        vm.lastResult?.let { r ->
                            item { ReportCard(r) }
                        }
                    }
                    itemsIndexed(vm.items, key = { _, it -> it.key }) { index, item ->
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .onSizeChanged { rowHeightPx.floatValue = it.height.toFloat() }
                        ) {
                            ItemRow(
                                item = item,
                                showThumb = showThumb,
                                showMeta = showMeta,
                                previewEnabled = tapPreview,
                                selecting = selecting,
                                selected = item.key in selected,
                                longPressEnabled = multiSelect && !vm.running,
                                swipeSelectEnabled = multiSelect && !vm.running,
                                // Per image progress makes no sense with concurrency, since the core reports a single process wide value, so it is off
                                progressEnabled = itemProgress && !vm.parallelActive,
                                dragEnabled = selecting && !vm.running,
                                dragging = item.key == draggingKey,
                                listTopInWindow = { listTopInWindow.floatValue },
                                onDragStart = {
                                    val si = vm.items.indexOfFirst { it.key == item.key }
                                    if (si >= 0) {
                                        draggingKey = item.key
                                        reorderStartIndex.intValue = si
                                        reorderInsertGap.intValue = si
                                        dragY.floatValue = 0f
                                        indicatorLineY.floatValue = listState.layoutInfo.visibleItemsInfo
                                            .firstOrNull { it.key == item.key }?.offset?.toFloat() ?: 0f
                                    }
                                },
                                onDragDelta = { yInList ->
                                    val keyToIndex = HashMap<String, Int>(vm.items.size)
                                    vm.items.forEachIndexed { i, it -> keyToIndex[it.key] = i }
                                    val vis = ArrayList<Triple<Int, Int, Int>>()
                                    for (info in listState.layoutInfo.visibleItemsInfo) {
                                        val k = info.key as? String ?: continue
                                        val vi = keyToIndex[k] ?: continue
                                        vis.add(Triple(vi, info.offset, info.size))
                                    }
                                    vis.sortBy { it.second }
                                    if (vis.isNotEmpty()) {
                                        val firstIdx = vis.first().first
                                        var countAbove = 0
                                        while (countAbove < vis.size && yInList >= vis[countAbove].second + vis[countAbove].third / 2f) {
                                            countAbove++
                                        }
                                        val g = (firstIdx + countAbove).coerceIn(0, vm.items.size)
                                        val lineY = if (countAbove < vis.size) vis[countAbove].second.toFloat()
                                                    else (vis.last().second + vis.last().third).toFloat()
                                        indicatorLineY.floatValue = lineY
                                        if (g != reorderInsertGap.intValue) {
                                            reorderInsertGap.intValue = g
                                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                        }
                                    }
                                },
                                onDragEnd = {
                                    val si = reorderStartIndex.intValue
                                    val g = reorderInsertGap.intValue
                                    val to = if (g > si) g - 1 else g
                                    if (si in vm.items.indices && to in vm.items.indices && si != to) {
                                        vm.moveItem(si, to)
                                    }
                                    draggingKey = null
                                    reorderStartIndex.intValue = -1
                                    reorderInsertGap.intValue = -1
                                },
                                onClick = {
                                    if (selecting) toggleSelect(item.key) else if (tapPreview) previewItem = item
                                },
                                onLongClick = {
                                    if (selecting || (multiSelect && !vm.running)) {
                                        if (!selecting) selecting = true
                                        toggleSelect(item.key)
                                    }
                                },
                                onSwipeSelect = { swipeSelectRange(item.key) },
                                onRemove = { vm.remove(index) }
                            )
                            HorizontalDivider(color = MaterialTheme.colorScheme.surfaceVariant)
                        }
                    }
                }
            }

                // Thick insertion indicator line shown at the target gap while dragging the handle.
                // Drawn as an overlay so list rows never shift or recompose during the drag.
                if (draggingKey != null) {
                    val lineHalfPx = with(LocalDensity.current) { 2.dp.toPx() }
                    Box(
                        Modifier
                            .align(Alignment.TopStart)
                            .fillMaxWidth()
                            .zIndex(5f)
                            .graphicsLayer { translationY = indicatorLineY.floatValue - lineHalfPx }
                            .padding(horizontal = 8.dp)
                            .height(4.dp)
                            .clip(RoundedCornerShape(2.dp))
                            .background(MaterialTheme.colorScheme.primary)
                    )
                }

                // Back to top: only after the parameter area scrolls away, placed clear of the bottom action area
                if (showBackToTop) {
                    Surface(
                        onClick = { scope.launch { listState.animateScrollToItem(0) } },
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        shadowElevation = 2.dp,
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(end = 16.dp, bottom = 16.dp)
                            .size(44.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                Icons.Filled.KeyboardArrowUp,
                                contentDescription = s.backToTop,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }

            ActionBar(
                vm = vm,
                needPermission = needPermission,
                clearSwipePx = rowHeightPx.floatValue,
                compact = compactMode,
                onPickFiles = {
                    picker.launch(
                        PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                    )
                },
                onPickFolder = { showFolderPicker = true },
                onStart = { startRun(onlyFailed = false) }
            )
        }
    }
}

/**
 * Top bar: title on the left, clear on the right, and live status in the gap between them.
 * Selected count and completion data live here so the bottom action area is not pushed up by result text.
 * In multi select mode the right side becomes select all, invert, delete and cancel, with the checked count in the middle.
 */
@Composable
private fun Header(
    vm: MainViewModel,
    compact: Boolean,
    selecting: Boolean,
    selectedCount: Int,
    failedCount: Int,
    onDeleteSelected: () -> Unit,
    onSelectAll: () -> Unit,
    onInvertSelect: () -> Unit,
    onCancelSelect: () -> Unit,
    onSort: (SortMode) -> Unit,
    onRetry: () -> Unit
) {
    val s = LocalStrings.current
    val result = vm.lastResult
    var sortExpanded by remember { mutableStateOf(false) }
    val status = when {
        vm.stopping -> s.statusStopping(vm.finished, vm.items.size)
        vm.running -> s.statusRunning(vm.finished, vm.items.size)
        result != null -> result.line(s)
        else -> null
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 20.dp, end = 8.dp, top = 12.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (!selecting) {
            Text(s.appTitle, style = MaterialTheme.typography.headlineSmall)
        }
        Column(
            modifier = Modifier.weight(1f).padding(start = if (selecting) 0.dp else 14.dp),
            verticalArrangement = Arrangement.Center
        ) {
            if (selecting) {
                if (!compact || selectedCount > 0) {
                    Text(
                        if (selectedCount > 0) s.selectedShort(selectedCount) else s.selectHintLong,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            } else {
                if (vm.items.isNotEmpty()) {
                    Text(
                        s.selectedN(vm.items.size),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                if (status != null) {
                    Text(
                        status,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = 1.dp)
                    )
                }
            }
        }
        if (selecting) {
            val barPad = PaddingValues(horizontal = 6.dp)
            TextButton(onClick = onSelectAll, contentPadding = barPad) { Text(s.selectAll) }
            TextButton(onClick = onInvertSelect, contentPadding = barPad) { Text(s.invertSel) }
            TextButton(onClick = onDeleteSelected, enabled = selectedCount > 0, contentPadding = barPad) {
                Text(
                    s.delete,
                    color = if (selectedCount > 0) {
                        MaterialTheme.colorScheme.error
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
                    }
                )
            }
            TextButton(onClick = onCancelSelect, contentPadding = barPad) { Text(s.cancel) }
        } else if (vm.items.isNotEmpty() && !vm.running) {
            // Offer a retry only the failures entry when something failed, so the whole batch need not run again
            if (failedCount > 0) {
                TextButton(onClick = onRetry) { Text(s.retryN(failedCount)) }
            }
            Box {
                TextButton(onClick = { sortExpanded = true }) { Text(s.sortBtn) }
                DropdownMenu(
                    expanded = sortExpanded,
                    onDismissRequest = { sortExpanded = false }
                ) {
                    SortMode.entries.forEach { mode ->
                        DropdownMenuItem(
                            text = { Text(mode.label(s)) },
                            onClick = {
                                sortExpanded = false
                                onSort(mode)
                            }
                        )
                    }
                }
            }
            TextButton(onClick = vm::clear) { Text(s.clearBtn) }
        }
    }
}

private fun Result.line(s: Strings): String = buildString {
    if (cancelled) append(s.reportCancelled)
    append(s.reportDone(done))
    if (skipped > 0) append(s.reportSkippedFrag(skipped))
    if (failed > 0) append(s.reportFailedFrag(failed))
    append(s.reportSavedFrag(fmtSize(savedBytes)))
}

/** Report text: plain text for the clipboard, readable at a glance on one line */
private fun Result.reportText(s: Strings): String = buildString {
    append(s.appTitle)
    if (cancelled) append(s.copyStopped)
    append(s.copyDonePrefix)
    append(done)
    append(s.copyImageSuffix)
    if (skipped > 0) {
        append(s.copySkippedPrefix)
        append(skipped)
    }
    if (failed > 0) {
        append(s.copyFailedPrefix)
        append(failed)
    }
    if (srcBytes > 0 && outBytes > 0) {
        append(s.copySizePrefix)
        append(fmtSize(srcBytes))
        append(" → ")
        append(fmtSize(outBytes))
        append("（${ratioPct}%）")
    }
    append(s.copySavedPrefix)
    append(fmtSize(savedBytes))
    if (elapsedMs > 0) {
        append(s.copyTookPrefix)
        append(String.format(Locale.US, "%.1f", elapsedMs / 1000.0))
        append(s.copySecondsSuffix)
    }
    if (outDir.isNotEmpty()) {
        append(s.copyOutDirPrefix)
        append(outDir)
    }
}

/**
 * Summary of the previous batch.
 *
 * The top status bar has a single line and cannot hold source bytes, output bytes and elapsed time,
 * so this adds a reconcilable version that can be copied in one tap.
 */
@Composable
private fun ReportCard(r: Result) {
    val s = LocalStrings.current
    val clip = LocalClipboardManager.current
    var copied by remember { mutableStateOf(false) }
    LaunchedEffect(copied) {
        if (copied) {
            kotlinx.coroutines.delay(1600)
            copied = false
        }
    }
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainer,
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 10.dp)
    ) {
        Row(
            Modifier.padding(start = 14.dp, end = 6.dp, top = 10.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    buildString {
                        if (r.cancelled) append(s.sumStopped)
                        append(s.sumDone(r.done))
                        if (r.skipped > 0) append(s.sumSkippedFrag(r.skipped))
                        if (r.failed > 0) append(s.sumFailedFrag(r.failed))
                    },
                    style = MaterialTheme.typography.labelLarge
                )
                Text(
                    buildString {
                        if (r.srcBytes > 0 && r.outBytes > 0) {
                            append(fmtSize(r.srcBytes))
                            append(" → ")
                            append(fmtSize(r.outBytes))
                            append("（${r.ratioPct}%）")
                        } else {
                            append(s.sumSavedPrefix)
                            append(fmtSize(r.savedBytes))
                        }
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 2.dp)
                )
                if (r.elapsedMs > 0) {
                    Text(
                        s.sumTook(String.format(Locale.US, "%.1f", r.elapsedMs / 1000.0)),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.75f),
                        modifier = Modifier.padding(top = 1.dp)
                    )
                }
            }
            TextButton(
                onClick = {
                    clip.setText(AnnotatedString(r.reportText(s)))
                    copied = true
                }
            ) { Text(if (copied) s.copyDoneBtn else s.copyBtn) }
        }
    }
}

/** Format hint banner: it only advises and never changes parameters until the user taps Apply */
@Composable
private fun SuggestionBanner(sug: Suggestion, compact: Boolean, onApply: () -> Unit) {
    val s = LocalStrings.current
    Surface(
        modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp),
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.primaryContainer
    ) {
        Row(
            Modifier.padding(start = 12.dp, end = 4.dp, top = 10.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    s.suggestDetected(sug.graphicCount),
                    style = MaterialTheme.typography.labelLarge
                )
                if (!compact) {
                    Text(
                        s.suggestWhy,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            TextButton(onClick = onApply) { Text(s.apply) }
        }
    }
}

/** Mirrors the format, quality, max dimension and max file size of the main screen. */
@Composable
internal fun ParamsBody(
    params: Params,
    compact: Boolean = false,
    presets: List<Preset> = emptyList(),
    showActions: Boolean = true,
    /** Preset editing needs no dimension mode: a preset always stores width and height */
    edgeModes: Boolean = true,
    /** Encoder choice, passed in from the home tab only. The preset editor omits it, so the engine picker left of the disguise switch is hidden */
    engine: Int = 0,
    onEngineChange: ((Int) -> Unit)? = null,
    onEngineLongClick: (() -> Unit)? = null,
    /** Disguise switch, passed in from the home tab only. The preset editor omits it, so the switch right of the title is hidden */
    keepOriginalExt: Boolean = false,
    onKeepOriginalExtChange: ((Boolean) -> Unit)? = null,
    /** Delete originals entry, passed in from the home tab only when the list holds images imported from a folder */
    onDeleteOriginals: (() -> Unit)? = null,
    /** WebP encoding mode, passed in from the home tab only. The preset editor omits it, so the quick row above is hidden */
    webpMode: Int = 0,
    onWebpModeChange: ((Int) -> Unit)? = null,
    /** Brightness slider callback; passed on the home tab only when enabled in Settings -> Interface */
    onBrightnessChange: ((Int) -> Unit)? = null,
    /** Optional one-tap brightness compare entry; independent of the row tap-preview switch */
    onBrightnessPreview: (() -> Unit)? = null,
    onApply: (Params) -> Unit
) {
    val s = LocalStrings.current
    var qualityText by remember { mutableStateOf(params.quality.toString()) }
    var wText by remember { mutableStateOf(if (params.maxW > 0) "${params.maxW}" else "") }
    var hText by remember { mutableStateOf(if (params.maxH > 0) "${params.maxH}" else "") }
    var kbText by remember { mutableStateOf(if (params.targetKB > 0) "${params.targetKB}" else "") }
    // The long edge, short edge and percent values are stored separately so switching modes back and forth loses no input
    var edgeText by remember {
        mutableStateOf(
            if (params.edgeMode in 1..2 && params.edgeValue > 0) "${params.edgeValue}" else "1920"
        )
    }
    var pctText by remember {
        mutableStateOf(
            if (params.edgeMode == 3 && params.edgeValue in 1..100) "${params.edgeValue}" else "80"
        )
    }

    val mode = if (edgeModes) params.edgeMode else 0

    // Physical screen width in pixels. Downscaling to this width already removes detail visible on a phone,
    // so keeping more pixels only wastes bytes.
    val screenW = (LocalConfiguration.current.screenWidthDp * LocalDensity.current.density).roundToInt()

    // Presets and smart hints overwrite the whole parameter set, so the fields must follow.
    // They are only written back when the shown value differs from the parameter, so the caret is not disturbed while typing.
    LaunchedEffect(params.quality) {
        if (qualityText.toIntOrNull() != params.quality) qualityText = params.quality.toString()
    }
    LaunchedEffect(params.maxW) {
        if ((wText.toIntOrNull() ?: 0) != params.maxW) {
            wText = if (params.maxW > 0) "${params.maxW}" else ""
        }
    }
    LaunchedEffect(params.maxH) {
        if ((hText.toIntOrNull() ?: 0) != params.maxH) {
            hText = if (params.maxH > 0) "${params.maxH}" else ""
        }
    }
    LaunchedEffect(params.targetKB) {
        if ((kbText.toIntOrNull() ?: 0) != params.targetKB) {
            kbText = if (params.targetKB > 0) "${params.targetKB}" else ""
        }
    }
    // Refill the value remembered by the chosen mode, so a long edge of 1920 does not show the stale width and height
    LaunchedEffect(params.edgeMode) {
        when (params.edgeMode) {
            in 1..2 -> if (params.edgeValue > 0) edgeText = "${params.edgeValue}"
            3 -> if (params.edgeValue in 1..100) pctText = "${params.edgeValue}"
        }
    }

    Column(Modifier.fillMaxWidth()) {
        // Encoder picker plus disguise on their own row above the output format, shown only when the home tab passes the callbacks.
        if (onEngineChange != null || onKeepOriginalExtChange != null) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                if (onEngineChange != null) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        EngineChip(
                            label = s.appTitle,
                            selected = engine == 0,
                            onClick = { onEngineChange(0) },
                            onLongClick = onEngineLongClick
                        )
                        EngineChip(
                            label = s.engineSystem,
                            selected = engine == 1,
                            onClick = { onEngineChange(1) },
                            onLongClick = onEngineLongClick
                        )
                    }
                }
                // Disguised extension: encodes in the target format while the file keeps its original extension (.jpg stays .jpg),
                // which lets the result replace the source inside the same folder. The preset editor passes no callback, so it is hidden.
                if (onKeepOriginalExtChange != null) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        // Delete originals: red text at the same size as Disguise, wrapped in a TextButton so the
                        // touch target keeps the standard button size of at least 48dp and small text is still easy to hit.
                        if (onDeleteOriginals != null) {
                            TextButton(
                                onClick = onDeleteOriginals,
                                contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp),
                                modifier = Modifier.heightIn(min = 40.dp)
                            ) {
                                Text(
                                    s.deleteOriginals,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.error
                                )
                            }
                        }
                        Text(
                            s.disguise,
                            style = MaterialTheme.typography.labelMedium,
                            color = if (keepOriginalExt) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                            modifier = Modifier.padding(end = 6.dp)
                        )
                        Switch(
                            checked = keepOriginalExt,
                            onCheckedChange = onKeepOriginalExtChange,
                            modifier = Modifier.scale(0.8f)
                        )
                    }
                }
            }
            Spacer(Modifier.height(2.dp))
        }
        // Output format: back to the standard two row layout, with the title on its own line and the four buttons on the next,
        // which avoids the uneven baseline and crooked look of a title sharing a row with chips.
        Text(s.labelOutFormat, style = MaterialTheme.typography.labelLarge)
        // Wrap instead of sharing one fixed row, so longer translations keep their width
        FlowRow(
            Modifier.fillMaxWidth().padding(top = 2.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            formatOptions(s).forEach { (value, label) ->
                FilterChip(
                    selected = params.format == value,
                    onClick = { onApply(params.copy(format = value)) },
                    label = { Text(label, style = MaterialTheme.typography.labelMedium) },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                        selectedLabelColor = MaterialTheme.colorScheme.primary
                    )
                )
            }
        }

        Spacer(Modifier.height(6.dp))

        Text(s.labelMaxSize, style = MaterialTheme.typography.labelLarge)
        NumField(
            kbText,
            s.hintUnlimited,
            Modifier.fillMaxWidth().padding(top = 2.dp),
            "KB"
        ) { t ->
            kbText = t
            onApply(params.copy(targetKB = t.toIntOrNull()?.coerceAtLeast(0) ?: 0))
        }
        if (!compact) {
            Text(
                s.hintMaxSizeRule,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 2.dp)
            )
        }

        Spacer(Modifier.height(5.dp))

        Text(s.labelQuality, style = MaterialTheme.typography.labelLarge)
        NumField(
            value = qualityText,
            hint = "80",
            modifier = Modifier.fillMaxWidth().padding(top = 2.dp),
            trailing = "1–100"
        ) { t ->
            qualityText = t
            val v = t.toIntOrNull()
            when {
                v == null -> Unit
                v > 100 -> {
                    qualityText = "100"
                    onApply(params.copy(quality = 100))
                }
                v >= 1 -> onApply(params.copy(quality = v))
            }
        }
        if (!compact) {
            Text(
                s.hintQuality,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 2.dp)
            )
        }

        Spacer(Modifier.height(6.dp))

        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                s.labelMaxDim,
                style = MaterialTheme.typography.labelLarge,
                modifier = Modifier.weight(1f)
            )
            if (edgeModes) {
                EdgeModeChips(mode) { m ->
                    val v = when (m) {
                        1, 2 -> edgeText.toIntOrNull()?.coerceAtLeast(0) ?: 0
                        3 -> pctText.toIntOrNull()?.coerceIn(1, 100) ?: 80
                        else -> params.edgeValue
                    }
                    onApply(params.copy(edgeMode = m, edgeValue = v))
                }
            }
        }

        when (mode) {
            // Separate width and height limits, the original behavior: an empty box means that direction is unlimited
            0 -> Row(
                Modifier.fillMaxWidth().padding(top = 2.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.Bottom
            ) {
                NumField(wText, s.labelWidth, Modifier.weight(1f)) { t ->
                    wText = t
                    onApply(params.copy(maxW = t.toIntOrNull()?.coerceAtLeast(0) ?: 0))
                }
                Text(
                    "×",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(bottom = 3.dp)
                )
                NumField(hText, s.labelHeight, Modifier.weight(1f)) { t ->
                    hText = t
                    onApply(params.copy(maxH = t.toIntOrNull()?.coerceAtLeast(0) ?: 0))
                }
            }

            // Long edge and short edge: one number is enough, with the rule applied per orientation
            1, 2 -> NumField(
                edgeText,
                if (mode == 1) s.longEdgePx else s.shortEdgePx,
                Modifier.fillMaxWidth().padding(top = 2.dp),
                "px"
            ) { t ->
                edgeText = t
                onApply(params.copy(edgeValue = t.toIntOrNull()?.coerceAtLeast(0) ?: 0))
            }

            else -> NumField(
                pctText,
                s.pctLabel,
                Modifier.fillMaxWidth().padding(top = 2.dp),
                "%"
            ) { t ->
                pctText = t
                val v = t.toIntOrNull()
                when {
                    v == null -> Unit
                    v > 100 -> {
                        pctText = "100"
                        onApply(params.copy(edgeValue = 100))
                    }
                    v >= 1 -> onApply(params.copy(edgeValue = v))
                }
            }
        }

        if (!compact) {
            Text(
                when (mode) {
                    1 -> s.dimHint1
                    2 -> s.dimHint2
                    3 -> s.dimHint3
                    else -> s.dimHint4
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 2.dp)
            )
        }

        if (onBrightnessChange != null) {
            Spacer(Modifier.height(6.dp))
            BrightnessPanel(
                value = params.brightness,
                onChange = onBrightnessChange,
                showHint = !compact,
                onPreview = onBrightnessPreview
            )
        }

        if (showActions) {
            Spacer(Modifier.height(6.dp))

            // Four equal width buttons share one row and the default 24dp horizontal padding would clip the text,
            // so it narrows to 4dp and the text shrinks to fit, keeping long preset names from turning into an ellipsis
            // Vertical padding drops to 3dp from the default 8dp so the buttons follow the text height and get shorter,
            // while contentPadding instead of a fixed height keeps the text from being clipped or squashed.
            val btnPad = PaddingValues(horizontal = 4.dp, vertical = 3.dp)
            val btnAutoSize = TextAutoSize.StepBased(
                minFontSize = 9.sp,
                maxFontSize = 14.sp
            )

            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedButton(
                    onClick = {
                        qualityText = "80"
                        wText = ""
                        hText = ""
                        kbText = ""
                        // Reset returns to the factory defaults: WEBP with quality 80 and no size limit
                        onApply(
                            params.copy(
                                quality = 80, maxW = 0, maxH = 0, targetKB = 0,
                                format = 3, edgeMode = 0, edgeValue = 0, brightness = 0
                            )
                        )
                    },
                    contentPadding = btnPad,
                    modifier = Modifier.weight(1f)
                ) {
                    Text(s.resetBtn, maxLines = 1, softWrap = false, autoSize = btnAutoSize)
                }

                // Two preset buttons whose content is edited in settings; one tap overwrites the whole parameter set
                presets.take(2).forEach { preset ->
                    OutlinedButton(
                        onClick = {
                            qualityText = preset.quality.toString()
                            wText = if (preset.maxW > 0) "${preset.maxW}" else ""
                            hText = if (preset.maxH > 0) "${preset.maxH}" else ""
                            kbText = if (preset.targetKB > 0) "${preset.targetKB}" else ""
                            onApply(preset.applyTo(params))
                        },
                        contentPadding = btnPad,
                        modifier = Modifier.weight(1f)
                    ) {
                        Text(
                            preset.name,
                            maxLines = 1,
                            softWrap = false,
                            autoSize = btnAutoSize
                        )
                    }
                }

                // Placed right of 1920 to set the max width to the physical screen width in one tap,
                // since zooming in on a phone reveals no extra detail and every pixel beyond that is wasted
                OutlinedButton(
                    onClick = {
                        wText = screenW.toString()
                        hText = ""
                        onApply(params.copy(maxW = screenW, maxH = 0, edgeMode = 0, edgeValue = 0))
                    },
                    contentPadding = btnPad,
                    modifier = Modifier.weight(1f)
                ) {
                    Text(s.screenBtn, maxLines = 1, softWrap = false, autoSize = btnAutoSize)
                }
            }

            // WebP mode quick switch, shown only for Tuya mode with WEBP output.
            // System mode goes through the native ImageDecoder and Bitmap.compress and has no method, sharp_yuv,
            // near lossless or lossless controls, so webpMode has no effect there and showing it would only mislead.
            if (engine == 0 && params.format == 3 && onWebpModeChange != null) {
                WebpModeChips(
                    selected = webpMode,
                    onSelect = onWebpModeChange,
                    modifier = Modifier.padding(top = 6.dp)
                )
            }
        }
    }
}

/**
 * Dimension mode: width and height, long edge, short edge or percent.
 *
 * Four small capsules sit right of the max dimension title instead of taking a whole row,
 * because the parameter area is already long and one more row would push the list down.
 */
@Composable
private fun EdgeModeChips(selected: Int, onSelect: (Int) -> Unit) {
    val s = LocalStrings.current
    val labels = listOf(s.dimWH, s.dimLong, s.dimShort, "%")
    val cs = MaterialTheme.colorScheme
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        labels.forEachIndexed { i, label ->
            val on = selected == i
            Box(
                Modifier
                    .clip(RoundedCornerShape(percent = 50))
                    .background(if (on) cs.primaryContainer else Color.Transparent)
                    .border(
                        width = 1.dp,
                        color = if (on) cs.primary else cs.outlineVariant,
                        shape = RoundedCornerShape(percent = 50)
                    )
                    .clickable { onSelect(i) }
                    .padding(horizontal = 9.dp, vertical = 2.dp)
            ) {
                Text(
                    label,
                    fontSize = 11.sp,
                    maxLines = 1,
                    color = if (on) cs.primary else cs.onSurfaceVariant
                )
            }
        }
    }
}

/** Parameter field: a single bottom line and half the height of an OutlinedTextField, which keeps three fields in a row compact. */
@Composable
private fun NumField(
    value: String,
    hint: String,
    modifier: Modifier = Modifier,
    trailing: String? = null,
    onChange: (String) -> Unit
) {
    val s = LocalStrings.current
    val scope = rememberCoroutineScope()
    val bring = remember { BringIntoViewRequester() }
    Column(modifier) {
        BasicTextField(
            value = value,
            onValueChange = { s -> onChange(s.filter { it.isDigit() }.take(4)) },
            singleLine = true,
            textStyle = MaterialTheme.typography.bodyLarge.copy(
                color = MaterialTheme.colorScheme.onSurface,
                lineHeight = 20.sp
            ),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
            // When the keyboard opens the panel shrinks and lower fields fall outside the visible area.
            // Scrolling them into view on focus keeps them from being buried as soon as they are tapped.
            modifier = Modifier
                .fillMaxWidth()
                .bringIntoViewRequester(bring)
                .onFocusChanged { if (it.isFocused) scope.launch { bring.bringIntoView() } },
            decorationBox = { inner ->
                Row(
                    modifier = Modifier.fillMaxWidth().height(24.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                        if (value.isEmpty()) {
                            Text(
                                hint,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f)
                            )
                        }
                        inner()
                    }
                    if (trailing != null) {
                        Text(
                            trailing,
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        )
        HorizontalDivider(
            modifier = Modifier.padding(top = 2.dp),
            thickness = 1.dp,
            color = MaterialTheme.colorScheme.outline
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ItemRow(
    modifier: Modifier = Modifier,
    item: Item,
    showThumb: Boolean,
    showMeta: Boolean,
    previewEnabled: Boolean,
    selecting: Boolean,
    selected: Boolean,
    longPressEnabled: Boolean,
    swipeSelectEnabled: Boolean,
    progressEnabled: Boolean,
    dragEnabled: Boolean,
    dragging: Boolean,
    listTopInWindow: () -> Float,
    onDragStart: () -> Unit,
    onDragDelta: (Float) -> Unit,
    onDragEnd: () -> Unit,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onSwipeSelect: () -> Unit,
    onRemove: () -> Unit
) {
    val s = LocalStrings.current
    val haptic = LocalHapticFeedback.current
    val threshold = with(LocalDensity.current) { 56.dp.toPx() }
    val maxDrag = with(LocalDensity.current) { 96.dp.toPx() }
    val startDrag = with(LocalDensity.current) { 6.dp.toPx() }

    var swipeDragging by remember(item.key) { mutableStateOf(false) }
    var rawDrag by remember(item.key) { mutableFloatStateOf(0f) }
    val dragX by animateFloatAsState(
        targetValue = if (swipeDragging) rawDrag else 0f,
        animationSpec = if (swipeDragging) snap() else spring(stiffness = Spring.StiffnessMediumLow),
        label = "homeRowDragX"
    )
    val dragRatio = (dragX / threshold).coerceIn(0f, 1f)
    val baseSurface = MaterialTheme.colorScheme.surface
    val selectTint = MaterialTheme.colorScheme.primaryContainer
    val bg = when {
        dragging -> selectTint.copy(alpha = 0.45f)
        selected -> selectTint.copy(alpha = 0.45f)
        else -> Color.Transparent
    }
    val rowContentBg = if (dragRatio > 0f) lerp(baseSurface, selectTint, dragRatio * 0.45f) else bg

    Box(
        modifier
            .fillMaxWidth()
            .background(if (dragRatio > 0f) lerp(baseSurface, selectTint, dragRatio * 0.35f) else bg)
    ) {
        // Same check indicator as the file browser, revealed on the left as the row slides right.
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
            .background(rowContentBg)
            .pointerInput(item.key, swipeSelectEnabled) {
                if (!swipeSelectEnabled) return@pointerInput
                val slop = viewConfiguration.touchSlop
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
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
                                if (dx > startDrag && dx > abs(dy) * 1.5f) {
                                    swiping = true
                                    swipeDragging = true
                                } else if (abs(dy) > slop) {
                                    // Vertical movement belongs to the list scroll, not a row swipe.
                                    break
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
                        if (swiping && dx >= threshold) onSwipeSelect()
                    } finally {
                        swipeDragging = false
                        rawDrag = 0f
                    }
                }
            }
            .combinedClickable(
                enabled = selecting || previewEnabled || longPressEnabled,
                onClick = onClick,
                onLongClick = {
                    if (longPressEnabled || selecting) {
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        onLongClick()
                    }
                }
            )
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (selecting) {
            Checkbox(
                checked = selected,
                onCheckedChange = null,
                colors = CheckboxDefaults.colors(
                    checkedColor = MaterialTheme.colorScheme.primary,
                    uncheckedColor = MaterialTheme.colorScheme.outline
                ),
                modifier = Modifier.padding(end = if (showThumb) 6.dp else 10.dp)
            )
        }
        if (showThumb) {
            Thumbnail(item)
        }
        Column(
            Modifier
                .weight(1f)
                .padding(start = if (showThumb) 12.dp else 0.dp)
        ) {
            Text(
                item.name,
                style = MaterialTheme.typography.bodyLarge,
                maxLines = 1,
                overflow = TextOverflow.MiddleEllipsis
            )
            Text(
                buildString {
                    append(fmtSize(item.srcSize))
                    if (showMeta && item.metaLabel.isNotEmpty()) {
                        append("  ·  ")
                        append(item.metaLabel)
                    }
                    when (item.state) {
                        ItemState.Done -> {
                            append("  →  ${fmtSize(item.outSize)}  (${item.ratio}%)")
                            // A successful item may still carry a note, such as EXIF or edit history information that works but costs something
                            item.note?.let { append("  ·  $it") }
                        }
                        ItemState.Skipped ->
                            append("  →  ${item.note ?: s.skipWord}")
                        ItemState.Failed ->
                            append("  →  ${item.note ?: s.failWord}")
                        ItemState.Running -> append(s.processingDots)
                        ItemState.Pending -> Unit
                    }
                },
                style = MaterialTheme.typography.bodySmall,
                color = when (item.state) {
                    ItemState.Failed -> MaterialTheme.colorScheme.error
                    ItemState.Done -> MaterialTheme.colorScheme.primary
                    ItemState.Skipped -> MaterialTheme.colorScheme.tertiary
                    else -> MaterialTheme.colorScheme.onSurfaceVariant
                }
            )
            // Only slow images over 3 seconds get a progress bar, so quick ones never flicker
            if (item.state == ItemState.Running) {
                ItemProgress(progressEnabled)
            }
        }
        if (dragEnabled) {
            // Multi select mode: drag handle on the right. Rows stay put while dragging; only an insertion line
            // tracks the finger in list viewport coordinates and the reorder is applied once on release.
            val handleTopY = remember { mutableFloatStateOf(0f) }
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(
                        if (dragging) MaterialTheme.colorScheme.primaryContainer
                        else Color.Transparent
                    )
                    .onGloballyPositioned { handleTopY.floatValue = it.positionInWindow().y }
                    .pointerInput(Unit) {
                        // Track finger displacement from the initial down position so the touch-slop movement is never lost.
                        val slop = viewConfiguration.touchSlop
                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = false)
                            val startX = down.position.x
                            val startY = down.position.y
                            var started = false
                            try {
                                while (true) {
                                    val event = awaitPointerEvent()
                                    val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                    if (!change.pressed) break
                                    if (!started) {
                                        if (abs(change.position.y - startY) > slop) {
                                            started = true
                                            onDragStart()
                                            change.consume()
                                            onDragDelta(handleTopY.floatValue + change.position.y - listTopInWindow())
                                        } else if (abs(change.position.x - startX) > slop) {
                                            break
                                        }
                                    } else {
                                        change.consume()
                                        onDragDelta(handleTopY.floatValue + change.position.y - listTopInWindow())
                                    }
                                }
                            } finally {
                                if (started) onDragEnd()
                            }
                        }
                    },
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    painterResource(R.drawable.ic_drag_handle),
                    contentDescription = s.dragSortDesc,
                    modifier = Modifier.size(22.dp),
                    tint = if (dragging) MaterialTheme.colorScheme.primary
                           else MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        } else if (item.state == ItemState.Pending) {
            TextButton(onClick = onRemove) { Text(s.removeBtn) }
        }
    }
    }
}

/**
 * Per image progress: the timer starts when the row enters Running and the bar shows only after 3 seconds.
 *
 * The value comes from the stage marker of the core library, decode, scale or encode, polled over JNI instead of a callback
 * to avoid holding JVM references across threads. Polling every 200ms is practically free.
 */
@Composable
private fun ItemProgress(enabled: Boolean) {
    val s = LocalStrings.current
    if (!enabled) return
    var tenths by remember { mutableIntStateOf(0) }
    var pct by remember { mutableIntStateOf(0) }

    LaunchedEffect(Unit) {
        val start = SystemClock.elapsedRealtime()
        while (true) {
            delay(200)
            tenths = ((SystemClock.elapsedRealtime() - start) / 100).toInt()
            if (tenths >= 30) pct = ImageBridge.progress().coerceIn(0, 100)
        }
    }

    if (tenths < 30) return

    Row(
        Modifier.fillMaxWidth().padding(top = 5.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        LinearProgressIndicator(
            progress = { pct / 100f },
            modifier = Modifier.weight(1f).height(2.dp),
            color = MaterialTheme.colorScheme.primary,
            trackColor = MaterialTheme.colorScheme.surfaceVariant,
            gapSize = 0.dp,
            drawStopIndicator = {}
        )
        Text(
            "${pct}%  ${tenths / 10}.${tenths % 10}s",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(start = 8.dp)
        )
    }
}

@Composable
private fun BrightnessPanel(
    value: Int,
    onChange: (Int) -> Unit,
    showHint: Boolean,
    onDark: Boolean = false,
    onPreview: (() -> Unit)? = null
) {
    val s = LocalStrings.current
    val contentColor = if (onDark) Color.White else MaterialTheme.colorScheme.onSurface
    val accentColor = if (onDark) Color(0xFF8AB4F8) else MaterialTheme.colorScheme.primary
    val subColor = if (onDark) Color.White.copy(alpha = 0.65f) else MaterialTheme.colorScheme.onSurfaceVariant
    val v = value.coerceIn(BrightnessAdjust.MIN, BrightnessAdjust.MAX)
    Column(Modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                s.brightnessTitle,
                style = MaterialTheme.typography.labelLarge,
                color = contentColor,
                modifier = Modifier.weight(1f)
            )
            if (onPreview != null) {
                TextButton(
                    onClick = onPreview,
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp)
                ) {
                    Text(s.brightnessPreviewBtn, style = MaterialTheme.typography.labelMedium)
                }
            }
            Text(
                fmtBrightness(v),
                style = MaterialTheme.typography.labelLarge,
                color = if (v != 0) accentColor else subColor,
                modifier = Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .clickable { onChange(0) }
                    .padding(horizontal = 10.dp, vertical = 2.dp)
            )
        }
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            TextButton(
                onClick = { onChange((v - 1).coerceIn(BrightnessAdjust.MIN, BrightnessAdjust.MAX)) },
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp)
            ) { Text("-", style = MaterialTheme.typography.titleLarge, color = accentColor) }
            Slider(
                value = v.toFloat(),
                onValueChange = {
                    onChange(it.roundToInt().coerceIn(BrightnessAdjust.MIN, BrightnessAdjust.MAX))
                },
                valueRange = BrightnessAdjust.MIN.toFloat()..BrightnessAdjust.MAX.toFloat(),
                steps = 119,
                colors = SliderDefaults.colors(
                    thumbColor = accentColor,
                    activeTrackColor = accentColor,
                    inactiveTrackColor = subColor.copy(alpha = 0.35f)
                ),
                modifier = Modifier.weight(1f)
            )
            TextButton(
                onClick = { onChange((v + 1).coerceIn(BrightnessAdjust.MIN, BrightnessAdjust.MAX)) },
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp)
            ) { Text("+", style = MaterialTheme.typography.titleLarge, color = accentColor) }
        }
        if (showHint) {
            Text(s.brightnessHint, style = MaterialTheme.typography.bodySmall, color = subColor)
        }
    }
}

/** Full screen preview: black background and fit, closed by a tap or back, with decoding capped at a 2048 long edge to save memory */
@Composable
internal fun PreviewDialog(
    item: Item,
    compare: Boolean,
    brightness: Int,
    brightnessEnabled: Boolean,
    onBrightnessChange: (Int) -> Unit,
    onDismiss: () -> Unit
) {
    val s = LocalStrings.current
    val context = LocalContext.current
    val outPath = item.outPath?.takeIf { compare && it.isNotBlank() }
    val brightnessMode = outPath == null && brightnessEnabled

    var before by remember(item.key) { mutableStateOf<Decoded?>(null) }
    var after by remember(item.key, outPath) { mutableStateOf<Decoded?>(null) }
    var brightBmp by remember(item.key) { mutableStateOf<ImageBitmap?>(null) }
    // Divider position: 0 shows only the output and 1 shows only the original
    var frac by remember(item.key) { mutableFloatStateOf(0.5f) }
    // 1:1 inspection: scaling artifacts such as text edges and sky gradients only show at 100 percent
    var zoom by remember(item.key) { mutableStateOf(false) }
    var panX by remember(item.key) { mutableFloatStateOf(0f) }
    var panY by remember(item.key) { mutableFloatStateOf(0f) }

    LaunchedEffect(item.key, outPath) {
        before = withContext(Dispatchers.IO) { decodePreview(context, item) }
        if (outPath != null) after = withContext(Dispatchers.IO) { decodePreviewFile(outPath) }
    }

    // Pre-compression brightness preview: reuse the existing divider compare frame with a live adjusted right side
    LaunchedEffect(item.key, brightness, before, brightnessMode) {
        val b = before
        if (brightnessMode && b != null) {
            if (brightness == 0) {
                brightBmp = b.bmp
            } else {
                delay(40)
                val rendered = withContext(Dispatchers.Default) {
                    renderBrightness(b.bmp.asAndroidBitmap(), brightness)
                }
                if (rendered != null) brightBmp = rendered
            }
        }
    }

    val rightBmp = if (brightnessMode) (brightBmp ?: before?.bmp) else after?.bmp
    val split = before != null && rightBmp != null
    val dismissInteraction = remember { MutableInteractionSource() }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Box(Modifier.fillMaxSize().background(Color.Black)) {
            if (split) {
                Box(
                    Modifier.fillMaxSize().padding(
                        top = 56.dp,
                        bottom = if (brightnessMode) 132.dp else 16.dp
                    )
                ) {
                    // The original is drawn underneath and the right-hand result is clipped to the right of the divider
                    Image(
                        bitmap = before!!.bmp,
                        contentDescription = item.name,
                        contentScale = ContentScale.Fit,
                        modifier = Modifier
                            .fillMaxSize()
                            .graphicsLayer {
                                val s = if (zoom) 2f else 1f
                                scaleX = s
                                scaleY = s
                                translationX = panX
                                translationY = panY
                            }
                    )
                    Image(
                        bitmap = rightBmp!!,
                        contentDescription = if (brightnessMode) s.brightnessTitle else s.outLabel,
                        contentScale = ContentScale.Fit,
                        modifier = Modifier
                            .fillMaxSize()
                            .graphicsLayer {
                                val s = if (zoom) 2f else 1f
                                scaleX = s
                                scaleY = s
                                translationX = panX
                                translationY = panY
                            }
                            .drawWithContent {
                            clipRect(
                                left = size.width * frac,
                                top = 0f,
                                right = size.width,
                                bottom = size.height
                            ) {
                                this@drawWithContent.drawContent()
                            }
                        }
                    )
                    Canvas(Modifier.fillMaxSize()) {
                        val x = size.width * frac
                        drawLine(
                            Color.White,
                            Offset(x, 0f),
                            Offset(x, size.height),
                            strokeWidth = 2.dp.toPx()
                        )
                        drawCircle(Color.White, 7.dp.toPx(), Offset(x, size.height / 2f))
                    }
                    // Drag: horizontal swipes move the divider before zooming, and a single finger pans for detail after zooming
                    Box(
                        Modifier
                            .fillMaxSize()
                            .then(
                                if (zoom || brightnessMode) Modifier else Modifier.clickable(
                                    interactionSource = dismissInteraction,
                                    indication = null,
                                    onClick = onDismiss
                                )
                            )
                            .pointerInput(zoom) {
                                if (zoom) {
                                    detectDragGestures { change, drag ->
                                        change.consume()
                                        val maxX = size.width * 0.5f
                                        val maxY = size.height * 0.5f
                                        panX = (panX + drag.x).coerceIn(-maxX, maxX)
                                        panY = (panY + drag.y).coerceIn(-maxY, maxY)
                                    }
                                } else {
                                    detectHorizontalDragGestures { change, drag ->
                                        change.consume()
                                        val w = size.width.toFloat().coerceAtLeast(1f)
                                        frac = (frac + drag / w).coerceIn(0.02f, 0.98f)
                                    }
                                }
                            }
                    )
                    // Badges
                    Text(
                        s.srcLabel,
                        style = MaterialTheme.typography.labelSmall,
                        color = Color.White,
                        modifier = Modifier
                            .align(Alignment.TopStart)
                            .padding(start = 16.dp, top = 4.dp)
                    )
                    Text(
                        if (brightnessMode) "${s.brightnessTitle} ${fmtBrightness(brightness)}"
                        else s.outSizeLabel(fmtSize(item.outSize)),
                        style = MaterialTheme.typography.labelSmall,
                        color = Color.White,
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(end = 16.dp, top = 4.dp)
                    )
                }
            } else {
                before?.let {
                    Image(
                        bitmap = it.bmp,
                        contentDescription = item.name,
                        contentScale = ContentScale.Fit,
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(top = 56.dp, bottom = 16.dp)
                            .graphicsLayer {
                                val s = if (zoom) 2f else 1f
                                scaleX = s
                                scaleY = s
                                translationX = panX
                                translationY = panY
                            }
                    )
                }
            }

            // Outside comparison mode the whole screen closes on a tap, while in comparison mode the drag layer handles taps
            if (!split) {
                Box(
                    Modifier
                        .fillMaxSize()
                        .clickable(
                            interactionSource = dismissInteraction,
                            indication = null,
                            onClick = onDismiss
                        )
                )
            }

            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(start = 20.dp, end = 6.dp, top = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        item.name,
                        style = MaterialTheme.typography.bodyMedium,
                        color = Color.White,
                        maxLines = 1,
                        overflow = TextOverflow.MiddleEllipsis
                    )
                    if (brightnessMode) {
                        Text(
                            s.brightnessPreviewHint,
                            style = MaterialTheme.typography.labelSmall,
                            color = Color.White.copy(alpha = 0.6f),
                            maxLines = 1
                        )
                    } else if (split) {
                        Text(
                            s.compareHint(item.metaLabel.ifEmpty { fmtSize(item.srcSize) }),
                            style = MaterialTheme.typography.labelSmall,
                            color = Color.White.copy(alpha = 0.6f),
                            maxLines = 1
                        )
                    }
                }
                TextButton(onClick = {
                    zoom = !zoom
                    if (!zoom) {
                        panX = 0f
                        panY = 0f
                    }
                }) {
                    Text(if (zoom) s.fitLabel else "1:1", color = Color.White)
                }
                TextButton(onClick = onDismiss) {
                    Text(s.close, color = Color.White)
                }
            }

            if (before == null) {
                Text(
                    s.loadingText,
                    style = MaterialTheme.typography.bodyMedium,
                    color = Color.White.copy(alpha = 0.7f),
                    modifier = Modifier.align(Alignment.Center)
                )
            }

            if (brightnessMode) {
                Column(
                    Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .background(Color.Black.copy(alpha = 0.78f))
                        .padding(horizontal = 20.dp, vertical = 4.dp)
                ) {
                    before?.let { b ->
                        Text(
                            "${b.w}×${b.h} · ${fmtSize(item.srcSize)}",
                            style = MaterialTheme.typography.labelSmall,
                            color = Color.White.copy(alpha = 0.7f)
                        )
                    }
                    BrightnessPanel(
                        value = brightness,
                        onChange = onBrightnessChange,
                        showHint = false,
                        onDark = true
                    )
                }
            } else {
                // One fact bar at the bottom shows pixels and bytes before and after, which judges value better than the picture alone
                before?.let { b ->
                    val a = after
                    Text(
                        buildString {
                            append("${b.w}×${b.h} · ${fmtSize(item.srcSize)}")
                            if (a != null) {
                                append("   →   ${a.w}×${a.h} · ${fmtSize(item.outSize)} (${item.ratio}%)")
                            }
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = Color.White.copy(alpha = 0.7f),
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .padding(bottom = 18.dp)
                    )
                }
            }
        }
    }
}

private fun renderBrightness(src: android.graphics.Bitmap, offset: Int): ImageBitmap? = runCatching {
    val w = src.width
    val h = src.height
    if (w <= 0 || h <= 0) return null
    val pixels = IntArray(w * h)
    src.getPixels(pixels, 0, w, 0, 0, w, h)
    BrightnessAdjust.applyToArgbInPlace(pixels, offset)
    val out = android.graphics.Bitmap.createBitmap(w, h, android.graphics.Bitmap.Config.ARGB_8888)
    out.setPixels(pixels, 0, w, 0, 0, w, h)
    out.asImageBitmap()
}.getOrNull()

/** Decoded result carrying the real pixel size, so the before and after preview can show dimension changes */
private class Decoded(val bmp: ImageBitmap, val w: Int, val h: Int)

private fun decodePreview(context: Context, item: Item): Decoded? = runCatching {
    val source = if (item.path != null) {
        ImageDecoder.createSource(File(item.path))
    } else {
        ImageDecoder.createSource(context.contentResolver, item.uri!!)
    }
    var ow = 0
    var oh = 0
    val bmp = ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
        val w = info.size.width
        val h = info.size.height
        ow = w
        oh = h
        if (w > 0 && h > 0) {
            val scale = (2048f / maxOf(w, h)).coerceAtMost(1f)
            decoder.setTargetSize(
                (w * scale).toInt().coerceAtLeast(1),
                (h * scale).toInt().coerceAtLeast(1)
            )
        }
        decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
    }.asImageBitmap()
    Decoded(bmp, ow, oh)
}.getOrNull()

private fun decodePreviewFile(path: String): Decoded? = runCatching {
    val source = ImageDecoder.createSource(File(path))
    var ow = 0
    var oh = 0
    val bmp = ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
        val w = info.size.width
        val h = info.size.height
        ow = w
        oh = h
        if (w > 0 && h > 0) {
            val scale = (2048f / maxOf(w, h)).coerceAtMost(1f)
            decoder.setTargetSize(
                (w * scale).toInt().coerceAtLeast(1),
                (h * scale).toInt().coerceAtLeast(1)
            )
        }
        decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
    }.asImageBitmap()
    Decoded(bmp, ow, oh)
}.getOrNull()

@Composable
private fun ActionBar(
    vm: MainViewModel,
    needPermission: Boolean,
    clearSwipePx: Float,
    compact: Boolean,
    onPickFiles: () -> Unit,
    onPickFolder: () -> Unit,
    onStart: () -> Unit
) {
    val s = LocalStrings.current
    val context = LocalContext.current
    val density = LocalDensity.current
    // One row height uses the measured item height and falls back to 56dp before the list is measured, since an empty list needs no clear
    val swipePx = clearSwipePx.takeIf { it > 0f } ?: with(density) { 56.dp.toPx() }
    // Only this action bar floats above the keyboard; Scaffold hides the bottom bar instead of squeezing it.
    // imePadding sits outside the Surface so the page background shows below when floating, which reads like a floating toolbar.
    Surface(
        modifier = Modifier.imePadding(),
        color = MaterialTheme.colorScheme.surface,
        tonalElevation = 0.dp
    ) {
        Column(Modifier.fillMaxWidth()) {
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {

                // Progress appears only while running and takes no part in the normal layout
                if (vm.running) {
                    val total = vm.items.size.coerceAtLeast(1)
                    LinearProgressIndicator(
                        progress = { vm.finished.toFloat() / total },
                        modifier = Modifier.fillMaxWidth().height(4.dp)
                    )
                }

                // The parameter summary bar is gone, so this row of buttons sits right under the divider and the list gets the full height
                Row(
                    Modifier.fillMaxWidth().padding(top = if (vm.running) 12.dp else 0.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    if (vm.running) {
                        OutlinedButton(
                            onClick = vm::cancel,
                            enabled = !vm.stopping,
                            modifier = Modifier.weight(1f).height(40.dp)
                        ) { Text(if (vm.stopping) s.stoppingEn else s.stopBtn) }
                        // A 200 megapixel image can stall for half a minute, so aborting everything wastes finished work,
                        // and skipping the current image is more useful. With concurrency the core skip is a single process wide flag
                        // that cannot target one image without harming others running at the same time, so it is hidden then.
                        if (!vm.parallelActive && !vm.stopping) {
                            OutlinedButton(
                                onClick = vm::skipCurrent,
                                modifier = Modifier.weight(1f).height(40.dp)
                            ) { Text(s.skipThis) }
                        }
                    } else {
                        // The add sources split in two: the left half picks from the gallery, the right half imports a whole folder recursively
                        Row(
                            modifier = Modifier
                                .weight(1f)
                                .height(40.dp)
                                .clip(RoundedCornerShape(percent = 50))
                                .border(
                                    1.dp,
                                    MaterialTheme.colorScheme.outline,
                                    RoundedCornerShape(percent = 50)
                                )
                                // Holding Files or Folder and swiping up more than one row height clears the list on release.
                                // A normal tap stays under the touch slop and still reaches the inner clickable that opens the picker.
                                .pointerInput(vm.running, vm.items.size, swipePx) {
                                    var upward = 0f
                                    var armed = false
                                    detectVerticalDragGestures(
                                        onDragStart = {
                                            upward = 0f
                                            armed = false
                                        },
                                        onVerticalDrag = { change, dragAmount ->
                                            upward += dragAmount
                                            if (!armed && upward <= -swipePx) armed = true
                                            if (armed) change.consume()
                                        },
                                        onDragEnd = {
                                            if (armed && !vm.running && vm.items.isNotEmpty()) {
                                                val cleared = vm.items.size
                                                vm.clear()
                                                if (compact && cleared > 0) {
                                                    // Compact mode has no empty-state text: use a short toast and skip the top banner
                                                    vm.message = null
                                                    Toast.makeText(context, s.clearedCount(cleared), Toast.LENGTH_SHORT).show()
                                                }
                                            }
                                            upward = 0f
                                            armed = false
                                        },
                                        onDragCancel = {
                                            upward = 0f
                                            armed = false
                                        }
                                    )
                                },
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(
                                Modifier
                                    .weight(1f)
                                    .fillMaxHeight()
                                    .clickable(onClick = onPickFiles),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    s.srcFiles,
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
                                    .clickable(onClick = onPickFolder),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    s.folderLabel,
                                    style = MaterialTheme.typography.labelLarge,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                        }

                        Button(
                            onClick = onStart,
                            enabled = vm.items.isNotEmpty() && !BatchGate.browserRunning,
                            modifier = Modifier.weight(1f).height(40.dp)
                        ) { Text(s.startCompress) }
                    }
                }

                // Swipe up to clear is a new gesture, so a permanent hint appears while the list is not empty to keep it from looking like a glitch.
                if (!vm.running && vm.items.isNotEmpty() && !compact) {
                    Text(
                        s.swipeClearHint,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 6.dp)
                    )
                }

                if (needPermission && !compact) {
                    Text(
                        s.noPermWarn,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.padding(top = 8.dp)
                    )
                }
            }
        }
    }
}

fun fmtSize(bytes: Long): String {
    if (bytes <= 0) return "0 B"
    val kb = bytes / 1024.0
    if (kb < 1024) return String.format(Locale.US, "%.0f KB", kb)
    val mb = kb / 1024.0
    return String.format(Locale.US, "%.1f MB", mb)
}
