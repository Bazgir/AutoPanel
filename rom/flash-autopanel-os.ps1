<#
  AutoPanel OS for the Lenovo TB-X306X. Replaces the system partition and ERASES the tablet's data.
  Keep all files in one folder: this script and autopanel-os.part0, .part1, .part2.

  Check only:       powershell -ExecutionPolicy Bypass -File .\flash-autopanel-os.ps1 -CheckOnly
  Back up + flash:  powershell -ExecutionPolicy Bypass -File .\flash-autopanel-os.ps1
  Already in fastbootd (flash was interrupted):          add -Resume
  Put the old system back from the backup:               add -Restore
#>
param([switch]$CheckOnly, [switch]$Resume, [switch]$Restore)

$Sha   = '1bf83709434e009ff5f2753637911205288aec88526cc2c74f98223c449ad7ad'
$Size  = [int64]1892859904
$Parts = @(
  @{ Name = 'autopanel-os.part0'; Sha = '5ca420e3ae684714d31db56ec3a93389abf3542b02b58e995deb207f3541f3a8' }
  @{ Name = 'autopanel-os.part1'; Sha = '56a5fdc3cd42f11b9b31e611fe605630b4da0129ffc23557112f8d16ae1a2442' }
  @{ Name = 'autopanel-os.part2'; Sha = '389e496c58f7176d076a8ce0aa8f2a4919299f30adb25510765e0586d0846cdb' }
)
$Img = Join-Path $PSScriptRoot 'autopanel-system.img'
$BackupDir = Join-Path $PSScriptRoot 'backup'
$OldImg = Join-Path $BackupDir 'system-old.img'
$NeedFree = 10GB

function Stop-With([string]$Message) { Write-Host "STOP: $Message" -ForegroundColor Red; exit 1 }
function Step([string]$Message) { Write-Host "`n== $Message" -ForegroundColor Cyan }
function Text($Lines) { (($Lines | ForEach-Object { "$_" }) -join "`n").Trim() }
function Sh([string]$Command) { Text (& adb shell $Command 2>&1) }
function Hash([string]$Path) { (Get-FileHash -LiteralPath $Path -Algorithm SHA256).Hash.ToLower() }

function Build-Image {
  if ((Test-Path -LiteralPath $Img) -and (Get-Item -LiteralPath $Img).Length -eq $Size -and (Hash $Img) -eq $Sha) { Write-Host 'Image is ready.'; return }
  foreach ($p in $Parts) {
    $f = Join-Path $PSScriptRoot $p.Name
    if (-not (Test-Path -LiteralPath $f)) { Stop-With "$($p.Name) is missing from $PSScriptRoot" }
    if ((Hash $f) -ne $p.Sha) { Stop-With "$($p.Name) is damaged. Download it again." }
  }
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
  Write-Host 'Unpacking the system image, this takes a few minutes'
  try { [ApdUnpack]::Run([string[]]@($Parts | ForEach-Object { Join-Path $PSScriptRoot $_.Name }), $Img) }
  catch { Stop-With "Unpacking failed: $($_.Exception.Message)" }
  if ((Hash $Img) -ne $Sha) { Remove-Item -LiteralPath $Img; Stop-With 'The unpacked image does not match its checksum.' }
  Write-Host 'Image unpacked, checksum OK.'
}

function Wait-Fastboot {
  Write-Host 'Waiting for fastbootd (up to 90 seconds)'
  for ($i = 0; $i -lt 45; $i++) {
    $d = @(& fastboot devices 2>$null | Where-Object { "$_" -match '\sfastboot' })
    if ($d.Count -gt 1) { Stop-With 'More than one fastboot device is connected.' }
    if ($d.Count -eq 1) {
      if ((Text (& fastboot getvar product 2>&1)) -notmatch 'amar|x306|mt6765|mt6762|mt8768|treble|arm64') { Write-Host 'Note: the device reports an unfamiliar product name.' -ForegroundColor Yellow }
      if ((Text (& fastboot getvar is-userspace 2>&1)) -notmatch 'is-userspace:\s*yes') {
        Stop-With "The tablet is in the bootloader, not fastbootd. Nothing was written. Run 'fastboot reboot fastboot', then this script with -Resume."
      }
      return
    }
    Start-Sleep -Seconds 2
  }
  Stop-With @'
Windows does not see the tablet in fastbootd. Nothing was written.
If the tablet shows a "fastbootd" screen, this is a driver problem: Device Manager, the unknown
device, Update driver, Browse, Let me pick, Android Device, Android Bootloader Interface.
Then run this script again with -Resume. To leave instead, pick "Reboot system now" on the tablet.
'@
}

function Write-System([string]$Path) {
  Step 'Writing the system partition. Do not unplug the cable.'
  & fastboot flash system $Path
  if ($LASTEXITCODE -ne 0) { Stop-With 'Flashing failed. Leave the tablet in fastbootd and send me the text above. You can retry with -Resume, or -Restore for the old system.' }
  Step 'Erasing user data'
  & fastboot -w
  if ($LASTEXITCODE -ne 0) {
    Write-Host 'The erase failed. On the tablet choose Enter recovery, Wipe data/factory reset, then Reboot system.' -ForegroundColor Yellow
    & fastboot reboot recovery
    exit 1
  }
  & fastboot reboot
}

foreach ($t in 'adb', 'fastboot') { if (-not (Get-Command $t -ErrorAction SilentlyContinue)) { Stop-With "$t was not found. Open a new PowerShell window and try again." } }

if ($Restore) {
  if (-not (Test-Path -LiteralPath $OldImg)) { Stop-With "No backup at $OldImg" }
  if ((Hash $OldImg) -ne (Get-Content -LiteralPath "$OldImg.sha256" -Raw).Trim()) { Stop-With 'The backup does not match its checksum.' }
  if ((Read-Host 'This erases the tablet and puts the old system back. Type RESTORE to go on') -cne 'RESTORE') { exit }
  if (@(& adb devices | Where-Object { $_ -match "^\S+\s+device\s*$" }).Count -eq 1) { & adb reboot fastboot }
  Wait-Fastboot
  Write-System $OldImg
  Write-Host "`nThe old system is back. The first start takes several minutes." -ForegroundColor Green
  exit
}

if ($Resume) {
  if (-not (Test-Path -LiteralPath "$OldImg.sha256")) { Stop-With 'There is no finished backup, so -Resume is not safe. Run the script without it.' }
  Build-Image
  if ((Read-Host 'This erases the tablet. Type FLASH to go on') -cne 'FLASH') { exit }
  Wait-Fastboot
  Write-System $Img
  Write-Host "`nDone. The first start takes 5 to 10 minutes." -ForegroundColor Green
  exit
}

Step 'Checking the tablet'
$devices = @(& adb devices | Where-Object { $_ -match "^\S+\s+device\s*$" })
if ($devices.Count -ne 1) { Stop-With "Expected 1 authorised device, found $($devices.Count)." }
$platform = Sh 'getprop ro.board.platform'
$flavor = Sh 'getprop ro.build.flavor'
if ($platform -ne 'mt6765' -or $flavor -notmatch 'arm64_b') { Stop-With "Not the expected tablet (platform '$platform', build '$flavor')." }
$vndk = Sh 'getprop ro.vndk.version'
if ($vndk -notin '29', '30') { Stop-With "The vendor partition is version '$vndk'. This image supports 29 and 30." }
$state = Sh 'getprop ro.boot.flash.locked; getprop ro.boot.vbmeta.device_state; getprop ro.boot.verifiedbootstate'
if ($state -match '(?m)^locked$') { Stop-With 'The bootloader reports that it is locked.' }
$battery = Sh 'cat /sys/class/power_supply/battery/capacity 2>/dev/null || dumpsys battery | grep level'
$level = 0; if ($battery -match '(\d+)') { $level = [int]$Matches[1] }
if ($level -lt 50) { Stop-With "Battery is at $level%. Charge to at least 50%." }

$r = Text (& adb root 2>&1); Start-Sleep -Seconds 3; & adb wait-for-device
if ((Sh 'id -u') -ne '0') { Stop-With "Root over ADB is off, so the current system cannot be backed up. Turn on 'Rooted debugging' in Developer options, then run this again. ($r)" }
$dev = '/dev/block/mapper/system'
if ((Sh "test -e $dev && echo yes") -ne 'yes') { Stop-With "$dev was not found on the tablet." }
$oldSize = [int64]0
if (-not [int64]::TryParse((Sh "blockdev --getsize64 $dev"), [ref]$oldSize) -or $oldSize -lt 1GB) { Stop-With 'Could not read the size of the system partition.' }
Write-Host ("Vendor version {0}, battery {1}%, bootloader: {2}" -f $vndk, $level, ($state -replace "`n", ' '))
Write-Host ("Current system {0:N0} MB, new system {1:N0} MB" -f ($oldSize / 1MB), ($Size / 1MB))
if ($Size -gt $oldSize) { Stop-With 'The new image is larger than the current system partition. Send me this output before going on.' }
if ($CheckOnly) { Write-Host "`nAll checks passed. Nothing was changed." -ForegroundColor Green; exit }

$drive = (Get-Item -LiteralPath $PSScriptRoot).PSDrive
if ($drive.Free -and $drive.Free -lt $NeedFree) { Stop-With 'At least 10 GB of free disk space is needed.' }

Step 'Preparing the new system'
Build-Image

Step 'Backing up the current system and the IMEI/Wi-Fi calibration partitions'
New-Item -ItemType Directory -Force -Path $BackupDir | Out-Null
foreach ($n in 'nvram', 'nvdata', 'nvcfg', 'protect1', 'protect2', 'proinfo', 'persist', 'boot', 'vbmeta', 'vbmeta_system', 'vbmeta_vendor') {
  if ((Sh "test -e /dev/block/by-name/$n && echo yes") -eq 'yes') {
    & adb pull "/dev/block/by-name/$n" (Join-Path $BackupDir "$n.img")
    if ($LASTEXITCODE -ne 0) { Stop-With "Could not back up $n. Nothing was changed." }
  } else { Write-Host "$n is not on this tablet, skipped" }
}
if (-not (Test-Path -LiteralPath "$OldImg.sha256")) {
  & adb pull $dev $OldImg
  if ($LASTEXITCODE -ne 0) { Stop-With 'The system backup failed. Nothing was changed.' }
  Write-Host 'Comparing the backup with the tablet'
  $remote = ((Sh "sha256sum $dev") -split '\s+')[0]
  $local = Hash $OldImg
  if ($remote -ne $local) { Stop-With 'The backup does not match the tablet. Nothing was changed. Run the script again.' }
  Set-Content -LiteralPath "$OldImg.sha256" -Value $local -Encoding ASCII
}
Write-Host "Backup is in $BackupDir. It holds your IMEI, so keep it private." -ForegroundColor Green

Step 'Ready to flash'
Write-Host 'This ERASES everything on the tablet: apps, files, accounts and settings.' -ForegroundColor Yellow
if ((Read-Host 'Type FLASH to go on, anything else to stop') -cne 'FLASH') { Write-Host 'Stopped. The tablet is unchanged.'; exit }
& adb reboot fastboot
Wait-Fastboot
Write-System $Img
Write-Host "`nDone. The first start takes 5 to 10 minutes. If it takes more than 20, run this script with -Restore from fastbootd." -ForegroundColor Green
