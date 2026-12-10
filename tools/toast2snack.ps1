$d = 'C:\ak\tuya-image-compressor\app\src\main\java\cc\tpys'
function Fix([string]$file, [hashtable]$pairs) {
  $p = Join-Path $d $file
  $t = [IO.File]::ReadAllText($p, [Text.Encoding]::UTF8)
  $t = $t.Replace("`r`n", "`n")
  foreach ($k in $pairs.Keys) {
    if (-not $t.Contains($k)) { "MISS in ${file}: " + $k.Split("`n")[0] }
    $t = $t.Replace($k, $pairs[$k])
  }
  [IO.File]::WriteAllText($p, $t, (New-Object Text.UTF8Encoding($false)))
}

Fix 'ProcessScreen.kt' @{
@'
                                Toast.makeText(
                                    context,
                                    if (e == 0) s.engineDescApp
                                    else s.engineDescSystem,
                                    Toast.LENGTH_LONG
                                ).show()
'@ = '                                messenger.post(if (e == 0) s.engineDescApp else s.engineDescSystem)
'
@'
                                    Toast.makeText(
                                        context,
                                        s.disguiseHint,
                                        Toast.LENGTH_LONG
                                    ).show()
'@ = '                                    messenger.post(s.disguiseHint)
'
@'
                                        Toast.makeText(
                                            context,
                                            s.runningWaitDelete,
                                            Toast.LENGTH_SHORT
                                        ).show()
'@ = '                                        messenger.post(s.runningWaitDelete)
'
}

Fix 'SettingsScreen.kt' @{
@'
                Toast.makeText(
                    context,
                    s.sharpYuvLossyOnly,
                    Toast.LENGTH_LONG
                ).show()
'@ = '                messenger.post(s.sharpYuvLossyOnly)
'
@'
                Toast.makeText(
                    context,
                    s.sharpYuvColorOnly,
                    Toast.LENGTH_LONG
                ).show()
'@ = '                messenger.post(s.sharpYuvColorOnly)
'
@'
                            Toast.makeText(context, s.clearBlocked, Toast.LENGTH_LONG)
                                .show()
'@ = '                            messenger.post(s.clearBlocked)
'
@'
                            Toast.makeText(
                                context,
                                if (ok) s.clearDone(st.files)
                                else s.clearPartial,
                                Toast.LENGTH_SHORT
                            ).show()
'@ = '                            messenger.post(if (ok) s.clearDone(st.files) else s.clearPartial)
'
}
'ok'
