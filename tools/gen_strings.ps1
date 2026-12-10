param(
  [Parameter(Mandatory = $true)][string]$Map,
  [string]$Target = ''
)
$root = 'C:\ak\tuya-image-compressor\app\src\main\java\cc\tpys'
$stringsPath = Join-Path $root 'Strings.kt'

function Get-ArgExpressions([string]$lit) {
  $out = New-Object System.Collections.Generic.List[string]
  foreach ($m in [regex]::Matches($lit, '\$\{[^{}]*\}|\$[A-Za-z_][A-Za-z0-9_]*')) {
    $raw = $m.Value
    if ($raw.StartsWith('${')) { $out.Add($raw.Substring(2, $raw.Length - 3)) } else { $out.Add($raw.Substring(1)) }
  }
  return $out
}

$iface = New-Object System.Collections.Generic.List[string]
$zh = New-Object System.Collections.Generic.List[string]
$en = New-Object System.Collections.Generic.List[string]
$pairs = New-Object System.Collections.Generic.List[object]

foreach ($line in [IO.File]::ReadAllLines($Map, [Text.Encoding]::UTF8)) {
  if ($line -match '^\s*$') { continue }
  if ($line.StartsWith('#')) { continue }
  $f = $line.Split("`t")
  if ($f.Count -lt 5) { "BAD LINE: $line"; continue }
  $key = $f[0]; $kind = $f[1]; $zhText = $f[2]; $enText = $f[3]; $lit = $f[4]
  $pairs.Add([pscustomobject]@{ Key = $key; Kind = $kind; Lit = $lit })

  if ($kind -eq 's') {
    $iface.Add("    val ${key}: String")
    $zh.Add("    override val ${key}: String = `"$zhText`"")
    $en.Add("    override val ${key}: String = `"$enText`"")
  } elseif ($kind -eq 'e') {
    # Existing member: only rewrite the call site
  } else {
    $exprs = Get-ArgExpressions $lit
    $sig = @()
    $vals = @()
    for ($i = 0; $i -lt $exprs.Count; $i++) {
      $sig += "a$i`: Any?"
      $vals += "a$i"
    }
    $sigText = $sig -join ', '
    $valText = $vals -join ', '
    $iface.Add("    fun ${key}($sigText): String")
    $zh.Add("    override fun ${key}($sigText): String =")
    $zh.Add("        NoteText.fill(`"$zhText`", listOf($valText))")
    $en.Add("    override fun ${key}($sigText): String =")
    $en.Add("        NoteText.fill(`"$enText`", listOf($valText))")
  }
}

$lines = [IO.File]::ReadAllLines($stringsPath, [Text.Encoding]::UTF8)
$out = New-Object System.Collections.Generic.List[string]
foreach ($l in $lines) {
  if ($l.Trim() -eq '// @@IFACE_END') { foreach ($x in $iface) { $out.Add($x) } }
  elseif ($l.Trim() -eq '// @@ZH_END') { foreach ($x in $zh) { $out.Add($x) } }
  elseif ($l.Trim() -eq '// @@EN_END') { foreach ($x in $en) { $out.Add($x) } }
  $out.Add($l)
}
[IO.File]::WriteAllLines($stringsPath, $out, (New-Object Text.UTF8Encoding($false)))
"strings: iface=$($iface.Count) zh=$($zh.Count) en=$($en.Count)"

if ($Target -ne '') {
  $tp = Join-Path $root $Target
  $text = [IO.File]::ReadAllText($tp, [Text.Encoding]::UTF8)
  $n = 0
  foreach ($p in $pairs) {
    $quoted = '"' + $p.Lit + '"'
    if (-not $text.Contains($quoted)) {
      "NOT FOUND in $Target : $($p.Key)"
      continue
    }
    if ($p.Kind -ne 't') {
      $repl = "s.$($p.Key)"
    } else {
      $exprs = Get-ArgExpressions $p.Lit
      $repl = "s.$($p.Key)(" + ($exprs -join ', ') + ")"
    }
    $cnt = ([regex]::Matches($text, [regex]::Escape($quoted))).Count
    $text = $text.Replace($quoted, $repl)
    $n += $cnt
  }
  [IO.File]::WriteAllText($tp, $text, (New-Object Text.UTF8Encoding($false)))
  "replaced=$n in $Target"
}
