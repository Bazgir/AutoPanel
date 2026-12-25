<#
  Tries a car boost on the tablet and measures it. Nothing is stored: a restart of the tablet removes it.
  First: USB debugging on (Settings, Security), tablet on the USB cable, phone connected WITHOUT a cable,
  Android Auto open with the map moving (start a route or keep dragging the map).

  Test:            powershell -ExecutionPolicy Bypass -File .\boost-test.ps1
  Take boost away: add -Off
#>
param([switch]$Off, [int]$Seconds = 60)

function Stop-With([string]$m) { Write-Host "STOP: $m" -ForegroundColor Red; exit 1 }
function Sh([string]$c) { return ((& adb shell $c 2>&1) -join "`n").Trim() }

if (-not (Get-Command adb -ErrorAction SilentlyContinue)) {
  $adb = Get-ChildItem -Path $PSScriptRoot, (Join-Path $HOME 'Downloads') -Recurse -Filter 'adb.exe' -ErrorAction SilentlyContinue | Select-Object -First 1
  if (-not $adb) { Stop-With 'adb was not found. Put this script in the platform-tools folder.' }
  $env:PATH = $adb.DirectoryName + [IO.Path]::PathSeparator + $env:PATH
}
if (@(& adb devices | Where-Object { $_ -match "\tdevice$" }).Count -ne 1) { Stop-With 'The tablet was not found. Plug it in, turn on USB debugging under Settings, Security, and unplug other Android devices.' }
if (-not (Sh 'getprop ro.autopanel.version')) { Stop-With 'This device does not run AutoPanel OS.' }
& adb root 2>&1 | Out-Null; Start-Sleep -Seconds 2; & adb wait-for-device
if ((Sh 'id -u') -ne '0') { Stop-With 'Root access over USB was refused.' }

$Limit = '/proc/ppm/policy/hard_userlimit_min_cpu_freq'
if ((Sh "[ -w $Limit ] && echo yes") -ne 'yes') { Stop-With "This kernel has no $Limit, so the boost cannot be set. Nothing was changed." }
$Clear = "echo '0 -1' > $Limit; echo '1 -1' > $Limit"
if ($Off) { [void](Sh $Clear); Write-Host 'The boost is off.'; exit 0 }
if ((Sh 'dumpsys activity activities | grep -c mResumedActivity.*ProjectionActivity') -eq '0') { Stop-With 'Android Auto is not on the screen. Connect the phone without a cable, open Android Auto, and run this again.' }

function Cpu {
  $r = @{}
  foreach ($line in ((Sh 'for p in /sys/devices/system/cpu/cpufreq/policy*; do while read f t; do echo ${p##*/} $f $t; done < $p/stats/time_in_state; done; head -1 /proc/stat') -split "`n")) {
    $w = $line.Trim() -split '\s+'
    if ($w[0] -eq 'cpu') { $all = 0; for ($i = 1; $i -le 8; $i++) { $all += [double]$w[$i] }; $r['all'] = $all; $r['idle'] = [double]$w[4] + [double]$w[5] }
    elseif ($w.Count -eq 3) { $r["$($w[0]) $($w[1])"] = [double]$w[2] }
  }
  return $r
}
function Heat { return (Sh 'for z in /sys/class/thermal/thermal_zone*; do case $(cat $z/type) in mtktscpu|mtktsbattery|battery) echo $(cat $z/type) $(($(cat $z/temp) / 1000))C;; esac; done') -replace '\s+', ' ' }

function Measure-Now([string]$name) {
  Write-Host "Measuring $name for $Seconds seconds. Keep the map moving."
  $layer = Sh 'dumpsys SurfaceFlinger --list | grep ProjectionActivity | grep SurfaceView | grep -v Background | head -1'
  if (-not $layer) { $layer = Sh 'dumpsys SurfaceFlinger --list | grep ProjectionActivity | tail -1' }
  $a = Cpu; $seen = New-Object 'System.Collections.Generic.SortedSet[long]'
  $end = (Get-Date).AddSeconds($Seconds)
  while ((Get-Date) -lt $end) {
    foreach ($line in ((Sh "dumpsys SurfaceFlinger --latency '$layer'") -split "`n")) {
      $w = $line.Trim() -split '\s+'
      if ($w.Count -eq 3 -and $w[1] -ne '0' -and $w[1].Length -lt 19) { [void]$seen.Add([long]$w[1]) }
    }
    Start-Sleep -Milliseconds 900
  }
  $b = Cpu
  $gaps = @(); $last = 0
  foreach ($t in $seen) { if ($last) { $gaps += ($t - $last) / 1e6 }; $last = $t }
  $gaps = @($gaps | Sort-Object)
  $out = @("[$name]")
  $busy = 0; $all = $b['all'] - $a['all']; if ($all -gt 0) { $busy = 100 - 100 * ($b['idle'] - $a['idle']) / $all }
  $out += 'processor busy: {0:N0}%' -f $busy
  foreach ($p in @($b.Keys | Where-Object { $_ -match '^policy' } | ForEach-Object { ($_ -split ' ')[0] } | Sort-Object -Unique)) {
    $time = 0; $sum = 0; $top = 0; $topTime = 0
    foreach ($k in @($b.Keys | Where-Object { $_ -like "$p *" })) {
      $f = [double]($k -split ' ')[1]; $d = $b[$k] - $a[$k]; $time += $d; $sum += $d * $f
      if ($f -gt $top) { $top = $f; $topTime = $d }
    }
    if ($time -gt 0) { $out += '{0}: average {1:N0} MHz, at its top speed of {2:N0} MHz {3:N0}% of the time' -f $p, ($sum / $time / 1000), ($top / 1000), (100 * $topTime / $time) }
  }
  if ($gaps.Count -gt 20) {
    $out += 'pictures shown: {0}, middle gap {1:N0} ms, worst 5% over {2:N0} ms, longer than 100 ms: {3}' -f $seen.Count, $gaps[[int]($gaps.Count * 0.5)], $gaps[[int]($gaps.Count * 0.95)], @($gaps | Where-Object { $_ -gt 100 }).Count
  } else { $out += "pictures shown: too few to judge ($($seen.Count)), layer '$layer'" }
  $out += 'heat: ' + (Heat)
  $out | ForEach-Object { Write-Host "  $_" }
  return $out
}

$report = @("AutoPanel boost test $(Get-Date -Format s)")
$report += 'version ' + (Sh 'getprop ro.autopanel.version') + ', launcher ' + (Sh 'dumpsys package se.autopanel | grep -m1 versionName')
$report += 'kernel  ' + (Sh 'cat /proc/version')
$report += Sh 'for p in /sys/devices/system/cpu/cpufreq/policy*; do echo ${p##*/} cpus $(cat $p/related_cpus), $(cat $p/scaling_governor), speeds $(cat $p/scaling_available_frequencies); done'
$report += 'graphics ' + (Sh 'cat /proc/gpufreq/gpufreq_opp_dump')
[void](Sh $Clear)
$report += Measure-Now 'normal'
Write-Host 'Turning the boost on'
[void](Sh "echo '0 1351000' > $Limit; echo '1 1050000' > $Limit")
$report += 'boost set: ' + ((Sh "cat $Limit") -replace '\s+', ' ')
$report += Measure-Now 'boost'
$file = Join-Path $PSScriptRoot 'boost-report.txt'
$report | Out-File -LiteralPath $file -Encoding UTF8
Write-Host ''
Write-Host "Done. The boost stays on until the tablet restarts, so you can feel the difference. Report: $file"
