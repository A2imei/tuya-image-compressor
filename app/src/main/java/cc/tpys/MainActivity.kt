package cc.tpys

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Install the log first so a crash during later initialization still leaves a trace
        AppLog.install(this)
        AppLog.i("APP", "MainActivity onCreate")
        // An in-place batch may have been killed between "new file written" and
        // "old file deleted". Recovery must run before any new batch: normally there
        // are zero journal entries, so the cost is one directory listing.
        InPlaceJournal.recover(applicationContext)
        enableEdgeToEdge()
        setContent { TuyaApp() }
    }
}

@Composable
fun TuyaApp(vm: MainViewModel = viewModel()) {
    val context = LocalContext.current
    val prefs = remember { Prefs(context) }
    // The table follows the in-app language choice: following the system picks the
    // locale table, a pinned choice ignores the system settings entirely.
    var langChoice by remember { mutableStateOf(prefs.appLang) }
    val strings = remember(langChoice) { AppStrings.forChoice(langChoice, context) }
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var barLabel by rememberSaveable { mutableStateOf(prefs.barLabel) }
    // Theme state is hoisted here: changing the palette or the mode in settings
    // must recompose the whole tree immediately
    var themeMode by remember { mutableIntStateOf(prefs.themeMode) }
    var paletteId by remember { mutableStateOf(prefs.paletteId) }
    // Accents of the two user colored palettes; editing them recolors the grid
    // previews and, when selected, the live theme at once.
    var custom1 by remember { mutableIntStateOf(prefs.custom1) }
    var custom2 by remember { mutableIntStateOf(prefs.custom2) }
    val palettes = remember(custom1, custom2) { allPalettes(custom1, custom2) }
    val palette = remember(palettes, paletteId) { paletteById(paletteId, palettes) }
    var compactMode by rememberSaveable { mutableStateOf(prefs.compactMode) }
    val scope = rememberCoroutineScope()
    // Messages land in a banner at the top edge instead of a bottom snackbar. Both tabs keep their
    // action bar (select all / invert / type / start, or open file / open folder) directly above the
    // navigation bar, and a snackbar covered those buttons for ten seconds. The banner sits where
    // nothing is tapped and leaves on its own, so dismissing it is never part of the flow.
    var banner by remember { mutableStateOf<String?>(null) }
    val messenger = remember(scope) {
        Messenger { text ->
            scope.launch {
                banner = text
            }
        }
    }
    LaunchedEffect(banner) {
        if (banner != null) {
            delay(4000)
            banner = null
        }
    }

    LaunchedEffect(vm.message) {
        vm.message?.let {
            messenger.post(it)
            vm.message = null
        }
    }

    // Scroll positions of both tabs are hoisted here: a Screen leaves composition on
    // a tab switch, and state kept inside would be lost. rememberLazyListState and
    // rememberScrollState save themselves, so rotation and process death keep them.
    val homeListState = rememberLazyListState()
    val filesListState = rememberLazyListState()
    val settingsScrollState = rememberScrollState()

    // Whether the keyboard is up: the bottom bar collapses and only the action area
    // floats above the keyboard
    val density = LocalDensity.current
    val imeUp = WindowInsets.ime.getBottom(density) > 0

    CompositionLocalProvider(LocalStrings provides strings, LocalMessenger provides messenger) {
        TuyaTheme(themeMode = themeMode, palette = palette) {
            Scaffold(
                // Bottom insets belong to the bottom bar: while the keyboard is up the
                // bar is not composed, content reaches the bottom edge and the action
                // area floats above the keyboard with imePadding, so nothing is pushed.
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
                                            // Tapping the active tab jumps to the bottom,
                                            // or back to the top when already there.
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
                                        { Text(strings.tabHome) }
                                    } else null
                                )
                                NavigationBarItem(
                                    selected = tab == 1,
                                    onClick = {
                                        if (tab == 1) {
                                            // Same jump behaviour as the home tab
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
                                        { Text(strings.tabFiles) }
                                    } else null
                                )
                                NavigationBarItem(
                                    selected = tab == 2,
                                    onClick = {
                                        if (tab == 2) {
                                            // Tapping the active tab scrolls to the end, or back up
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
                                        { Text(strings.tabSettings) }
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
                            compactMode = compactMode,
                            homeVm = vm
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
                            palettes = palettes,
                            onThemeModeChange = { themeMode = it },
                            onPaletteChange = { paletteId = it },
                            onCustomColorChange = { id, argb ->
                                if (id == CUSTOM_PALETTE_1) custom1 = argb else custom2 = argb
                                prefs.setCustomAccent(id, argb)
                            },
                            langChoice = langChoice,
                            onLangChoiceChange = {
                                langChoice = it
                                prefs.appLang = it
                            }
                        )
                    }

                    banner?.let { text ->
                        TopBanner(
                            text = text,
                            onDismiss = { banner = null },
                            modifier = Modifier.align(Alignment.TopCenter)
                        )
                    }
                }
            }
        }
    }
}

/**
 * Message banner pinned to the top edge.
 *
 * It never covers the action bar above the navigation bar, wraps long translations on as many
 * lines as needed (unlike a toast), closes itself after four seconds and can also be dismissed
 * by tapping the label.
 */
@Composable
private fun TopBanner(text: String, onDismiss: () -> Unit, modifier: Modifier = Modifier) {
    val s = LocalStrings.current
    Surface(
        modifier = modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.inverseSurface,
        contentColor = MaterialTheme.colorScheme.inverseOnSurface,
        shadowElevation = 4.dp
    ) {
        Row(
            Modifier.padding(start = 14.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text,
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.bodyMedium
            )
            TextButton(onClick = onDismiss) {
                Text(s.close, color = MaterialTheme.colorScheme.inversePrimary)
            }
        }
    }
}
