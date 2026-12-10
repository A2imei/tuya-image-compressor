param([string[]]$Files)
$dir = 'C:\ak\tuya-image-compressor\app\src\main\java\cc\tpys'
$re = [regex]'"((?:[^"\\]|\\.)*)"'
$zh = [regex]'[\u4e00-\u9fff]'
foreach ($f in $Files) {
  "==== $f"
  $lines = [IO.File]::ReadAllLines((Join-Path $dir $f), [Text.Encoding]::UTF8)
  for ($i = 0; $i -lt $lines.Count; $i++) {
    $t = $lines[$i].TrimStart()
    if ($t.StartsWith('//') -or $t.StartsWith('*') -or $t.StartsWith('/*')) { continue }
    $hit = $false
    foreach ($m in $re.Matches($lines[$i])) {
      if ($zh.IsMatch($m.Groups[1].Value)) { $hit = $true }
    }
    if ($hit) {
      $max = 78
      if ($t.Length -gt $max) { $t = $t.Substring(0, $max) }
      "{0,4} | {1}" -f ($i + 1), $t
    }
  }
}
