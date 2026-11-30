package cc.tpys

import android.app.Activity
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat

/**
 * 主题模式：0 跟随系统 / 1 浅色 / 2 深色。与 CC 工具箱一致。
 */
const val THEME_SYSTEM = 0
const val THEME_LIGHT = 1
const val THEME_DARK = 2

/** 把主题模式换算成当前是否深色 */
fun isDarkTheme(themeMode: Int, systemDark: Boolean): Boolean = when (themeMode) {
    THEME_LIGHT -> false
    THEME_DARK -> true
    else -> systemDark
}

/**
 * 图压主题入口。深色与否 + 色板共同决定 ColorScheme；
 * 同时按明暗设置状态栏/导航栏图标颜色，避免浅底白图标看不见。
 */
@Composable
fun TuyaTheme(
    themeMode: Int,
    paletteId: String,
    content: @Composable () -> Unit,
) {
    val darkTheme = isDarkTheme(themeMode, isSystemInDarkTheme())
    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = (view.context as? Activity)?.window ?: return@SideEffect
            WindowCompat.getInsetsController(window, view).apply {
                isAppearanceLightStatusBars = !darkTheme
                isAppearanceLightNavigationBars = !darkTheme
            }
        }
    }
    MaterialTheme(colorScheme = schemeFor(paletteById(paletteId), darkTheme), content = content)
}
