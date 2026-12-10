package cc.tpys

import android.app.Activity
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat

/**
 * Theme mode: 0 follows the system, 1 is light and 2 is dark. Matches CC Toolbox.
 */
const val THEME_SYSTEM = 0
const val THEME_LIGHT = 1
const val THEME_DARK = 2

/** Converts the theme mode into whether the current theme is dark */
fun isDarkTheme(themeMode: Int, systemDark: Boolean): Boolean = when (themeMode) {
    THEME_LIGHT -> false
    THEME_DARK -> true
    else -> systemDark
}

/**
 * Theme entry of Tuya. Dark or light plus the palette decide the ColorScheme,
 * and the status and navigation bar icon colors follow the mode so white icons stay visible on light backgrounds.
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
