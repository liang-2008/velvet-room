param(
  [string]$Sdk = "F:\Android\Sdk",
  [string]$Ks = "shelf.jks",
  [string]$KsPass = "",
  [string]$OutName = "Velvet.apk"
)
# One-shot build for Windows.
#   -Sdk     Android SDK root (build-tools/34.0.0 + platforms/android-34)
#   -Ks      keystore path, optional
#   -KsPass  keystore password, optional (without it you get an unsigned APK)
#
# NOTE: this file is intentionally ASCII-only. Windows PowerShell 5.1 decodes
# BOM-less scripts with the OEM codepage and non-ASCII text can break parsing.
$ErrorActionPreference = "Stop"
Set-Location -Path $PSScriptRoot

$BT = Join-Path $Sdk "build-tools\34.0.0"
$AJ = Join-Path $Sdk "platforms\android-34\android.jar"
if (-not (Test-Path $AJ)) { throw "android.jar not found: $AJ" }

Remove-Item -Recurse -Force classes, dexout -ErrorAction SilentlyContinue
New-Item -ItemType Directory classes, dexout | Out-Null

# 1) javac
$files = Get-ChildItem -Path src, gen -Recurse -Filter *.java | ForEach-Object { $_.FullName }
$enc = New-Object System.Text.UTF8Encoding($false)
[System.IO.File]::WriteAllLines((Join-Path $PWD "sources.txt"), [string[]]$files, $enc)
Write-Host ("javac {0} files ..." -f $files.Count)
& javac -encoding UTF-8 -source 8 -target 8 -nowarn -bootclasspath $AJ -d classes "@sources.txt"
if ($LASTEXITCODE -ne 0) { throw "javac failed" }

# 2) strip MethodParameters (javac 17/21 writes it, old d8 crashes on it)
Write-Host "strip MethodParameters ..."
& python strip_mpp.py classes
if ($LASTEXITCODE -ne 0) { throw "strip failed" }

# 3) d8 / dex
$classFiles = Get-ChildItem -Path classes -Recurse -Filter *.class | ForEach-Object { $_.FullName }
[System.IO.File]::WriteAllLines((Join-Path $PWD "classes.txt"), [string[]]$classFiles, $enc)
Write-Host ("d8 {0} classes ..." -f $classFiles.Count)
& cmd /c "`"$BT\d8.bat`" --lib `"$AJ`" --min-api 24 --output dexout @classes.txt"
if ($LASTEXITCODE -ne 0) { throw "d8 failed" }

# 4) aapt2 link (resources are precompiled into compiled.zip)
Write-Host "aapt2 link ..."
& cmd /c "`"$BT\aapt2.exe`" link -o base.apk -I `"$AJ`" --manifest AndroidManifest.xml -A assets --min-sdk-version 24 --target-sdk-version 34 compiled.zip"
if ($LASTEXITCODE -ne 0) { throw "aapt2 failed" }
if (-not (Test-Path "base.apk")) { throw "aapt2 produced no base.apk" }

# 5) add classes.dex into the apk
Copy-Item base.apk unsigned.apk -Force
Add-Type -AssemblyName System.IO.Compression.FileSystem
$zip = [System.IO.Compression.ZipFile]::Open((Resolve-Path unsigned.apk), 'Update')
if (-not $zip.GetEntry("classes.dex")) { [void]$zip.CreateEntry("classes.dex") }
$entry = $zip.GetEntry("classes.dex")
$s = $entry.Open()
$bytes = [System.IO.File]::ReadAllBytes((Join-Path $PWD "dexout\classes.dex"))
$s.Write($bytes, 0, $bytes.Length)
$s.Dispose()
$zip.Dispose()

# 6) zipalign
Write-Host "zipalign ..."
Remove-Item aligned.apk -ErrorAction SilentlyContinue
& cmd /c "`"$BT\zipalign.exe`" -f -p 4 unsigned.apk aligned.apk"
if (-not (Test-Path "aligned.apk")) { throw "zipalign failed" }

# 7) sign (or keep unsigned)
Remove-Item $OutName -ErrorAction SilentlyContinue
if ((Test-Path $Ks) -and ($KsPass -ne "")) {
  Write-Host "sign ..."
  & cmd /c "`"$BT\apksigner.bat`" sign --ks `"$Ks`" --ks-pass pass:$KsPass --key-pass pass:$KsPass --out `"$OutName`" aligned.apk"
  if (-not (Test-Path $OutName)) { throw "apksigner failed (check -Ks / -KsPass)" }
  & cmd /c "`"$BT\apksigner.bat`" verify `"$OutName`""
  Write-Host "OK -> $OutName (signed)"
} else {
  Copy-Item aligned.apk $OutName -Force
  Write-Host "OK -> $OutName (unsigned: no keystore or no -KsPass)"
}
Get-Item $OutName | Select-Object Name, Length
