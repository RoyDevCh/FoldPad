$ErrorActionPreference = 'Stop'
$adb = "$env:LOCALAPPDATA\Android\Sdk\platform-tools\adb.exe"
$out = (& $adb shell pm path moe.shizuku.privileged.api) -join [char]10
$apk = ($out -split [char]10 | Where-Object { $_ -match "base\.apk" } | Select-Object -First 1)
$apk = $apk -replace "package:", "" -replace "\r", ""
if (-not $apk) { throw "Shizuku 未安装" }
$lib = $apk.Trim() -replace "/base\.apk$", "/lib/arm64/libshizuku.so"
Write-Host "启动: $lib"
& $adb shell $lib
