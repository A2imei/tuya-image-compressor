package cc.tpys

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.withTimeoutOrNull

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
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
    val haptic = LocalHapticFeedback.current

    // 两个 tab 的滚动位置提升到顶层：切换 tab 时 Screen 会离开组合，
    // 滚动状态若留在 Screen 内部会随之丢失。提到这里与 tab 生命周期解耦；
    // rememberLazyListState / rememberScrollState 内部用 rememberSaveable，
    // 因此旋转屏幕、进程重建后位置也能保留。
    val homeListState = rememberLazyListState()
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
                            onClick = { tab = 0 },
                            // 按住 1 秒清空列表：只在 Initial 阶段观察，不抢内部点击
                            modifier = Modifier.pointerInput(vm.running, vm.items.size) {
                                awaitEachGesture {
                                    awaitFirstDown(
                                        requireUnconsumed = false,
                                        pass = PointerEventPass.Initial
                                    )
                                    val upInTime = withTimeoutOrNull(1000L) {
                                        waitForUpOrCancellation(pass = PointerEventPass.Initial)
                                        true
                                    }
                                    if (upInTime == null) {
                                        if (!vm.running && vm.items.isNotEmpty()) {
                                            haptic.performHapticFeedback(
                                                HapticFeedbackType.LongPress
                                            )
                                            vm.clear()
                                            tab = 0
                                        }
                                        // 吃掉这次手势剩下的部分，避免抬手又触发一次点击
                                        waitForUpOrCancellation(pass = PointerEventPass.Initial)
                                    }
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
                            onClick = { tab = 1 },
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
                    0 -> ProcessScreen(vm = vm, prefs = prefs, listState = homeListState)
                    else -> SettingsScreen(
                        prefs = prefs,
                        vm = vm,
                        scrollState = settingsScrollState,
                        barLabel = barLabel,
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
