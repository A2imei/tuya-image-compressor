$d = 'C:\ak\tuya-image-compressor\app\src\main\java\cc\tpys'

function AddMessenger([string]$file) {
  $p = Join-Path $d $file
  $t = [IO.File]::ReadAllText($p, [Text.Encoding]::UTF8).Replace("`r`n", "`n")
  $old = "    val s = LocalStrings.current`n    val context = LocalContext.current"
  $new = "    val s = LocalStrings.current`n    val messenger = LocalMessenger.current`n    val context = LocalContext.current"
  if ($t.Contains($old)) { $t = $t.Replace($old, $new); "added: $file" } else { "SKIP: $file" }
  $t = $t.Replace("import android.widget.Toast`n", "")
  [IO.File]::WriteAllText($p, $t, (New-Object Text.UTF8Encoding($false)))
}

AddMessenger 'FileBrowserScreen.kt'
AddMessenger 'ProcessScreen.kt'
AddMessenger 'SettingsScreen.kt'
