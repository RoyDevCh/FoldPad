param([string]$Serial)
$ErrorActionPreference = 'Stop'
$adb = "$env:LOCALAPPDATA\Android\Sdk\platform-tools\adb.exe"
$root = $PSScriptRoot
if (!(Test-Path -LiteralPath $adb)) { throw "ADB not found: $adb" }
& (Join-Path $root "build.ps1")
if (!$Serial) {
  $devices = @(& $adb devices | Select-String '^([^\s]+)\s+device$' | ForEach-Object { $_.Matches[0].Groups[1].Value })
  if ($devices.Count -ne 1) { throw "请连接一台手机，或使用 -Serial 指定目标设备。" }
  $Serial = $devices[0]
}
& $adb -s $Serial install -r -t (Join-Path $root "build\foldpad.apk")
if ($LASTEXITCODE -ne 0) { throw "APK installation failed" }
& $adb -s $Serial shell appops set com.rjq.foldpad SYSTEM_ALERT_WINDOW allow
if ($LASTEXITCODE -ne 0) { throw "Overlay permission failed" }
& (Join-Path $root 'start-input.ps1') -Serial $Serial
& $adb -s $Serial shell am start -n com.rjq.foldpad/.MainActivity
if ($LASTEXITCODE -ne 0) { throw "Activity launch failed" }
Write-Host 'FoldPad is ready. Tap the start button in the app to show the touchpad.'
