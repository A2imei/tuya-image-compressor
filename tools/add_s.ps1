param([Parameter(Mandatory=$true)][string]$File)
$path = Join-Path 'C:\ak\tuya-image-compressor\app\src\main\java\cc\tpys' $File
$lines = [IO.File]::ReadAllLines($path, [Text.Encoding]::UTF8)
$out = New-Object System.Collections.Generic.List[string]
$pending = $false
$added = 0
for ($i = 0; $i -lt $lines.Count; $i++) {
  $l = $lines[$i]
  if ($l.Trim() -eq '@Composable') { $pending = $true }
  $out.Add($l)
  if ($pending -and $l -match '^(private |internal )?fun ' -and $l.TrimEnd() -notmatch '\{$') { $pending = 'multi' }
  elseif ($pending -and $l -match '\{\s*$' -and $l -match '\)') {
    $out.Add('    val s = LocalStrings.current')
    $added++
    $pending = $false
  }
}
[IO.File]::WriteAllLines($path, $out, (New-Object Text.UTF8Encoding($false)))
"added s in $added composables of $File"
