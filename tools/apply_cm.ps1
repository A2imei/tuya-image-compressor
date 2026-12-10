param([Parameter(Mandatory=$true)][string]$Map, [Parameter(Mandatory=$true)][string]$File)
$root = 'C:\ak\tuya-image-compressor\app\src\main\java\cc\tpys'
$path = Join-Path $root $File
$lines = New-Object System.Collections.Generic.List[string]
[IO.File]::ReadAllLines($path, [Text.Encoding]::UTF8) | ForEach-Object { $lines.Add($_) }
$bad = 0; $n = 0
foreach ($line in [IO.File]::ReadAllLines($Map, [Text.Encoding]::UTF8)) {
  if ($line -match '^\s*$') { continue }
  $i = $line.IndexOf("`t")
  if ($i -lt 1) { continue }
  $no = [int]$line.Substring(0, $i) - 1
  $txt = $line.Substring($i + 1)
  if ($txt.StartsWith('TAB ')) { $txt = $txt.Substring(4) }
  elseif ($txt -eq 'TAB') { $txt = '' }
  if ($no -lt 0 -or $no -ge $lines.Count) { "OUT OF RANGE: $line"; $bad++; continue }
  if ($lines[$no] -notmatch '[\u4e00-\u9fff]') { "NO ZH AT $($no+1): $($lines[$no])"; $bad++; continue }
  $lines[$no] = $txt
  $n++
}
[IO.File]::WriteAllLines($path, $lines, (New-Object Text.UTF8Encoding($false)))
$left = ($lines | Where-Object { $_ -match '[\u4e00-\u9fff]' }).Count
"applied=$n bad=$bad zh_left=$left file=$File"
