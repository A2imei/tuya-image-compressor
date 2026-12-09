package cc.tpys

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBars
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // 日志最先装：后续初始化若崩溃也能留下现场
        AppLog.install(this)
        AppLog.i("APP", "MainActivity onCreate")
        // 原地批处理可能在上次进程被杀时留下「新文件已写、旧文件未删」的窗口。
        // 必须在任何新批次开始前收尾：日志正常为 0 条，启动开销只有一次目录检查。
        InPlaceJournal.recover(applicationContext)
        enableEdgeToEdge()
        setContent { TuyaApp() }
    }
}

@Composable
fun TuyaApp(vm: MainViewModel = viewModel()) {
    val context = LocalContext.current
    val prefs = remember { Prefs(context) }
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var barLabel by rememberSaveable { mutableStateOf(prefs.barLabel) }
    // 主题状态提升到顶层：设置页改色板/明暗时同步这里，立即重组整棵界面
    var themeMode by remember { mutableIntStateOf(prefs.themeMode) }
    var paletteId by remember { mutableStateOf(prefs.paletteId) }
    var compactMode by rememberSaveable { mutableStateOf(prefs.compactMode) }
    val scope = rememberCoroutineScope()

    // 两个 tab 的滚动位置提升到顶层：切换 tab 时 Screen 会离开组合，
    // 滚动状态若留在 Screen 内部会随之丢失。提到这里与 tab 生命周期解耦；
    // rememberLazyListState / rememberScrollState 内部用 rememberSaveable，
    // 因此旋转屏幕、进程重建后位置也能保留。
    val homeListState = rememberLazyListState()
    val filesListState = rememberLazyListState()
    val settingsScrollState = rememberScrollState()

    // 键盘是否顶起：此时底栏直接收起，只有底部操作区随键盘上浮
    val density = LocalDensity.current
    val imeUp = WindowInsets.ime.getBottom(density) > 0

    TuyaTheme(themeMode = themeMode, paletteId = paletteId) {
        Scaffold(
            // 底部 inset 全交给 bottomBar：键盘弹起时底栏不组合，内容区直达屏幕底，
            // 操作区自己用 imePadding 浮到键盘上方，底栏就不会跟着挤上来。
            contentWindowInsets = WindowInsets.systemBars.only(
                WindowInsetsSides.Top + WindowInsetsSides.Horizontal
            ),
            bottomBar = {
                if (!imeUp) {
                Column {
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    NavigationBar(
                        containerColor = MaterialTheme.colorScheme.surface,
                        tonalElevation = 0.dp
                    ) {
                        NavigationBarItem(
                            selected = tab == 0,
                            onClick = {
                                if (tab == 0) {
                                    // 已在主页再点：列表在顶就去底，否则回顶。
                                    scope.launch {
                                        val total = homeListState.layoutInfo.totalItemsCount
                                        if (total > 0) {
                                            val atTop = homeListState.firstVisibleItemIndex == 0 &&
                                                homeListState.firstVisibleItemScrollOffset == 0
                                            homeListState.scrollToItem(if (atTop) total - 1 else 0)
                                        }
                                    }
                                } else {
                                    tab = 0
                                }
                            },
                            colors = NavigationBarItemDefaults.colors(
                                selectedIconColor = MaterialTheme.colorScheme.primary,
                                selectedTextColor = MaterialTheme.colorScheme.primary,
                                indicatorColor = MaterialTheme.colorScheme.primaryContainer,
                                unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant
                            ),
                            icon = {
                                Icon(
                                    painterResource(R.drawable.ic_tab_process),
                                    contentDescription = null
                                )
                            },
                            label = if (barLabel) {
                                { Text("主页") }
                            } else null
                        )
                        NavigationBarItem(
                            selected = tab == 1,
                            onClick = {
                                if (tab == 1) {
                                    // 已在文件页再点：列表在顶就去底，否则回顶，和主页一致。
                                    scope.launch {
                                        val total = filesListState.layoutInfo.totalItemsCount
                                        if (total > 0) {
                                            val atTop = filesListState.firstVisibleItemIndex == 0 &&
                                                filesListState.firstVisibleItemScrollOffset == 0
                                            filesListState.scrollToItem(if (atTop) total - 1 else 0)
                                        }
                                    }
                                } else {
                                    tab = 1
                                }
                            },
                            colors = NavigationBarItemDefaults.colors(
                                selectedIconColor = MaterialTheme.colorScheme.primary,
                                selectedTextColor = MaterialTheme.colorScheme.primary,
                                indicatorColor = MaterialTheme.colorScheme.primaryContainer,
                                unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant
                            ),
                            icon = {
                                Icon(
                                    painterResource(R.drawable.ic_tab_files),
                                    contentDescription = null
                                )
                            },
                            label = if (barLabel) {
                                { Text("文件") }
                            } else null
                        )
                        NavigationBarItem(
                            selected = tab == 2,
                            onClick = {
                                if (tab == 2) {
                                    // 已在设置再点：整页滚到底/顶。
                                    scope.launch {
                                        val max = settingsScrollState.maxValue
                                        if (max > 0) {
                                            val atTop = settingsScrollState.value <= 0
                                            settingsScrollState.scrollTo(if (atTop) max else 0)
                                        }
                                    }
                                } else {
                                    tab = 2
                                }
                            },
                            colors = NavigationBarItemDefaults.colors(
                                selectedIconColor = MaterialTheme.colorScheme.primary,
                                selectedTextColor = MaterialTheme.colorScheme.primary,
                                indicatorColor = MaterialTheme.colorScheme.primaryContainer,
                                unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant
                            ),
                            icon = { Icon(Icons.Filled.Settings, contentDescription = null) },
                            label = if (barLabel) {
                                { Text("设置") }
                            } else null
                        )
                    }
                }
                }
            },
            containerColor = MaterialTheme.colorScheme.background
        ) { inner ->
            Box(Modifier.fillMaxSize().padding(inner)) {
                when (tab) {
                    0 -> ProcessScreen(
                        vm = vm,
                        prefs = prefs,
                        listState = homeListState,
                        compactMode = compactMode
                    )
                    1 -> FileBrowserScreen(
                        prefs = prefs,
                        listState = filesListState,
                        compactMode = compactMode
                    )
                    else -> SettingsScreen(
                        prefs = prefs,
                        vm = vm,
                        scrollState = settingsScrollState,
                        barLabel = barLabel,
                        compactMode = compactMode,
                        onCompactModeChange = {
                            compactMode = it
                            prefs.compactMode = it
                        },
                        onBarLabelChange = {
                            barLabel = it
                            prefs.barLabel = it
                        },
                        themeMode = themeMode,
                        paletteId = paletteId,
                        onThemeModeChange = { themeMode = it },
                        onPaletteChange = { paletteId = it }
                    )
                }
            }
        }
      }
}
