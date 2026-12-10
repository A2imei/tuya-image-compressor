param([string]$Map = 'C:\ak\tuya-image-compressor\app\map.txt')
$root = 'C:\ak\tuya-image-compressor\app\src\main\java\cc\tpys'
$groups = @{}
foreach ($l in [IO.File]::ReadAllLines($Map, [Text.Encoding]::UTF8)) {
  if ($l -match '^\s*$') { continue }
  if ($l.StartsWith('#')) { continue }
  $p = $l.Split("`t")
  if ($p.Count -lt 3) { "BAD: $l"; continue }
  $k = $p[0]
  if (-not $groups.ContainsKey($k)) { $groups[$k] = @{} }
  $groups[$k][[int]$p[1]] = $p[2]
}
foreach ($k in $groups.Keys) {
  $f = Join-Path $root $k
  if (-not (Test-Path $f)) { "MISSING FILE: $k"; continue }
  $lines = [IO.File]::ReadAllLines($f, [Text.Encoding]::UTF8)
  $done = 0
  $bad = @()
  foreach ($n in ($groups[$k].Keys | Sort-Object)) {
    $i = $n - 1
    if ($i -lt 0 -or $i -ge $lines.Count) { $bad += "$n OOR"; continue }
    if ($lines[$i] -notmatch '[\u4e00-\u9fff]') { $bad += "$n NOZH"; continue }
    $lines[$i] = $groups[$k][$n]
    $done++
  }
  [IO.File]::WriteAllLines($f, $lines, (New-Object Text.UTF8Encoding($false)))
  $zh = 0
  foreach ($x in $lines) { if ($x -match '[\u4e00-\u9fff]') { $zh++ } }
  "{0}: written={1} bad={2} zh_left={3}" -f $k, $done, ($bad -join ','), $zh
}
