package cc.tpys

import android.content.pm.PackageManager
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowLeft
import androidx.compose.material.icons.filled.KeyboardArrowRight
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

private val SUFFIX_OPTIONS = listOf(
    0 to "源文件名",
    1 to "随机字符",
    2 to "日期时间",
    3 to "模板"
)

@Composable
fun SettingsScreen(
    prefs: Prefs,
    vm: MainViewModel,
    scrollState: ScrollState,
    barLabel: Boolean,
    compactMode: Boolean,
    onCompactModeChange: (Boolean) -> Unit,
    onBarLabelChange: (Boolean) -> Unit,
    themeMode: Int,
    paletteId: String,
    onThemeModeChange: (Int) -> Unit,
    onPaletteChange: (String) -> Unit
) {
    val context = LocalContext.current

    var keepAlive by remember { mutableStateOf(prefs.keepAlive) }
    var notifyDone by remember { mutableStateOf(prefs.notifyDone) }
    var keepExif by remember { mutableStateOf(prefs.keepExif) }
    var keepIcc by remember { mutableStateOf(prefs.keepIcc) }
    var skipAnimated by remember { mutableStateOf(prefs.skipAnimated) }
    var skipHdr by remember { mutableStateOf(prefs.skipHdr) }
    var suffixMode by remember { mutableStateOf(prefs.suffixMode) }
    var nameTemplate by remember { mutableStateOf(prefs.outNameTemplate) }
    var rules by remember { mutableStateOf(prefs.rules) }
    var editingRule by remember { mutableStateOf<Rule?>(null) }
    var overwrite by remember { mutableStateOf(prefs.overwrite) }
    var showThumb by remember { mutableStateOf(prefs.showThumb) }
    var tapPreview by remember { mutableStateOf(prefs.tapPreview) }
    var multiSelect by remember { mutableStateOf(prefs.multiSelect) }
    var itemProgress by remember { mutableStateOf(prefs.itemProgress) }
    var parallel by remember { mutableStateOf(prefs.parallel) }
    var optPng by remember { mutableStateOf(prefs.optPng) }
    var webpMode by remember { mutableStateOf(prefs.webpMode) }
    var webpMethod by remember { mutableStateOf(prefs.webpMethod) }
    var sharpYuv by remember { mutableStateOf(prefs.sharpYuv) }
    var skipSmallWebp by remember { mutableStateOf(prefs.skipSmallWebp) }
    var showMeta by remember { mutableStateOf(prefs.showMeta) }
    var comparePreview by remember { mutableStateOf(prefs.comparePreview) }
    var batchDir by remember { mutableStateOf(prefs.batchDir) }
    var smartSuggest by remember { mutableStateOf(prefs.smartSuggest) }
    var preset1 by remember { mutableStateOf(prefs.preset1) }
    var preset2 by remember { mutableStateOf(prefs.preset2) }
    var editingPreset by remember { mutableStateOf(0) }
    var permGranted by remember { mutableStateOf(Storage.hasAllFilesAccess()) }
    var batteryFree by remember { mutableStateOf(Storage.isIgnoringBatteryOptimizations(context)) }
    var showDirDialog by remember { mutableStateOf(false) }
    var outPath by remember { mutableStateOf(prefs.outDir) }
    // 非空表示已经统计完、等用户确认清空
    var pendingClear by remember { mutableStateOf<Storage.DirStat?>(null) }
    var clearing by remember { mutableStateOf(false) }
    // 「关于」区两个点击弹窗：应用版本明细 / 核心库全部依赖版本与构建日期
    var showAbout by remember { mutableStateOf(false) }
    var showLibs by remember { mutableStateOf(false) }
    var showLog by remember { mutableStateOf(false) }
    var logText by remember { mutableStateOf("") }
    var logToast by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    // 导出日志：用系统「保存到文件」，不需要任何存储权限，用户自己选位置
    val logExport = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("text/plain")
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch(Dispatchers.IO) {
            val ok = runCatching {
                context.contentResolver.openOutputStream(uri)?.use { out ->
                    out.write(AppLog.read().toByteArray(Charsets.UTF_8))
                } ?: error("无法打开目标文件")
            }.isSuccess
            logToast = if (ok) "日志已导出" else "导出失败，请重试"
        }
    }

    val chipColors = FilterChipDefaults.filterChipColors(
        selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
        selectedLabelColor = MaterialTheme.colorScheme.primary
    )

    // 达到 4 项的分类收进二级整页；主设置页只留入口，避免一屏堆太长。
    // 二级页共用一条滚动条；记住从主页进入时的位置，返回时恢复。
    var pageStack by remember { mutableStateOf<List<String>>(emptyList()) }
    val scrollMemory = remember { mutableMapOf<String, Int>() }
    var pendingScroll by remember { mutableStateOf<Int?>(null) }
    fun currentPageKey() = pageStack.lastOrNull() ?: "root"
    fun openPage(name: String) {
        scrollMemory[currentPageKey()] = scrollState.value
        pageStack = pageStack + name
        pendingScroll = 0
    }
    fun closePage() {
        if (pageStack.isEmpty()) return
        pageStack = pageStack.dropLast(1)
        pendingScroll = scrollMemory[pageStack.lastOrNull() ?: "root"] ?: 0
    }
    // 页面内容换完、量到新的 maxValue 后再恢复，避免被旧页面的滚动上限夹住。
    LaunchedEffect(pageStack) {
        val target = pendingScroll ?: return@LaunchedEffect
        withFrameNanos { }
        scrollState.scrollTo(target.coerceIn(0, scrollState.maxValue))
        pendingScroll = null
    }
    BackHandler(enabled = pageStack.isNotEmpty()) { closePage() }

    val listSection: @Composable () -> Unit = {
        SwitchRow(
            title = "显示缩略图",
            desc = "关闭后每行不再解码图片，列表更紧凑、更省内存",
            checked = showThumb
        ) {
            showThumb = it
            prefs.showThumb = it
        }

        SwitchRow(
            title = "显示尺寸与格式",
            desc = "列表副标题加「4000×3000 · JPG」，一眼看出值不值得压",
            checked = showMeta
        ) {
            showMeta = it
            prefs.showMeta = it
        }

        SwitchRow(
            title = "点击预览",
            desc = "点击列表项全屏查看原图",
            checked = tapPreview
        ) {
            tapPreview = it
            prefs.tapPreview = it
            // 联动：关掉预览后「左右对比」成了死开关，自动一并关闭并置灰
            if (!it && comparePreview) {
                comparePreview = false
                prefs.comparePreview = false
            }
        }

        SwitchRow(
            title = "预览对比",
            desc = if (tapPreview) {
                "已压缩的图，预览时左右拖动对比原图与输出"
            } else {
                "需先开启「点击预览」"
            },
            checked = comparePreview,
            enabled = tapPreview
        ) {
            comparePreview = it
            prefs.comparePreview = it
        }

        SwitchRow(
            title = "长按多选删除",
            desc = "长按列表项进入多选，勾选后从顶栏删除",
            checked = multiSelect
        ) {
            multiSelect = it
            prefs.multiSelect = it
        }

        SwitchRow(
            title = "单张处理进度",
            desc = if (parallel) {
                "多路并行时该功能自动停用；串行或关掉并行后，单张超 3 秒才显示进度条"
            } else {
                "单张超过 3 秒才显示进度条与耗时，快图不闪"
            },
            checked = itemProgress
        ) {
            itemProgress = it
            prefs.itemProgress = it
        }
    }
    val webpSection: @Composable () -> Unit = {
        Text(
            when (webpMode) {
                2 -> "无损：像素完全一致，适合截图/图标；照片体积会明显变大，质量与体积上限失效"
                1 -> "近无损：画面几乎一致、比无损小得多，适合截图/文字；仍吃质量与体积上限"
                3 -> "自动：逐张判别内容，截图/文字走近无损、照片走有损；体积异常时自动回退有损。" +
                    "质量仍作为有损档的基准；注意 sharp_yuv 只在判成有损的照片上生效，截图/插图走近无损时会被忽略"
                else -> "有损：按质量压缩，适合照片；下面可调质量与体积上限"
            },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 2.dp)
        )
        // 与主页共用同一套按钮：点哪儿都写回 prefs.webpMode，两处即时同步
        WebpModeChips(selected = webpMode, onSelect = { m ->
            webpMode = m
            prefs.webpMode = m
            // 自动档已内置内容判别，「智能格式建议」的手动提示成为死开关，自动关闭
            if (m == 3 && smartSuggest) {
                smartSuggest = false
                prefs.smartSuggest = false
            }
        }, modifier = Modifier.padding(top = 8.dp))

        Text(
            "编码力度（method）",
            style = MaterialTheme.typography.labelLarge,
            modifier = Modifier.padding(top = 8.dp)
        )
        Row(
            Modifier.fillMaxWidth().padding(top = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            FilterChip(
                selected = webpMethod == 4,
                onClick = { webpMethod = 4; prefs.webpMethod = 4 },
                label = { Text("m4 均衡") },
                colors = chipColors
            )
            FilterChip(
                selected = webpMethod == 6,
                onClick = {
                    webpMethod = 6
                    prefs.webpMethod = 6
                    Toast.makeText(context, "m6：实测慢约 7 倍，体积只再小约 4%；批量不建议", Toast.LENGTH_LONG).show()
                },
                label = { Text("m6 强力") },
                colors = chipColors
            )
        }
        Text(
            "实测（38 张约 1 MP 的 PNG，四路并行，q80）：m4 用 2.8 秒 / 5.3 MB，m6 用 19.4 秒 / 5.1 MB" +
                "——慢 7 倍，体积只小 4%。并行提速靠多核算力，m6 每张已把 CPU 吃满，" +
                "四路并行几乎帮不上忙，所以差距被放大到 7 倍。m6 只适合少量大图慢慢压。",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 2.dp)
        )

        SwitchRow(
            title = "锐利色彩转换（sharp_yuv）",
            desc = if (webpMode == 0) {
                "改进彩色图的 RGB→YUV 色度转换，彩色文字/细线等边缘更干净；正文照片提升很小、" +
                    "体积略增、编码变慢约一倍。纯黑白/灰度图没有色度信息，开关输出完全相同（正常现象）。" +
                    "仅「有损」档生效"
            } else if (webpMode == 3) {
                "自动档逐张判别：彩色照片判为有损时生效；截图/图形判为近无损、或纯灰度图时会被忽略，" +
                    "输出与关闭完全相同"
            } else {
                "⚠ 当前「${if (webpMode == 1) "近无损" else "无损"}」档 libwebp 不走有损色度转换，" +
                    "sharp_yuv 不生效，输出与关闭完全相同。要用它请切到「有损·质量」"
            },
            checked = sharpYuv
        ) {
            sharpYuv = it
            prefs.sharpYuv = it
            if (it && webpMode != 0) {
                Toast.makeText(
                    context,
                    "sharp_yuv 仅在「有损·质量」档生效；当前档位下输出不会有任何变化",
                    Toast.LENGTH_LONG
                ).show()
            } else if (it) {
                Toast.makeText(
                    context,
                    "对有色图生效，体积可能略增；纯灰度图不会有变化",
                    Toast.LENGTH_LONG
                ).show()
            }
        }

        SwitchRow(
            title = "小图跳过转 WebP",
            desc = "原 JPG/PNG 小于 50KB 就不转换，原样复制到输出目录；这类图已被压得很狠，再转只会二次损失",
            checked = skipSmallWebp
        ) {
            skipSmallWebp = it
            prefs.skipSmallWebp = it
        }

        SwitchRow(
            title = "智能格式建议",
            desc = if (webpMode == 3) {
                "自动模式已内置内容判别，无需此提示；切回手动模式后可重新开启"
            } else {
                "批量导入截图/图形时，在参数面板顶部提示改用无损"
            },
            checked = smartSuggest && webpMode != 3,
            enabled = webpMode != 3
        ) {
            smartSuggest = it
            prefs.smartSuggest = it
        }
    }
    val permissionSection: @Composable () -> Unit = {

        PermissionRow(
            label = "所有文件访问权限",
            detail = if (permGranted) "已授权，可写任意目录" else "未授权，无法写入任意目录",
            ok = permGranted,
            buttonText = if (permGranted) "重新授权" else "去授权"
        ) { Storage.openAllFilesSettings(context) }

        PermissionRow(
            label = "忽略电池优化",
            detail = if (batteryFree) {
                "已加入白名单，后台不易被掐"
            } else {
                "未加入白名单，长时间压缩可能被系统中断"
            },
            ok = batteryFree,
            buttonText = if (batteryFree) "查看" else "去设置"
        ) {
            Storage.requestIgnoreBatteryOptimizations(context)
            batteryFree = Storage.isIgnoringBatteryOptimizations(context)
        }

        SwitchRow(
            title = "完成后通知",
            desc = "压缩结束后在通知栏保留结果；关闭后不提醒",
            checked = notifyDone
        ) {
            notifyDone = it
            prefs.notifyDone = it
        }

        SwitchRow(
            title = "压缩时保持前台服务",
            desc = "Android 15 起前台服务每日有累计时长上限",
            checked = keepAlive
        ) {
            keepAlive = it
            prefs.keepAlive = it
        }
    }

    val interfaceSection: @Composable () -> Unit = {
        SectionTitle("底栏显示")
        Row(
            Modifier.fillMaxWidth().padding(top = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            FilterChip(
                selected = barLabel,
                onClick = { onBarLabelChange(true) },
                label = { Text("图标 + 文字") },
                colors = chipColors
            )
            FilterChip(
                selected = !barLabel,
                onClick = { onBarLabelChange(false) },
                label = { Text("仅图标") },
                colors = chipColors
            )
        }

        Divider()

        SectionTitle("列表")
        listSection()

        Divider()

        SwitchRow(
            title = "简洁模式",
            desc = "隐藏主页的说明性小字；操作、状态和结果数据保留",
            checked = compactMode
        ) { onCompactModeChange(it) }

        Divider()

        SectionTitle("预设按钮")
        Text(
            "压缩参数面板右侧的两个按钮，点一下就用预设整套覆盖当前参数",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        PresetRow(preset1) { editingPreset = 1 }
        PresetRow(preset2) { editingPreset = 2 }
    }

    val imageSection: @Composable () -> Unit = {
        SectionTitle("跳过")
        SwitchRow(
            title = "跳过动图",
            desc = "GIF / 动态 WebP 重编码只会留下第一帧，默认不处理",
            checked = skipAnimated
        ) {
            skipAnimated = it
            prefs.skipAnimated = it
        }

        SwitchRow(
            title = "跳过 HDR 照片",
            desc = "Ultra HDR 的增益图存在 APP2 里，重编码只保主图，HDR 层会整个丢掉",
            checked = skipHdr
        ) {
            skipHdr = it
            prefs.skipHdr = it
        }

        Divider()

        SectionTitle("性能")
        SwitchRow(
            title = "并行加速",
            desc = if (parallel) {
                "小图最多 4 张同时压；按小→中→大分段跑，大图要等小图那批结束才轮到。" +
                    "更吃内存；真有两张以上同时跑时，逐张进度和「跳过本张」会自动隐藏。" +
                    "m6 强力档每张已吃满 CPU，并行几乎提不了速"
            } else {
                "已关闭：逐张串行，最省内存、行为最可预期，慢图可单独跳过"
            },
            checked = parallel
        ) {
            parallel = it
            prefs.parallel = it
        }

        Divider()

        SectionTitle("无损压缩")
        SwitchRow(
            title = "PNG 二次优化（oxipng）",
            desc = "输出 PNG 时再跑一遍无损优化，通常再小 5%–15%，稍慢",
            checked = optPng
        ) {
            optPng = it
            prefs.optPng = it
        }

        Divider()

        SectionTitle("WebP 编码模式")
        webpSection()
    }

    val section = pageStack.lastOrNull()
    Column(
        Modifier.fillMaxSize()
            .verticalScroll(scrollState)
            .padding(horizontal = 20.dp)
    ) {
        if (section != null) {
            SectionPageHeader(section, ::closePage)
            when (section) {
                "界面" -> interfaceSection()
                "图片处理" -> imageSection()
                "权限与保活" -> permissionSection()
            }
            Spacer(Modifier.height(32.dp))
        } else {
        Text(
            "设置",
            style = MaterialTheme.typography.headlineSmall,
            modifier = Modifier.padding(top = 14.dp, bottom = 6.dp)
        )

        SectionTitle("主题")
        Text(
            "明暗模式",
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.padding(top = 4.dp, bottom = 6.dp)
        )
        ThemeModeRow(selected = themeMode) {
            onThemeModeChange(it)
            prefs.themeMode = it
        }
        Text(
            "配色方案",
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.padding(top = 14.dp, bottom = 2.dp)
        )
        Text(
            "点一下立即生效，只换界面主色，不影响功能",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        PaletteGrid(selectedId = paletteId) {
            onPaletteChange(it)
            prefs.paletteId = it
        }

        Spacer(Modifier.height(10.dp))

        SectionTitle("界面")
        SectionEntry(
            summary = "底栏、列表、简洁模式与预设按钮",
            count = "4 项"
        ) { openPage("界面") }

        Spacer(Modifier.height(10.dp))

        SectionTitle("图片处理")
        SectionEntry(
            summary = "跳过、性能、无损压缩与 WebP 编码",
            count = "5 项"
        ) { openPage("图片处理") }

        Spacer(Modifier.height(10.dp))

        SectionTitle("输出目录")
        Text(
            prefs.outDir,
            style = MaterialTheme.typography.bodySmall,
            maxLines = 2,
            overflow = TextOverflow.MiddleEllipsis,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 4.dp)
        )
        Row(
            Modifier.padding(top = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OutlinedButton(
                onClick = {
                    outPath = prefs.outDir
                    showDirDialog = true
                }
            ) { Text("修改") }
            OutlinedButton(
                onClick = {
                    scope.launch {
                        val dir = File(prefs.outDir)
                        // 只挡执行，不在输入框上拦：先让用户看到为什么不行
                        if (!Storage.isSafeToClear(dir)) {
                            Toast.makeText(context, "该目录靠近存储根，不能一键清空", Toast.LENGTH_LONG)
                                .show()
                            return@launch
                        }
                        val st = withContext(Dispatchers.IO) { Storage.dirStat(dir) }
                        if (st.files == 0) {
                            Toast.makeText(context, "输出目录已经是空的", Toast.LENGTH_SHORT).show()
                        } else {
                            pendingClear = st
                        }
                    }
                },
                // 压缩进行中禁用：正写着的文件被删掉会得到半截文件
                enabled = !clearing && !vm.running,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.45f)),
                colors = ButtonDefaults.outlinedButtonColors(
                    contentColor = MaterialTheme.colorScheme.error
                )
            ) { Text(if (clearing) "清空中…" else "清空") }
        }

        SwitchRow(
            title = "按批次建子目录",
            desc = "每批输出到「图压/20261117_0607」，几百张也不会混在一起",
            checked = batchDir
        ) {
            batchDir = it
            prefs.batchDir = it
        }

        Spacer(Modifier.height(10.dp))

        SectionTitle("输出文件名")
        Row(
            Modifier.fillMaxWidth().padding(top = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            SUFFIX_OPTIONS.forEach { (value, label) ->
                FilterChip(
                    selected = suffixMode == value,
                    onClick = {
                        suffixMode = value
                        prefs.suffixMode = value
                    },
                    label = { Text(label, style = MaterialTheme.typography.labelMedium) },
                    colors = chipColors
                )
            }
        }
        Text(
            if (suffixMode == 0) {
                "沿用原文件名，输出格式改变时只换扩展名"
            } else if (suffixMode == 3) {
                "按模板生成，未写扩展名占位符时自动补当前输出格式"
            } else {
                "原名后追加 4 位随机字符或精确到秒的时间，同批多次输出不会互相覆盖"
            },
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 4.dp)
        )

        if (suffixMode == 3) {
            OutlinedTextField(
                value = nameTemplate,
                onValueChange = {
                    // 边输边存，切页/被杀也不丢；长度上限与核心侧一致（120）
                    nameTemplate = it.take(120)
                    prefs.outNameTemplate = nameTemplate
                },
                label = { Text("命名模板") },
                placeholder = { Text("{name}_{w}x{h}") },
                supportingText = {
                    Text("可用占位符：{name} {w} {h} {date} {time} {ext}")
                },
                singleLine = true,
                modifier = Modifier.fillMaxWidth().padding(top = 6.dp)
            )
            val preview = nameTemplate.ifBlank { "{name}" }
                .replace("{name}", "IMG_0001")
                .replace("{w}", "1920")
                .replace("{h}", "1080")
                .replace("{date}", "20261206")
                .replace("{time}", "153000")
                .replace("{ext}", "webp")
            Text(
                "示例：$preview",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(top = 4.dp)
            )
        }

        SwitchRow(
            title = "覆盖同名文件",
            desc = "关闭时自动加 (1)(2)，保留已有文件",
            checked = overwrite
        ) {
            overwrite = it
            prefs.overwrite = it
        }

        Spacer(Modifier.height(10.dp))

        SectionTitle("智能规则")
        Text(
            "按格式 / 体积 / 像素逐张换参数；从上到下匹配，只生效第一条",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 2.dp)
        )
        if (rules.isEmpty()) {
            Text(
                "还没有规则；不建规则时行为和现在完全一致",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 6.dp)
            )
        }
        rules.forEachIndexed { idx, r ->
            Row(
                Modifier.fillMaxWidth().padding(top = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        r.name.ifBlank { "规则 ${idx + 1}" },
                        style = MaterialTheme.typography.labelLarge
                    )
                    Text(
                        r.summary(),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                TextButton(onClick = { editingRule = r }) { Text("编辑") }
                Switch(
                    checked = r.enabled,
                    onCheckedChange = { on ->
                        rules = rules.map { if (it.id == r.id) it.copy(enabled = on) else it }
                        prefs.rules = rules
                    },
                    modifier = Modifier.scale(0.8f)
                )
            }
        }
        TextButton(onClick = { editingRule = Rule(name = "新规则") }, contentPadding = PaddingValues(0.dp)) {
            Text("＋ 新建规则")
        }

        Spacer(Modifier.height(10.dp))

        SectionTitle("拍摄信息")
        SwitchRow(
            title = "保留 EXIF",
            desc = "默认关闭以缩小体积（元数据是体积大头之一）；需要拍摄时间/机型/GPS 时再开启",
            checked = keepExif
        ) {
            keepExif = it
            prefs.keepExif = it
        }
        Text(
            "无论开关如何，竖拍照片的方向都会被校正到像素上，不会侧躺",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 2.dp)
        )

        SwitchRow(
            title = "保留色彩配置（ICC）",
            desc = "默认关闭以缩小体积；广色域照片（Display P3）请开启，否则颜色会发灰变淡",
            checked = keepIcc
        ) {
            keepIcc = it
            prefs.keepIcc = it
        }
        Text(
            "默认关闭可省 1~5 KB；若图片本身是 Display P3 等广色域，请开启以免偏色",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 2.dp)
        )
        Text(
            "灰度扫描件的印刷曲线（如 Dot Gain 15%）会自动换算成 sRGB，不受此开关影响",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 2.dp)
        )

        Spacer(Modifier.height(10.dp))

        SectionTitle("权限与保活")
        SectionEntry(
            summary = "文件权限、电池优化、完成通知与前台服务",
            count = "4 项"
        ) { openPage("权限与保活") }
        Spacer(Modifier.height(10.dp))

        SectionTitle("关于")
        // 两行都可点：应用版本给版本号/版本码，核心库给编进 so 的所有库版本与构建日期。
        // 明细统一由核心库 nativeLibs() 提供，编译期从 Cargo.lock 烘入，与实际依赖一致。
        InfoLine(
            "应用版本",
            "${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE}) · 点击看版本明细",
            onClick = { showAbout = true }
        )
        InfoLine(
            "核心库",
            ImageBridge.version() + " · 点击查看全部库版本",
            onClick = { showLibs = true }
        )

        // 直接查系统里这条权限有没有被授予，而不是写死一句话：
        // 哪天依赖库把 INTERNET 合并进清单，这里会立刻显示出来
        val hasInternet = remember {
            context.packageManager.checkPermission(
                android.Manifest.permission.INTERNET,
                context.packageName
            ) == PackageManager.PERMISSION_GRANTED
        }
        InfoLine(
            "网络权限",
            if (hasInternet) "已声明 INTERNET" else "无（未声明 INTERNET）",
            warn = hasInternet
        )
        Text(
            if (hasInternet) {
                "清单里出现了 INTERNET 权限，请检查依赖库"
            } else {
                "系统层面没有联网能力，所有网络请求都会被直接拒绝。图片只在本机读写，不上传、不统计、不检查更新。"
            },
            style = MaterialTheme.typography.labelSmall,
            color = if (hasInternet) {
                MaterialTheme.colorScheme.error
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            },
            modifier = Modifier.padding(top = 4.dp)
        )

        Divider()

        InfoLine(
            "运行日志",
            "查看或导出排查日志 · 点击打开",
            onClick = {
                logText = AppLog.read()
                showLog = true
            }
        )
        Text(
            "仅记录本机操作与结果，不含图片内容；日志保存在 App 私有目录，卸载即删除",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 4.dp)
        )

        Spacer(Modifier.height(32.dp))
        }
    }

    if (showDirDialog) {
        AlertDialog(
            onDismissRequest = { showDirDialog = false },
            title = { Text("输出目录") },
            text = {
                Column {
                    OutlinedTextField(
                        value = outPath,
                        onValueChange = { outPath = it },
                        singleLine = true,
                        label = { Text("绝对路径") },
                        modifier = Modifier.fillMaxWidth()
                    )
                    Text(
                        "默认 /storage/emulated/0/Pictures/图压",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 6.dp)
                    )
                }
            },
            confirmButton = {
                Button(onClick = {
                    val dir = outPath.trim()
                    if (dir.isNotEmpty()) {
                        runCatching { Storage.ensureDir(dir) }
                        prefs.outDir = dir
                    }
                    showDirDialog = false
                }) { Text("确定") }
            },
            dismissButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton(onClick = {
                        prefs.outDir = Storage.defaultOutDir().absolutePath
                        outPath = prefs.outDir
                        showDirDialog = false
                    }) { Text("恢复默认") }
                    TextButton(onClick = { showDirDialog = false }) { Text("取消") }
                }
            }
        )
    }

    // 统计结果非空才弹，避免点开先闪一个「0 个文件」的框
    pendingClear?.let { st ->
        AlertDialog(
            onDismissRequest = { if (!clearing) pendingClear = null },
            title = { Text("清空输出文件夹") },
            text = {
                Column {
                    Text("将删除这个目录下的 ${st.files} 个文件：")
                    Text(
                        prefs.outDir,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 4.dp, bottom = 10.dp)
                    )
                    Text("共 ${fmtSize(st.bytes)}，删除后无法恢复；已经出现在相册里的成品也会一起消失。")
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val dir = File(prefs.outDir)
                        pendingClear = null
                        clearing = true
                        scope.launch {
                            val ok = withContext(Dispatchers.IO) { Storage.clearDir(dir) }
                            clearing = false
                            Toast.makeText(
                                context,
                                if (ok) "已清空 ${st.files} 个文件"
                                else "部分文件没删掉，可能正被其他应用占用",
                                Toast.LENGTH_SHORT
                            ).show()
                        }
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError
                    )
                ) { Text("清空") }
            },
            dismissButton = {
                TextButton(onClick = { pendingClear = null }) { Text("取消") }
            }
        )
    }

    if (editingPreset != 0) {
        val first = editingPreset == 1
        PresetEditorDialog(
            title = if (first) "预设按钮 1" else "预设按钮 2",
            initial = if (first) preset1 else preset2,
            factory = if (first) DEFAULT_PRESET_1 else DEFAULT_PRESET_2,
            onDismiss = { editingPreset = 0 },
            onSave = { p ->
                if (first) {
                    preset1 = p
                    prefs.preset1 = p
                } else {
                    preset2 = p
                    prefs.preset2 = p
                }
                editingPreset = 0
            }
        )
    }

    // 关于区两个点击弹窗：版本明细 / 全部库版本与构建日期。
    // 明细文本由核心库编译期烘入，与实际编进 so 的依赖完全一致。
    if (showAbout || showLibs) {
        AlertDialog(
            onDismissRequest = { showAbout = false; showLibs = false },
            title = {
                Text(if (showAbout) "应用版本" else "核心库与依赖版本")
            },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Text(
                        "图压 ${BuildConfig.VERSION_NAME}  ·  versionCode ${BuildConfig.VERSION_CODE}",
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                    Spacer(Modifier.height(10.dp))
                    Text(
                        ImageBridge.libs(),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.height(10.dp))
                    Text(
                        "以上版本在编译核心库时从 Cargo.lock 读取并写入 so，" +
                            "与本机安装的 APK 完全一致；构建日期为 UTC。",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = { showAbout = false; showLibs = false }) { Text("关闭") }
            }
        )
    }

    // 运行日志：查看 / 清空 / 导出（导出走系统「保存到文件」）
    if (showLog) {
        AlertDialog(
            onDismissRequest = { showLog = false },
            properties = DialogProperties(usePlatformDefaultWidth = false),
            title = { Text("运行日志") },
            text = {
                Column {
                    Text(
                        "记录导入、压缩结果与崩溃现场；最多 2 MB（4 段 × 512 KB 环形滚动），排查问题时可整份导出。",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .heightIn(max = 360.dp)
                            .padding(top = 8.dp)
                            .verticalScroll(rememberScrollState())
                            .background(
                                MaterialTheme.colorScheme.surfaceVariant,
                                RoundedCornerShape(8.dp)
                            )
                            .padding(10.dp)
                    ) {
                        Text(
                            text = logText.ifBlank { "（暂无日志）" },
                            style = MaterialTheme.typography.bodySmall,
                            fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            },
            confirmButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton(onClick = {
                        AppLog.clear()
                        logText = AppLog.read()
                        logToast = "日志已清空"
                    }) { Text("清空") }
                    TextButton(onClick = {
                        logExport.launch(AppLog.exportName())
                    }) { Text("导出") }
                    TextButton(onClick = { showLog = false }) { Text("关闭") }
                }
            }
        )
    }

    editingRule?.let { editing ->
        RuleEditorDialog(
            initial = editing,
            canDelete = rules.any { it.id == editing.id },
            onDismiss = { editingRule = null },
            onSave = { saved ->
                val exist = rules.any { it.id == saved.id }
                rules = if (exist) rules.map { if (it.id == saved.id) saved else it } else rules + saved
                prefs.rules = rules
                editingRule = null
            },
            onDelete = {
                rules = rules.filterNot { it.id == editing.id }
                prefs.rules = rules
                editingRule = null
            }
        )
    }

    logToast?.let { msg ->
        LaunchedEffect(msg) {
            Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
            logToast = null
        }
    }
}

@Composable
private fun RuleEditorDialog(
    initial: Rule,
    canDelete: Boolean,
    onDismiss: () -> Unit,
    onSave: (Rule) -> Unit,
    onDelete: () -> Unit
) {
    var name by remember { mutableStateOf(initial.name) }
    // 适用格式：不分格式就空着，表示全部
    var fmts by remember { mutableStateOf(initial.formats) }
    var kbFrom by remember { mutableStateOf(if (initial.minKB > 0) initial.minKB.toString() else "") }
    var kbTo by remember { mutableStateOf(if (initial.maxKB > 0) initial.maxKB.toString() else "") }
    var mpFrom by remember { mutableStateOf(if (initial.minMP > 0) initial.minMP.toString() else "") }
    var mpTo by remember { mutableStateOf(if (initial.maxMP > 0) initial.maxMP.toString() else "") }
    var quality by remember { mutableStateOf(initial.quality?.toString() ?: "") }
    var fmtChoice by remember { mutableStateOf(initial.format) }
    var targetKB by remember { mutableStateOf(initial.targetKB?.toString() ?: "") }

    val fmtNames = listOf("JPG", "PNG", "WEBP", "HEIF")

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (canDelete) "编辑规则" else "新建规则") },
        text = {
            Column(Modifier.heightIn(max = 460.dp).verticalScroll(rememberScrollState())) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it.take(24) },
                    label = { Text("规则名") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                Text(
                    "适用格式（不选 = 全部）",
                    style = MaterialTheme.typography.labelMedium,
                    modifier = Modifier.padding(top = 10.dp)
                )
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    fmtNames.forEach { v ->
                        FilterChip(
                            selected = fmts.contains(v),
                            onClick = { fmts = if (fmts.contains(v)) fmts - v else fmts + v },
                            label = { Text(v, style = MaterialTheme.typography.labelSmall) }
                        )
                    }
                }

                Text(
                    "原图体积（KB，留空 = 不限）",
                    style = MaterialTheme.typography.labelMedium,
                    modifier = Modifier.padding(top = 10.dp)
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = kbFrom,
                        onValueChange = { kbFrom = it.filter(Char::isDigit).take(7) },
                        label = { Text("≥") },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedTextField(
                        value = kbTo,
                        onValueChange = { kbTo = it.filter(Char::isDigit).take(7) },
                        label = { Text("≤") },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                }

                Text(
                    "原图像素（MP，留空 = 不限）",
                    style = MaterialTheme.typography.labelMedium,
                    modifier = Modifier.padding(top = 10.dp)
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = mpFrom,
                        onValueChange = { mpFrom = it.filter { c -> c.isDigit() || c == '.' }.take(6) },
                        label = { Text("≥") },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedTextField(
                        value = mpTo,
                        onValueChange = { mpTo = it.filter { c -> c.isDigit() || c == '.' }.take(6) },
                        label = { Text("≤") },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                }

                Text(
                    "命中后改这些（留空 = 沿用当前设置）",
                    style = MaterialTheme.typography.labelMedium,
                    modifier = Modifier.padding(top = 12.dp)
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = quality,
                        onValueChange = { quality = it.filter(Char::isDigit).take(3) },
                        label = { Text("质量 1-100") },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedTextField(
                        value = targetKB,
                        onValueChange = { targetKB = it.filter(Char::isDigit).take(7) },
                        label = { Text("压到 KB") },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                }
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.padding(top = 6.dp)
                ) {
                    listOf<Pair<Int?, String>>(
                        null to "不改", 0 to "跟随", 1 to "JPG", 2 to "PNG", 3 to "WEBP"
                    ).forEach { (v, label) ->
                        FilterChip(
                            selected = fmtChoice == v,
                            onClick = { fmtChoice = v },
                            label = { Text(label, style = MaterialTheme.typography.labelSmall) }
                        )
                    }
                }
            }
        },
        confirmButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                if (canDelete) {
                    TextButton(onClick = onDelete) {
                        Text("删除", color = MaterialTheme.colorScheme.error)
                    }
                }
                TextButton(onClick = {
                    onSave(
                        initial.copy(
                            name = name.trim(),
                            formats = fmts,
                            minKB = kbFrom.toIntOrNull() ?: 0,
                            maxKB = kbTo.toIntOrNull() ?: 0,
                            minMP = mpFrom.toDoubleOrNull() ?: 0.0,
                            maxMP = mpTo.toDoubleOrNull() ?: 0.0,
                            quality = quality.toIntOrNull()?.coerceIn(1, 100),
                            format = fmtChoice,
                            targetKB = targetKB.toIntOrNull()?.takeIf { it > 0 }
                        )
                    )
                }) { Text("保存") }
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } }
    )
}

@Composable
private fun PresetRow(preset: Preset, onEdit: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(top = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text(
                preset.name,
                style = MaterialTheme.typography.bodyLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                preset.summary(),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        OutlinedButton(onClick = onEdit) { Text("编辑") }
    }
}

/** 预设编辑：名称 + 一整套参数，复用处理页的参数控件（隐藏底部按钮组） */
@Composable
private fun PresetEditorDialog(
    title: String,
    initial: Preset,
    factory: Preset,
    onDismiss: () -> Unit,
    onSave: (Preset) -> Unit
) {
    var name by remember(initial) { mutableStateOf(initial.name) }
    var draft by remember(initial) { mutableStateOf(initial.applyTo(Params())) }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp),
            shape = RoundedCornerShape(18.dp),
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
        ) {
            Column(Modifier.padding(horizontal = 20.dp, vertical = 14.dp)) {
                Text(title, style = MaterialTheme.typography.titleMedium)
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it.take(8) },
                    label = { Text("按钮名称") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().padding(top = 10.dp)
                )
                Column(
                    Modifier
                        .fillMaxWidth()
                        .heightIn(max = 400.dp)
                        .verticalScroll(rememberScrollState())
                        .padding(top = 10.dp)
                ) {
                    ParamsBody(draft, showActions = false, edgeModes = false) { draft = it }
                }
                Row(
                    Modifier.fillMaxWidth().padding(top = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    TextButton(onClick = {
                        name = factory.name
                        draft = factory.applyTo(Params())
                    }) { Text("恢复默认") }
                    Spacer(Modifier.weight(1f))
                    TextButton(onClick = onDismiss) { Text("取消") }
                    Button(
                        onClick = {
                            onSave(
                                Preset(
                                    name = name.trim().ifBlank { title },
                                    quality = draft.quality,
                                    maxW = draft.maxW,
                                    maxH = draft.maxH,
                                    targetKB = draft.targetKB,
                                    format = draft.format
                                )
                            )
                        },
                        modifier = Modifier.padding(start = 8.dp)
                    ) { Text("保存") }
                }
            }
        }
    }
}

@Composable
private fun SectionPageHeader(title: String, onBack: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(top = 6.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        IconButton(onClick = onBack) {
            Icon(
                Icons.Filled.KeyboardArrowLeft,
                contentDescription = "返回设置",
                tint = MaterialTheme.colorScheme.onSurface
            )
        }
        Text(title, style = MaterialTheme.typography.headlineSmall)
    }
}

@Composable
private fun SectionEntry(
    summary: String,
    count: String,
    onClick: () -> Unit
) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            summary,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f)
        )
        Text(
            count,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.padding(start = 8.dp)
        )
        Icon(
            Icons.Filled.KeyboardArrowRight,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(start = 2.dp)
        )
    }
}

@Composable
private fun Divider() {
    HorizontalDivider(
        Modifier.padding(vertical = 6.dp),
        color = MaterialTheme.colorScheme.outlineVariant
    )
}

@Composable
private fun SectionTitle(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(top = 10.dp, bottom = 2.dp)
    )
}

@Composable
private fun SwitchRow(
    title: String,
    desc: String,
    checked: Boolean,
    enabled: Boolean = true,
    onChange: (Boolean) -> Unit
) {
    Row(
        Modifier.fillMaxWidth().padding(top = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                title,
                style = MaterialTheme.typography.bodyLarge,
                color = if (enabled) {
                    MaterialTheme.colorScheme.onSurface
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f)
                }
            )
            Text(
                desc,
                style = MaterialTheme.typography.bodySmall,
                color = if (enabled) {
                    MaterialTheme.colorScheme.onSurfaceVariant
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f)
                }
            )
        }
        Switch(
            checked = checked,
            enabled = enabled,
            onCheckedChange = onChange,
            modifier = Modifier.scale(0.8f)
        )
    }
}

@Composable
private fun PermissionRow(
    label: String,
    detail: String,
    ok: Boolean,
    buttonText: String,
    onClick: () -> Unit
) {
    Row(
        Modifier.fillMaxWidth().padding(top = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.bodyLarge)
            Text(
                detail,
                style = MaterialTheme.typography.bodySmall,
                color = if (ok) {
                    MaterialTheme.colorScheme.onSurfaceVariant
                } else {
                    MaterialTheme.colorScheme.error
                }
            )
        }
        OutlinedButton(onClick = onClick) { Text(buttonText) }
    }
}

@Composable
private fun InfoLine(
    label: String,
    value: String,
    warn: Boolean = false,
    onClick: (() -> Unit)? = null
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 3.dp)
            .then(
                if (onClick != null) {
                    Modifier.clickable { onClick() }
                } else Modifier
            ),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, style = MaterialTheme.typography.bodyMedium)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                value,
                style = MaterialTheme.typography.bodySmall,
                color = if (warn) {
                    MaterialTheme.colorScheme.error
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (onClick != null) {
                Text(
                    " ›",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.primary
                )
            }
        }
    }
}

/** 主题三态：跟随系统 / 浅色 / 深色 */
@Composable
private fun ThemeModeRow(selected: Int, onSelect: (Int) -> Unit) {
    val labels = listOf("跟随系统", "浅色", "深色")
    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
        labels.forEachIndexed { i, label ->
            SegmentedButton(
                selected = selected == i,
                onClick = { onSelect(i) },
                shape = SegmentedButtonDefaults.itemShape(i, labels.size)
            ) { Text(label, fontSize = 13.sp) }
        }
    }
}

/**
 * 配色方案网格：6 套色板按「两行三列」排布，每张上方一条三色预览
 * （浅色主色 / 深色背景 / 深色主色），下方写名字。外层是 verticalScroll，
 * 这里用 Row 拼网格，不用 LazyVerticalGrid。
 */
@Composable
private fun PaletteGrid(selectedId: String, onSelect: (String) -> Unit) {
    Column(Modifier.fillMaxWidth().padding(top = 10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        TuyaPalettes.chunked(3).forEach { row ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                row.forEach { p ->
                    PaletteCard(
                        palette = p,
                        selected = p.id == selectedId,
                        modifier = Modifier.weight(1f),
                        onClick = { onSelect(p.id) }
                    )
                }
                // 6 套正好两行三列；若日后增删导致落单，补等宽占位防止最后一张被拉伸
                if (row.size < 3) repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

@Composable
private fun PaletteCard(
    palette: TuyaPalette,
    selected: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    Column(
        modifier
            .clip(RoundedCornerShape(12.dp))
            .background(scheme.surfaceVariant)
            .border(
                width = if (selected) 2.dp else 1.dp,
                color = if (selected) scheme.primary else scheme.outlineVariant,
                shape = RoundedCornerShape(12.dp)
            )
            .clickable(onClick = onClick)
            .padding(7.dp)
    ) {
        Row(Modifier.fillMaxWidth().height(26.dp).clip(RoundedCornerShape(7.dp))) {
            Box(Modifier.weight(1f).fillMaxHeight().background(palette.lightPrimary))
            Box(Modifier.weight(1f).fillMaxHeight().background(PalettePreviewBackdrop))
            Box(Modifier.weight(1f).fillMaxHeight().background(palette.darkPrimary))
        }
        Spacer(Modifier.height(6.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                palette.name,
                style = MaterialTheme.typography.bodySmall,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            if (selected) {
                Text("✓", color = scheme.primary, style = MaterialTheme.typography.bodyMedium)
            }
        }
        if (palette.tag != null) {
            Text(
                palette.tag,
                style = MaterialTheme.typography.labelSmall,
                color = scheme.onSurfaceVariant.copy(alpha = 0.85f)
            )
        }
    }
}
