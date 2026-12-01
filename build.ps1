$ErrorActionPreference = 'Stop'
$BT = "$env:LOCALAPPDATA\Android\Sdk\build-tools\36.1.0"
$AJ = "$env:LOCALAPPDATA\Android\Sdk\platforms\android-36.1\android.jar"
$root = $PSScriptRoot
$output = Join-Path $root "build"
$b = [IO.Path]::GetFullPath((Join-Path $output "intermediates"))
$expectedParent = [IO.Path]::GetFullPath($output) + [IO.Path]::DirectorySeparatorChar
if (!$b.StartsWith($expectedParent, [StringComparison]::OrdinalIgnoreCase)) { throw "Invalid build directory" }
foreach ($required in @($AJ, "$BT\aapt2.exe", "$BT\d8.bat", "$BT\zipalign.exe", "$BT\apksigner.bat")) {
  if (!(Test-Path -LiteralPath $required)) { throw "Missing Android SDK file: $required" }
}
foreach ($directory in @($output, $b)) {
  if (Test-Path -LiteralPath $directory) {
    $existing = Get-Item -LiteralPath $directory -Force
    if (!$existing.PSIsContainer -or ($existing.Attributes -band [IO.FileAttributes]::ReparsePoint)) {
      throw "Unexpected build directory: $directory"
    }
  }
}
if (Test-Path -LiteralPath $b) {
  if ((Resolve-Path -LiteralPath $b).Path -ne $b) { throw "Unexpected build path" }
  Remove-Item -LiteralPath $b -Recurse -Force
}
New-Item -ItemType Directory -Force -Path (Join-Path $b "classes"), (Join-Path $b "dex") | Out-Null

$resDir = Join-Path $root "res"
$linkArgs = @("link", "-o", (Join-Path $b "base.apk"), "-I", $AJ, "--manifest", (Join-Path $root "AndroidManifest.xml"),
    "--min-sdk-version", "26", "--target-sdk-version", "27", "--version-code", "11", "--version-name", "2.4.1")
if (Test-Path $resDir) {
  $resZip = Join-Path $b "res.zip"
  & "$BT\aapt2.exe" compile --dir $resDir -o $resZip
  if ($LASTEXITCODE -ne 0) { throw "aapt2 compile failed" }
  Add-Type -AssemblyName System.IO.Compression.FileSystem
  $zip = [System.IO.Compression.ZipFile]::OpenRead($resZip)
  New-Item -ItemType Directory -Force -Path (Join-Path $b "res") | Out-Null
  foreach ($e in $zip.Entries) {
    $out = Join-Path $b ("res\" + $e.Name)
    [System.IO.Compression.ZipFileExtensions]::ExtractToFile($e, $out, $true)
    $linkArgs += $out
  }
  $zip.Dispose()
}
& "$BT\aapt2.exe" @linkArgs
if ($LASTEXITCODE -ne 0) { throw "aapt2 link failed" }

$srcs = Get-ChildItem -Recurse -Filter *.java (Join-Path $root "src") | ForEach-Object { $_.FullName }
& javac -source 8 -target 8 -encoding UTF-8 -nowarn -classpath $AJ -d (Join-Path $b "classes") $srcs
if ($LASTEXITCODE -ne 0) { throw "javac failed" }

$classes = Get-ChildItem -Recurse -Filter *.class (Join-Path $b "classes") | ForEach-Object { $_.FullName }
& "$BT\d8.bat" --lib $AJ --min-api 26 --output (Join-Path $b "dex") $classes
if ($LASTEXITCODE -ne 0) { throw "d8 failed" }

Add-Type -AssemblyName System.IO.Compression.FileSystem
$zip = [System.IO.Compression.ZipFile]::Open((Join-Path $b "base.apk"), 'Update')
[System.IO.Compression.ZipFileExtensions]::CreateEntryFromFile($zip, (Join-Path $b "dex\classes.dex"), "classes.dex", [System.IO.Compression.CompressionLevel]::Optimal) | Out-Null
$zip.Dispose()

& "$BT\zipalign.exe" -f 4 (Join-Path $b "base.apk") (Join-Path $b "aligned.apk")
if ($LASTEXITCODE -ne 0) { throw "zipalign failed" }

$ks = Join-Path $root "debug.keystore"
if (!(Test-Path $ks)) {
  & keytool -genkeypair -keystore $ks -alias androiddebugkey -storepass android -keypass android -keyalg RSA -keysize 2048 -validity 10000 -dname "CN=Android Debug,O=Android,C=US" | Out-Null
}
& "$BT\apksigner.bat" sign --ks $ks --ks-pass pass:android --key-pass pass:android --out (Join-Path $b "foldpad.apk") (Join-Path $b "aligned.apk")
if ($LASTEXITCODE -ne 0) { throw "apksigner failed" }
& "$BT\apksigner.bat" verify (Join-Path $b "foldpad.apk")
if ($LASTEXITCODE -ne 0) { throw "APK signature verification failed" }
Move-Item -LiteralPath (Join-Path $b "foldpad.apk") -Destination (Join-Path $output "foldpad.apk") -Force
Write-Host "OK" (Join-Path $output "foldpad.apk")
