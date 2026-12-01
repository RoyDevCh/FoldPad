param([string]$Serial)
$ErrorActionPreference = 'Stop'
$adb = "$env:LOCALAPPDATA\Android\Sdk\platform-tools\adb.exe"
if (!(Test-Path -LiteralPath $adb)) { throw "ADB not found: $adb" }
if (!$Serial) {
  $devices = @(& $adb devices | Select-String '^([^\s]+)\s+device$' | ForEach-Object { $_.Matches[0].Groups[1].Value })
  if ($devices.Count -ne 1) { throw "Connect one authorized phone or specify -Serial." }
  $Serial = $devices[0]
}

$user = (& $adb -s $Serial shell am get-current-user).Trim()
if ($LASTEXITCODE -ne 0 -or $user -notmatch '^\d+$') { throw "Cannot find the current Android user" }
$base = (& $adb -s $Serial shell pm path --user $user com.rjq.foldpad | Select-String '^package:(/data/app/[-./A-Za-z0-9_+=~]+/base\.apk)$' | Select-Object -First 1)
$identity = (& $adb -s $Serial shell cmd package list packages --user $user -U com.rjq.foldpad | Select-String '^package:com\.rjq\.foldpad\s+uid:(\d+)\s*$' | Select-Object -First 1)
if (!$base -or !$identity) { throw "Install FoldPad on the current Android user first" }
$apk = $base.Matches[0].Groups[1].Value
$appUid = $identity.Matches[0].Groups[1].Value
$authority = "content://com.rjq.foldpad.input"
$helperLog = "/data/local/tmp/foldpad-input-$user.log"

function Test-InputReady {
  $result = & $adb -s $Serial shell content call --user $user --uri $authority --method status
  return ($LASTEXITCODE -eq 0 -and ($result -join "`n") -match 'ready=true')
}

if (!(Test-InputReady)) {
  $start = "CLASSPATH='$apk' nohup app_process /system/bin --nice-name=foldpad_input com.rjq.foldpad.InputHelper $user $appUid '$apk' </dev/null >'$helperLog' 2>&1 &"
  & $adb -s $Serial shell $start
  if ($LASTEXITCODE -ne 0) { throw "Cannot start the FoldPad input helper" }
  $ready = $false
  foreach ($attempt in 1..20) {
    Start-Sleep -Milliseconds 350
    if (Test-InputReady) { $ready = $true; break }
  }
  if (!$ready) {
    & $adb -s $Serial shell cat $helperLog
    throw "The FoldPad input helper did not connect"
  }
}
Write-Host 'FoldPad input helper is ready.'
