$f = 'C:\ak\tuya-image-compressor\app\src\main\java\cc\tpys\SettingsScreen.kt'
$L = [IO.File]::ReadAllLines($f, [Text.Encoding]::UTF8)
$map = @{
129 = '    // Non null means the size scan finished and the clear confirmation is pending'
132 = '    // Two dialogs in the About section: app version details, and every dependency version of the core library with build dates'
139 = '    // Log export: the system save to file picker needs no storage permission and lets the user pick the location'
159 = '    // Categories with four or more items move into a full second level page; the main page only keeps the entry to stay short'
160 = '    // Second level pages share one scroll state; the position from the main page is remembered and restored on return'
175 = '    // Restore only after the new content is laid out and the new maxValue is measured, so the old scroll limit does not clamp it'
210 = '            // Coupled: once the preview is off the comparison switch is dead, so it is turned off and disabled as well'
266 = '        // Shares the same buttons as the home tab: any tap writes prefs.webpMode and both places stay in sync'
270 = '            // Auto mode already judges content, so the manual hint from smart format hint becomes dead and is turned off'
597 = '                        // Only block the action instead of the input field, so the user can see why it is not allowed'
611 = '                // Disabled while compressing: deleting a file that is being written leaves a truncated result'
665 = '                    // Saved on every keystroke so page switches or process death do not lose it; the limit matches the core side (120)'
798 = '        // Both rows are tappable: the app version row shows version name and code, the core row lists every library baked into the shared object with build dates.'
799 = '        // Details come from nativeLibs() in the core library, baked in from Cargo.lock at build time so they match the real dependencies.'
811 = '        // Ask the system whether this permission is granted instead of hardcoding a sentence:'
812 = '        // if a dependency ever merges INTERNET into the manifest the row shows it immediately'
904 = '    // Only show the dialog when the scan found something, so tapping does not flash an empty zero files box'
970 = '    // Two dialogs in the About section: version details, and every library version with build dates.'
971 = '    // The detail text is baked into the core library at build time and matches what is linked into the shared object.'
1006 = '    // Run log: view, clear and export, where export goes through the system save to file picker'
1093 = '    // Formats: leaving all of them unchecked means every format'
1266 = '/** Preset editing: a name plus a full parameter set, reusing the parameter controls of the process page with the bottom buttons hidden */'
1523 = '/** Three theme states: follow system, light and dark */'
1540 = ' * Palette grid: six palettes in two rows of three, each card showing a three color preview on top'
1541 = ' * (light primary, dark background, dark primary) with its name below. The outer container scrolls vertically,'
1542 = ' * so the grid is built from rows instead of a LazyVerticalGrid.'
1558 = '                // Six palettes fit two rows of three; if that ever changes, add equal width spacers so the last card is not stretched'
}
foreach ($k in $map.Keys) { $L[$k - 1] = $map[$k] }
[IO.File]::WriteAllLines($f, $L, (New-Object Text.UTF8Encoding($false)))
$left = ($L | Where-Object { $_ -match '[\u4e00-\u9fff]' }).Count
"zh left in SettingsScreen: $left"
