"""Writes update-to-3.0.ps1 from the 2.1 script, the first flash script's unpacker, upd.json and the parts in d3/."""
import hashlib, json, os, re

f = open('dist/flash-autopanel-os.ps1').read()
a = f.index("  Add-Type -TypeDefinition @'")
unpack = f[a:f.index("'@\n", a) + 3]
u = json.load(open('upd.json'))
s = open('/home/claude/out/update-2.1/update-to-2.1.ps1').read()


def rep(old, new):
    global s
    assert old in s, old[:80]
    s = s.replace(old, new, 1)


i, j = s.index('function Build-New'), s.index('function Wait-Fastboot')
body = s[i:j]
a = body.index("  Add-Type")
patchtype = body[a:body.index("'@\n", a) + 3]
parts = "\n".join("  @{ Name = '%s'; Sha = '%s' }" % (x, hashlib.sha256(open('d3/' + x, 'rb').read()).hexdigest())
                  for x in sorted(os.listdir('d3')))
head = r'''<#
  Updates AutoPanel OS 2.1 (with launcher 2.2) to 3.0. Nothing on the tablet is erased.
  First turn on USB debugging on the tablet: Settings, Security.

  Put this script and autopanel-3.0.patch in one folder. It looks for autopanel-system-2.1.img in your user folders.
  If that file is gone, put autopanel-3.0.part0, .part1 and .part2 next to this script instead of the patch.

  Update:                         powershell -ExecutionPolicy Bypass -File .\update-to-3.0.ps1
  Tablet is already in fastbootd: add -Resume
  Back to the system before it:   add -Undo
#>
param([switch]$Resume, [switch]$Undo)

$OldSha = '@OLD@'; $NewSha = '@NEW@'; $PatchSha = '@PATCH@'
$ImageSize = [int64]1892859904
$Parts = @(
@PARTS@
)
$New = Join-Path $PSScriptRoot 'autopanel-system-3.0.img'
$Patch = Join-Path $PSScriptRoot 'autopanel-3.0.patch'
$Before = Join-Path $PSScriptRoot 'system-before-3.0.img'
$Hu = 'com.andrerinas.headunitrevived'
'''.replace('@OLD@', u['old']).replace('@NEW@', u['new']).replace('@PATCH@', u['patch']).replace('@PARTS@', parts)
s = head + '\n' + s[s.index('function Stop-With'):]

i, j = s.index('function Build-New'), s.index('function Wait-Fastboot')
s = s[:i] + r'''$script:OldImage = $null
function Find-Old {
  if ($script:OldImage) { return $script:OldImage }
  Write-Host 'Looking for autopanel-system-2.1.img'
  foreach ($d in $PSScriptRoot, (Join-Path $HOME 'Downloads'), (Join-Path $HOME 'Desktop'), (Join-Path $HOME 'Documents'), (Join-Path $HOME 'OneDrive')) {
    if (-not (Test-Path -LiteralPath $d)) { continue }
    foreach ($f in @(Get-ChildItem -LiteralPath $d -Recurse -File -Filter 'autopanel-system-2.1.img' -ErrorAction SilentlyContinue)) {
      if ($f.Length -eq $ImageSize -and (Hash $f.FullName) -eq $OldSha) { $script:OldImage = $f.FullName; Write-Host "Found $($f.FullName)"; return $f.FullName }
    }
  }
  return $null
}

function Build-New {
  if ((Test-Path -LiteralPath $New) -and (Hash $New) -eq $NewSha) { Write-Host 'Version 3.0 is ready.'; return }
  $have = @($Parts | Where-Object { Test-Path -LiteralPath (Join-Path $PSScriptRoot $_.Name) })
  $old = $null
  if ($have.Count -ne $Parts.Count) { $old = Find-Old }
  if ($old) {
    if (-not (Test-Path -LiteralPath $Patch)) { Stop-With "autopanel-3.0.patch is missing from $PSScriptRoot" }
    if ((Hash $Patch) -ne $PatchSha) { Stop-With 'autopanel-3.0.patch is damaged. Download it again.' }
    Write-Host 'Making version 3.0'
    Copy-Item -LiteralPath $old -Destination $New -Force
''' + patchtype + r'''    try { [ApuPatch]::Run($Patch, $New) } catch { Stop-With "Patching failed: $($_.Exception.Message)" }
  } elseif ($have.Count -eq $Parts.Count) {
    foreach ($p in $Parts) { if ((Hash (Join-Path $PSScriptRoot $p.Name)) -ne $p.Sha) { Stop-With "$($p.Name) is damaged. Download it again." } }
''' + unpack + r'''    Write-Host 'Unpacking version 3.0, this takes a few minutes'
    try { [ApdUnpack]::Run([string[]]@($Parts | ForEach-Object { Join-Path $PSScriptRoot $_.Name }), $New) } catch { Stop-With "Unpacking failed: $($_.Exception.Message)" }
  } else {
    Stop-With "autopanel-system-2.1.img was not found in your user folders. Move it next to this script, or download the three autopanel-3.0.part files into $PSScriptRoot and run this again."
  }
  if ((Hash $New) -ne $NewSha) { Remove-Item -LiteralPath $New; Stop-With 'The new image does not match its checksum. Run the script again.' }
  Write-Host 'Version 3.0 is ready, checksum OK.'
}

''' + s[j:]

i, j = s.index('$Target = $New'), s.index('$connected = @(')
s = s[:i] + r'''$Target = $New
if ($Undo) {
  $Target = Find-Old
  if (-not $Target) {
    if (-not (Test-Path -LiteralPath "$Before.sha256") -or -not (Test-Path -LiteralPath $Before)) { Stop-With 'There is no image of the earlier system to go back to.' }
    if ((Hash $Before) -ne (Get-Content -LiteralPath "$Before.sha256" -Raw).Trim()) { Stop-With "$Before does not match its checksum." }
    $Target = $Before
  }
} else { Step 'Preparing version 3.0'; Build-New }

''' + s[j:]
rep("The tablet was not found. Plug it in and turn it on. If it shows fastbootd, add -Resume.",
    "The tablet was not found. Plug it in, and turn on USB debugging under Settings, Security on the tablet. If it shows fastbootd, add -Resume.")
rep("  $keys = 1\n", r'''  $keys = 1
  if (-not $Undo) {
    if (-not (Find-Old) -and -not (Test-Path -LiteralPath "$Before.sha256")) {
      Step 'Saving the system you have now, so -Undo works'
      & adb pull /dev/block/mapper/system $Before
      if ($LASTEXITCODE -ne 0) { Stop-With 'The system could not be saved. Nothing was changed.' }
      $h = Hash $Before
      if (((Sh 'sha256sum /dev/block/mapper/system') -split '\s+')[0] -ne $h) { Stop-With 'The saved system does not match the tablet. Nothing was changed. Run the script again.' }
      Set-Content -LiteralPath "$Before.sha256" -Value $h -Encoding ASCII
    }
    # 3.0 asks on the tablet before a computer gets in. This computer is approved here, while it still has access.
    $key = Join-Path $HOME '.android\adbkey.pub'
    if (-not (Test-Path -LiteralPath $key)) { Stop-With "This computer's ADB key was not found at $key. Nothing was changed." }
    & adb push $key /data/local/tmp/k.pub 2>&1 | Out-Null
    $ok = Sh 'K=/data/misc/adb/adb_keys; touch $K; grep -qxF -f /data/local/tmp/k.pub $K || (cat /data/local/tmp/k.pub; echo) >> $K; chown 1000:2000 $K; chmod 640 $K; restorecon $K; grep -cxF -f /data/local/tmp/k.pub $K; rm /data/local/tmp/k.pub'
    if ($ok -notmatch '(?m)^[1-9]') { Stop-With "This computer could not be approved on the tablet. Nothing was changed. ($ok)" }
    $script:memBefore = Sh 'am kill-all; sleep 5; grep MemAvailable /proc/meminfo; ps -A -o NAME | grep -c .'
  }
''')
s = s.replace('2.1 is ready', '3.0 is ready').replace('Version 2.0 is back', 'The earlier system is back').replace('Version 2.1 is installed', 'Version 3.0 is installed')
rep("$report += 'overlay", r'''$report += 'protection selinux=' + (Sh 'getenforce') + ' adb.secure=' + (Sh 'getprop ro.adb.secure') + ' firewall=' + (Sh 'settings get global autopanel_firewall') + ' installs=' + (Sh 'dumpsys user | grep -m1 -o no_install_apps')
$report += 'model     ' + (Sh 'getprop ro.product.model')
$report += 'groups    ' + (Sh 'grep Groups /proc/$(pidof se.autopanel)/status')
$report += 'sim       ' + (Sh 'getprop gsm.sim.state')
$report += 'overlay''')
rep("# The Back and Home buttons over another app", r'''[void](Sh 'am kill-all; sleep 5')
$report += 'memory before: ' + ($script:memBefore -replace '\s+', ' ')
$report += 'memory after:  ' + ((Sh 'grep MemAvailable /proc/meminfo; ps -A -o NAME | grep -c .') -replace '\s+', ' ')
$report += Sh 'dumpsys meminfo > /data/local/tmp/m.txt; head -45 /data/local/tmp/m.txt; rm /data/local/tmp/m.txt'

# The Back and Home buttons over another app''')
assert s.isascii()
print('\n'.join(l for l in s.split('\n') if re.search(r'2\.0|2\.1', l)))
os.makedirs('/home/claude/out/update-3.0', exist_ok=True)
open('/home/claude/out/update-3.0/update-to-3.0.ps1', 'w').write(s)
