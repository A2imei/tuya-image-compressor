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
import androidx.compose.runtime.MutableFloatState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt
import java.io.File
import java.util.Locale

private val FORMAT_OPTIONS = listOf(
    0 to "原格式",
    1 to "JPG",
    2 to "PNG",
    3 to "WEBP"
)

/**
 * WebP 编码模式四选一：只有按钮行、不含文字解释。
 * 设置页与主页共用同一套按钮和配色，点击后写回 prefs.webpMode 即两处同步。
 */
@Composable
internal fun WebpModeChips(
    selected: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    val chipColors = FilterChipDefaults.filterChipColors(
        selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
        selectedLabelColor = MaterialTheme.colorScheme.primary
    )
    Row(
        modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        FilterChip(
            selected = selected == 0,
            onClick = { onSelect(0) },
            label = { Text("有损·质量") },
            colors = chipColors
        )
        FilterChip(
            selected = selected == 1,
            onClick = { onSelect(1) },
            label = { Text("近无损") },
            colors = chipColors
        )
        FilterChip(
            selected = selected == 2,
            onClick = { onSelect(2) },
            label = { Text("无损") },
            colors = chipColors
        )
        FilterChip(
            selected = selected == 3,
            onClick = { onSelect(3) },
            label = { Text("自动·按内容") },
            colors = chipColors
        )
    }
}

/**
 * 编码引擎二选一的小 chip。
 * 关键：点击与长按全部交给外层 [combinedClickable] 独占处理，
 * 不使用 FilterChip —— 后者内部自带 clickable 会先消费点击事件，
 * 导致叠加在外层的 combinedClickable 的 onClick 永远收不到（点击无反应）。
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
    val shape = RoundedCornerShape(16.dp)
    Surface(
        // clip 必须放在 combinedClickable 之前：ripple 是 clickable 绘制的，
        // 先 clip 才能让矩形 ripple 被裁成圆角胶囊，触控反馈与 UI 形状一致。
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
    val context = LocalContext.current
    var needPermission by remember { mutableStateOf(!Storage.hasAllFilesAccess()) }
    var params by remember { mutableStateOf(prefs.params()) }
    // 编码引擎：0=图压(Rust 核心) / 1=系统(Android 原生)。与设置页共用 prefs.engine
    var engine by remember { mutableStateOf(prefs.engine) }
    var showEngineInfo by remember { mutableStateOf(false) }
    // WebP 编码模式：与设置页共用同一份 prefs.webpMode，本页按钮就近切换
    var webpMode by remember { mutableStateOf(prefs.webpMode) }
    // 伪装后缀：实际转目标格式、文件名仍用原扩展名（.jpg 仍叫 .jpg），便于原地替换
    var keepOriginalExt by remember { mutableStateOf(prefs.keepOriginalExt) }
    var showFolderPicker by remember { mutableStateOf(false) }
    var previewItem by remember { mutableStateOf<Item?>(null) }

    // 多选删除：选中集合按 key 记，列表变化（删除/新增）时不会串位
    var selecting by remember { mutableStateOf(false) }
    val selected = remember { mutableStateListOf<String>() }

    // 多选拖动排序：用 key 记录正在拖动的项，y 为相对起点的累积位移。
    // 用 key 而非 index 定位，重排过程中 index 会变，key 始终指向同一项。
    var draggingKey by remember { mutableStateOf<String?>(null) }
    val dragY = remember { mutableFloatStateOf(0f) }
    // 行高由第 0 个 item 上报（多选态行高一致），未上报前用 0 表示"尚不可拖动"
    val rowHeightPx = remember { mutableFloatStateOf(0f) }
    val haptic = LocalHapticFeedback.current

    fun exitSelect() {
        selecting = false
        selected.clear()
        draggingKey = null
        dragY.floatValue = 0f
    }

    fun toggleSelect(key: String) {
        if (!selected.remove(key)) selected.add(key)
    }

    // 选择态下返回键先退出多选，不误退 App
    BackHandler(enabled = selecting) { exitSelect() }

    val showThumb = prefs.showThumb
    val tapPreview = prefs.tapPreview
    val multiSelect = prefs.multiSelect
    val itemProgress = prefs.itemProgress
    val showMeta = prefs.showMeta
    val comparePreview = prefs.comparePreview

    // 列表被清空（含底栏上滑清空）时，选择态一并结束
    LaunchedEffect(vm.items.size) {
        if (vm.items.isEmpty() && selecting) exitSelect()
        // 已删掉的项不该留在选中集合里
        val alive = vm.items.map { it.key }.toSet()
        selected.removeAll { it !in alive }
    }

    // 开始压缩时退出多选：运行中不允许删项，留着选择态只会误导
    LaunchedEffect(vm.running) {
        if (vm.running && selecting) exitSelect()
    }

    // 完成通知要用；只在第一次点「开始压缩」时问一次，不在启动时打扰
    val notifPerm = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { }

    val picker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickMultipleVisualMedia(200)
    ) { uris: List<Uri> -> vm.add(uris) }

    fun apply(p: Params) {
        // 切换输出格式时先结算质量：旧格式把当前值存回自己的槽，
        // 新格式取它自己的槽值。JPG 与 WebP 同数值观感不一样，
        // 共用一份会互相带跑（压完 WebP 切回 JPG 发现糊了）。
        val next = if (p.format != params.format) {
            prefs.setQuality(params.format, params.quality)
            // 调用方同时改了质量（预设、重置）就尊重它，否则取新格式自己的槽值
            val q = if (p.quality != params.quality) p.quality else prefs.qualityFor(p.format)
            p.copy(quality = q)
        } else {
            p
        }
        params = next
        prefs.saveParams(next)
    }

    /** 开始压缩 / 只重试失败项，统一从这里取当前设置 */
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
                keepIcc = prefs.keepIcc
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

    // 删原文件：0=关闭，1=首次确认，2=有未完成项时的再次确认
    var deleteAsk by remember { mutableIntStateOf(0) }

    fun doDeleteOriginals() {
        deleteAsk = 0
        vm.deleteOriginals { r ->
            val msg = when {
                r.deleted == 0 && r.failed > 0 ->
                    "删除失败：${r.failed} 个文件没删掉，检查「所有文件访问权限」"
                r.deleted == 0 -> "没有可删除的原文件"
                r.failed > 0 -> "已删除 ${r.deleted} 个原文件（${fmtSize(r.freed)}），${r.failed} 个失败"
                else -> "已删除 ${r.deleted} 个原文件，释放 ${fmtSize(r.freed)}"
            }
            Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
        }
    }

    if (deleteAsk > 0) {
        // 打开时取一次快照：对话框里不反复读盘，数字也不会随列表抖动
        val targets = remember(deleteAsk) { vm.originalItems() }
        val bytes = targets.sumOf { it.srcSize }
        // 未完成只算「这次真要删的」：别的待压项不在删除范围，没必要吓人
        val unfinished = remember(deleteAsk) {
            targets.count { it.state == ItemState.Pending || it.state == ItemState.Running }
        }
        if (deleteAsk == 1) {
            AlertDialog(
                onDismissRequest = { deleteAsk = 0 },
                title = { Text("删除原文件？") },
                text = {
                    Column {
                        Text("将永久删除列表中 ${targets.size} 个原文件，共 ${fmtSize(bytes)}。")
                        Text(
                            "压缩结果仍在输出目录，不受影响；列表中这些文件会一并移除。此操作无法撤销。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(top = 6.dp)
                        )
                        if (!Storage.hasAllFilesAccess()) {
                            Text(
                                "当前没有「所有文件访问权限」，删除可能失败。",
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
                    }) { Text("继续", color = MaterialTheme.colorScheme.error) }
                },
                dismissButton = {
                    TextButton(onClick = { deleteAsk = 0 }) { Text("取消") }
                }
            )
        } else {
            AlertDialog(
                onDismissRequest = { deleteAsk = 0 },
                title = { Text("还有 $unfinished 个未完成") },
                text = {
                    Column {
                        Text(
                            "其中 $unfinished 个文件还没压缩完成（排队或正在处理）。" +
                                "删掉原图后不会有压缩结果，原图也无法恢复。"
                        )
                        if (targets.size > unfinished) {
                            Text(
                                "只有完成压缩的那 ${targets.size - unfinished} 个，输出目录里才有对应结果。",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(top = 6.dp)
                            )
                        }
                    }
                },
                confirmButton = {
                    TextButton(onClick = { doDeleteOriginals() }) {
                        Text("仍然删除", color = MaterialTheme.colorScheme.error)
                    }
                },
                dismissButton = {
                    TextButton(onClick = { deleteAsk = 0 }) { Text("取消") }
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
        PreviewDialog(item, comparePreview) { previewItem = null }
    }

    if (showEngineInfo) {
        AlertDialog(
            onDismissRequest = { showEngineInfo = false },
            title = { Text("两种处理模式的区别") },
            text = {
                Column {
                    Text("图压（app 自处理）", style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.primary)
                    Text("· 自带 Rust 编码核心与独立 libwebp，完全离线可控\n" +
                         "· 质量、最大尺寸、目标体积上限全部生效\n" +
                         "· WebP 可调 method（m4/m6）、sharp_yuv、是否保留元数据\n" +
                         "· 支持小图跳过、伪装后缀原地替换")
                    Spacer(Modifier.height(10.dp))
                    Text("系统（Android 原生处理）", style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.primary)
                    Text("· 全交给系统 ImageDecoder + Bitmap.compress\n" +
                         "· 编码走手机自带的 Skia + libwebp，版本随系统、不受 app 控制\n" +
                         "· 编码力度被系统固定为 method 3（最快档），且会写回 ICC\n" +
                         "· 只认「质量」「最大尺寸」，目标体积上限忽略\n" +
                         "· 无 method / sharp_yuv / 去元数据等细控\n" +
                         "· 输出随选择：JPG / PNG / WEBP有损 / WEBP无损\n" +
                         "· 同样支持小图跳过、伪装后缀原地替换")
                    Spacer(Modifier.height(10.dp))
                    Text("怎么选（精简结论）", style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.primary)
                    Text("· 想更小体积、要细调 → 图压模式（去元数据是省体积大头；m6 再比 m4 小约 4%，但慢约 7 倍）\n" +
                         "· 图省事、要兼容 → 系统模式（同「质量」下通常更大：系统锁 m3 还写 ICC，属正常非故障）\n" +
                         "· 「质量」数字跨引擎不可比，别拿两边的 q 数值直接横比体积")
                    Spacer(Modifier.height(10.dp))
                    Text("注：目标体积上限是图压模式的独有能力；选系统模式时该项不生效。",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            },
            confirmButton = {
                TextButton(onClick = { showEngineInfo = false }) { Text("知道了") }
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
                        Text("需要「所有文件访问权限」", style = MaterialTheme.typography.titleSmall)
                        if (!compactMode) {
                            Text(
                                "用于读取原图并写入你指定的输出目录。仅本机处理，应用不联网。",
                                style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier.padding(top = 6.dp)
                            )
                        }
                        Row(
                            Modifier.padding(top = 10.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Button(onClick = { Storage.openAllFilesSettings(context) }) { Text("去授权") }
                            OutlinedButton(onClick = { needPermission = !Storage.hasAllFilesAccess() }) {
                                Text("已授权")
                            }
                        }
                    }
                }
            }

            val scope = rememberCoroutineScope()
            val suggestion = if (prefs.smartSuggest) vm.suggestion else null
            // 参数区自己就有近一屏高，等它整个滚出视野才需要「回顶」
            val showBackToTop by remember {
                derivedStateOf { listState.firstVisibleItemIndex > 0 && vm.items.isNotEmpty() }
            }

            Box(Modifier.weight(1f)) {
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize(),
                // 末尾留出回顶按钮的位置，最后一行不会被压住
                contentPadding = PaddingValues(bottom = 72.dp)
            ) {
                // 压缩参数常驻列表顶部：跟列表一起滚走，不再占浮层、不再有展开入口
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
                                    // 截图/图形：无损 WebP 比 PNG 小得多，像素还一模一样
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
                                Toast.makeText(
                                    context,
                                    if (e == 0) "图压：app 自带编码器，质量/尺寸/体积/细控全生效"
                                    else "系统：交给 Android 原生处理，仅质量/尺寸生效",
                                    Toast.LENGTH_LONG
                                ).show()
                            },
                            onEngineLongClick = { showEngineInfo = true },
                            keepOriginalExt = keepOriginalExt,
                            onKeepOriginalExtChange = { on ->
                                keepOriginalExt = on
                                prefs.keepOriginalExt = on
                                if (on) {
                                    Toast.makeText(
                                        context,
                                        "文件后缀名,伪装保持原样",
                                        Toast.LENGTH_LONG
                                    ).show()
                                }
                            },
                            onDeleteOriginals = if (vm.hasOriginals()) {
                                {
                                    if (vm.running) {
                                        Toast.makeText(
                                            context,
                                            "压缩进行中，等这批跑完再删",
                                            Toast.LENGTH_SHORT
                                        ).show()
                                    } else {
                                        deleteAsk = 1
                                    }
                                }
                            } else null,
                            webpMode = webpMode,
                            onWebpModeChange = { m ->
                                webpMode = m
                                prefs.webpMode = m
                                // 与设置页一致：自动档内置判别，智能提示成死开关，一并关掉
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
                            Text("还没有选择图片", style = MaterialTheme.typography.titleMedium)
                            val emptyHint = vm.message
                                ?: if (compactMode) null
                                else "点击下方「文件」从相册多选，或「文件夹」整目录导入"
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
                                        "长按列表项多选 · 拖右侧把手排序 · 顶栏「排序」自动排列"
                                    } else {
                                        "顶栏「排序」可自动排列"
                                    }) + "\n当前：${if (engine == 0) "图压模式" else "系统模式"}（长按上方「图压/系统」看区别）",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.75f),
                                    textAlign = TextAlign.Center,
                                    modifier = Modifier.padding(top = 10.dp)
                                )
                            }
                        }
                    }
                } else {
                    // 上一批的结果摘要：只在跑完之后出现，不占运行时的位置
                    if (!vm.running) {
                        vm.lastResult?.let { r ->
                            item { ReportCard(r) }
                        }
                    }
                    itemsIndexed(vm.items, key = { _, it -> it.key }) { index, item ->
                        ItemRow(
                            modifier = Modifier.animateItem(),
                            item = item,
                            showThumb = showThumb,
                            showMeta = showMeta,
                            previewEnabled = tapPreview,
                            selecting = selecting,
                            selected = item.key in selected,
                            longPressEnabled = multiSelect && !vm.running,
                            // 并发时逐张进度不成立（核心库进度是进程级单一值），关闭
                            progressEnabled = itemProgress && !vm.parallelActive,
                            dragEnabled = selecting && !vm.running,
                            dragging = item.key == draggingKey,
                            rowHeightPx = rowHeightPx,
                            onDragStart = {
                                draggingKey = item.key
                                dragY.floatValue = 0f
                            },
                            onDragDelta = { dy ->
                                dragY.floatValue += dy
                                val rh = rowHeightPx.floatValue
                                if (rh > 0f) {
                                    val from = vm.items.indexOfFirst { it.key == item.key }
                                    if (from >= 0) {
                                        // 累积位移换算成跨越的行数，一次只挪一行，手感稳
                                        val step = (dragY.floatValue / rh).toInt()
                                        if (step != 0) {
                                            val to = (from + step).coerceIn(0, vm.items.lastIndex)
                                            if (to != from) {
                                                vm.moveItem(from, to)
                                                dragY.floatValue -= step * rh
                                                haptic.performHapticFeedback(
                                                    HapticFeedbackType.LongPress
                                                )
                                            } else {
                                                dragY.floatValue = 0f
                                            }
                                        }
                                    }
                                }
                            },
                            onDragEnd = {
                                draggingKey = null
                                dragY.floatValue = 0f
                            },
                            onClick = {
                                if (selecting) toggleSelect(item.key) else previewItem = item
                            },
                            onLongClick = {
                                if (!selecting) selecting = true
                                toggleSelect(item.key)
                            },
                            onRemove = { vm.remove(index) }
                        )
                        HorizontalDivider(color = MaterialTheme.colorScheme.surfaceVariant)
                    }
                }
            }

                // 回顶：只在参数区滚走之后出现，位置避开底部的操作区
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
                                contentDescription = "回到顶部",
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
 * 顶栏：左标题、右清空，中间空档放实时状态。
 * 已选张数和完成信息都在这儿，底部操作区不再被结果文本顶高。
 * 多选模式下右侧换成「全选 / 反选 / 删除 / 取消」，中间显示已勾选张数。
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
    val result = vm.lastResult
    var sortExpanded by remember { mutableStateOf(false) }
    val status = when {
        vm.stopping -> "中止中… ${vm.finished}/${vm.items.size}"
        vm.running -> "处理中 ${vm.finished}/${vm.items.size}"
        result != null -> result.line()
        else -> null
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 20.dp, end = 8.dp, top = 12.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (!selecting) {
            Text("图压", style = MaterialTheme.typography.headlineSmall)
        }
        Column(
            modifier = Modifier.weight(1f).padding(start = if (selecting) 0.dp else 14.dp),
            verticalArrangement = Arrangement.Center
        ) {
            if (selecting) {
                if (!compact || selectedCount > 0) {
                    Text(
                        if (selectedCount > 0) "已选 $selectedCount 张" else "拖动右侧把手排序 · 勾选后删除",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            } else {
                if (vm.items.isNotEmpty()) {
                    Text(
                        "已选 ${vm.items.size} 张",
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
            TextButton(onClick = onSelectAll, contentPadding = barPad) { Text("全选") }
            TextButton(onClick = onInvertSelect, contentPadding = barPad) { Text("反选") }
            TextButton(onClick = onDeleteSelected, enabled = selectedCount > 0, contentPadding = barPad) {
                Text(
                    "删除",
                    color = if (selectedCount > 0) {
                        MaterialTheme.colorScheme.error
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
                    }
                )
            }
            TextButton(onClick = onCancelSelect, contentPadding = barPad) { Text("取消") }
        } else if (vm.items.isNotEmpty() && !vm.running) {
            // 有失败项时给个「只重跑这些」的入口，省得整批返工
            if (failedCount > 0) {
                TextButton(onClick = onRetry) { Text("重试 $failedCount") }
            }
            Box {
                TextButton(onClick = { sortExpanded = true }) { Text("排序") }
                DropdownMenu(
                    expanded = sortExpanded,
                    onDismissRequest = { sortExpanded = false }
                ) {
                    SortMode.entries.forEach { mode ->
                        DropdownMenuItem(
                            text = { Text(mode.label) },
                            onClick = {
                                sortExpanded = false
                                onSort(mode)
                            }
                        )
                    }
                }
            }
            TextButton(onClick = vm::clear) { Text("清空") }
        }
    }
}

private fun Result.line(): String = buildString {
    if (cancelled) append("已中止　")
    append("完成 $done")
    if (skipped > 0) append(" · 跳过 $skipped")
    if (failed > 0) append(" · 失败 $failed")
    append(" · 省 ${fmtSize(savedBytes)}")
}

/** 报告文本：给剪贴板用的纯文本，一行一眼能看清 */
private fun Result.reportText(): String = buildString {
    append("图压")
    if (cancelled) append("（已中止）")
    append("：完成 ")
    append(done)
    append(" 张")
    if (skipped > 0) {
        append("，跳过 ")
        append(skipped)
    }
    if (failed > 0) {
        append("，失败 ")
        append(failed)
    }
    if (srcBytes > 0 && outBytes > 0) {
        append("\n体积 ")
        append(fmtSize(srcBytes))
        append(" → ")
        append(fmtSize(outBytes))
        append("（${ratioPct}%）")
    }
    append("\n节省 ")
    append(fmtSize(savedBytes))
    if (elapsedMs > 0) {
        append("，用时 ")
        append(String.format(Locale.US, "%.1f", elapsedMs / 1000.0))
        append(" 秒")
    }
    if (outDir.isNotEmpty()) {
        append("\n输出目录 ")
        append(outDir)
    }
}

/**
 * 上一批的结果摘要。
 *
 * 顶部状态栏只有一行字，装不下「原始总量 / 输出总量 / 耗时」，
 * 这里补一份能对账的版本，并可一键复制出去。
 */
@Composable
private fun ReportCard(r: Result) {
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
                        if (r.cancelled) append("已中止 · ")
                        append("完成 ${r.done} 张")
                        if (r.skipped > 0) append(" · 跳过 ${r.skipped}")
                        if (r.failed > 0) append(" · 失败 ${r.failed}")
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
                            append("省 ")
                            append(fmtSize(r.savedBytes))
                        }
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 2.dp)
                )
                if (r.elapsedMs > 0) {
                    Text(
                        String.format(Locale.US, "用时 %.1f 秒", r.elapsedMs / 1000.0),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.75f),
                        modifier = Modifier.padding(top = 1.dp)
                    )
                }
            }
            TextButton(
                onClick = {
                    clip.setText(AnnotatedString(r.reportText()))
                    copied = true
                }
            ) { Text(if (copied) "已复制" else "复制") }
        }
    }
}

/** 格式建议条：只提示、不擅自改参数，用户点「应用」才切过去 */
@Composable
private fun SuggestionBanner(s: Suggestion, compact: Boolean, onApply: () -> Unit) {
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
                    "检测到 ${s.graphicCount} 张截图/图形",
                    style = MaterialTheme.typography.labelLarge
                )
                if (!compact) {
                    Text(
                        "这类图用无损更划算：体积更小，文字边缘不糊",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            TextButton(onClick = onApply) { Text("应用") }
        }
    }
}

/** 对应 1.9 主界面的格式 / 质量 / 最大尺寸 / 最大文件大小。 */
@Composable
internal fun ParamsBody(
    params: Params,
    compact: Boolean = false,
    presets: List<Preset> = emptyList(),
    showActions: Boolean = true,
    /** 预设编辑里不需要尺寸模式：预设固定按「宽×高」存 */
    edgeModes: Boolean = true,
    /** 编码引擎二选一；仅主页传入。预设编辑器不传，伪装左侧的引擎选择就不出现 */
    engine: Int = 0,
    onEngineChange: ((Int) -> Unit)? = null,
    onEngineLongClick: (() -> Unit)? = null,
    /** 伪装后缀开关；仅主页传入。预设编辑器不传，标题右侧的开关就不出现 */
    keepOriginalExt: Boolean = false,
    onKeepOriginalExtChange: ((Boolean) -> Unit)? = null,
    /** 删原文件入口；仅主页在列表里有文件夹导入的原图时传入 */
    onDeleteOriginals: (() -> Unit)? = null,
    /** WebP 编码模式；仅主页传入。预设编辑器不传，上面的快捷行就不会出现 */
    webpMode: Int = 0,
    onWebpModeChange: ((Int) -> Unit)? = null,
    onApply: (Params) -> Unit
) {
    var qualityText by remember { mutableStateOf(params.quality.toString()) }
    var wText by remember { mutableStateOf(if (params.maxW > 0) "${params.maxW}" else "") }
    var hText by remember { mutableStateOf(if (params.maxH > 0) "${params.maxH}" else "") }
    var kbText by remember { mutableStateOf(if (params.targetKB > 0) "${params.targetKB}" else "") }
    // 长边/短边与百分比各记各的，来回切模式时不用重新输入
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

    // 屏幕物理像素宽。缩到这个宽度后，在手机上放大看也不会更清楚，
    // 再往上留像素纯属浪费体积。
    val screenW = (LocalConfiguration.current.screenWidthDp * LocalDensity.current.density).roundToInt()

    // 预设和智能建议会一次性覆盖整套参数，输入框必须跟着变。
    // 只在「显示值与参数值不等价」时回写，用户正在输入时不会被打断光标。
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
    // 切模式时把该模式记着的值回填，避免「长边 1920」在框里显示成旧的宽高
    LaunchedEffect(params.edgeMode) {
        when (params.edgeMode) {
            in 1..2 -> if (params.edgeValue > 0) edgeText = "${params.edgeValue}"
            3 -> if (params.edgeValue in 1..100) pctText = "${params.edgeValue}"
        }
    }

    Column(Modifier.fillMaxWidth()) {
        // 引擎二选一 + 伪装：单独一行，位于「输出格式」上方；仅主页传入回调时显示。
        if (onEngineChange != null || onKeepOriginalExtChange != null) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                if (onEngineChange != null) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        EngineChip(
                            label = "图压",
                            selected = engine == 0,
                            onClick = { onEngineChange(0) },
                            onLongClick = onEngineLongClick
                        )
                        EngineChip(
                            label = "系统",
                            selected = engine == 1,
                            onClick = { onEngineChange(1) },
                            onLongClick = onEngineLongClick
                        )
                    }
                }
                // 伪装后缀：实际按目标格式编码，文件名仍保留原扩展名（.jpg 仍叫 .jpg），
                // 用于把转换结果原地替换回原文件夹。预设编辑器不传回调 → 不显示。
                if (onKeepOriginalExtChange != null) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        // 删原文件：红字、字号与「伪装」一致，外面套 TextButton 保证
                        // 触控区是标准按钮尺寸（至少 48dp），不会因为字小点不中。
                        if (onDeleteOriginals != null) {
                            TextButton(
                                onClick = onDeleteOriginals,
                                contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp),
                                modifier = Modifier.heightIn(min = 40.dp)
                            ) {
                                Text(
                                    "删原文件",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.error
                                )
                            }
                        }
                        Text(
                            "伪装",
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
        // 输出格式：恢复标准两行结构——标题独占一行、四个按钮在下一行夹着，
        // 避免标题与 Chip 同行时基线不齐、文字看起来歪。
        Text("输出格式", style = MaterialTheme.typography.labelLarge)
        Row(
            Modifier.fillMaxWidth().padding(top = 2.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            FORMAT_OPTIONS.forEach { (value, label) ->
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

        Text("最大文件大小", style = MaterialTheme.typography.labelLarge)
        NumField(
            kbText,
            "留空不限",
            Modifier.fillMaxWidth().padding(top = 2.dp),
            "KB"
        ) { t ->
            kbText = t
            onApply(params.copy(targetKB = t.toIntOrNull()?.coerceAtLeast(0) ?: 0))
        }
        if (!compact) {
            Text(
                "先降质量，仍超标才缩尺寸；仅对 JPG / WEBP 生效",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 2.dp)
            )
        }

        Spacer(Modifier.height(5.dp))

        Text("图片质量", style = MaterialTheme.typography.labelLarge)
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
                "数值越高画质越好、体积越大",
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
                "最大尺寸",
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
            // 宽高分别限制：原来的行为，两个框各自留空表示该方向不限
            0 -> Row(
                Modifier.fillMaxWidth().padding(top = 2.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.Bottom
            ) {
                NumField(wText, "宽度", Modifier.weight(1f)) { t ->
                    wText = t
                    onApply(params.copy(maxW = t.toIntOrNull()?.coerceAtLeast(0) ?: 0))
                }
                Text(
                    "×",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(bottom = 3.dp)
                )
                NumField(hText, "高度", Modifier.weight(1f)) { t ->
                    hText = t
                    onApply(params.copy(maxH = t.toIntOrNull()?.coerceAtLeast(0) ?: 0))
                }
            }

            // 长边 / 短边：一个数就够，横竖图各自规矩
            1, 2 -> NumField(
                edgeText,
                if (mode == 1) "长边像素" else "短边像素",
                Modifier.fillMaxWidth().padding(top = 2.dp),
                "px"
            ) { t ->
                edgeText = t
                onApply(params.copy(edgeValue = t.toIntOrNull()?.coerceAtLeast(0) ?: 0))
            }

            else -> NumField(
                pctText,
                "百分比",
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
                    1 -> "长边不超过该值，等比缩小；小图不会被放大"
                    2 -> "短边不超过该值，等比缩小；适合统一缩略图尺寸"
                    3 -> "按原图比例缩小到该百分比，100% 等于原尺寸"
                    else -> "超过该尺寸的等比缩小，小图不会被放大；留空表示不限"
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 2.dp)
            )
        }

        if (showActions) {
            Spacer(Modifier.height(6.dp))

            // 四个等宽按钮挤在一行，默认 24dp 的横向内边距会把字切掉，
            // 收窄到 4dp，再让文字按可用宽度自动缩字号，长预设名也不会变成「屏…」
            // vertical 收到 3dp（默认 8dp）：按钮自适应文字高度、整体变矮，
            // 但用 contentPadding 而非固定 height，文字不会被裁切变形。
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
                        // 重置回到出厂默认：WEBP + 质量 80 + 不限尺寸
                        onApply(
                            params.copy(
                                quality = 80, maxW = 0, maxH = 0, targetKB = 0,
                                format = 3, edgeMode = 0, edgeValue = 0
                            )
                        )
                    },
                    contentPadding = btnPad,
                    modifier = Modifier.weight(1f)
                ) {
                    Text("重置", maxLines = 1, softWrap = false, autoSize = btnAutoSize)
                }

                // 两个预设按钮，内容在设置里改；点一下整套参数覆盖过去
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

                // 放在 1920 右边：一键把最大宽设成当前屏幕物理像素宽，
                // 手机上看图再放大也没有额外细节，这之后的像素都是白留
                OutlinedButton(
                    onClick = {
                        wText = screenW.toString()
                        hText = ""
                        onApply(params.copy(maxW = screenW, maxH = 0, edgeMode = 0, edgeValue = 0))
                    },
                    contentPadding = btnPad,
                    modifier = Modifier.weight(1f)
                ) {
                    Text("屏幕", maxLines = 1, softWrap = false, autoSize = btnAutoSize)
                }
            }

            // WebP 编码模式快捷切换：仅「图压模式 + 输出 WEBP」时显示。
            // 系统模式走 Android 原生 ImageDecoder + Bitmap.compress，无 method/sharp_yuv/
            // 近无损/无损这些细控，webpMode 对它完全不生效，显示出来只会误导，故隐藏。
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
 * 尺寸模式：宽×高 / 长边 / 短边 / 百分比。
 *
 * 做成四个小胶囊塞进「最大尺寸」标题右边，不额外占一整行——
 * 参数区已经够长了，再多一行会把列表挤下去。
 */
@Composable
private fun EdgeModeChips(selected: Int, onSelect: (Int) -> Unit) {
    val labels = listOf("宽高", "长边", "短边", "%")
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

/** 参数输入框：只有一条底线，行高比 OutlinedTextField 矮一半，三个框并排时更紧凑。 */
@Composable
private fun NumField(
    value: String,
    hint: String,
    modifier: Modifier = Modifier,
    trailing: String? = null,
    onChange: (String) -> Unit
) {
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
            // 键盘弹起后面板被压矮，靠下的输入框会落到可视区外。
            // 聚焦时主动滚进来，免得刚点开就被键盘埋掉。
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
    progressEnabled: Boolean,
    dragEnabled: Boolean,
    dragging: Boolean,
    rowHeightPx: MutableFloatState,
    onDragStart: () -> Unit,
    onDragDelta: (Float) -> Unit,
    onDragEnd: () -> Unit,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onRemove: () -> Unit
) {
    val haptic = LocalHapticFeedback.current
    val bg = when {
        dragging -> MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.6f)
        selected -> MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)
        else -> Color.Transparent
    }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .onSizeChanged { rowHeightPx.floatValue = it.height.toFloat() }
            .background(bg)
            .combinedClickable(
                enabled = selecting || previewEnabled || longPressEnabled,
                onClick = onClick,
                onLongClick = {
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    onLongClick()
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
                modifier = Modifier.padding(end = 10.dp)
            )
        } else if (showThumb) {
            Thumbnail(item)
        }
        Column(
            Modifier
                .weight(1f)
                .padding(start = if (showThumb && !selecting) 12.dp else 0.dp)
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
                            // 成功项也可能带一句说明（EXIF/编辑记录这类「能用但有代价」的信息）
                            item.note?.let { append("  ·  $it") }
                        }
                        ItemState.Skipped ->
                            append("  →  ${item.note ?: "已跳过"}")
                        ItemState.Failed ->
                            append("  →  ${item.note ?: "失败"}")
                        ItemState.Running -> append("  →  处理中…")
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
            // 慢图（>3s）才出进度条，秒过的小图不会闪一下
            if (item.state == ItemState.Running) {
                ItemProgress(progressEnabled)
            }
        }
        if (dragEnabled) {
            // 多选态：右侧拖动把手。pointerInput 用 key 无关的稳定配置，
            // 位移交给外层换算成行跨越，避免把手因重组中断手势。
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(
                        if (dragging) MaterialTheme.colorScheme.primaryContainer
                        else Color.Transparent
                    )
                    .pointerInput(Unit) {
                        detectDragGestures(
                            onDragStart = { onDragStart() },
                            onDrag = { change, delta ->
                                change.consume()
                                onDragDelta(delta.y)
                            },
                            onDragEnd = { onDragEnd() },
                            onDragCancel = { onDragEnd() }
                        )
                    },
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    painterResource(R.drawable.ic_drag_handle),
                    contentDescription = "拖动排序",
                    modifier = Modifier.size(22.dp),
                    tint = if (dragging) MaterialTheme.colorScheme.primary
                           else MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        } else if (item.state == ItemState.Pending) {
            TextButton(onClick = onRemove) { Text("移除") }
        }
    }
}

/**
 * 单张进度：从这一行进入 Running 开始计时，超过 3 秒才显示。
 *
 * 进度值来自核心库的阶段标记（解码/缩放/编码），丢给 JNI 轮询而不是回调，
 * 避免跨线程持有 JVM 引用。轮询间隔 200ms，开销可忽略。
 */
@Composable
private fun ItemProgress(enabled: Boolean) {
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

/** 全屏预览：黑底 Fit，点任意处或返回键关闭；解码限到 2048 长边，避免大图占满内存 */
@Composable
private fun PreviewDialog(item: Item, compare: Boolean, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val outPath = item.outPath?.takeIf { compare && it.isNotBlank() }

    var before by remember(item.key) { mutableStateOf<Decoded?>(null) }
    var after by remember(item.key, outPath) { mutableStateOf<Decoded?>(null) }
    // 分割线位置：0 = 全是输出，1 = 全是原图
    var frac by remember(item.key) { mutableFloatStateOf(0.5f) }
    // 1:1 检视：缩放瑕疵（文字边缘、天空渐变）必须放到 100% 才看得出来
    var zoom by remember(item.key) { mutableStateOf(false) }
    var panX by remember(item.key) { mutableFloatStateOf(0f) }
    var panY by remember(item.key) { mutableFloatStateOf(0f) }

    LaunchedEffect(item.key, outPath) {
        before = withContext(Dispatchers.IO) { decodePreview(context, item) }
        if (outPath != null) after = withContext(Dispatchers.IO) { decodePreviewFile(outPath) }
    }

    val split = outPath != null && before != null && after != null
    val dismissInteraction = remember { MutableInteractionSource() }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Box(Modifier.fillMaxSize().background(Color.Black)) {
            if (split) {
                Box(Modifier.fillMaxSize().padding(top = 56.dp, bottom = 16.dp)) {
                    // 底层画原图，上层把输出图裁到分割线右侧——
                    // 两张图尺寸/比例一致，所以边界严丝合缝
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
                        bitmap = after!!.bmp,
                        contentDescription = "输出",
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
                    // 拖动：未放大时横向滑动改分割线；放大后单指平移看细节
                    Box(
                        Modifier
                            .fillMaxSize()
                            .then(
                                if (zoom) Modifier else Modifier.clickable(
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
                    // 角标
                    Text(
                        "原图",
                        style = MaterialTheme.typography.labelSmall,
                        color = Color.White,
                        modifier = Modifier
                            .align(Alignment.TopStart)
                            .padding(start = 16.dp, top = 4.dp)
                    )
                    Text(
                        "输出 ${fmtSize(item.outSize)}",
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

            // 非对比模式下整屏都是「点一下就关」；对比模式下拖动层自己处理点击，
            // 这里再加一层会把拖动手势吃掉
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
                    if (split) {
                        Text(
                            "左右拖动对比 · ${item.metaLabel.ifEmpty { fmtSize(item.srcSize) }}",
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
                    Text(if (zoom) "适应" else "1:1", color = Color.White)
                }
                TextButton(onClick = onDismiss) {
                    Text("关闭", color = Color.White)
                }
            }

            if (before == null) {
                Text(
                    "正在加载…",
                    style = MaterialTheme.typography.bodyMedium,
                    color = Color.White.copy(alpha = 0.7f),
                    modifier = Modifier.align(Alignment.Center)
                )
            }

            // 底部一条事实栏：改前改后的像素与体积，比只看画面更能判断值不值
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

/** 解码结果带上真实像素尺寸：预览里的「改前/改后」对比要能看到尺寸变化 */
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
    val density = LocalDensity.current
    // 一倍行高用列表项实测高度；列表还没量到时退回 56dp，空列表本来也无需清空。
    val swipePx = clearSwipePx.takeIf { it > 0f } ?: with(density) { 56.dp.toPx() }
    // 键盘弹起时只有这一条操作区浮到键盘上方；底栏由 Scaffold 收起，不跟着挤。
    // imePadding 放在 Surface 外，浮起来后下方露的是页面背景，像一条悬浮工具条。
    Surface(
        modifier = Modifier.imePadding(),
        color = MaterialTheme.colorScheme.surface,
        tonalElevation = 0.dp
    ) {
        Column(Modifier.fillMaxWidth()) {
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {

                // 进度只在跑的时候出现，不参与常态布局
                if (vm.running) {
                    val total = vm.items.size.coerceAtLeast(1)
                    LinearProgressIndicator(
                        progress = { vm.finished.toFloat() / total },
                        modifier = Modifier.fillMaxWidth().height(4.dp)
                    )
                }

                // 参数摘要条已移除，这排按钮直接顶到分割线下，高度全给列表
                Row(
                    Modifier.fillMaxWidth().padding(top = if (vm.running) 12.dp else 0.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    if (vm.running) {
                        OutlinedButton(
                            onClick = vm::cancel,
                            enabled = !vm.stopping,
                            modifier = Modifier.weight(1f).height(40.dp)
                        ) { Text(if (vm.stopping) "中止中…" else "中止") }
                        // 一张两亿像素的图能卡半分钟，整体中止太浪费已完成的部分，
                        // 单独跳过当前这张更实用。但并行时核心库的跳过是进程级单一标志，
                        // 无法只作用于某一张（会误伤同时在跑的其它图），故并发时隐藏。
                        if (!vm.parallelActive && !vm.stopping) {
                            OutlinedButton(
                                onClick = vm::skipCurrent,
                                modifier = Modifier.weight(1f).height(40.dp)
                            ) { Text("跳过本张") }
                        }
                    } else {
                        // 添加来源一分为二：左半相册多选，右半整目录递归导入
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
                                // 按住「文件/文件夹」上滑超过一倍行高，松手清空列表。
                                // 普通点按不超过 touch slop，仍交给内部 clickable 打开选择器。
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
                                                vm.clear()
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
                                    "文件",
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
                                    "文件夹",
                                    style = MaterialTheme.typography.labelLarge,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                        }

                        Button(
                            onClick = onStart,
                            enabled = vm.items.isNotEmpty(),
                            modifier = Modifier.weight(1f).height(40.dp)
                        ) { Text("开始压缩") }
                    }
                }

                // 上滑清空是新手势，列表非空时给一行常驻说明，避免被当成列表自己消失。
                if (!vm.running && vm.items.isNotEmpty() && !compact) {
                    Text(
                        "按住「文件 / 文件夹」上滑一行松手：清空当前列表",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 6.dp)
                    )
                }

                if (needPermission && !compact) {
                    Text(
                        "未授权时写入可能失败",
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
