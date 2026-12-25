<#
  Updates AutoPanel OS 2.1 (with launcher 2.2) to 3.0. Nothing on the tablet is erased.
  First turn on USB debugging on the tablet: Settings, Security.

  Put this script and autopanel-3.0.patch in one folder. It looks for autopanel-system-2.1.img in your user folders.
  If that file is gone, put autopanel-3.0.part0, .part1 and .part2 next to this script instead of the patch.

  Update:                         powershell -ExecutionPolicy Bypass -File .\update-to-3.0.ps1
  Tablet is already in fastbootd: add -Resume
  Back to the system before it:   add -Undo
#>
param([switch]$Resume, [switch]$Undo)

$OldSha = '59536447449ae78bd4a440e2f809082f811ecb98d0229eaf038d8ae97659dc5e'; $NewSha = 'ca4bb6f186390f71b24951b452c8a312dbf12a9c2e6d371e0916e102d6a61cb7'; $PatchSha = '41f5f169c12c20c1e3001e537c2751badfb5b2ce3f7e2af517ec04c1f0d870c8'
$ImageSize = [int64]1892859904
$Parts = @(
  @{ Name = 'autopanel-3.0.part0'; Sha = '7a60377926f6f08645ff3324117229290d45dbb3b698176e189615bf4ae8926f' }
  @{ Name = 'autopanel-3.0.part1'; Sha = '90d073baf16811bf0dba68c1925a40404954a6253f65903fe67b55fce14f96ba' }
  @{ Name = 'autopanel-3.0.part2'; Sha = '5343f218810d45372c204d939c4005cdd2ed658b3f26c23e1d00eb5b81e54145' }
)
$New = Join-Path $PSScriptRoot 'autopanel-system-3.0.img'
$Patch = Join-Path $PSScriptRoot 'autopanel-3.0.patch'
$Before = Join-Path $PSScriptRoot 'system-before-3.0.img'
$Hu = 'com.andrerinas.headunitrevived'

function Stop-With([string]$Message) { Write-Host "STOP: $Message" -ForegroundColor Red; exit 1 }
function Step([string]$Message) { Write-Host "`n== $Message" -ForegroundColor Cyan }
function Text($Lines) { (($Lines | ForEach-Object { "$_" }) -join "`n").Trim() }
function Sh([string]$Command) { Text (& adb shell $Command 2>&1) }
function Hash([string]$Path) { (Get-FileHash -LiteralPath $Path -Algorithm SHA256).Hash.ToLower() }

$script:OldImage = $null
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
  Add-Type -TypeDefinition @'
using System;
using System.IO;
using System.IO.Compression;
public static class ApuPatch {
  static void Fill(Stream s, byte[] b, int len) {
    int o = 0;
    while (o < len) { int r = s.Read(b, o, len - o); if (r <= 0) throw new EndOfStreamException("The patch is incomplete"); o += r; }
  }
  public static void Run(string patch, string target) {
    using (Stream z = new GZipStream(File.OpenRead(patch), CompressionMode.Decompress))
    using (FileStream o = new FileStream(target, FileMode.Open, FileAccess.Write)) {
      byte[] h = new byte[8]; Fill(z, h, 8);
      if (h[0] != 'A' || h[1] != 'P' || h[2] != 'U' || h[3] != '1') throw new InvalidDataException("Wrong file format");
      int n = BitConverter.ToInt32(h, 4);
      byte[] at = new byte[n * 4]; Fill(z, at, at.Length);
      byte[] b = new byte[4096];
      for (int i = 0; i < n; i++) { Fill(z, b, 4096); o.Position = (long)BitConverter.ToUInt32(at, i * 4) * 4096; o.Write(b, 0, 4096); }
    }
  }
}
'@
    try { [ApuPatch]::Run($Patch, $New) } catch { Stop-With "Patching failed: $($_.Exception.Message)" }
  } elseif ($have.Count -eq $Parts.Count) {
    foreach ($p in $Parts) { if ((Hash (Join-Path $PSScriptRoot $p.Name)) -ne $p.Sha) { Stop-With "$($p.Name) is damaged. Download it again." } }
  Add-Type -TypeDefinition @'
using System;
using System.IO;
using System.IO.Compression;
public static class ApdUnpack {
  class Chain : Stream {
    string[] files; int n = 0; FileStream cur;
    public Chain(string[] f) { files = f; }
    public override int Read(byte[] b, int o, int c) {
      while (true) {
        if (cur == null) { if (n >= files.Length) return 0; cur = File.OpenRead(files[n++]); }
        int r = cur.Read(b, o, c);
        if (r > 0) return r;
        cur.Dispose(); cur = null;
      }
    }
    public override bool CanRead { get { return true; } }
    public override bool CanSeek { get { return false; } }
    public override bool CanWrite { get { return false; } }
    public override long Length { get { throw new NotSupportedException(); } }
    public override long Position { get { throw new NotSupportedException(); } set { throw new NotSupportedException(); } }
    public override void Flush() { }
    public override long Seek(long a, SeekOrigin b) { throw new NotSupportedException(); }
    public override void SetLength(long a) { throw new NotSupportedException(); }
    public override void Write(byte[] a, int b, int c) { throw new NotSupportedException(); }
  }
  static void Fill(Stream s, byte[] b, int len) {
    int o = 0;
    while (o < len) { int r = s.Read(b, o, len - o); if (r <= 0) throw new EndOfStreamException("The parts are incomplete"); o += r; }
  }
  // Blocks are numbered in order of first use, so new ones can be written as they arrive
  // and repeated ones copied from where they were first written.
  public static void Run(string[] parts, string target) {
    using (Stream gz = new GZipStream(new Chain(parts), CompressionMode.Decompress))
    using (FileStream o = new FileStream(target, FileMode.Create, FileAccess.ReadWrite, FileShare.None, 1 << 20)) {
      byte[] h = new byte[12]; Fill(gz, h, 12);
      if (h[0] != 'A' || h[1] != 'P' || h[2] != 'D' || h[3] != '1') throw new InvalidDataException("Wrong file format");
      int n = BitConverter.ToInt32(h, 4), u = BitConverter.ToInt32(h, 8);
      byte[] raw = new byte[n * 4]; Fill(gz, raw, raw.Length);
      long[] first = new long[u]; int next = 0;
      byte[] b = new byte[4096], zero = new byte[4096];
      for (int i = 0; i < n; i++) {
        uint k = BitConverter.ToUInt32(raw, i * 4);
        long pos = (long)i * 4096;
        if (k == 0xffffffff) { o.Position = pos; o.Write(zero, 0, 4096); continue; }
        if (k == next) { Fill(gz, b, 4096); first[next++] = pos; }
        else { o.Position = first[k]; Fill(o, b, 4096); }
        o.Position = pos; o.Write(b, 0, 4096);
      }
    }
  }
}
'@
    Write-Host 'Unpacking version 3.0, this takes a few minutes'
    try { [ApdUnpack]::Run([string[]]@($Parts | ForEach-Object { Join-Path $PSScriptRoot $_.Name }), $New) } catch { Stop-With "Unpacking failed: $($_.Exception.Message)" }
  } else {
    Stop-With "autopanel-system-2.1.img was not found in your user folders. Move it next to this script, or download the three autopanel-3.0.part files into $PSScriptRoot and run this again."
  }
  if ((Hash $New) -ne $NewSha) { Remove-Item -LiteralPath $New; Stop-With 'The new image does not match its checksum. Run the script again.' }
  Write-Host 'Version 3.0 is ready, checksum OK.'
}

function Wait-Fastboot {
  Write-Host 'Waiting for fastbootd (up to 90 seconds)'
  for ($i = 0; $i -lt 45; $i++) {
    $d = @(& fastboot devices 2>$null | Where-Object { "$_" -match '\sfastboot' })
    if ($d.Count -gt 1) { Stop-With 'More than one fastboot device is connected.' }
    if ($d.Count -eq 1) {
      if ((Text (& fastboot getvar is-userspace 2>&1)) -notmatch 'is-userspace:\s*yes') { Stop-With "The tablet is in the bootloader. Nothing was written. Run 'fastboot reboot fastboot', then this script with -Resume." }
      return
    }
    Start-Sleep -Seconds 2
  }
  Stop-With 'Windows does not see the tablet in fastbootd. Nothing was written. Replug the cable, then run this with -Resume.'
}

foreach ($t in 'adb', 'fastboot') { if (-not (Get-Command $t -ErrorAction SilentlyContinue)) { Stop-With "$t was not found. Open a new PowerShell window and try again." } }

$Target = $New
if ($Undo) {
  $Target = Find-Old
  if (-not $Target) {
    if (-not (Test-Path -LiteralPath "$Before.sha256") -or -not (Test-Path -LiteralPath $Before)) { Stop-With 'There is no image of the earlier system to go back to.' }
    if ((Hash $Before) -ne (Get-Content -LiteralPath "$Before.sha256" -Raw).Trim()) { Stop-With "$Before does not match its checksum." }
    $Target = $Before
  }
} else { Step 'Preparing version 3.0'; Build-New }

$connected = @(& adb devices | Where-Object { $_ -match "^\S+\s+device\s*$" })
if ($connected.Count -gt 1) { Stop-With 'More than one Android device is connected. Unplug the others.' }
if ($connected.Count -eq 1) {
  if ((Sh 'getprop ro.autopanel.version') -notmatch '^\d') { Stop-With 'The connected device does not run AutoPanel OS.' }
  $level = 0; if ((Sh 'cat /sys/class/power_supply/battery/capacity 2>/dev/null || dumpsys battery | grep level') -match '(\d+)') { $level = [int]$Matches[1] }
  if ($level -lt 30) { Stop-With "Battery is at $level%. Charge to at least 30%." }
  & adb root 2>&1 | Out-Null; Start-Sleep -Seconds 3; & adb wait-for-device
  if ((Sh 'id -u') -ne '0') { Stop-With 'ADB did not get root. Nothing was changed.' }
  $keys = 1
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
  # Drop what Android remembers about the old app files, so it reads the new ones
  [void](Sh "setprop persist.sys.phh.mainkeys $keys; rm -rf /data/system/package_cache/*; rm -f /data/dalvik-cache/*/system@priv-app@AutoPanel* /data/dalvik-cache/*/system@app@OpenHeadunit*; sync")
  Step 'Restarting into fastbootd'
  & adb reboot fastboot
} elseif (-not $Resume -and -not $Undo) { Stop-With 'The tablet was not found. Plug it in, and turn on USB debugging under Settings, Security on the tablet. If it shows fastbootd, add -Resume.' }
Wait-Fastboot

Step 'Writing the system. Do not unplug the cable.'
& fastboot flash system $Target
if ($LASTEXITCODE -ne 0) { Stop-With 'Flashing failed. Leave the tablet as it is and send me the text above. You can try again with -Resume.' }
& fastboot reboot

Step 'Waiting for the tablet to start (up to 6 minutes)'
$up = $false
for ($i = 0; $i -lt 72; $i++) { Start-Sleep -Seconds 5; if ((Sh 'getprop sys.boot_completed') -eq '1') { $up = $true; break } }
if (-not $up) {
  & adb logcat -d -b all 2>&1 | Set-Content -LiteralPath (Join-Path $PSScriptRoot 'bootlog.txt') -Encoding UTF8
  Stop-With "The tablet has not finished starting. Send me bootlog.txt from this folder. To go back now, run this script with -Undo."
}
if ($Undo) { Write-Host 'The earlier system is back. Your settings were kept.' -ForegroundColor Green; exit }

Step 'Finishing'
Start-Sleep -Seconds 20
& adb root 2>&1 | Out-Null; Start-Sleep -Seconds 3; & adb wait-for-device
Write-Host 'Optimising the apps, about a minute'
[void](Sh "cmd package compile -m speed -f se.autopanel; cmd package compile -m speed -f $Hu")
[void](Sh 'input keyevent KEYCODE_WAKEUP; input keyevent KEYCODE_HOME')
Start-Sleep -Seconds 4

# Rights the launcher would otherwise have to ask for on the tablet
foreach ($g in 'WRITE_EXTERNAL_STORAGE', 'READ_EXTERNAL_STORAGE', 'ACCESS_FINE_LOCATION') { [void](Sh "pm grant se.autopanel android.permission.$g") }

$report = @()
$report += 'version   ' + (Sh 'getprop ro.autopanel.version')
$report += 'protection selinux=' + (Sh 'getenforce') + ' adb.secure=' + (Sh 'getprop ro.adb.secure') + ' firewall=' + (Sh 'settings get global autopanel_firewall') + ' installs=' + (Sh 'dumpsys user | grep -m1 -o no_install_apps')
$report += 'model     ' + (Sh 'getprop ro.product.model')
$report += 'groups    ' + (Sh 'grep Groups /proc/$(pidof se.autopanel)/status')
$report += 'sim       ' + (Sh 'getprop gsm.sim.state')
$report += 'overlay   ' + (Sh 'cmd overlay list | grep autopanel')
$report += 'usb asks  ' + (Sh 'cmd overlay lookup android android:bool/config_disableUsbPermissionDialogs')
$report += 'rights    ' + ((Sh 'dumpsys package se.autopanel > /data/local/tmp/p.txt; grep granted=true /data/local/tmp/p.txt | sort -u; rm /data/local/tmp/p.txt') -replace '\s*\n\s*', '; ')
$report += 'bluetooth ' + (Sh 'dumpsys bluetooth_manager | grep -m6 -E "enabled:|state:|name:|ScanMode|Discover"'.Replace('"', "'"))
$report += 'crashes   ' + (Sh "logcat -b crash -d | grep -A8 'Process: ' | head -60")

[void](Sh 'am kill-all; sleep 5')
$report += 'memory before: ' + ($script:memBefore -replace '\s+', ' ')
$report += 'memory after:  ' + ((Sh 'grep MemAvailable /proc/meminfo; ps -A -o NAME | grep -c .') -replace '\s+', ' ')
$report += Sh 'dumpsys meminfo > /data/local/tmp/m.txt; head -45 /data/local/tmp/m.txt; rm /data/local/tmp/m.txt'

# The Back and Home buttons over another app
[void](Sh 'am start -a android.settings.SETTINGS'); Start-Sleep -Seconds 5
[void](Sh 'screencap -p /data/local/tmp/ap.png')
& adb pull /data/local/tmp/ap.png (Join-Path $PSScriptRoot 'screen-buttons.png') 2>&1 | Out-Null
[void](Sh 'input keyevent KEYCODE_HOME'); Start-Sleep -Seconds 3

# One picture held wide and one held tall, then rotation is given back
$was = Sh 'settings get system accelerometer_rotation'
[void](Sh 'settings put system accelerometer_rotation 0')
foreach ($v in @(@('wide', 1), @('tall', 0))) {
  [void](Sh "settings put system user_rotation $($v[1])"); Start-Sleep -Seconds 3
  [void](Sh 'screencap -p /data/local/tmp/ap.png')
  & adb pull /data/local/tmp/ap.png (Join-Path $PSScriptRoot "screen-$($v[0]).png") 2>&1 | Out-Null
}
if ($was -match '^[01]$') { [void](Sh "settings put system accelerometer_rotation $was") }

$report | Set-Content -LiteralPath (Join-Path $PSScriptRoot 'update-report.txt') -Encoding UTF8
$report | ForEach-Object { Write-Host $_ }
Write-Host "`nVersion 3.0 is installed. Pictures and update-report.txt are in $PSScriptRoot" -ForegroundColor Green
