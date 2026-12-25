<#
  Updates AutoPanel OS 2.0 to 2.1. Nothing on the tablet is erased.
  Put this script and autopanel-2.1.patch in the folder that holds autopanel-system-2.0.img (Downloads\apos).

  Update:                         powershell -ExecutionPolicy Bypass -File .\update-to-2.1.ps1
  Tablet is already in fastbootd: add -Resume
  Back to version 2.0:            add -Undo
#>
param([switch]$Resume, [switch]$Undo)

$OldSha = 'abc40a699bf8a09ada728d2ad103c1d747c0c0d17be9f5a9ca71ee10ab58cc02'; $NewSha = '59536447449ae78bd4a440e2f809082f811ecb98d0229eaf038d8ae97659dc5e'; $PatchSha = 'b7daf12a5165b8cd643e7dd01da91bbfe67bf069bfa49887c21c0454c14dd725'
$Old = Join-Path $PSScriptRoot 'autopanel-system-2.0.img'
$New = Join-Path $PSScriptRoot 'autopanel-system-2.1.img'
$Patch = Join-Path $PSScriptRoot 'autopanel-2.1.patch'
$Hu = 'com.andrerinas.headunitrevived'

function Stop-With([string]$Message) { Write-Host "STOP: $Message" -ForegroundColor Red; exit 1 }
function Step([string]$Message) { Write-Host "`n== $Message" -ForegroundColor Cyan }
function Text($Lines) { (($Lines | ForEach-Object { "$_" }) -join "`n").Trim() }
function Sh([string]$Command) { Text (& adb shell $Command 2>&1) }
function Hash([string]$Path) { (Get-FileHash -LiteralPath $Path -Algorithm SHA256).Hash.ToLower() }

function Build-New {
  if ((Test-Path -LiteralPath $New) -and (Hash $New) -eq $NewSha) { Write-Host 'Version 2.1 is ready.'; return }
  if (-not (Test-Path -LiteralPath $Patch)) { Stop-With "autopanel-2.1.patch is missing from $PSScriptRoot" }
  if ((Hash $Patch) -ne $PatchSha) { Stop-With 'autopanel-2.1.patch is damaged. Download it again.' }
  if (-not (Test-Path -LiteralPath $Old)) { Stop-With "autopanel-system-2.0.img was not found in $PSScriptRoot. Move this script and the patch to the folder you updated from last time." }
  Write-Host 'Checking version 2.0'
  if ((Hash $Old) -ne $OldSha) { Stop-With 'autopanel-system-2.0.img is not the 2.0 image this patch belongs to.' }
  Write-Host 'Making version 2.1'
  Copy-Item -LiteralPath $Old -Destination $New -Force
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
  if ((Hash $New) -ne $NewSha) { Remove-Item -LiteralPath $New; Stop-With 'The new image does not match its checksum. Run the script again.' }
  Write-Host 'Version 2.1 is ready, checksum OK.'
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
  if (-not (Test-Path -LiteralPath $Old) -or (Hash $Old) -ne $OldSha) { Stop-With 'The version 2.0 image is missing or changed.' }
  $Target = $Old
} else { Step 'Preparing version 2.1'; Build-New }

$connected = @(& adb devices | Where-Object { $_ -match "^\S+\s+device\s*$" })
if ($connected.Count -gt 1) { Stop-With 'More than one Android device is connected. Unplug the others.' }
if ($connected.Count -eq 1) {
  if ((Sh 'getprop ro.autopanel.version') -notmatch '^\d') { Stop-With 'The connected device does not run AutoPanel OS.' }
  $level = 0; if ((Sh 'cat /sys/class/power_supply/battery/capacity 2>/dev/null || dumpsys battery | grep level') -match '(\d+)') { $level = [int]$Matches[1] }
  if ($level -lt 30) { Stop-With "Battery is at $level%. Charge to at least 30%." }
  & adb root 2>&1 | Out-Null; Start-Sleep -Seconds 3; & adb wait-for-device
  if ((Sh 'id -u') -ne '0') { Stop-With 'ADB did not get root. Nothing was changed.' }
  $keys = 1
  # Drop what Android remembers about the old app files, so it reads the new ones
  [void](Sh "setprop persist.sys.phh.mainkeys $keys; rm -rf /data/system/package_cache/*; rm -f /data/dalvik-cache/*/system@priv-app@AutoPanel* /data/dalvik-cache/*/system@app@OpenHeadunit*; sync")
  Step 'Restarting into fastbootd'
  & adb reboot fastboot
} elseif (-not $Resume -and -not $Undo) { Stop-With 'The tablet was not found. Plug it in and turn it on. If it shows fastbootd, add -Resume.' }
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
if ($Undo) { Write-Host 'Version 2.0 is back. Your settings were kept.' -ForegroundColor Green; exit }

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
$report += 'overlay   ' + (Sh 'cmd overlay list | grep autopanel')
$report += 'usb asks  ' + (Sh 'cmd overlay lookup android android:bool/config_disableUsbPermissionDialogs')
$report += 'rights    ' + ((Sh 'dumpsys package se.autopanel > /data/local/tmp/p.txt; grep granted=true /data/local/tmp/p.txt | sort -u; rm /data/local/tmp/p.txt') -replace '\s*\n\s*', '; ')
$report += 'bluetooth ' + (Sh 'dumpsys bluetooth_manager | grep -m6 -E "enabled:|state:|name:|ScanMode|Discover"'.Replace('"', "'"))
$report += 'crashes   ' + (Sh "logcat -b crash -d | grep -A8 'Process: ' | head -60")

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
Write-Host "`nVersion 2.1 is installed. Pictures and update-report.txt are in $PSScriptRoot" -ForegroundColor Green
