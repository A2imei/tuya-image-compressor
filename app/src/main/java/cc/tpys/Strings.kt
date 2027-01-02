package cc.tpys

import android.content.Context
import androidx.compose.runtime.staticCompositionLocalOf
import java.util.Locale

/**
 * Localization contract for every user-visible string.
 *
 * Why an interface instead of `res/values-en`: the app builds most sentences with
 * runtime values (counts, sizes, file names). A typed contract makes the compiler
 * reject an incomplete translation, so the English build can never silently fall
 * back to Chinese. `strings.xml` is still used for the launcher label.
 *
 * Chinese is the source language and stays the default; every member below has
 * exactly one implementation per language, and no member may return text in the
 * other language.
 */
interface Strings {

    /** BCP-47 language tag of this table, for logging and tests. */
    val lang: String

    /** Name of the folder created under Pictures for default output. */
    val outputFolderName: String

    /**
     * Render a structured processing note. Implemented per language so a note
     * created before a language switch is re-rendered in the new language.
     */
    fun note(n: Note): String

    // ------------------------------------------------------------ rules

    val ruleAnyFormat: String
    fun ruleQuality(q: Int): String
    fun ruleOutput(format: String): String
    val ruleNoSizeLimit: String
    val rulePngOptimize: String
    val rulePngKeep: String
    val ruleNoChange: String
    val listSeparator: String

    /** Output format name by [Params.format] code: 0 original, 1 JPG, 2 PNG, 3 WebP. */
    fun formatName(code: Int): String

    /** WebP encoding mode name: 0 lossy, 1 near-lossless, 2 lossless, 3 auto. */
    fun webpModeName(mode: Int): String

    /** Theme palette display name by stable palette id. */
    val paletteDefault: String
    fun paletteName(id: String): String

    // ------------------------------------------------------------ appearance editors

    /** Opens the accent editor of a user colored palette. */
    val paletteAdjust: String
    val paletteEditTitle: String
    val hueLabel: String
    val satLabel: String
    val brightLabel: String

    /** Language section of the settings screen. */
    val sectionLanguage: String
    val langChinese: String
    val langEnglish: String

    // ------------------------------------------------------------ parameter labels

    val formatFollowInput: String
    val webpLossless: String
    val webpNearLossless: String
    val webpAuto: String

    /** Suffix marking sharp_yuv in the short format label, including its separator. */
    val sharpSuffix: String

    val sizeOriginal: String
    fun sizeLongEdge(v: Int): String
    fun sizeShortEdge(v: Int): String
    fun sizePercent(v: Int): String
    fun sizeWidth(v: Int): String
    fun sizeHeight(v: Int): String
    fun sizeBox(w: Int, h: Int): String

    /** "quality 80" segment of a one line parameter summary, with its separator. */
    fun summaryQuality(q: Int): String

    /** "<= 200 KB" segment of a one line parameter summary, with its separator. */
    fun summaryTarget(kb: Int): String

    // ------------------------------------------------------------ log

    val logNotInitialized: String
    val logReadFailed: String
    val logEmpty: String
    fun logExportName(stamp: String): String

    // ------------------------------------------------------------ notifications

    /** Title of the completion notification. */
    fun notifyTitle(cancelled: Boolean, done: Int, failed: Int): String

    /** Size line: `1.2 MB -> 800 KB (66%)`, or just the saving when sizes are unknown. */
    fun notifySize(src: String, out: String, pct: Int, saved: String): String

    /** Saving only, used when the batch had no comparable pair. */
    fun notifySaved(saved: String): String

    /** Appended per skipped image. */
    fun notifySkipped(count: Int): String

    /** Appended with the elapsed time, including the separator. */
    fun notifyElapsed(text: String): String

    val notifyChannelDone: String
    val notifyChannelDoneDesc: String

    // ------------------------------------------------------------ foreground service

    fun serviceProcessing(count: Int): String
    val serviceProcessingUnknown: String
    val serviceChannel: String

    // ------------------------------------------------------------ navigation

    val tabHome: String
    val tabFiles: String
    val tabSettings: String

    // ------------------------------------------------------------ folder picker

    val pickerTitle: String
    val pickerRoot: String
    val pickerUp: String
    val pickerNoSubdirs: String
    val pickerNoImages: String
    val pickerImport: String
    val cancel: String

    // ------------------------------------------------------------ transient messages

    /** Import result, with the skipped detail appended when something was gated. */
    fun intakeAdded(added: Int, skipped: String?): String
    fun countAnimated(n: Int): String
    fun countHdr(n: Int): String
    fun removedCount(n: Int): String
    fun clearedCount(n: Int): String
    fun coreNotLoaded(detail: String): String
    val noFailedImages: String
    fun batchInterrupted(detail: String): String

    /** Sort menu entries. */
    val sortNameAsc: String
    val sortNameDesc: String
    val sortSizeDesc: String
    val sortSizeAsc: String
    val sortPixelsDesc: String
    val sortPixelsAsc: String
    val sortFormat: String

    // ------------------------------------------------------------ file browser

    val sortByName: String
    val sortBySize: String
    val sortByDate: String
    val sortByType: String
    fun browserOpenFailed(path: String, detail: String): String
    val permissionDenied: String
    val volumeInternal: String
    fun volumeSdCard(name: String): String
    val browserRoot: String
    val notAnImage: String
    val nothingSelectable: String
    val phaseExpand: String
    val phaseProbe: String
    val phaseInPlace: String
    val nothingToProcess: String
    val allInvalid: String
    val scanCancelled: String
    fun batchFailed(detail: String): String
    fun failureLine(name: String, reason: String): String
    val processingFailed: String
    val inPlaceConfirmTitle: String
    fun inPlaceConfirmBody(a0: Any?): String
    val inPlaceNote1: String
    val inPlaceNote2: String
    val inPlaceNote3: String
    val startBtn: String
    val abortedLabel: String
    val inPlaceDone: String
    fun reportCounts(a0: Any?, a1: Any?, a2: Any?): String
    fun reportRatio(a0: Any?, a1: Any?): String
    val failuresTitle: String
    val gotIt: String
    val noAllFiles: String
    val grantAccess: String
    fun journalPending(a0: Any?): String
    val goUp: String
    val readingDir: String
    val emptyDir: String
    val emptyDirHint: String
    val swipeHint: String
    val dirTree: String
    val refresh: String
    fun selectedCount(a0: Any?): String
    fun entriesCount(a0: Any?): String
    fun sortLabelText(a0: Any?): String
    val thumbOn: String
    val thumbOff: String
    val reading: String
    fun phaseFound(a0: Any?, a1: Any?): String
    val folderLabel: String
    fun unsupportedSize(a0: Any?): String
    val enter: String
    val sortModeTitle: String
    val sortReverse: String
    val sortLocalOnly: String
    val sortLocalOnlyHint: String
    val sortReverseHint: String
    val apply: String
    val volumes: String
    val currentPath: String
    val close: String
    val stoppingEn: String
    val stopBtn: String
    val skipThis: String
    val selectAll: String
    val selectAllShort: String
    val invertSel: String
    val byType: String
    val byTypeTitle: String
    val byTypeHint: String
    val byTypeEmpty: String
    fun byTypeConfirm(n: Any?): String
    val startCompress: String
    val inPlaceFooter: String
    val imageLabel: String
    fun elapsedText(a0: Any?): String
    val namingSrcOriginal: String
    val namingSrcRandom: String
    val namingSrcTime: String
    val namingSrcTemplate: String
    val errOpenTarget: String
    val logExported: String
    val exportFailed: String
    val setThumbTitle: String
    val setThumbDesc: String
    val setDimTitle: String
    val setDimDesc: String
    val setTapPreviewTitle: String
    val setTapPreviewDesc: String
    val setCompareTitle: String
    val setCompareDescOn: String
    val setCompareDescOff: String
    val setLongPressTitle: String
    val setLongPressDesc: String
    val setProgressTitle: String
    val setProgressDescOn: String
    val setProgressDescOff: String
    val webpLosslessDesc: String
    val webpNearLosslessDesc: String
    val webpAutoDescA: String
    val webpAutoDescB: String
    val webpLossyDesc: String
    val webpMethodLabel: String
    val webpM4: String
    val webpM6Toast: String
    val webpM6: String
    val webpMethodStatsA: String
    val webpMethodStatsB: String
    val webpMethodStatsC: String
    val sharpYuvTitle: String
    val sharpYuvDescA: String
    val sharpYuvDescB: String
    val sharpYuvOnlyLossy: String
    val sharpYuvAutoA: String
    val sharpYuvAutoB: String
    fun sharpYuvWarnBlocked(a0: Any?): String
    val sharpYuvWarnTail: String
    val sharpYuvLossyOnly: String
    val sharpYuvColorOnly: String
    val setSmallSkipTitle: String
    val setSmallSkipDesc: String
    val setFormatHintTitle: String
    val setFormatHintDescOn: String
    val setFormatHintDescOff: String
    val setAllFilesLabel: String
    val setAllFilesOk: String
    val setAllFilesNo: String
    val regrant: String
    val setBatteryLabel: String
    val setBatteryOk: String
    val setBatteryNo: String
    val view: String
    val goSettings: String
    val setNotifyTitle: String
    val setNotifyDesc: String
    val setFgsTitle: String
    val setFgsDesc: String
    val sectionBottomBar: String
    val optIconText: String
    val optIconOnly: String
    val sectionList: String
    val setCompactTitle: String
    val setCompactDesc: String
    val sectionPresetButtons: String
    val sectionPresetDesc: String
    val sectionSkip: String
    val setSkipAnimTitle: String
    val setSkipAnimDesc: String
    val setSkipHdrTitle: String
    val setSkipHdrDesc: String
    val sectionPerf: String
    val setParallelTitle: String
    val setParallelDescOn: String
    val setParallelDescOn2: String
    val setParallelDescOn3: String
    val setParallelDescOff: String
    val sectionLossless: String
    val setOxipngTitle: String
    val setOxipngDesc: String
    val sectionWebpMode: String
    val pageInterface: String
    val pageImage: String
    val pagePermission: String
    val settingsTitle: String
    val sectionTheme: String
    val setDarkMode: String
    val sectionPalette: String
    val sectionPaletteDesc: String
    val pageInterfaceSummary: String
    val count4: String
    val pageImageSummary: String
    val count5: String
    val sectionOutDir: String
    val edit: String
    val clearBlocked: String
    val clearAlreadyEmpty: String
    val clearing: String
    val clearBtn: String
    val setBatchDirTitle: String
    val setBatchDirDesc: String
    val sectionOutName: String
    val nameKeepDesc: String
    val nameTemplateDesc: String
    val nameSuffixDesc: String
    val nameTemplateLabel: String
    val namePlaceholders: String
    fun nameExample(a0: Any?): String
    val setOverwriteTitle: String
    val setOverwriteDesc: String
    val sectionRules: String
    val sectionRulesDesc: String
    val rulesEmpty: String
    fun ruleName(a0: Any?): String
    val newRuleName: String
    val newRule: String
    val sectionMeta: String
    val setExifTitle: String
    val setExifDesc: String
    val setExifNote: String
    val setIccTitle: String
    val setIccDesc: String
    val setIccNote: String
    val setIccGrayNote: String
    val pagePermissionSummary: String
    val sectionAbout: String
    val appVersion: String
    fun versionLine(a0: Any?, a1: Any?): String
    val coreLib: String
    val coreLibHint: String
    val netPermission: String
    val netDeclared: String
    val netAbsent: String
    val netWarn: String
    val netDesc: String
    val logTitle: String
    val logSummary: String
    val logDesc: String
    val outDirTitle: String
    val absPath: String
    val defaultPathHint: String
    val ok: String
    val restoreDefaults: String
    val clearDirTitle: String
    fun clearDirHead(a0: Any?): String
    fun clearDirWarn(a0: Any?): String
    fun clearDone(a0: Any?): String
    val clearPartial: String
    val presetBtn1: String
    val presetBtn2: String
    val aboutLibsTitle: String
    fun aboutVersionLine(a0: Any?, a1: Any?): String
    val aboutNoteA: String
    val aboutNoteB: String
    val logDialogDesc: String
    val logEmptyText: String
    val logCleared: String
    val export: String
    val ruleEditTitle: String
    val ruleNewTitle: String
    val ruleNameLabel: String
    val ruleFormats: String
    val ruleSizeIn: String
    val rulePixelIn: String
    val ruleOverrideLabel: String
    val ruleQualityLabel: String
    val ruleTargetKbLabel: String
    val ruleKeep: String
    val ruleFollow: String
    val delete: String
    val save: String
    val presetNameLabel: String
    val backToSettings: String
    val themeFollow: String
    val themeLight: String
    val themeDark: String
    val editItem: String
    val losslessShort: String
    val nearLosslessShort: String
    val fmtOriginal: String
    val webpLossyQuality: String
    val webpAutoContent: String
    val deleteOriginals: String
    val disguise: String
    val disguiseHint: String
    val backToTop: String
    val appTitle: String
    val engineSystem: String
    val engineDescApp: String
    val engineDescSystem: String
    val runningWaitDelete: String

    /** 主页队列批被文件页原地批挡住时的提示 */
    val busyBrowserRunning: String

    /** 文件页原地批被主页队列批挡住时的提示 */
    val busyHomeRunning: String
    val emptyList: String
    val emptyHintA: String
    val emptyHintSortA: String
    val emptyHintSortB: String
    fun emptyHintTail(a0: Any?): String
    val modeTuya: String
    val modeSystem: String
    fun statusStopping(a0: Any?, a1: Any?): String
    fun statusRunning(a0: Any?, a1: Any?): String
    fun selectedN(a0: Any?): String
    fun selectedShort(a0: Any?): String
    val selectHintLong: String
    fun retryN(a0: Any?): String
    val sortBtn: String
    val reportCancelled: String
    fun reportDone(a0: Any?): String
    fun reportSkippedFrag(a0: Any?): String
    fun reportFailedFrag(a0: Any?): String
    fun reportSavedFrag(a0: Any?): String
    val copyStopped: String
    val copyDonePrefix: String
    val copyImageSuffix: String
    val copySkippedPrefix: String
    val copyFailedPrefix: String
    val copySizePrefix: String
    val copySavedPrefix: String
    val copyTookPrefix: String
    val copySecondsSuffix: String
    val copyOutDirPrefix: String
    val sumStopped: String
    fun sumDone(a0: Any?): String
    fun sumSkippedFrag(a0: Any?): String
    fun sumFailedFrag(a0: Any?): String
    val sumSavedPrefix: String
    val copyDoneBtn: String
    val copyBtn: String
    fun suggestDetected(a0: Any?): String
    val suggestWhy: String
    val labelOutFormat: String
    val labelMaxSize: String
    val hintUnlimited: String
    val hintMaxSizeRule: String
    val labelQuality: String
    val brightnessTitle: String
    val brightnessPreviewBtn: String
    fun inPlaceDirSplit(local: Int, other: Int): String
    fun inPlaceOnlyCurrentDir(n: Int): String
    fun inPlaceDisguiseWarn(fmt: String): String
    val brightnessHint: String
    val setBrightnessBarTitle: String
    val setBrightnessBarDesc: String
    fun inPlaceBrightnessApply(v: String): String
    val addToHomeCd: String
    val browserAddRunningBusy: String
    fun browserAddBanner(added: Int, dup: Int, cap: Int): String
    val brightnessPreviewHint: String
    val hintQuality: String
    val labelMaxDim: String
    val labelWidth: String
    val labelHeight: String
    val longEdgePx: String
    val shortEdgePx: String
    val pctLabel: String
    val dimHint1: String
    val dimHint2: String
    val dimHint3: String
    val dimHint4: String
    val resetBtn: String
    val screenBtn: String
    val dimWH: String
    val dimLong: String
    val dimShort: String
    val skipWord: String
    val failWord: String
    val processingDots: String
    val dragSortDesc: String
    val removeBtn: String
    val outLabel: String
    val srcLabel: String
    fun outSizeLabel(a0: Any?): String
    val fitLabel: String
    val loadingText: String
    val srcFiles: String
    val swipeClearHint: String
    val noPermWarn: String
    fun deleteFail(a0: Any?): String
    val noDeletable: String
    fun deletePartial(a0: Any?, a1: Any?, a2: Any?): String
    fun deleteDone(a0: Any?, a1: Any?): String
    val deleteAskTitle: String
    fun deleteAskBody(a0: Any?, a1: Any?): String
    val deleteAskNote: String
    val deleteNoPerm: String
    val continueBtn: String
    fun unfinishedTitle(a0: Any?): String
    fun unfinishedBody(a0: Any?): String
    val unfinishedNote: String
    fun unfinishedNote2(a0: Any?): String
    val deleteAnyway: String
    val engineInfoTitle: String
    val engineAppTitle: String
    val engineApp1: String
    val engineApp2: String
    val engineApp3: String
    val engineApp4: String
    val engineSysTitle: String
    val engineSys1: String
    val engineSys2: String
    val engineSys3: String
    val engineSys4: String
    val engineSys5: String
    val engineSys6: String
    val engineSys7: String
    val engineHowTitle: String
    val engineHow1: String
    val engineHow2: String
    val engineHow3: String
    val engineInfoNote: String
    val needPermTitle: String
    val needPermBody: String
    val grantedLabel: String
    fun sumTook(a0: Any?): String
    fun compareHint(a0: Any?): String
    // @@IFACE_END
}

/** Shared helpers for the two tables. */
internal object NoteText {

    /** Replaces `{0}`, `{1}` and so on with the positional arguments. */
    fun fill(tpl: String, args: List<Any?>): String {
        if (args.isEmpty()) return tpl
        var out = tpl
        args.forEachIndexed { i, v -> out = out.replace("{$i}", v?.toString().orEmpty()) }
        return out
    }

    /** Appends the raw decoder message, kept verbatim for troubleshooting. */
    fun zh(base: String, n: Note): String =
        if (n.args.isEmpty()) base else "$base（原：${n.text(0)}）"

    fun en(base: String, n: Note): String =
        if (n.args.isEmpty()) base else "$base (detail: ${n.text(0)})"
}

object StringsZh : Strings {

    override val lang: String = "zh"

    override val outputFolderName: String = "图压"

    override fun note(n: Note): String = when (n.key) {
        NoteKey.ReadFailed -> "读取失败"
        NoteKey.EmptyFile -> "空文件"
        NoteKey.CopyFailed -> "复制失败：${n.text(0)}"
        NoteKey.SmallWebpCopied -> "原图小于 50KB，已原样复制（跳过转 WebP）"
        NoteKey.NotWrittenLarger -> "压缩后更大，未写出"
        NoteKey.SkippedByUser -> "已跳过"
        NoteKey.DecodeFailed ->
            NoteText.zh("解码失败，该文件可能已损坏或编码格式不受本机支持", n)
        NoteKey.DecodeUnsupported ->
            NoteText.zh("系统解不出此 AVIF/HEIC 的像素（多为 10-bit 或编码器特性本机不支持）", n)
        NoteKey.DecodeOom ->
            NoteText.zh("解码内存不足，试试降低「最大尺寸」后重试", n)
        NoteKey.AvifBitDepth ->
            "${n.num(0)}-bit AVIF 本机不支持（系统仅保证 8-bit），请用电脑转成 JPG 后导入"
        NoteKey.EncodeFailed -> NoteText.zh("编码失败", n)
        NoteKey.UnsupportedFormat -> NoteText.zh("不支持的格式", n)
        NoteKey.ResizeFailed -> NoteText.zh("缩放失败", n)
        NoteKey.TooLarge -> NoteText.zh("图片过大", n)
        NoteKey.CoreNotLoaded -> "核心库未加载"
        NoteKey.CoreCallFailed -> "调用核心库失败"
        NoteKey.ProcessError -> "处理异常"
        NoteKey.WriteFailed -> "写入失败：${n.text(0)}"
        NoteKey.InPlaceNoSource -> "原地处理缺少源路径"
        NoteKey.NoParentDir -> "源文件没有上级目录"
        NoteKey.TargetExists -> "目标同名文件已存在，未覆盖：${n.text(0)}"
        NoteKey.LowSpace -> "目录剩余空间不足：需要约 ${n.num(0)}MB"
        NoteKey.VerifyFailed -> "新文件校验失败，已保留原图"
        NoteKey.DeleteSourceFailed -> "新文件已写入，但原文件删除失败；重启后会继续清理"
        NoteKey.OutDirMissing -> "输出目录不存在"
        NoteKey.ExifWritten -> "EXIF 已随图写回；相册的可逆编辑记录不保留"
        NoteKey.ExifTooLarge -> "EXIF 过大（${n.num(0)}KB，上限 64KB），本次未写入"
        NoteKey.ExifNoExt -> "输出 ${n.text(0)} 不带 EXIF"
        NoteKey.NoExif -> "原图没有 EXIF"
        NoteKey.HeifExifWritten -> "已转成主像素并写回 EXIF；相册的可逆编辑记录不保留"
        NoteKey.HeifNoExif -> "HEIC/AVIF 已转成主像素，EXIF 与编辑记录都没有保留"
        NoteKey.AlbumPrivateData -> "原图带相册私有数据，转换后编辑历史不可回退"
        NoteKey.CopiedSkipped -> "已原样复制"
        NoteKey.SystemEncodeFailed -> "系统编码失败：该格式本机不支持"
        NoteKey.SystemDecodeOom -> "系统解码内存不足，试试降低最大尺寸"
        NoteKey.SystemFailed -> "系统处理失败：${n.text(0)}"
        NoteKey.GatedAnimated -> "动图，已跳过"
        NoteKey.GatedHdr -> "Ultra HDR，压了会丢 HDR"
    }

    override val ruleAnyFormat: String = "任意格式"
    override fun ruleQuality(q: Int): String = "质量 $q"
    override fun ruleOutput(format: String): String = "输出 $format"
    override val ruleNoSizeLimit: String = "不限体积"
    override val rulePngOptimize: String = "PNG 优化"
    override val rulePngKeep: String = "PNG 不优化"
    override val ruleNoChange: String = "不改变参数"
    override val listSeparator: String = "、"

    override fun formatName(code: Int): String = when (code) {
        1 -> "JPG"
        2 -> "PNG"
        3 -> "WebP"
        else -> "原格式"
    }

    override fun webpModeName(mode: Int): String = when (mode) {
        1 -> "近无损"
        2 -> "无损"
        3 -> "自动"
        else -> "有损"
    }

    override val paletteDefault: String = "默认"
    override fun paletteName(id: String): String = when (id) {
        "violet" -> "紫罗兰"
        "teal" -> "青碧"
        "blue" -> "靛蓝"
        "emerald" -> "翡翠"
        "graphite" -> "石墨"
        "mono" -> "素墨"
        "custom1" -> "自定义 1"
        "custom2" -> "自定义 2"
        else -> "经典"
    }

    override val paletteAdjust: String = "调整颜色"
    override val paletteEditTitle: String = "自定义配色"
    override val hueLabel: String = "色相"
    override val satLabel: String = "饱和度"
    override val brightLabel: String = "明度"

    override val sectionLanguage: String = "语言"
    override val langChinese: String = "中文"
    override val langEnglish: String = "English"

    override val formatFollowInput: String = "跟随输入"
    override val webpLossless: String = "WEBP 无损"
    override val webpNearLossless: String = "WEBP 近无损"
    override val webpAuto: String = "WEBP 自动"
    override val sharpSuffix: String = "·锐"

    override val sizeOriginal: String = "原尺寸"
    override fun sizeLongEdge(v: Int): String = "长边 ≤$v"
    override fun sizeShortEdge(v: Int): String = "短边 ≤$v"
    override fun sizePercent(v: Int): String = "$v%"
    override fun sizeWidth(v: Int): String = "宽 ≤$v"
    override fun sizeHeight(v: Int): String = "高 ≤$v"
    override fun sizeBox(w: Int, h: Int): String = "≤${w}×${h}"

    override fun summaryQuality(q: Int): String = " · 质量 $q"
    override fun summaryTarget(kb: Int): String = " · ≤${kb}KB"

    override val logNotInitialized: String = "日志尚未初始化"
    override val logReadFailed: String = "日志读取失败"
    override val logEmpty: String = "暂无日志"
    override fun logExportName(stamp: String): String = "图压日志-$stamp.txt"

    override fun notifyTitle(cancelled: Boolean, done: Int, failed: Int): String = when {
        cancelled -> "已中止 · 完成 $done 张"
        failed > 0 -> "完成 $done 张 · 失败 $failed 张"
        else -> "完成 $done 张"
    }

    override fun notifySize(src: String, out: String, pct: Int, saved: String): String =
        "$src → $out（$pct%）　省 $saved"

    override fun notifySaved(saved: String): String = "省 $saved"

    override fun notifySkipped(count: Int): String = "　跳过 $count 张"

    override fun notifyElapsed(text: String): String = "　$text"

    override val notifyChannelDone: String = "完成提醒"
    override val notifyChannelDoneDesc: String = "批量压缩结束后提示结果"

    override fun serviceProcessing(count: Int): String = "正在处理 $count 张图片"
    override val serviceProcessingUnknown: String = "正在处理图片"
    override val serviceChannel: String = "压缩任务"

    override val tabHome: String = "主页"
    override val tabFiles: String = "文件"
    override val tabSettings: String = "设置"

    override val pickerTitle: String = "选择文件夹"
    override val pickerRoot: String = "根目录"
    override val pickerUp: String = "上一级"
    override val pickerNoSubdirs: String = "此目录下没有子文件夹"
    override val pickerNoImages: String = "该文件夹及其子目录里没有可处理的图片"
    override val pickerImport: String = "导入此文件夹"
    override val cancel: String = "取消"

    override fun intakeAdded(added: Int, skipped: String?): String =
        if (skipped == null) "已加入 $added 张" else "已加入 $added 张（跳过 $skipped）"

    override fun countAnimated(n: Int): String = "$n 张动图"
    override fun countHdr(n: Int): String = "$n 张 HDR"
    override fun removedCount(n: Int): String = "已删除 $n 张"
    override fun clearedCount(n: Int): String = "已清空 $n 张"
    override fun coreNotLoaded(detail: String): String = "核心库未加载：$detail"
    override val noFailedImages: String = "没有失败的图片"
    override fun batchInterrupted(detail: String): String = "批次异常中断：$detail"

    override val sortNameAsc: String = "名称 A→Z"
    override val sortNameDesc: String = "名称 Z→A"
    override val sortSizeDesc: String = "体积 大→小"
    override val sortSizeAsc: String = "体积 小→大"
    override val sortPixelsDesc: String = "分辨率 高→低"
    override val sortPixelsAsc: String = "分辨率 低→高"
    override val sortFormat: String = "按格式分组"

    override val sortByName: String = "按名称"
    override val sortBySize: String = "按大小"
    override val sortByDate: String = "按日期"
    override val sortByType: String = "按类型"
    override fun browserOpenFailed(path: String, detail: String): String = "打不开 $path：$detail"
    override val permissionDenied: String = "没有权限"
    override val volumeInternal: String = "内部存储"
    override fun volumeSdCard(name: String): String = "存储卡 $name"
    override val browserRoot: String = "根"
    override val notAnImage: String = "这个文件不是图片，不能加入压缩"
    override val nothingSelectable: String = "当前目录没有可选中的图片或文件夹"
    override val phaseExpand: String = "正在展开所选文件夹"
    override val phaseProbe: String = "正在读取图片信息"
    override val phaseInPlace: String = "正在原地处理"
    override val nothingToProcess: String = "所选项目里没有可处理的图片"
    override val allInvalid: String = "图片都已失效或无法读取"
    override val scanCancelled: String = "已取消扫描"
    override fun batchFailed(detail: String): String = "批次异常：$detail"
    override fun failureLine(name: String, reason: String): String = "$name：$reason"
    override val processingFailed: String = "处理失败"
    override val inPlaceConfirmTitle: String = "原地替换所选图片？"
    override fun inPlaceConfirmBody(a0: Any?): String =
        NoteText.fill("已选 {0} 项（文件夹会展开处理里面的全部图片）", listOf(a0))
    override val inPlaceNote1: String = "每张图写回原目录，成功后替换源文件，不额外留副本。"
    override val inPlaceNote2: String = "写入失败、压缩后更大或被保护规则挡下时，原图保持不动。"
    override val inPlaceNote3: String = "若中途进程被杀，下次启动会按日志收尾。"
    override val startBtn: String = "开始"
    override val abortedLabel: String = "已中止"
    override val inPlaceDone: String = "原地处理完成"
    override fun reportCounts(a0: Any?, a1: Any?, a2: Any?): String =
        NoteText.fill("完成 {0} · 跳过 {1} · 失败 {2}", listOf(a0, a1, a2))
    override fun reportRatio(a0: Any?, a1: Any?): String =
        NoteText.fill("（{0}%）· 省 {1}", listOf(a0, a1))
    override val failuresTitle: String = "失败项（最多列 5 条）"
    override val gotIt: String = "知道了"
    override val noAllFiles: String = "没有「所有文件访问权限」，目录可能读不全"
    override val grantAccess: String = "去授权"
    override fun journalPending(a0: Any?): String =
        NoteText.fill("上次原地处理有 {0} 项没收尾，已留在应用日志目录待查", listOf(a0))
    override val goUp: String = "返回上级"
    override val readingDir: String = "正在读取目录…"
    override val emptyDir: String = "此目录是空的"
    override val emptyDirHint: String = "多选时可以继续返回上级或进入子文件夹，已选项会保留"
    override val swipeHint: String = "先右滑选中文件或文件夹"
    override val dirTree: String = "目录树"
    override val refresh: String = "刷新"
    override fun selectedCount(a0: Any?): String =
        NoteText.fill("已选 {0} 项 · 跨目录保留", listOf(a0))
    override fun entriesCount(a0: Any?): String =
        NoteText.fill("当前 {0} 项 · 右滑选中", listOf(a0))
    override fun sortLabelText(a0: Any?): String =
        NoteText.fill("排序 · {0}", listOf(a0))
    override val thumbOn: String = "缩略图：开"
    override val thumbOff: String = "缩略图：关"
    override val reading: String = "正在读取"
    override fun phaseFound(a0: Any?, a1: Any?): String =
        NoteText.fill("{0} · 已找到 {1} 张", listOf(a0, a1))
    override val folderLabel: String = "文件夹"
    override fun unsupportedSize(a0: Any?): String =
        NoteText.fill("{0} · 不支持", listOf(a0))
    override val enter: String = "进入"
    override val sortModeTitle: String = "排序方式"
    override val sortReverse: String = "逆向排序"
    override val sortLocalOnly: String = "仅应用在该文件夹"
    override val sortLocalOnlyHint: String = "勾选后只记住当前目录；不勾选则应用到全部文件夹"
    override val sortReverseHint: String = "文件夹始终在前；逆向只反转同组内的顺序"
    override val apply: String = "应用"
    override val volumes: String = "存储卷"
    override val currentPath: String = "当前路径"
    override val close: String = "关闭"
    override val stoppingEn: String = "中止中…"
    override val stopBtn: String = "中止"
    override val skipThis: String = "跳过本张"
    override val selectAll: String = "全选"
    override val selectAllShort: String = "全选"
    override val invertSel: String = "反选"
    override val byType: String = "按类型"
    override val byTypeTitle: String = "按类型选择"
    override val byTypeHint: String = "只选中当前目录里勾选类型的图片，可任意搭配；已选的其他文件夹保留"
    override val byTypeEmpty: String = "当前目录没有图片"
    override fun byTypeConfirm(n: Any?): String =
        NoteText.fill("选中 {0} 张", listOf(n))
    override val startCompress: String = "开始压缩"
    override val inPlaceFooter: String = "原地替换：不新建副本；参数取主页/设置，输出目录不参与"
    override val imageLabel: String = "图片"
    override fun elapsedText(a0: Any?): String =
        NoteText.fill("耗时 {0} 秒", listOf(a0))
    override val namingSrcOriginal: String = "源文件名"
    override val namingSrcRandom: String = "随机字符"
    override val namingSrcTime: String = "日期时间"
    override val namingSrcTemplate: String = "模板"
    override val errOpenTarget: String = "无法打开目标文件"
    override val logExported: String = "日志已导出"
    override val exportFailed: String = "导出失败，请重试"
    override val setThumbTitle: String = "显示缩略图"
    override val setThumbDesc: String = "关闭后每行不再解码图片，列表更紧凑、更省内存"
    override val setDimTitle: String = "显示尺寸与格式"
    override val setDimDesc: String = "列表副标题加「4000×3000 · JPG」，一眼看出值不值得压"
    override val setTapPreviewTitle: String = "点击预览"
    override val setTapPreviewDesc: String = "点击列表项全屏预览（未压缩项可对比原图与当前亮度效果）"
    override val setCompareTitle: String = "预览对比"
    override val setCompareDescOn: String = "已压缩的图，预览时左右拖动对比原图与输出"
    override val setCompareDescOff: String = "需先开启「点击预览」"
    override val setLongPressTitle: String = "列表多选（右滑/长按）"
    override val setLongPressDesc: String = "开启后主页可右滑或长按列表项多选（右滑支持范围连选），从顶栏批量删除；压缩中或关闭时不触发"
    override val setProgressTitle: String = "单张处理进度"
    override val setProgressDescOn: String = "多路并行时该功能自动停用；串行或关掉并行后，单张超 3 秒才显示进度条"
    override val setProgressDescOff: String = "单张超过 3 秒才显示进度条与耗时，快图不闪"
    override val webpLosslessDesc: String = "无损：像素完全一致，适合截图/图标；照片体积会明显变大，质量与体积上限失效"
    override val webpNearLosslessDesc: String = "近无损：画面几乎一致、比无损小得多，适合截图/文字；仍吃质量与体积上限"
    override val webpAutoDescA: String = "自动：逐张判别内容，截图/文字走近无损、照片走有损；体积异常时自动回退有损。"
    override val webpAutoDescB: String = "质量仍作为有损档的基准；注意 sharp_yuv 只在判成有损的照片上生效，截图/插图走近无损时会被忽略"
    override val webpLossyDesc: String = "有损：按质量压缩，适合照片；下面可调质量与体积上限"
    override val webpMethodLabel: String = "编码力度（method）"
    override val webpM4: String = "m4 均衡"
    override val webpM6Toast: String = "m6：实测慢约 7 倍，体积只再小约 4%；批量不建议"
    override val webpM6: String = "m6 强力"
    override val webpMethodStatsA: String = "实测（38 张约 1 MP 的 PNG，四路并行，q80）：m4 用 2.8 秒 / 5.3 MB，m6 用 19.4 秒 / 5.1 MB"
    override val webpMethodStatsB: String = "——慢 7 倍，体积只小 4%。并行提速靠多核算力，m6 每张已把 CPU 吃满，"
    override val webpMethodStatsC: String = "四路并行几乎帮不上忙，所以差距被放大到 7 倍。m6 只适合少量大图慢慢压。"
    override val sharpYuvTitle: String = "锐利色彩转换（sharp_yuv）"
    override val sharpYuvDescA: String = "改进彩色图的 RGB→YUV 色度转换，彩色文字/细线等边缘更干净；正文照片提升很小、"
    override val sharpYuvDescB: String = "体积略增、编码变慢约一倍。纯黑白/灰度图没有色度信息，开关输出完全相同（正常现象）。"
    override val sharpYuvOnlyLossy: String = "仅「有损」档生效"
    override val sharpYuvAutoA: String = "自动档逐张判别：彩色照片判为有损时生效；截图/图形判为近无损、或纯灰度图时会被忽略，"
    override val sharpYuvAutoB: String = "输出与关闭完全相同"
    override fun sharpYuvWarnBlocked(a0: Any?): String =
        NoteText.fill("⚠ 当前「{0}」档 libwebp 不走有损色度转换，", listOf(a0))
    override val sharpYuvWarnTail: String = "sharp_yuv 不生效，输出与关闭完全相同。要用它请切到「有损·质量」"
    override val sharpYuvLossyOnly: String = "sharp_yuv 仅在「有损·质量」档生效；当前档位下输出不会有任何变化"
    override val sharpYuvColorOnly: String = "对有色图生效，体积可能略增；纯灰度图不会有变化"
    override val setSmallSkipTitle: String = "小图跳过转 WebP"
    override val setSmallSkipDesc: String = "原 JPG/PNG 小于 50KB 就不转换，原样复制到输出目录；这类图已被压得很狠，再转只会二次损失"
    override val setFormatHintTitle: String = "智能格式建议"
    override val setFormatHintDescOn: String = "自动模式已内置内容判别，无需此提示；切回手动模式后可重新开启"
    override val setFormatHintDescOff: String = "批量导入截图/图形时，在参数面板顶部提示改用无损"
    override val setAllFilesLabel: String = "所有文件访问权限"
    override val setAllFilesOk: String = "已授权，可写任意目录"
    override val setAllFilesNo: String = "未授权，无法写入任意目录"
    override val regrant: String = "重新授权"
    override val setBatteryLabel: String = "忽略电池优化"
    override val setBatteryOk: String = "已加入白名单，后台不易被掐"
    override val setBatteryNo: String = "未加入白名单，长时间压缩可能被系统中断"
    override val view: String = "查看"
    override val goSettings: String = "去设置"
    override val setNotifyTitle: String = "完成后通知"
    override val setNotifyDesc: String = "压缩结束后在通知栏保留结果；关闭后不提醒"
    override val setFgsTitle: String = "压缩时保持前台服务"
    override val setFgsDesc: String = "Android 15 起前台服务每日有累计时长上限"
    override val sectionBottomBar: String = "底栏显示"
    override val optIconText: String = "图标 + 文字"
    override val optIconOnly: String = "仅图标"
    override val sectionList: String = "列表"
    override val setCompactTitle: String = "简洁模式"
    override val setCompactDesc: String = "隐藏主页的说明性小字；操作、状态和结果数据保留"
    override val sectionPresetButtons: String = "预设按钮"
    override val sectionPresetDesc: String = "压缩参数面板右侧的两个按钮，点一下就用预设整套覆盖当前参数"
    override val sectionSkip: String = "跳过"
    override val setSkipAnimTitle: String = "跳过动图"
    override val setSkipAnimDesc: String = "GIF / 动态 WebP 重编码只会留下第一帧，默认不处理"
    override val setSkipHdrTitle: String = "跳过 HDR 照片"
    override val setSkipHdrDesc: String = "Ultra HDR 的增益图存在 APP2 里，重编码只保主图，HDR 层会整个丢掉"
    override val sectionPerf: String = "性能"
    override val setParallelTitle: String = "并行加速"
    override val setParallelDescOn: String = "小图最多 4 张同时压；按小→中→大分段跑，大图要等小图那批结束才轮到。"
    override val setParallelDescOn2: String = "更吃内存；真有两张以上同时跑时，逐张进度和「跳过本张」会自动隐藏。"
    override val setParallelDescOn3: String = "m6 强力档每张已吃满 CPU，并行几乎提不了速"
    override val setParallelDescOff: String = "已关闭：逐张串行，最省内存、行为最可预期，慢图可单独跳过"
    override val sectionLossless: String = "无损压缩"
    override val setOxipngTitle: String = "PNG 二次优化（oxipng）"
    override val setOxipngDesc: String = "输出 PNG 时再跑一遍无损优化，通常再小 5%–15%，稍慢"
    override val sectionWebpMode: String = "WebP 编码模式"
    override val pageInterface: String = "界面"
    override val pageImage: String = "图片处理"
    override val pagePermission: String = "权限与保活"
    override val settingsTitle: String = "设置"
    override val sectionTheme: String = "主题"
    override val setDarkMode: String = "明暗模式"
    override val sectionPalette: String = "配色方案"
    override val sectionPaletteDesc: String = "点一下立即生效，只换界面主色，不影响功能"
    override val pageInterfaceSummary: String = "底栏、列表、亮度调节条、简洁模式与预设按钮"
    override val count4: String = "4 项"
    override val pageImageSummary: String = "跳过、性能、无损压缩与 WebP 编码"
    override val count5: String = "5 项"
    override val sectionOutDir: String = "输出目录"
    override val edit: String = "修改"
    override val clearBlocked: String = "该目录靠近存储根，不能一键清空"
    override val clearAlreadyEmpty: String = "输出目录已经是空的"
    override val clearing: String = "清空中…"
    override val clearBtn: String = "清空"
    override val setBatchDirTitle: String = "按批次建子目录"
    override val setBatchDirDesc: String = "每批输出到「图压/20261117_0607」，几百张也不会混在一起"
    override val sectionOutName: String = "输出文件名"
    override val nameKeepDesc: String = "沿用原文件名，输出格式改变时只换扩展名"
    override val nameTemplateDesc: String = "按模板生成，未写扩展名占位符时自动补当前输出格式"
    override val nameSuffixDesc: String = "原名后追加 4 位随机字符或精确到秒的时间，同批多次输出不会互相覆盖"
    override val nameTemplateLabel: String = "命名模板"
    override val namePlaceholders: String = "可用占位符：{name} {w} {h} {date} {time} {ext}"
    override fun nameExample(a0: Any?): String =
        NoteText.fill("示例：{0}", listOf(a0))
    override val setOverwriteTitle: String = "覆盖同名文件"
    override val setOverwriteDesc: String = "关闭时自动加 (1)(2)，保留已有文件"
    override val sectionRules: String = "智能规则"
    override val sectionRulesDesc: String = "按格式 / 体积 / 像素逐张换参数；从上到下匹配，只生效第一条"
    override val rulesEmpty: String = "还没有规则；不建规则时行为和现在完全一致"
    override fun ruleName(a0: Any?): String =
        NoteText.fill("规则 {0}", listOf(a0))
    override val newRuleName: String = "新规则"
    override val newRule: String = "＋ 新建规则"
    override val sectionMeta: String = "拍摄信息"
    override val setExifTitle: String = "保留 EXIF"
    override val setExifDesc: String = "默认关闭以缩小体积（元数据是体积大头之一）；需要拍摄时间/机型/GPS 时再开启"
    override val setExifNote: String = "无论开关如何，竖拍照片的方向都会被校正到像素上，不会侧躺"
    override val setIccTitle: String = "保留色彩配置（ICC）"
    override val setIccDesc: String = "默认关闭以缩小体积；广色域照片（Display P3）请开启，否则颜色会发灰变淡"
    override val setIccNote: String = "默认关闭可省 1~5 KB；若图片本身是 Display P3 等广色域，请开启以免偏色"
    override val setIccGrayNote: String = "灰度扫描件的印刷曲线（如 Dot Gain 15%）会自动换算成 sRGB，不受此开关影响"
    override val pagePermissionSummary: String = "文件权限、电池优化、完成通知与前台服务"
    override val sectionAbout: String = "关于"
    override val appVersion: String = "应用版本"
    override fun versionLine(a0: Any?, a1: Any?): String =
        NoteText.fill("{0} ({1}) · 点击看版本明细", listOf(a0, a1))
    override val coreLib: String = "核心库"
    override val coreLibHint: String = " · 点击查看全部库版本"
    override val netPermission: String = "网络权限"
    override val netDeclared: String = "已声明 INTERNET"
    override val netAbsent: String = "无（未声明 INTERNET）"
    override val netWarn: String = "清单里出现了 INTERNET 权限，请检查依赖库"
    override val netDesc: String = "系统层面没有联网能力，所有网络请求都会被直接拒绝。图片只在本机读写，不上传、不统计、不检查更新。"
    override val logTitle: String = "运行日志"
    override val logSummary: String = "查看或导出排查日志 · 点击打开"
    override val logDesc: String = "仅记录本机操作与结果，不含图片内容；日志保存在 App 私有目录，卸载即删除"
    override val outDirTitle: String = "输出目录"
    override val absPath: String = "绝对路径"
    override val defaultPathHint: String = "默认 /storage/emulated/0/Pictures/图压"
    override val ok: String = "确定"
    override val restoreDefaults: String = "恢复默认"
    override val clearDirTitle: String = "清空输出文件夹"
    override fun clearDirHead(a0: Any?): String =
        NoteText.fill("将删除这个目录下的 {0} 个文件：", listOf(a0))
    override fun clearDirWarn(a0: Any?): String =
        NoteText.fill("共 {0}，删除后无法恢复；已经出现在相册里的成品也会一起消失。", listOf(a0))
    override fun clearDone(a0: Any?): String =
        NoteText.fill("已清空 {0} 个文件", listOf(a0))
    override val clearPartial: String = "部分文件没删掉，可能正被其他应用占用"
    override val presetBtn1: String = "预设按钮 1"
    override val presetBtn2: String = "预设按钮 2"
    override val aboutLibsTitle: String = "核心库与依赖版本"
    override fun aboutVersionLine(a0: Any?, a1: Any?): String =
        NoteText.fill("图压 {0}  ·  versionCode {1}", listOf(a0, a1))
    override val aboutNoteA: String = "以上版本在编译核心库时从 Cargo.lock 读取并写入 so，"
    override val aboutNoteB: String = "与本机安装的 APK 完全一致；构建日期为 UTC。"
    override val logDialogDesc: String = "记录导入、压缩结果与崩溃现场；最多 2 MB（4 段 × 512 KB 环形滚动），排查问题时可整份导出。"
    override val logEmptyText: String = "（暂无日志）"
    override val logCleared: String = "日志已清空"
    override val export: String = "导出"
    override val ruleEditTitle: String = "编辑规则"
    override val ruleNewTitle: String = "新建规则"
    override val ruleNameLabel: String = "规则名"
    override val ruleFormats: String = "适用格式（不选 = 全部）"
    override val ruleSizeIn: String = "原图体积（KB，留空 = 不限）"
    override val rulePixelIn: String = "原图像素（MP，留空 = 不限）"
    override val ruleOverrideLabel: String = "命中后改这些（留空 = 沿用当前设置）"
    override val ruleQualityLabel: String = "质量 1-100"
    override val ruleTargetKbLabel: String = "压到 KB"
    override val ruleKeep: String = "不改"
    override val ruleFollow: String = "跟随"
    override val delete: String = "删除"
    override val save: String = "保存"
    override val presetNameLabel: String = "按钮名称"
    override val backToSettings: String = "返回设置"
    override val themeFollow: String = "跟随系统"
    override val themeLight: String = "浅色"
    override val themeDark: String = "深色"
    override val editItem: String = "编辑"
    override val losslessShort: String = "无损"
    override val nearLosslessShort: String = "近无损"
    override val fmtOriginal: String = "原格式"
    override val webpLossyQuality: String = "有损·质量"
    override val webpAutoContent: String = "自动·按内容"
    override val deleteOriginals: String = "删原文件"
    override val disguise: String = "伪装"
    override val disguiseHint: String = "文件后缀名,伪装保持原样"
    override val backToTop: String = "回到顶部"
    override val appTitle: String = "图压"
    override val engineSystem: String = "系统"
    override val engineDescApp: String = "图压：app 自带编码器，质量/尺寸/体积/细控全生效"
    override val engineDescSystem: String = "系统：交给 Android 原生处理，仅质量/尺寸生效"
    override val runningWaitDelete: String = "压缩进行中，等这批跑完再删"
    override val busyBrowserRunning: String = "「文件」页正在原地压缩，等这批跑完再开始"
    override val busyHomeRunning: String = "主页正在压缩，等这批跑完再开始原地压缩"
    override val emptyList: String = "还没有选择图片"
    override val emptyHintA: String = "点击下方「文件」从相册多选，或「文件夹」整目录导入"
    override val emptyHintSortA: String = "右滑或长按列表项多选 · 拖右侧把手排序 · 顶栏「排序」自动排列"
    override val emptyHintSortB: String = "顶栏「排序」可自动排列"
    override fun emptyHintTail(a0: Any?): String =
        NoteText.fill("\n当前：{0}（长按上方「图压/系统」看区别）", listOf(a0))
    override val modeTuya: String = "图压模式"
    override val modeSystem: String = "系统模式"
    override fun statusStopping(a0: Any?, a1: Any?): String =
        NoteText.fill("中止中… {0}/{1}", listOf(a0, a1))
    override fun statusRunning(a0: Any?, a1: Any?): String =
        NoteText.fill("处理中 {0}/{1}", listOf(a0, a1))
    override fun selectedN(a0: Any?): String =
        NoteText.fill("已选 {0} 张", listOf(a0))
    override fun selectedShort(a0: Any?): String =
        NoteText.fill("已选 {0} 张", listOf(a0))
    override val selectHintLong: String = "拖动右侧把手排序 · 勾选后删除"
    override fun retryN(a0: Any?): String =
        NoteText.fill("重试 {0}", listOf(a0))
    override val sortBtn: String = "排序"
    override val reportCancelled: String = "已中止　"
    override fun reportDone(a0: Any?): String =
        NoteText.fill("完成 {0}", listOf(a0))
    override fun reportSkippedFrag(a0: Any?): String =
        NoteText.fill(" · 跳过 {0}", listOf(a0))
    override fun reportFailedFrag(a0: Any?): String =
        NoteText.fill(" · 失败 {0}", listOf(a0))
    override fun reportSavedFrag(a0: Any?): String =
        NoteText.fill(" · 省 {0}", listOf(a0))
    override val copyStopped: String = "（已中止）"
    override val copyDonePrefix: String = "：完成 "
    override val copyImageSuffix: String = " 张"
    override val copySkippedPrefix: String = "，跳过 "
    override val copyFailedPrefix: String = "，失败 "
    override val copySizePrefix: String = "\n体积 "
    override val copySavedPrefix: String = "\n节省 "
    override val copyTookPrefix: String = "，用时 "
    override val copySecondsSuffix: String = " 秒"
    override val copyOutDirPrefix: String = "\n输出目录 "
    override val sumStopped: String = "已中止 · "
    override fun sumDone(a0: Any?): String =
        NoteText.fill("完成 {0} 张", listOf(a0))
    override fun sumSkippedFrag(a0: Any?): String =
        NoteText.fill(" · 跳过 {0}", listOf(a0))
    override fun sumFailedFrag(a0: Any?): String =
        NoteText.fill(" · 失败 {0}", listOf(a0))
    override val sumSavedPrefix: String = "省 "
    override val copyDoneBtn: String = "已复制"
    override val copyBtn: String = "复制"
    override fun suggestDetected(a0: Any?): String =
        NoteText.fill("检测到 {0} 张截图/图形", listOf(a0))
    override val suggestWhy: String = "这类图用无损更划算：体积更小，文字边缘不糊"
    override val labelOutFormat: String = "输出格式"
    override val labelMaxSize: String = "最大文件大小"
    override val hintUnlimited: String = "留空不限"
    override val hintMaxSizeRule: String = "先降质量，仍超标才缩尺寸；仅对 JPG / WEBP 生效"
    override val labelQuality: String = "图片质量"
    override val brightnessTitle: String = "亮度"
    override val brightnessPreviewBtn: String = "预览"
    override fun inPlaceDirSplit(local: Int, other: Int): String =
        "已选拆分：当前目录 $local 项 · 其他目录 $other 项"
    override fun inPlaceOnlyCurrentDir(n: Int): String =
        "本次只处理当前目录（其余 $n 项保留勾选不处理）"
    override fun inPlaceDisguiseWarn(fmt: String): String =
        "注意：已开启伪装后缀，将以 $fmt 编码但保留原扩展名"
    override val brightnessHint: String = "明暗各 60 级（-60～+60），点击数值一键归零"
    override val setBrightnessBarTitle: String = "显示亮度调节条"
    override val setBrightnessBarDesc: String = "关闭后主页隐藏亮度条、预览不含亮度调节且压缩按亮度 0 处理，当前数值保留"
    override fun inPlaceBrightnessApply(v: String): String = "应用亮度调节（当前 $v）"
    override val addToHomeCd: String = "添加所选图片到主页"
    override val browserAddRunningBusy: String = "主页正在压缩，已保留当前已选，请稍后再添加"
    override fun browserAddBanner(added: Int, dup: Int, cap: Int): String =
        if (cap > 0) "已添加 $added 张到主页，跳过重复 $dup 张，超出单次上限 $cap 张未添加"
        else if (dup > 0) "已添加 $added 张到主页，跳过重复 $dup 张"
        else "已添加 $added 张图片到主页"
    override val brightnessPreviewHint: String = "左右拖动分割线对比原图与亮度效果"
    override val hintQuality: String = "数值越高画质越好、体积越大"
    override val labelMaxDim: String = "最大尺寸"
    override val labelWidth: String = "宽度"
    override val labelHeight: String = "高度"
    override val longEdgePx: String = "长边像素"
    override val shortEdgePx: String = "短边像素"
    override val pctLabel: String = "百分比"
    override val dimHint1: String = "长边不超过该值，等比缩小；小图不会被放大"
    override val dimHint2: String = "短边不超过该值，等比缩小；适合统一缩略图尺寸"
    override val dimHint3: String = "按原图比例缩小到该百分比，100% 等于原尺寸"
    override val dimHint4: String = "超过该尺寸的等比缩小，小图不会被放大；留空表示不限"
    override val resetBtn: String = "重置"
    override val screenBtn: String = "屏幕"
    override val dimWH: String = "宽高"
    override val dimLong: String = "长边"
    override val dimShort: String = "短边"
    override val skipWord: String = "已跳过"
    override val failWord: String = "失败"
    override val processingDots: String = "  →  处理中…"
    override val dragSortDesc: String = "拖动排序"
    override val removeBtn: String = "移除"
    override val outLabel: String = "输出"
    override val srcLabel: String = "原图"
    override fun outSizeLabel(a0: Any?): String =
        NoteText.fill("输出 {0}", listOf(a0))
    override val fitLabel: String = "适应"
    override val loadingText: String = "正在加载…"
    override val srcFiles: String = "文件"
    override val swipeClearHint: String = "按住「文件 / 文件夹」上滑一行松手：清空当前列表"
    override val noPermWarn: String = "未授权时写入可能失败"
    override fun deleteFail(a0: Any?): String =
        NoteText.fill("删除失败：{0} 个文件没删掉，检查「所有文件访问权限」", listOf(a0))
    override val noDeletable: String = "没有可删除的原文件"
    override fun deletePartial(a0: Any?, a1: Any?, a2: Any?): String =
        NoteText.fill("已删除 {0} 个原文件（{1}），{2} 个失败", listOf(a0, a1, a2))
    override fun deleteDone(a0: Any?, a1: Any?): String =
        NoteText.fill("已删除 {0} 个原文件，释放 {1}", listOf(a0, a1))
    override val deleteAskTitle: String = "删除原文件？"
    override fun deleteAskBody(a0: Any?, a1: Any?): String =
        NoteText.fill("将永久删除列表中 {0} 个原文件，共 {1}。", listOf(a0, a1))
    override val deleteAskNote: String = "压缩结果仍在输出目录，不受影响；列表中这些文件会一并移除。此操作无法撤销。"
    override val deleteNoPerm: String = "当前没有「所有文件访问权限」，删除可能失败。"
    override val continueBtn: String = "继续"
    override fun unfinishedTitle(a0: Any?): String =
        NoteText.fill("还有 {0} 个未完成", listOf(a0))
    override fun unfinishedBody(a0: Any?): String =
        NoteText.fill("其中 {0} 个文件还没压缩完成（排队或正在处理）。", listOf(a0))
    override val unfinishedNote: String = "删掉原图后不会有压缩结果，原图也无法恢复。"
    override fun unfinishedNote2(a0: Any?): String =
        NoteText.fill("只有完成压缩的那 {0} 个，输出目录里才有对应结果。", listOf(a0))
    override val deleteAnyway: String = "仍然删除"
    override val engineInfoTitle: String = "两种处理模式的区别"
    override val engineAppTitle: String = "图压（app 自处理）"
    override val engineApp1: String = "· 自带 Rust 编码核心与独立 libwebp，完全离线可控\n"
    override val engineApp2: String = "· 质量、最大尺寸、目标体积上限全部生效\n"
    override val engineApp3: String = "· WebP 可调 method（m4/m6）、sharp_yuv、是否保留元数据\n"
    override val engineApp4: String = "· 支持小图跳过、伪装后缀原地替换"
    override val engineSysTitle: String = "系统（Android 原生处理）"
    override val engineSys1: String = "· 全交给系统 ImageDecoder + Bitmap.compress\n"
    override val engineSys2: String = "· 编码走手机自带的 Skia + libwebp，版本随系统、不受 app 控制\n"
    override val engineSys3: String = "· 编码力度被系统固定为 method 3（最快档），且会写回 ICC\n"
    override val engineSys4: String = "· 只认「质量」「最大尺寸」，目标体积上限忽略\n"
    override val engineSys5: String = "· 无 method / sharp_yuv / 去元数据等细控\n"
    override val engineSys6: String = "· 输出随选择：JPG / PNG / WEBP有损 / WEBP无损\n"
    override val engineSys7: String = "· 同样支持小图跳过、伪装后缀原地替换"
    override val engineHowTitle: String = "怎么选（精简结论）"
    override val engineHow1: String = "· 想更小体积、要细调 → 图压模式（去元数据是省体积大头；m6 再比 m4 小约 4%，但慢约 7 倍）\n"
    override val engineHow2: String = "· 图省事、要兼容 → 系统模式（同「质量」下通常更大：系统锁 m3 还写 ICC，属正常非故障）\n"
    override val engineHow3: String = "· 「质量」数字跨引擎不可比，别拿两边的 q 数值直接横比体积"
    override val engineInfoNote: String = "注：目标体积上限是图压模式的独有能力；选系统模式时该项不生效。"
    override val needPermTitle: String = "需要「所有文件访问权限」"
    override val needPermBody: String = "用于读取原图并写入你指定的输出目录。仅本机处理，应用不联网。"
    override val grantedLabel: String = "已授权"
    override fun sumTook(a0: Any?): String =
        NoteText.fill("用时 {0} 秒", listOf(a0))
    override fun compareHint(a0: Any?): String =
        NoteText.fill("左右拖动对比 · {0}", listOf(a0))
    // @@ZH_END
}

object StringsEn : Strings {

    override val lang: String = "en"

    override val outputFolderName: String = "Tuya"

    override fun note(n: Note): String = when (n.key) {
        NoteKey.ReadFailed -> "Read failed"
        NoteKey.EmptyFile -> "Empty file"
        NoteKey.CopyFailed -> "Copy failed: ${n.text(0)}"
        NoteKey.SmallWebpCopied -> "Source is under 50 KB, copied as is (WebP conversion skipped)"
        NoteKey.NotWrittenLarger -> "Larger after compression, not written"
        NoteKey.SkippedByUser -> "Skipped"
        NoteKey.DecodeFailed ->
            NoteText.en("Decode failed: the file may be corrupt or use a codec this device cannot handle", n)
        NoteKey.DecodeUnsupported ->
            NoteText.en("The system cannot decode this AVIF/HEIC (usually 10-bit or an encoder feature this device lacks)", n)
        NoteKey.DecodeOom ->
            NoteText.en("Not enough memory to decode; lower the max size and try again", n)
        NoteKey.AvifBitDepth ->
            "${n.num(0)}-bit AVIF is not supported here (only 8-bit is guaranteed); convert to JPG on a computer and import it"
        NoteKey.EncodeFailed -> NoteText.en("Encode failed", n)
        NoteKey.UnsupportedFormat -> NoteText.en("Unsupported format", n)
        NoteKey.ResizeFailed -> NoteText.en("Resize failed", n)
        NoteKey.TooLarge -> NoteText.en("Image too large", n)
        NoteKey.CoreNotLoaded -> "Core library is not loaded"
        NoteKey.CoreCallFailed -> "Core library call failed"
        NoteKey.ProcessError -> "Processing error"
        NoteKey.WriteFailed -> "Write failed: ${n.text(0)}"
        NoteKey.InPlaceNoSource -> "In-place processing has no source path"
        NoteKey.NoParentDir -> "Source file has no parent folder"
        NoteKey.TargetExists -> "A file with that name already exists, nothing overwritten: ${n.text(0)}"
        NoteKey.LowSpace -> "Not enough free space in the folder: about ${n.num(0)} MB needed"
        NoteKey.VerifyFailed -> "New file failed verification, the original was kept"
        NoteKey.DeleteSourceFailed -> "New file written, but the original could not be deleted; cleanup resumes after a restart"
        NoteKey.OutDirMissing -> "Output folder does not exist"
        NoteKey.ExifWritten -> "EXIF written back with the image; album undo history is not kept"
        NoteKey.ExifTooLarge -> "EXIF is too large (${n.num(0)} KB, limit 64 KB), not written this time"
        NoteKey.ExifNoExt -> "Output ${n.text(0)} carries no EXIF"
        NoteKey.NoExif -> "The source has no EXIF"
        NoteKey.HeifExifWritten -> "Converted to main pixels with EXIF written back; album undo history is not kept"
        NoteKey.HeifNoExif -> "HEIC/AVIF converted to main pixels; neither EXIF nor edit history is kept"
        NoteKey.AlbumPrivateData -> "The source carries album private data, so edit history cannot be undone after conversion"
        NoteKey.CopiedSkipped -> "Copied as is"
        NoteKey.SystemEncodeFailed -> "The system encoder does not support this format on this device"
        NoteKey.SystemDecodeOom -> "Not enough memory for the system decoder; lower the max size"
        NoteKey.SystemFailed -> "System processing failed: ${n.text(0)}"
        NoteKey.GatedAnimated -> "Animated image, skipped"
        NoteKey.GatedHdr -> "Ultra HDR would lose its HDR layer, skipped"
    }

    override val ruleAnyFormat: String = "Any format"
    override fun ruleQuality(q: Int): String = "Quality $q"
    override fun ruleOutput(format: String): String = "Output $format"
    override val ruleNoSizeLimit: String = "No size limit"
    override val rulePngOptimize: String = "PNG optimize"
    override val rulePngKeep: String = "PNG as is"
    override val ruleNoChange: String = "Parameters unchanged"
    override val listSeparator: String = ", "

    override fun formatName(code: Int): String = when (code) {
        1 -> "JPG"
        2 -> "PNG"
        3 -> "WebP"
        else -> "Original"
    }

    override fun webpModeName(mode: Int): String = when (mode) {
        1 -> "Near-lossless"
        2 -> "Lossless"
        3 -> "Auto"
        else -> "Lossy"
    }

    override val paletteDefault: String = "Default"
    override fun paletteName(id: String): String = when (id) {
        "violet" -> "Violet"
        "teal" -> "Teal"
        "blue" -> "Indigo"
        "emerald" -> "Emerald"
        "graphite" -> "Graphite"
        "mono" -> "Mono ink"
        "custom1" -> "Custom 1"
        "custom2" -> "Custom 2"
        else -> "Classic"
    }

    override val paletteAdjust: String = "Adjust color"
    override val paletteEditTitle: String = "Custom palette"
    override val hueLabel: String = "Hue"
    override val satLabel: String = "Saturation"
    override val brightLabel: String = "Brightness"

    override val sectionLanguage: String = "Language"
    override val langChinese: String = "中文"
    override val langEnglish: String = "English"

    override val formatFollowInput: String = "Follow input"
    override val webpLossless: String = "WEBP lossless"
    override val webpNearLossless: String = "WEBP near-lossless"
    override val webpAuto: String = "WEBP auto"
    override val sharpSuffix: String = "·sharp"

    override val sizeOriginal: String = "Original size"
    override fun sizeLongEdge(v: Int): String = "Long edge ≤ $v"
    override fun sizeShortEdge(v: Int): String = "Short edge ≤ $v"
    override fun sizePercent(v: Int): String = "$v%"
    override fun sizeWidth(v: Int): String = "Width ≤ $v"
    override fun sizeHeight(v: Int): String = "Height ≤ $v"
    override fun sizeBox(w: Int, h: Int): String = "≤ ${w}x$h"

    override fun summaryQuality(q: Int): String = " · quality $q"
    override fun summaryTarget(kb: Int): String = " · ≤ ${kb} KB"

    override val logNotInitialized: String = "The log is not initialized yet"
    override val logReadFailed: String = "Failed to read the log"
    override val logEmpty: String = "No log entries yet"
    override fun logExportName(stamp: String): String = "tuya-log-$stamp.txt"

    override fun notifyTitle(cancelled: Boolean, done: Int, failed: Int): String = when {
        cancelled -> "Stopped · $done done"
        failed > 0 -> "$done done · $failed failed"
        else -> "$done done"
    }

    override fun notifySize(src: String, out: String, pct: Int, saved: String): String =
        "$src -> $out ($pct%)  saved $saved"

    override fun notifySaved(saved: String): String = "Saved $saved"

    override fun notifySkipped(count: Int): String = "  skipped $count"

    override fun notifyElapsed(text: String): String = "  $text"

    override val notifyChannelDone: String = "Completion alerts"
    override val notifyChannelDoneDesc: String = "Shows the result when a batch finishes"

    override fun serviceProcessing(count: Int): String = "Processing $count images"
    override val serviceProcessingUnknown: String = "Processing images"
    override val serviceChannel: String = "Compression task"

    override val tabHome: String = "Home"
    override val tabFiles: String = "Files"
    override val tabSettings: String = "Settings"

    override val pickerTitle: String = "Choose a folder"
    override val pickerRoot: String = "Root"
    override val pickerUp: String = "Up"
    override val pickerNoSubdirs: String = "No subfolders here"
    override val pickerNoImages: String = "No importable images in this folder or its subfolders"
    override val pickerImport: String = "Import this folder"
    override val cancel: String = "Cancel"

    override fun intakeAdded(added: Int, skipped: String?): String =
        if (skipped == null) "Added $added" else "Added $added (skipped $skipped)"

    override fun countAnimated(n: Int): String = "$n animated"
    override fun countHdr(n: Int): String = "$n HDR"
    override fun removedCount(n: Int): String = "Removed $n"
    override fun clearedCount(n: Int): String = "Cleared $n"
    override fun coreNotLoaded(detail: String): String = "Core library is not loaded: $detail"
    override val noFailedImages: String = "No failed images"
    override fun batchInterrupted(detail: String): String = "Batch interrupted: $detail"

    override val sortNameAsc: String = "Name A-Z"
    override val sortNameDesc: String = "Name Z-A"
    override val sortSizeDesc: String = "Size large to small"
    override val sortSizeAsc: String = "Size small to large"
    override val sortPixelsDesc: String = "Resolution high to low"
    override val sortPixelsAsc: String = "Resolution low to high"
    override val sortFormat: String = "Group by format"

    override val sortByName: String = "By name"
    override val sortBySize: String = "By size"
    override val sortByDate: String = "By date"
    override val sortByType: String = "By type"
    override fun browserOpenFailed(path: String, detail: String): String = "Cannot open $path: $detail"
    override val permissionDenied: String = "permission denied"
    override val volumeInternal: String = "Internal storage"
    override fun volumeSdCard(name: String): String = "SD card $name"
    override val browserRoot: String = "Root"
    override val notAnImage: String = "This file is not an image and cannot be queued"
    override val nothingSelectable: String = "Nothing selectable in this folder"
    override val phaseExpand: String = "Expanding the selected folders"
    override val phaseProbe: String = "Reading image information"
    override val phaseInPlace: String = "Processing in place"
    override val nothingToProcess: String = "Nothing to process in the selection"
    override val allInvalid: String = "The images are gone or unreadable"
    override val scanCancelled: String = "Scan cancelled"
    override fun batchFailed(detail: String): String = "Batch failed: $detail"
    override fun failureLine(name: String, reason: String): String = "$name: $reason"
    override val processingFailed: String = "Processing failed"
    override val inPlaceConfirmTitle: String = "Replace the selected images in place?"
    override fun inPlaceConfirmBody(a0: Any?): String =
        NoteText.fill("{0} selected (folders are expanded to every image inside)", listOf(a0))
    override val inPlaceNote1: String = "Each image is written next to its source and replaces it on success, with no extra copy. "
    override val inPlaceNote2: String = "If a write fails, the result grows, or a guard rejects it, the source stays untouched. "
    override val inPlaceNote3: String = "If the process is killed midway, the journal finishes the job on the next launch."
    override val startBtn: String = "Start"
    override val abortedLabel: String = "Stopped"
    override val inPlaceDone: String = "In-place run finished"
    override fun reportCounts(a0: Any?, a1: Any?, a2: Any?): String =
        NoteText.fill("Done {0} · Skipped {1} · Failed {2}", listOf(a0, a1, a2))
    override fun reportRatio(a0: Any?, a1: Any?): String =
        NoteText.fill("({0}%) · saved {1}", listOf(a0, a1))
    override val failuresTitle: String = "Failures (first 5 listed)"
    override val gotIt: String = "Got it"
    override val noAllFiles: String = "No all-files access, so folders may be incompletely listed"
    override val grantAccess: String = "Grant access"
    override fun journalPending(a0: Any?): String =
        NoteText.fill("{0} items from the last in-place run were not finished; they stay in the app log folder", listOf(a0))
    override val goUp: String = "Up"
    override val readingDir: String = "Reading folder…"
    override val emptyDir: String = "This folder is empty"
    override val emptyDirHint: String = "While selecting you can still go up or into subfolders; the selection is kept"
    override val swipeHint: String = "Swipe right to select a file or folder first"
    override val dirTree: String = "Folder tree"
    override val refresh: String = "Refresh"
    override fun selectedCount(a0: Any?): String =
        NoteText.fill("{0} selected · kept across folders", listOf(a0))
    override fun entriesCount(a0: Any?): String =
        NoteText.fill("{0} items · swipe right to select", listOf(a0))
    override fun sortLabelText(a0: Any?): String =
        NoteText.fill("Sort · {0}", listOf(a0))
    override val thumbOn: String = "Thumbnails: on"
    override val thumbOff: String = "Thumbnails: off"
    override val reading: String = "Reading"
    override fun phaseFound(a0: Any?, a1: Any?): String =
        NoteText.fill("{0} · {1} found", listOf(a0, a1))
    override val folderLabel: String = "Folder"
    override fun unsupportedSize(a0: Any?): String =
        NoteText.fill("{0} · not supported", listOf(a0))
    override val enter: String = "Open"
    override val sortModeTitle: String = "Sort by"
    override val sortReverse: String = "Reverse order"
    override val sortLocalOnly: String = "Only this folder"
    override val sortLocalOnlyHint: String = "Checked remembers this folder only; unchecked applies to every folder"
    override val sortReverseHint: String = "Folders stay first; reverse only flips entries inside a group"
    override val apply: String = "Apply"
    override val volumes: String = "Volumes"
    override val currentPath: String = "Current path"
    override val close: String = "Close"
    override val stoppingEn: String = "Stopping…"
    override val stopBtn: String = "Stop"
    override val skipThis: String = "Skip this one"
    override val selectAll: String = "Select all"
    override val selectAllShort: String = "All"
    override val invertSel: String = "Invert"
    override val byType: String = "Type"
    override val byTypeTitle: String = "Select by type"
    override val byTypeHint: String = "Selects images of the checked types in this folder only, in any combination; picks made in other folders stay"
    override val byTypeEmpty: String = "No images in this folder"
    override fun byTypeConfirm(n: Any?): String =
        NoteText.fill("Select {0}", listOf(n))
    override val startCompress: String = "Compress"
    override val inPlaceFooter: String = "In place: no copy is created; parameters come from home and settings, and the output folder is not used"
    override val imageLabel: String = "Image"
    override fun elapsedText(a0: Any?): String =
        NoteText.fill("took {0} s", listOf(a0))
    override val namingSrcOriginal: String = "Original name"
    override val namingSrcRandom: String = "Random characters"
    override val namingSrcTime: String = "Date and time"
    override val namingSrcTemplate: String = "Template"
    override val errOpenTarget: String = "Cannot open the target file"
    override val logExported: String = "Log exported"
    override val exportFailed: String = "Export failed, please try again"
    override val setThumbTitle: String = "Show thumbnails"
    override val setThumbDesc: String = "When off, rows stop decoding images, so the list is tighter and uses less memory"
    override val setDimTitle: String = "Show size and format"
    override val setDimDesc: String = "Adds “4000×3000 · JPG” to the subtitle so you can tell at a glance whether compression pays off"
    override val setTapPreviewTitle: String = "Tap to preview"
    override val setTapPreviewDesc: String = "Tap a row for full screen preview (uncompressed rows can compare brightness)"
    override val setCompareTitle: String = "Preview comparison"
    override val setCompareDescOn: String = "For compressed images, drag left and right in the preview to compare source and output"
    override val setCompareDescOff: String = "Enable “Tap to preview” first"
    override val setLongPressTitle: String = "List multi-select (swipe or long press)"
    override val setLongPressDesc: String = "When on, right-swipe or long-press a home row to multi-select (right-swipe selects ranges) and delete from the top bar; off while compressing or disabled here"
    override val setProgressTitle: String = "Per image progress"
    override val setProgressDescOn: String = "Disabled while parallel mode runs; with serial processing a row shows a progress bar only after 3 seconds"
    override val setProgressDescOff: String = "Shows a progress bar and elapsed time only after 3 seconds, so fast images do not flicker"
    override val webpLosslessDesc: String = "Lossless: pixels stay identical, good for screenshots and icons; photos grow clearly and the quality and size limits no longer apply"
    override val webpNearLosslessDesc: String = "Near lossless: visually identical and far smaller than lossless, good for screenshots and text; quality and size limits still apply"
    override val webpAutoDescA: String = "Auto: judges each image, sending screenshots and text to near lossless and photos to lossy, and falls back to lossy when the size looks wrong. "
    override val webpAutoDescB: String = "Quality still drives the lossy lane; note that sharp_yuv applies only to photos judged lossy and is ignored when screenshots or graphics take the near lossless lane"
    override val webpLossyDesc: String = "Lossy: compresses by quality, good for photos; quality and size limits are adjustable below"
    override val webpMethodLabel: String = "Encoder effort (method)"
    override val webpM4: String = "m4 balanced"
    override val webpM6Toast: String = "m6: about 7 times slower in tests for roughly 4 percent smaller output; not advised for batches"
    override val webpM6: String = "m6 strong"
    override val webpMethodStatsA: String = "Measured on 38 PNGs of about 1 MP, four in parallel, q80: m4 took 2.8 s for 5.3 MB, m6 took 19.4 s for 5.1 MB "
    override val webpMethodStatsB: String = "7 times slower for 4 percent smaller output. Parallel speedup comes from spare cores, and m6 already saturates one core per image, "
    override val webpMethodStatsC: String = "so four lanes barely help and the gap grows to 7 times. Use m6 only for a few large images."
    override val sharpYuvTitle: String = "Sharper chroma conversion (sharp_yuv)"
    override val sharpYuvDescA: String = "Improves the RGB to YUV chroma conversion, giving cleaner edges around colored text and thin lines; gains on ordinary photos are small, "
    override val sharpYuvDescB: String = "slightly larger files and about twice the encode time. Pure black and white or gray images carry no chroma, so both settings give identical output, which is expected. "
    override val sharpYuvOnlyLossy: String = "Applies to the lossy mode only"
    override val sharpYuvAutoA: String = "In auto mode each image is judged: it applies when a color photo is sent to lossy and is ignored when a screenshot or graphic goes near lossless or the image is pure gray, "
    override val sharpYuvAutoB: String = "so the output matches the disabled state exactly"
    override fun sharpYuvWarnBlocked(a0: Any?): String =
        NoteText.fill("⚠ In the current {0} mode libwebp skips the lossy chroma path, ", listOf(a0))
    override val sharpYuvWarnTail: String = "so sharp_yuv has no effect and the output matches the disabled state. Switch to lossy quality mode to use it"
    override val sharpYuvLossyOnly: String = "sharp_yuv applies only in lossy quality mode; the output does not change in the current mode"
    override val sharpYuvColorOnly: String = "Applies to color images and may grow files slightly; pure gray images do not change"
    override val setSmallSkipTitle: String = "Skip WebP for small images"
    override val setSmallSkipDesc: String = "JPG and PNG files under 50 KB are copied untouched to the output folder; such files are already squeezed and re-encoding only loses more"
    override val setFormatHintTitle: String = "Smart format hint"
    override val setFormatHintDescOn: String = "Auto mode already judges content, so this hint is off; enable it again after switching back to manual mode"
    override val setFormatHintDescOff: String = "When importing many screenshots or graphics, suggests lossless at the top of the parameter panel"
    override val setAllFilesLabel: String = "All files access"
    override val setAllFilesOk: String = "Granted, any folder can be written"
    override val setAllFilesNo: String = "Not granted, folders outside the app cannot be written"
    override val regrant: String = "Grant again"
    override val setBatteryLabel: String = "Ignore battery optimization"
    override val setBatteryOk: String = "Whitelisted, so the system is less likely to kill background work"
    override val setBatteryNo: String = "Not whitelisted, so long runs may be interrupted by the system"
    override val view: String = "View"
    override val goSettings: String = "Open settings"
    override val setNotifyTitle: String = "Notify when finished"
    override val setNotifyDesc: String = "Keeps the result in the notification shade after a run; when off nothing is posted"
    override val setFgsTitle: String = "Keep a foreground service while compressing"
    override val setFgsDesc: String = "Starting with Android 15 foreground services have a daily time budget"
    override val sectionBottomBar: String = "Bottom bar"
    override val optIconText: String = "Icon and text"
    override val optIconOnly: String = "Icon only"
    override val sectionList: String = "List"
    override val setCompactTitle: String = "Compact mode"
    override val setCompactDesc: String = "Hides the small explanatory text on the home tab; controls, status and result data stay"
    override val sectionPresetButtons: String = "Preset buttons"
    override val sectionPresetDesc: String = "The two buttons on the right of the parameter panel replace the whole parameter set with a preset in one tap"
    override val sectionSkip: String = "Skip"
    override val setSkipAnimTitle: String = "Skip animated images"
    override val setSkipAnimDesc: String = "Re-encoding GIF or animated WebP keeps only the first frame, so these are skipped by default"
    override val setSkipHdrTitle: String = "Skip HDR photos"
    override val setSkipHdrDesc: String = "Ultra HDR keeps its gain map in APP2 and re-encoding preserves only the base image, losing the HDR layer"
    override val sectionPerf: String = "Performance"
    override val setParallelTitle: String = "Parallel acceleration"
    override val setParallelDescOn: String = "Up to 4 small images compress at once; work runs in small, medium and large batches, so large images wait for the small batch to finish. "
    override val setParallelDescOn2: String = "It uses more memory, and while two or more images run at once the per image progress and “Skip this one” hide themselves. "
    override val setParallelDescOn3: String = "m6 strong already saturates the CPU per image, so parallel mode hardly helps"
    override val setParallelDescOff: String = "Off: one image at a time, the lightest on memory and the most predictable, and slow images can be skipped individually"
    override val sectionLossless: String = "Lossless compression"
    override val setOxipngTitle: String = "Second PNG pass (oxipng)"
    override val setOxipngDesc: String = "Runs another lossless pass on output PNGs, usually 5 to 15 percent smaller and a bit slower"
    override val sectionWebpMode: String = "WebP encoding mode"
    override val pageInterface: String = "Interface"
    override val pageImage: String = "Image processing"
    override val pagePermission: String = "Permissions and keep alive"
    override val settingsTitle: String = "Settings"
    override val sectionTheme: String = "Theme"
    override val setDarkMode: String = "Light or dark"
    override val sectionPalette: String = "Color scheme"
    override val sectionPaletteDesc: String = "Applies at once and only changes the accent color, never the behavior"
    override val pageInterfaceSummary: String = "Bottom bar, list, brightness slider, compact mode and presets"
    override val count4: String = "4 items"
    override val pageImageSummary: String = "Skipping, performance, lossless compression and WebP encoding"
    override val count5: String = "5 items"
    override val sectionOutDir: String = "Output folder"
    override val edit: String = "Change"
    override val clearBlocked: String = "This folder is too close to the storage root to be cleared in one step"
    override val clearAlreadyEmpty: String = "The output folder is already empty"
    override val clearing: String = "Clearing…"
    override val clearBtn: String = "Clear"
    override val setBatchDirTitle: String = "Create a subfolder per batch"
    override val setBatchDirDesc: String = "Each batch goes to “Tuya/20261117_0607”, so hundreds of images never mix"
    override val sectionOutName: String = "Output file names"
    override val nameKeepDesc: String = "Keeps the original name and only swaps the extension when the format changes"
    override val nameTemplateDesc: String = "Builds the name from a template and appends the current format when no extension placeholder is used"
    override val nameSuffixDesc: String = "Appends four random characters or a timestamp to the second, so repeated runs never overwrite each other"
    override val nameTemplateLabel: String = "Name template"
    override val namePlaceholders: String = "Available placeholders: {name} {w} {h} {date} {time} {ext}"
    override fun nameExample(a0: Any?): String =
        NoteText.fill("Example: {0}", listOf(a0))
    override val setOverwriteTitle: String = "Overwrite files with the same name"
    override val setOverwriteDesc: String = "When off, adds (1) and (2) to keep existing files"
    override val sectionRules: String = "Smart rules"
    override val sectionRulesDesc: String = "Switches parameters per image by format, size or pixels; rules match top down and only the first hit applies"
    override val rulesEmpty: String = "No rules yet; without rules the behavior stays exactly as it is now"
    override fun ruleName(a0: Any?): String =
        NoteText.fill("Rule {0}", listOf(a0))
    override val newRuleName: String = "New rule"
    override val newRule: String = "+ New rule"
    override val sectionMeta: String = "Capture data"
    override val setExifTitle: String = "Keep EXIF"
    override val setExifDesc: String = "Off by default to save space, since metadata is a large share of the bytes; enable it when you need capture time, camera model or GPS"
    override val setExifNote: String = "Either way the orientation of portrait shots is baked into the pixels, so nothing ends up sideways"
    override val setIccTitle: String = "Keep color profile (ICC)"
    override val setIccDesc: String = "Off by default to save space; turn it on for wide gamut photos such as Display P3, otherwise colors look washed out"
    override val setIccNote: String = "Off saves 1 to 5 KB; for images already in a wide gamut such as Display P3 turn it on to avoid a color shift"
    override val setIccGrayNote: String = "Print curves on grayscale scans, such as Dot Gain 15 percent, are converted to sRGB regardless of this switch"
    override val pagePermissionSummary: String = "File access, battery optimization, finish notification and foreground service"
    override val sectionAbout: String = "About"
    override val appVersion: String = "App version"
    override fun versionLine(a0: Any?, a1: Any?): String =
        NoteText.fill("{0} ({1}) · tap for version details", listOf(a0, a1))
    override val coreLib: String = "Core library"
    override val coreLibHint: String = " · tap to see all library versions"
    override val netPermission: String = "Network permission"
    override val netDeclared: String = "INTERNET is declared"
    override val netAbsent: String = "None (INTERNET is not declared)"
    override val netWarn: String = "The manifest contains INTERNET, please check the dependencies"
    override val netDesc: String = "Without network access at the system level every request is refused. Images are read and written locally and are never uploaded, counted or checked for updates."
    override val logTitle: String = "Run log"
    override val logSummary: String = "View or export the diagnostic log · tap to open"
    override val logDesc: String = "Only local actions and results are recorded, never image content; the log lives in the app private folder and is deleted on uninstall"
    override val outDirTitle: String = "Output folder"
    override val absPath: String = "Absolute path"
    override val defaultPathHint: String = "Default /storage/emulated/0/Pictures/Tuya"
    override val ok: String = "OK"
    override val restoreDefaults: String = "Restore defaults"
    override val clearDirTitle: String = "Clear the output folder"
    override fun clearDirHead(a0: Any?): String =
        NoteText.fill("This deletes {0} files in this folder:", listOf(a0))
    override fun clearDirWarn(a0: Any?): String =
        NoteText.fill("{0} in total, and the deletion cannot be undone; finished images already in the gallery disappear as well.", listOf(a0))
    override fun clearDone(a0: Any?): String =
        NoteText.fill("Deleted {0} files", listOf(a0))
    override val clearPartial: String = "Some files could not be deleted, they may be held by another app"
    override val presetBtn1: String = "Preset button 1"
    override val presetBtn2: String = "Preset button 2"
    override val aboutLibsTitle: String = "Core library and dependency versions"
    override fun aboutVersionLine(a0: Any?, a1: Any?): String =
        NoteText.fill("Tuya {0}  ·  versionCode {1}", listOf(a0, a1))
    override val aboutNoteA: String = "These versions are read from Cargo.lock while building the core library and baked into the shared object, "
    override val aboutNoteB: String = "matching the installed APK exactly; build dates are UTC. "
    override val logDialogDesc: String = "Records imports, results and crash state; capped at 2 MB as a ring of four 512 KB segments and can be exported whole for diagnosis"
    override val logEmptyText: String = "(no log yet)"
    override val logCleared: String = "Log cleared"
    override val export: String = "Export"
    override val ruleEditTitle: String = "Edit rule"
    override val ruleNewTitle: String = "New rule"
    override val ruleNameLabel: String = "Rule name"
    override val ruleFormats: String = "Formats (none selected means all)"
    override val ruleSizeIn: String = "Source size in KB (empty means any)"
    override val rulePixelIn: String = "Source pixels in MP (empty means any)"
    override val ruleOverrideLabel: String = "Override on hit (empty keeps current settings)"
    override val ruleQualityLabel: String = "Quality 1 to 100"
    override val ruleTargetKbLabel: String = "Target KB"
    override val ruleKeep: String = "Keep"
    override val ruleFollow: String = "Follow"
    override val delete: String = "Delete"
    override val save: String = "Save"
    override val presetNameLabel: String = "Button name"
    override val backToSettings: String = "Back to settings"
    override val themeFollow: String = "Follow system"
    override val themeLight: String = "Light"
    override val themeDark: String = "Dark"
    override val editItem: String = "Edit"
    override val losslessShort: String = "Lossless"
    override val nearLosslessShort: String = "Near lossless"
    override val fmtOriginal: String = "Original format"
    override val webpLossyQuality: String = "Lossy quality"
    override val webpAutoContent: String = "Auto by content"
    override val deleteOriginals: String = "Delete originals"
    override val disguise: String = "Disguise"
    override val disguiseHint: String = "The file extension is disguised and kept as it is"
    override val backToTop: String = "Back to top"
    override val appTitle: String = "Tuya"
    override val engineSystem: String = "System"
    override val engineDescApp: String = "Tuya: the app ships its own encoder, so quality, size, target bytes and fine controls all apply"
    override val engineDescSystem: String = "System: handled by Android natively, so only quality and size apply"
    override val runningWaitDelete: String = "A run is in progress, delete after this batch finishes"
    override val busyBrowserRunning: String = "In-place compression is running on the Files tab; start again after it finishes"
    override val busyHomeRunning: String = "Home compression is running; start in-place after it finishes"
    override val emptyList: String = "No images selected yet"
    override val emptyHintA: String = "Tap Files below to pick several from the gallery, or Folder to import a whole folder"
    override val emptyHintSortA: String = "Swipe right or long press a row to select · drag the handle to reorder · use Sort in the top bar"
    override val emptyHintSortB: String = "Sort in the top bar arranges the list"
    override fun emptyHintTail(a0: Any?): String =
        NoteText.fill("\nNow: {0} (long press Tuya or System above to compare)", listOf(a0))
    override val modeTuya: String = "Tuya mode"
    override val modeSystem: String = "System mode"
    override fun statusStopping(a0: Any?, a1: Any?): String =
        NoteText.fill("Stopping… {0}/{1}", listOf(a0, a1))
    override fun statusRunning(a0: Any?, a1: Any?): String =
        NoteText.fill("Processing {0}/{1}", listOf(a0, a1))
    override fun selectedN(a0: Any?): String =
        NoteText.fill("{0} selected", listOf(a0))
    override fun selectedShort(a0: Any?): String =
        NoteText.fill("{0} selected", listOf(a0))
    override val selectHintLong: String = "Drag the handle to reorder · check items to delete"
    override fun retryN(a0: Any?): String =
        NoteText.fill("Retry {0}", listOf(a0))
    override val sortBtn: String = "Sort"
    override val reportCancelled: String = "Stopped"
    override fun reportDone(a0: Any?): String =
        NoteText.fill("Done {0}", listOf(a0))
    override fun reportSkippedFrag(a0: Any?): String =
        NoteText.fill(" · skipped {0}", listOf(a0))
    override fun reportFailedFrag(a0: Any?): String =
        NoteText.fill(" · failed {0}", listOf(a0))
    override fun reportSavedFrag(a0: Any?): String =
        NoteText.fill(" · saved {0}", listOf(a0))
    override val copyStopped: String = " (stopped)"
    override val copyDonePrefix: String = ": done "
    override val copyImageSuffix: String = " images"
    override val copySkippedPrefix: String = ", skipped "
    override val copyFailedPrefix: String = ", failed "
    override val copySizePrefix: String = "\nSize "
    override val copySavedPrefix: String = "\nSaved "
    override val copyTookPrefix: String = ", took "
    override val copySecondsSuffix: String = " s"
    override val copyOutDirPrefix: String = "\nOutput folder "
    override val sumStopped: String = "Stopped · "
    override fun sumDone(a0: Any?): String =
        NoteText.fill("Done {0} images", listOf(a0))
    override fun sumSkippedFrag(a0: Any?): String =
        NoteText.fill(" · skipped {0}", listOf(a0))
    override fun sumFailedFrag(a0: Any?): String =
        NoteText.fill(" · failed {0}", listOf(a0))
    override val sumSavedPrefix: String = "Saved "
    override val copyDoneBtn: String = "Copied"
    override val copyBtn: String = "Copy"
    override fun suggestDetected(a0: Any?): String =
        NoteText.fill("Detected {0} screenshots or graphics", listOf(a0))
    override val suggestWhy: String = "Lossless pays off for these: smaller files and crisp text edges"
    override val labelOutFormat: String = "Output format"
    override val labelMaxSize: String = "Max file size"
    override val hintUnlimited: String = "Empty means no limit"
    override val hintMaxSizeRule: String = "Drops quality first and only shrinks when still over the limit; applies to JPG and WEBP"
    override val labelQuality: String = "Quality"
    override val brightnessTitle: String = "Brightness"
    override val brightnessPreviewBtn: String = "Preview"
    override fun inPlaceDirSplit(local: Int, other: Int): String =
        "Selection split: $local in this folder · $other in other folders"
    override fun inPlaceOnlyCurrentDir(n: Int): String =
        "Process only this folder now ($n others stay selected and untouched)"
    override fun inPlaceDisguiseWarn(fmt: String): String =
        "Disguised extension is on: output is encoded as $fmt but keeps the original extension"
    override val brightnessHint: String = "60 levels lighter or darker; tap the value to reset to 0"
    override val setBrightnessBarTitle: String = "Show brightness slider"
    override val setBrightnessBarDesc: String = "When off, the home slider is hidden, preview has no brightness control and compression uses 0; the value is kept"
    override fun inPlaceBrightnessApply(v: String): String = "Apply brightness ($v)"
    override val addToHomeCd: String = "Add selected images to home"
    override val browserAddRunningBusy: String = "Home compression is running; selection kept, try again later"
    override fun browserAddBanner(added: Int, dup: Int, cap: Int): String =
        if (cap > 0) "Added $added to home, $dup duplicates skipped, $cap over the single-batch cap not added"
        else if (dup > 0) "Added $added to home, $dup duplicates skipped"
        else "Added $added images to home"
    override val brightnessPreviewHint: String = "Drag the divider to compare original and brightness"
    override val hintQuality: String = "Higher values look better and weigh more"
    override val labelMaxDim: String = "Max dimension"
    override val labelWidth: String = "Width"
    override val labelHeight: String = "Height"
    override val longEdgePx: String = "Long edge px"
    override val shortEdgePx: String = "Short edge px"
    override val pctLabel: String = "Percent"
    override val dimHint1: String = "Scales down so the long edge stays within this value; small images are never enlarged"
    override val dimHint2: String = "Scales down so the short edge stays within this value, good for uniform thumbnails"
    override val dimHint3: String = "Scales to this percentage of the source, where 100 percent keeps the original size"
    override val dimHint4: String = "Images larger than this shrink proportionally and small ones never grow; empty means no limit"
    override val resetBtn: String = "Reset"
    override val screenBtn: String = "Screen"
    override val dimWH: String = "W×H"
    override val dimLong: String = "Long edge"
    override val dimShort: String = "Short edge"
    override val skipWord: String = "Skipped"
    override val failWord: String = "Failed"
    override val processingDots: String = "  →  processing…"
    override val dragSortDesc: String = "Reorder"
    override val removeBtn: String = "Remove"
    override val outLabel: String = "Output"
    override val srcLabel: String = "Original"
    override fun outSizeLabel(a0: Any?): String =
        NoteText.fill("Output {0}", listOf(a0))
    override val fitLabel: String = "Fit"
    override val loadingText: String = "Loading…"
    override val srcFiles: String = "Files"
    override val swipeClearHint: String = "Press and hold Files or Folder, swipe up one row and release to clear the list"
    override val noPermWarn: String = "Writing may fail without the permission"
    override fun deleteFail(a0: Any?): String =
        NoteText.fill("Delete failed: {0} files could not be removed, check all files access", listOf(a0))
    override val noDeletable: String = "Nothing to delete"
    override fun deletePartial(a0: Any?, a1: Any?, a2: Any?): String =
        NoteText.fill("Deleted {0} originals ({1}), {2} failed", listOf(a0, a1, a2))
    override fun deleteDone(a0: Any?, a1: Any?): String =
        NoteText.fill("Deleted {0} originals and freed {1}", listOf(a0, a1))
    override val deleteAskTitle: String = "Delete the originals?"
    override fun deleteAskBody(a0: Any?, a1: Any?): String =
        NoteText.fill("This permanently deletes {0} originals in the list, {1} in total.", listOf(a0, a1))
    override val deleteAskNote: String = "Results stay in the output folder untouched; these rows disappear from the list and the action cannot be undone."
    override val deleteNoPerm: String = "All files access is missing, so the delete may fail."
    override val continueBtn: String = "Continue"
    override fun unfinishedTitle(a0: Any?): String =
        NoteText.fill("{0} still unfinished", listOf(a0))
    override fun unfinishedBody(a0: Any?): String =
        NoteText.fill("{0} of them are not compressed yet, either queued or running.", listOf(a0))
    override val unfinishedNote: String = "Deleting the source leaves no result and cannot be undone."
    override fun unfinishedNote2(a0: Any?): String =
        NoteText.fill("Only the {0} that finished have a result in the output folder.", listOf(a0))
    override val deleteAnyway: String = "Delete anyway"
    override val engineInfoTitle: String = "How the two modes differ"
    override val engineAppTitle: String = "Tuya (handled by the app)"
    override val engineApp1: String = "· Ships a Rust encoder core with its own libwebp and works fully offline\n"
    override val engineApp2: String = "· Quality, max dimension and the target size limit all apply\n"
    override val engineApp3: String = "· WebP lets you pick method m4 or m6, sharp_yuv and whether to keep metadata\n"
    override val engineApp4: String = "· Supports skipping small images and in place replacement with a disguised extension"
    override val engineSysTitle: String = "System (handled by Android)"
    override val engineSys1: String = "· Everything goes through the system ImageDecoder and Bitmap.compress\n"
    override val engineSys2: String = "· Encoding uses the Skia and libwebp build of the device, so the version follows the system\n"
    override val engineSys3: String = "· The system pins effort to method 3, the fastest lane, and writes the ICC profile back\n"
    override val engineSys4: String = "· Only quality and max dimension apply, the target size limit is ignored\n"
    override val engineSys5: String = "· No method, sharp_yuv or metadata stripping controls\n"
    override val engineSys6: String = "· Output follows the choice: JPG, PNG, lossy WEBP or lossless WEBP\n"
    override val engineSys7: String = "· Also supports skipping small images and in place replacement with a disguised extension"
    override val engineHowTitle: String = "Which one to pick, in short"
    override val engineHow1: String = "· Want the smallest files and full control, use Tuya mode; stripping metadata saves the most, and m6 is about 4 percent smaller than m4 while seven times slower\n"
    override val engineHow2: String = "· Want convenience and compatibility, use system mode; files are usually larger at the same quality because the system pins m3 and writes ICC back, which is expected\n"
    override val engineHow3: String = "· Quality numbers are not comparable across the two engines, so never compare file sizes by q value alone"
    override val engineInfoNote: String = "Note: the target size limit only exists in Tuya mode and does nothing in system mode."
    override val needPermTitle: String = "All files access is required"
    override val needPermBody: String = "It is used to read source images and write the output folder you pick. Everything stays on device and the app has no network access."
    override val grantedLabel: String = "Granted"
    override fun sumTook(a0: Any?): String =
        NoteText.fill("took {0} s", listOf(a0))
    override fun compareHint(a0: Any?): String =
        NoteText.fill("Drag left and right to compare · {0}", listOf(a0))
    // @@EN_END
}

/** Resolves the table from the in-app language choice or the system locale. */
object AppStrings {

    fun forLanguage(language: String?): Strings =
        if (language?.lowercase(Locale.ROOT) == "zh") StringsZh else StringsEn

    /**
     * Resolves the table for a stored choice: "zh" and "en" pin one table, anything
     * else follows the system locale, so the in-app switch never depends on the
     * system per-app language screen.
     */
    fun forChoice(choice: String?, context: Context): Strings = when (choice) {
        Prefs.LANG_ZH -> StringsZh
        Prefs.LANG_EN -> StringsEn
        else -> forLanguage(context.resources.configuration.locales[0]?.language)
    }

    fun of(context: Context): Strings {
        val app = context.applicationContext
        // Same preferences file as Prefs; read directly so non-composable code
        // (view models, notifier, service) honours the stored choice as well.
        val choice = app.getSharedPreferences("tuya", Context.MODE_PRIVATE)
            .getString(Prefs.KEY_APP_LANG, Prefs.LANG_SYSTEM)
        return forChoice(choice, app)
    }
}

/** Current table for composables; replaced by MainActivity on configuration change. */
val LocalStrings = staticCompositionLocalOf<Strings> { StringsZh }
