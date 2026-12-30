package cc.tpys

import android.content.pm.PackageManager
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
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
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

private fun suffixOptions(s: Strings): List<Pair<Int, String>> = listOf(
    0 to s.namingSrcOriginal,
    1 to s.namingSrcRandom,
    2 to s.namingSrcTime,
    3 to s.namingSrcTemplate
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
    palettes: List<TuyaPalette>,
    onThemeModeChange: (Int) -> Unit,
    onPaletteChange: (String) -> Unit,
    onCustomColorChange: (String, Int) -> Unit,
    langChoice: String,
    onLangChoiceChange: (String) -> Unit
) {
    val s = LocalStrings.current
    val messenger = LocalMessenger.current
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
    // Palette id whose accent editor is open, null when closed
    var editingPalette by remember { mutableStateOf<String?>(null) }
    var itemProgress by remember { mutableStateOf(prefs.itemProgress) }
    var parallel by remember { mutableStateOf(prefs.parallel) }
    var optPng by remember { mutableStateOf(prefs.optPng) }
    var webpMode by remember { mutableStateOf(prefs.webpMode) }
    var webpMethod by remember { mutableStateOf(prefs.webpMethod) }
    var sharpYuv by remember { mutableStateOf(prefs.sharpYuv) }
    var skipSmallWebp by remember { mutableStateOf(prefs.skipSmallWebp) }
    var showMeta by remember { mutableStateOf(prefs.showMeta) }
    var comparePreview by remember { mutableStateOf(prefs.comparePreview) }
    var showBrightness by remember { mutableStateOf(prefs.showBrightness) }
    var batchDir by remember { mutableStateOf(prefs.batchDir) }
    var smartSuggest by remember { mutableStateOf(prefs.smartSuggest) }
    var preset1 by remember { mutableStateOf(prefs.preset1) }
    var preset2 by remember { mutableStateOf(prefs.preset2) }
    var editingPreset by remember { mutableStateOf(0) }
    var permGranted by remember { mutableStateOf(Storage.hasAllFilesAccess()) }
    var batteryFree by remember { mutableStateOf(Storage.isIgnoringBatteryOptimizations(context)) }
    var showDirDialog by remember { mutableStateOf(false) }
    var outPath by remember { mutableStateOf(prefs.outDir) }
    // Non null means the size scan finished and the clear confirmation is pending
    var pendingClear by remember { mutableStateOf<Storage.DirStat?>(null) }
    var clearing by remember { mutableStateOf(false) }
    // Two dialogs in the About section: app version details, and every dependency version of the core library with build dates
    var showAbout by remember { mutableStateOf(false) }
    var showLibs by remember { mutableStateOf(false) }
    var showLog by remember { mutableStateOf(false) }
    var logText by remember { mutableStateOf("") }
    var logToast by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    // Log export: the system save to file picker needs no storage permission and lets the user pick the location
    val logExport = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("text/plain")
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch(Dispatchers.IO) {
            val ok = runCatching {
                context.contentResolver.openOutputStream(uri)?.use { out ->
                    out.write(AppLog.read(s).toByteArray(Charsets.UTF_8))
                } ?: error(s.errOpenTarget)
            }.isSuccess
            logToast = if (ok) s.logExported else s.exportFailed
        }
    }

    val chipColors = FilterChipDefaults.filterChipColors(
        selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
        selectedLabelColor = MaterialTheme.colorScheme.primary
    )

    // Categories with four or more items move into a full second level page; the main page only keeps the entry to stay short
    // Second level pages share one scroll state; the position from the main page is remembered and restored on return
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
    // Restore only after the new content is laid out and the new maxValue is measured, so the old scroll limit does not clamp it
    LaunchedEffect(pageStack) {
        val target = pendingScroll ?: return@LaunchedEffect
        withFrameNanos { }
        scrollState.scrollTo(target.coerceIn(0, scrollState.maxValue))
        pendingScroll = null
    }
    BackHandler(enabled = pageStack.isNotEmpty()) { closePage() }

    val listSection: @Composable () -> Unit = {
        SwitchRow(
            title = s.setThumbTitle,
            desc = s.setThumbDesc,
            checked = showThumb
        ) {
            showThumb = it
            prefs.showThumb = it
        }

        SwitchRow(
            title = s.setDimTitle,
            desc = s.setDimDesc,
            checked = showMeta
        ) {
            showMeta = it
            prefs.showMeta = it
        }

        SwitchRow(
            title = s.setTapPreviewTitle,
            desc = s.setTapPreviewDesc,
            checked = tapPreview
        ) {
            tapPreview = it
            prefs.tapPreview = it
            // The compare switch is only greyed out while tap preview is off; keep its value so re-enabling restores it
        }

        SwitchRow(
            title = s.setCompareTitle,
            desc = if (tapPreview) {
                s.setCompareDescOn
            } else {
                s.setCompareDescOff
            },
            checked = comparePreview,
            enabled = tapPreview
        ) {
            comparePreview = it
            prefs.comparePreview = it
        }

        SwitchRow(
            title = s.setLongPressTitle,
            desc = s.setLongPressDesc,
            checked = multiSelect
        ) {
            multiSelect = it
            prefs.multiSelect = it
        }

        SwitchRow(
            title = s.setProgressTitle,
            desc = if (parallel) {
                s.setProgressDescOn
            } else {
                s.setProgressDescOff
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
                2 -> s.webpLosslessDesc
                1 -> s.webpNearLosslessDesc
                3 -> s.webpAutoDescA +
                    s.webpAutoDescB
                else -> s.webpLossyDesc
            },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 2.dp)
        )
        // Shares the same buttons as the home tab: any tap writes prefs.webpMode and both places stay in sync
        WebpModeChips(selected = webpMode, onSelect = { m ->
            webpMode = m
            prefs.webpMode = m
            // Auto mode already judges content, so the manual hint from smart format hint becomes dead and is turned off
            if (m == 3 && smartSuggest) {
                smartSuggest = false
                prefs.smartSuggest = false
            }
        }, modifier = Modifier.padding(top = 8.dp))

        Text(
            s.webpMethodLabel,
            style = MaterialTheme.typography.labelLarge,
            modifier = Modifier.padding(top = 8.dp)
        )
        FlowRow(
            Modifier.fillMaxWidth().padding(top = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            FilterChip(
                selected = webpMethod == 4,
                onClick = { webpMethod = 4; prefs.webpMethod = 4 },
                label = { Text(s.webpM4) },
                colors = chipColors
            )
            FilterChip(
                selected = webpMethod == 6,
                onClick = {
                    webpMethod = 6
                    prefs.webpMethod = 6
                    messenger.post(s.webpM6Toast)
                },
                label = { Text(s.webpM6) },
                colors = chipColors
            )
        }
        Text(
            s.webpMethodStatsA +
                s.webpMethodStatsB +
                s.webpMethodStatsC,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 2.dp)
        )

        SwitchRow(
            title = s.sharpYuvTitle,
            desc = if (webpMode == 0) {
                s.sharpYuvDescA +
                    s.sharpYuvDescB +
                    s.sharpYuvOnlyLossy
            } else if (webpMode == 3) {
                s.sharpYuvAutoA +
                    s.sharpYuvAutoB
            } else {
                s.sharpYuvWarnBlocked(if (webpMode == 1) s.nearLosslessShort else s.losslessShort) +
                    s.sharpYuvWarnTail
            },
            checked = sharpYuv
        ) {
            sharpYuv = it
            prefs.sharpYuv = it
            if (it && webpMode != 0) {
                messenger.post(s.sharpYuvLossyOnly)

            } else if (it) {
                messenger.post(s.sharpYuvColorOnly)

            }
        }

        SwitchRow(
            title = s.setSmallSkipTitle,
            desc = s.setSmallSkipDesc,
            checked = skipSmallWebp
        ) {
            skipSmallWebp = it
            prefs.skipSmallWebp = it
        }

        SwitchRow(
            title = s.setFormatHintTitle,
            desc = if (webpMode == 3) {
                s.setFormatHintDescOn
            } else {
                s.setFormatHintDescOff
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
            label = s.setAllFilesLabel,
            detail = if (permGranted) s.setAllFilesOk else s.setAllFilesNo,
            ok = permGranted,
            buttonText = if (permGranted) s.regrant else s.grantAccess
        ) { Storage.openAllFilesSettings(context) }

        PermissionRow(
            label = s.setBatteryLabel,
            detail = if (batteryFree) {
                s.setBatteryOk
            } else {
                s.setBatteryNo
            },
            ok = batteryFree,
            buttonText = if (batteryFree) s.view else s.goSettings
        ) {
            Storage.requestIgnoreBatteryOptimizations(context)
            batteryFree = Storage.isIgnoringBatteryOptimizations(context)
        }

        SwitchRow(
            title = s.setNotifyTitle,
            desc = s.setNotifyDesc,
            checked = notifyDone
        ) {
            notifyDone = it
            prefs.notifyDone = it
        }

        SwitchRow(
            title = s.setFgsTitle,
            desc = s.setFgsDesc,
            checked = keepAlive
        ) {
            keepAlive = it
            prefs.keepAlive = it
        }
    }

    val interfaceSection: @Composable () -> Unit = {
        SectionTitle(s.sectionBottomBar)
        FlowRow(
            Modifier.fillMaxWidth().padding(top = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            FilterChip(
                selected = barLabel,
                onClick = { onBarLabelChange(true) },
                label = { Text(s.optIconText) },
                colors = chipColors
            )
            FilterChip(
                selected = !barLabel,
                onClick = { onBarLabelChange(false) },
                label = { Text(s.optIconOnly) },
                colors = chipColors
            )
        }

        Divider()

        SectionTitle(s.sectionList)
        listSection()

        Divider()

        SwitchRow(
            title = s.setCompactTitle,
            desc = s.setCompactDesc,
            checked = compactMode
        ) { onCompactModeChange(it) }

        SwitchRow(
            title = s.setBrightnessBarTitle,
            desc = s.setBrightnessBarDesc,
            checked = showBrightness
        ) {
            showBrightness = it
            prefs.showBrightness = it
        }

        Divider()

        SectionTitle(s.sectionPresetButtons)
        Text(
            s.sectionPresetDesc,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        PresetRow(preset1) { editingPreset = 1 }
        PresetRow(preset2) { editingPreset = 2 }
    }

    val imageSection: @Composable () -> Unit = {
        SectionTitle(s.sectionSkip)
        SwitchRow(
            title = s.setSkipAnimTitle,
            desc = s.setSkipAnimDesc,
            checked = skipAnimated
        ) {
            skipAnimated = it
            prefs.skipAnimated = it
        }

        SwitchRow(
            title = s.setSkipHdrTitle,
            desc = s.setSkipHdrDesc,
            checked = skipHdr
        ) {
            skipHdr = it
            prefs.skipHdr = it
        }

        Divider()

        SectionTitle(s.sectionPerf)
        SwitchRow(
            title = s.setParallelTitle,
            desc = if (parallel) {
                s.setParallelDescOn +
                    s.setParallelDescOn2 +
                    s.setParallelDescOn3
            } else {
                s.setParallelDescOff
            },
            checked = parallel
        ) {
            parallel = it
            prefs.parallel = it
        }

        Divider()

        SectionTitle(s.sectionLossless)
        SwitchRow(
            title = s.setOxipngTitle,
            desc = s.setOxipngDesc,
            checked = optPng
        ) {
            optPng = it
            prefs.optPng = it
        }

        Divider()

        SectionTitle(s.sectionWebpMode)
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
                s.pageInterface -> interfaceSection()
                s.pageImage -> imageSection()
                s.pagePermission -> permissionSection()
            }
            Spacer(Modifier.height(32.dp))
        } else {
        Text(
            s.settingsTitle,
            style = MaterialTheme.typography.headlineSmall,
            modifier = Modifier.padding(top = 14.dp, bottom = 6.dp)
        )

        SectionTitle(s.sectionTheme)
        Text(
            s.setDarkMode,
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.padding(top = 4.dp, bottom = 6.dp)
        )
        ThemeModeRow(selected = themeMode) {
            onThemeModeChange(it)
            prefs.themeMode = it
        }
        Text(
            s.sectionPalette,
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.padding(top = 14.dp, bottom = 2.dp)
        )
        Text(
            s.sectionPaletteDesc,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        PaletteGrid(
            palettes = palettes,
            selectedId = paletteId,
            onSelect = {
                onPaletteChange(it)
                prefs.paletteId = it
            }
        )
        if (paletteId == CUSTOM_PALETTE_1 || paletteId == CUSTOM_PALETTE_2) {
            // The accent of a custom slot is edited right where it is picked: the
            // entry only appears while one of the two customizable palettes is active.
            TextButton(onClick = { editingPalette = paletteId }) {
                Text(
                    s.paletteAdjust + " · " + s.paletteName(paletteId),
                    style = MaterialTheme.typography.labelLarge
                )
            }
        }
        editingPalette?.let { id ->
            val current = palettes.firstOrNull { it.id == id }?.lightPrimary ?: Color(0xFF2F6FEB)
            CustomPaletteDialog(
                paletteId = id,
                initial = current,
                onDismiss = { editingPalette = null },
                onApply = {
                    onCustomColorChange(id, it.toArgb())
                    editingPalette = null
                }
            )
        }

        Spacer(Modifier.height(10.dp))

        SectionTitle(s.sectionLanguage)
        LanguageRow(selected = langChoice, onSelect = onLangChoiceChange)

        Spacer(Modifier.height(10.dp))

        SectionTitle(s.pageInterface)
        SectionEntry(
            summary = s.pageInterfaceSummary,
            count = s.count5
        ) { openPage(s.pageInterface) }

        Spacer(Modifier.height(10.dp))

        SectionTitle(s.pageImage)
        SectionEntry(
            summary = s.pageImageSummary,
            count = s.count5
        ) { openPage(s.pageImage) }

        Spacer(Modifier.height(10.dp))

        SectionTitle(s.sectionOutDir)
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
            ) { Text(s.edit) }
            OutlinedButton(
                onClick = {
                    scope.launch {
                        val dir = File(prefs.outDir)
                        // Only block the action instead of the input field, so the user can see why it is not allowed
                        if (!Storage.isSafeToClear(dir)) {
                            messenger.post(s.clearBlocked)

                            return@launch
                        }
                        val st = withContext(Dispatchers.IO) { Storage.dirStat(dir) }
                        if (st.files == 0) {
                            messenger.post(s.clearAlreadyEmpty)
                        } else {
                            pendingClear = st
                        }
                    }
                },
                // Disabled while compressing: deleting a file that is being written leaves a truncated result
                enabled = !clearing && !vm.running,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.45f)),
                colors = ButtonDefaults.outlinedButtonColors(
                    contentColor = MaterialTheme.colorScheme.error
                )
            ) { Text(if (clearing) s.clearing else s.clearBtn) }
        }

        SwitchRow(
            title = s.setBatchDirTitle,
            desc = s.setBatchDirDesc,
            checked = batchDir
        ) {
            batchDir = it
            prefs.batchDir = it
        }

        Spacer(Modifier.height(10.dp))

        SectionTitle(s.sectionOutName)
        // Wrap instead of sharing one fixed row, so longer translations keep their width
        FlowRow(
            Modifier.fillMaxWidth().padding(top = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            suffixOptions(s).forEach { (value, label) ->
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
                s.nameKeepDesc
            } else if (suffixMode == 3) {
                s.nameTemplateDesc
            } else {
                s.nameSuffixDesc
            },
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 4.dp)
        )

        if (suffixMode == 3) {
            OutlinedTextField(
                value = nameTemplate,
                onValueChange = {
                    // Saved on every keystroke so page switches or process death do not lose it; the limit matches the core side (120)
                    nameTemplate = it.take(120)
                    prefs.outNameTemplate = nameTemplate
                },
                label = { Text(s.nameTemplateLabel) },
                placeholder = { Text("{name}_{w}x{h}") },
                supportingText = {
                    Text(s.namePlaceholders)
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
                s.nameExample(preview),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(top = 4.dp)
            )
        }

        SwitchRow(
            title = s.setOverwriteTitle,
            desc = s.setOverwriteDesc,
            checked = overwrite
        ) {
            overwrite = it
            prefs.overwrite = it
        }

        Spacer(Modifier.height(10.dp))

        SectionTitle(s.sectionRules)
        Text(
            s.sectionRulesDesc,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 2.dp)
        )
        if (rules.isEmpty()) {
            Text(
                s.rulesEmpty,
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
                        r.name.ifBlank { s.ruleName(idx + 1) },
                        style = MaterialTheme.typography.labelLarge
                    )
                    Text(
                        r.summary(s),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                TextButton(onClick = { editingRule = r }) { Text(s.editItem) }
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
        TextButton(onClick = { editingRule = Rule(name = s.newRuleName) }, contentPadding = PaddingValues(0.dp)) {
            Text(s.newRule)
        }

        Spacer(Modifier.height(10.dp))

        SectionTitle(s.sectionMeta)
        SwitchRow(
            title = s.setExifTitle,
            desc = s.setExifDesc,
            checked = keepExif
        ) {
            keepExif = it
            prefs.keepExif = it
        }
        Text(
            s.setExifNote,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 2.dp)
        )

        SwitchRow(
            title = s.setIccTitle,
            desc = s.setIccDesc,
            checked = keepIcc
        ) {
            keepIcc = it
            prefs.keepIcc = it
        }
        Text(
            s.setIccNote,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 2.dp)
        )
        Text(
            s.setIccGrayNote,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 2.dp)
        )

        Spacer(Modifier.height(10.dp))

        SectionTitle(s.pagePermission)
        SectionEntry(
            summary = s.pagePermissionSummary,
            count = s.count4
        ) { openPage(s.pagePermission) }
        Spacer(Modifier.height(10.dp))

        SectionTitle(s.sectionAbout)
        // Both rows are tappable: the app version row shows version name and code, the core row lists every library baked into the shared object with build dates.
        // Details come from nativeLibs() in the core library, baked in from Cargo.lock at build time so they match the real dependencies.
        InfoLine(
            s.appVersion,
            s.versionLine(BuildConfig.VERSION_NAME, BuildConfig.VERSION_CODE),
            onClick = { showAbout = true }
        )
        InfoLine(
            s.coreLib,
            ImageBridge.version() + s.coreLibHint,
            onClick = { showLibs = true }
        )

        // Ask the system whether this permission is granted instead of hardcoding a sentence:
        // if a dependency ever merges INTERNET into the manifest the row shows it immediately
        val hasInternet = remember {
            context.packageManager.checkPermission(
                android.Manifest.permission.INTERNET,
                context.packageName
            ) == PackageManager.PERMISSION_GRANTED
        }
        InfoLine(
            s.netPermission,
            if (hasInternet) s.netDeclared else s.netAbsent,
            warn = hasInternet
        )
        Text(
            if (hasInternet) {
                s.netWarn
            } else {
                s.netDesc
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
            s.logTitle,
            s.logSummary,
            onClick = {
                logText = AppLog.read(s)
                showLog = true
            }
        )
        Text(
            s.logDesc,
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
            title = { Text(s.sectionOutDir) },
            text = {
                Column {
                    OutlinedTextField(
                        value = outPath,
                        onValueChange = { outPath = it },
                        singleLine = true,
                        label = { Text(s.absPath) },
                        modifier = Modifier.fillMaxWidth()
                    )
                    Text(
                        s.defaultPathHint,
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
                }) { Text(s.ok) }
            },
            dismissButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton(onClick = {
                        prefs.outDir = Storage.defaultOutDir(s).absolutePath
                        outPath = prefs.outDir
                        showDirDialog = false
                    }) { Text(s.restoreDefaults) }
                    TextButton(onClick = { showDirDialog = false }) { Text(s.cancel) }
                }
            }
        )
    }

    // Only show the dialog when the scan found something, so tapping does not flash an empty zero files box
    pendingClear?.let { st ->
        AlertDialog(
            onDismissRequest = { if (!clearing) pendingClear = null },
            title = { Text(s.clearDirTitle) },
            text = {
                Column {
                    Text(s.clearDirHead(st.files))
                    Text(
                        prefs.outDir,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 4.dp, bottom = 10.dp)
                    )
                    Text(s.clearDirWarn(fmtSize(st.bytes)))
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
                            messenger.post(if (ok) s.clearDone(st.files) else s.clearPartial)

                        }
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError
                    )
                ) { Text(s.clearBtn) }
            },
            dismissButton = {
                TextButton(onClick = { pendingClear = null }) { Text(s.cancel) }
            }
        )
    }

    if (editingPreset != 0) {
        val first = editingPreset == 1
        PresetEditorDialog(
            title = if (first) s.presetBtn1 else s.presetBtn2,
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

    // Two dialogs in the About section: version details, and every library version with build dates.
    // The detail text is baked into the core library at build time and matches what is linked into the shared object.
    if (showAbout || showLibs) {
        AlertDialog(
            onDismissRequest = { showAbout = false; showLibs = false },
            title = {
                Text(if (showAbout) s.appVersion else s.aboutLibsTitle)
            },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Text(
                        s.aboutVersionLine(BuildConfig.VERSION_NAME, BuildConfig.VERSION_CODE),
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
                        s.aboutNoteA +
                            s.aboutNoteB,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = { showAbout = false; showLibs = false }) { Text(s.close) }
            }
        )
    }

    // Run log: view, clear and export, where export goes through the system save to file picker
    if (showLog) {
        AlertDialog(
            onDismissRequest = { showLog = false },
            properties = DialogProperties(usePlatformDefaultWidth = false),
            title = { Text(s.logTitle) },
            text = {
                Column {
                    Text(
                        s.logDialogDesc,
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
                            text = logText.ifBlank { s.logEmptyText },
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
                        logText = AppLog.read(s)
                        logToast = s.logCleared
                    }) { Text(s.clearBtn) }
                    TextButton(onClick = {
                        logExport.launch(AppLog.exportName(s))
                    }) { Text(s.export) }
                    TextButton(onClick = { showLog = false }) { Text(s.close) }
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
            messenger.post(msg)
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
    val s = LocalStrings.current
    var name by remember { mutableStateOf(initial.name) }
    // Formats: leaving all of them unchecked means every format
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
        title = { Text(if (canDelete) s.ruleEditTitle else s.ruleNewTitle) },
        text = {
            Column(Modifier.heightIn(max = 460.dp).verticalScroll(rememberScrollState())) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it.take(24) },
                    label = { Text(s.ruleNameLabel) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                Text(
                    s.ruleFormats,
                    style = MaterialTheme.typography.labelMedium,
                    modifier = Modifier.padding(top = 10.dp)
                )
                FlowRow(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    fmtNames.forEach { v ->
                        FilterChip(
                            selected = fmts.contains(v),
                            onClick = { fmts = if (fmts.contains(v)) fmts - v else fmts + v },
                            label = { Text(v, style = MaterialTheme.typography.labelSmall) }
                        )
                    }
                }

                Text(
                    s.ruleSizeIn,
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
                    s.rulePixelIn,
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
                    s.ruleOverrideLabel,
                    style = MaterialTheme.typography.labelMedium,
                    modifier = Modifier.padding(top = 12.dp)
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = quality,
                        onValueChange = { quality = it.filter(Char::isDigit).take(3) },
                        label = { Text(s.ruleQualityLabel) },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedTextField(
                        value = targetKB,
                        onValueChange = { targetKB = it.filter(Char::isDigit).take(7) },
                        label = { Text(s.ruleTargetKbLabel) },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                }
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                    modifier = Modifier.padding(top = 6.dp)
                ) {
                    listOf<Pair<Int?, String>>(
                        null to s.ruleKeep, 0 to s.ruleFollow, 1 to "JPG", 2 to "PNG", 3 to "WEBP"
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
                        Text(s.delete, color = MaterialTheme.colorScheme.error)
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
                }) { Text(s.save) }
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(s.cancel) } }
    )
}

@Composable
private fun PresetRow(preset: Preset, onEdit: () -> Unit) {
    val s = LocalStrings.current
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
                preset.summary(s),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        OutlinedButton(onClick = onEdit) { Text(s.editItem) }
    }
}

/** Preset editing: a name plus a full parameter set, reusing the parameter controls of the process page with the bottom buttons hidden */
@Composable
private fun PresetEditorDialog(
    title: String,
    initial: Preset,
    factory: Preset,
    onDismiss: () -> Unit,
    onSave: (Preset) -> Unit
) {
    val s = LocalStrings.current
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
                    label = { Text(s.presetNameLabel) },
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
                    }) { Text(s.restoreDefaults) }
                    Spacer(Modifier.weight(1f))
                    TextButton(onClick = onDismiss) { Text(s.cancel) }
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
                    ) { Text(s.save) }
                }
            }
        }
    }
}

@Composable
private fun SectionPageHeader(title: String, onBack: () -> Unit) {
    val s = LocalStrings.current
    Row(
        Modifier.fillMaxWidth().padding(top = 6.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        IconButton(onClick = onBack) {
            Icon(
                Icons.Filled.KeyboardArrowLeft,
                contentDescription = s.backToSettings,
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
    val s = LocalStrings.current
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
    val s = LocalStrings.current
    HorizontalDivider(
        Modifier.padding(vertical = 6.dp),
        color = MaterialTheme.colorScheme.outlineVariant
    )
}

@Composable
private fun SectionTitle(text: String) {
    val s = LocalStrings.current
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
    val s = LocalStrings.current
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
    val s = LocalStrings.current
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
    val s = LocalStrings.current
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

/** Three theme states: follow system, light and dark */
@Composable
private fun ThemeModeRow(selected: Int, onSelect: (Int) -> Unit) {
    val s = LocalStrings.current
    val labels = listOf(s.themeFollow, s.themeLight, s.themeDark)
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
 * Palette grid: nine entries in three columns, so every row is full. The last two
 * cards take a user chosen accent instead of a built-in one. The outer container
 * scrolls vertically, so the grid is built from rows rather than a lazy grid.
 */
@Composable
private fun PaletteGrid(
    palettes: List<TuyaPalette>,
    selectedId: String,
    onSelect: (String) -> Unit
) {
    Column(Modifier.fillMaxWidth().padding(top = 10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        palettes.chunked(3).forEach { row ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                row.forEach { p ->
                    PaletteCard(
                        palette = p,
                        selected = p.id == selectedId,
                        modifier = Modifier.weight(1f),
                        onClick = { onSelect(p.id) }
                    )
                }
                // Equal width spacers keep the last card from stretching if the
                // palette count ever stops being a multiple of three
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
    val s = LocalStrings.current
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
        // Name, the default marker and the selection check share one line: a badge
        // on its own line read as a stray label under the name
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                s.paletteName(palette.id),
                style = MaterialTheme.typography.bodySmall,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            if (palette.isDefault) {
                Text(
                    s.paletteDefault,
                    style = MaterialTheme.typography.labelSmall,
                    color = scheme.onSurfaceVariant.copy(alpha = 0.7f),
                    maxLines = 1
                )
            }
            if (selected) {
                Text(" ✓", color = scheme.primary, style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}

/** In-app language: follow the system, or pin Chinese or English. */
@Composable
private fun LanguageRow(selected: String, onSelect: (String) -> Unit) {
    val s = LocalStrings.current
    val options = listOf(
        Prefs.LANG_SYSTEM to s.themeFollow,
        Prefs.LANG_ZH to s.langChinese,
        Prefs.LANG_EN to s.langEnglish
    )
    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(top = 6.dp)) {
        options.forEachIndexed { i, (value, label) ->
            SegmentedButton(
                selected = selected == value,
                onClick = { onSelect(value) },
                shape = SegmentedButtonDefaults.itemShape(i, options.size)
            ) { Text(label, fontSize = 13.sp, maxLines = 1) }
        }
    }
}

/**
 * Accent editor of the two customizable palettes. One hue, saturation and
 * brightness triple drives the accent, and the derived light and dark schemes
 * preview live above the sliders, so the result is visible before saving.
 */
@Composable
private fun CustomPaletteDialog(
    paletteId: String,
    initial: Color,
    onDismiss: () -> Unit,
    onApply: (Color) -> Unit
) {
    val s = LocalStrings.current
    val hsv = remember(initial) {
        val values = FloatArray(3)
        android.graphics.Color.colorToHSV(initial.toArgb(), values)
        values
    }
    var hue by remember { mutableFloatStateOf(hsv[0]) }
    var sat by remember { mutableFloatStateOf(hsv[1]) }
    // Keep the picked value inside a range that stays legible as a primary color
    var bright by remember { mutableFloatStateOf(hsv[2].coerceIn(0.35f, 0.85f)) }
    val accent = Color.hsv(hue, sat, bright)
    val preview = customPalette(paletteId, accent)

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(s.paletteEditTitle) },
        text = {
            Column(Modifier.fillMaxWidth()) {
                Row(Modifier.fillMaxWidth().height(34.dp).clip(RoundedCornerShape(8.dp))) {
                    Box(Modifier.weight(1f).fillMaxHeight().background(preview.lightPrimary))
                    Box(Modifier.weight(1f).fillMaxHeight().background(PalettePreviewBackdrop))
                    Box(Modifier.weight(1f).fillMaxHeight().background(preview.darkPrimary))
                }
                ChannelSlider(s.hueLabel, hue, 0f..360f) { hue = it }
                ChannelSlider(s.satLabel, sat, 0f..1f) { sat = it }
                ChannelSlider(s.brightLabel, bright, 0.2f..0.95f) { bright = it }
            }
        },
        confirmButton = { TextButton(onClick = { onApply(accent) }) { Text(s.save) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(s.cancel) } }
    )
}

@Composable
private fun ChannelSlider(
    label: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    onChange: (Float) -> Unit
) {
    Column(Modifier.padding(top = 4.dp)) {
        Text(label, style = MaterialTheme.typography.labelMedium)
        Slider(value = value, onValueChange = onChange, valueRange = range)
    }
}
