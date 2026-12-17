# Builds the signed phone app and offers it to phones: they fetch it from the PTT PC app on this computer.
# Usage: powershell -ExecutionPolicy Bypass -File tools\PublishPhone.ps1
# Output: pc\dist\phone-app\PTT-<code>.apk. The code is 1000 + commits, and always above the build before it.
# The first build pins the signing key; a build with another key fails, since phones would refuse it.
param([string]$DevTools = "E:\DevTools", [string]$Sdk = "E:\Android\Sdk")
$ErrorActionPreference = "Stop"
$root = Split-Path $PSScriptRoot
$out = Join-Path $root "pc\dist\phone-app"
New-Item -ItemType Directory -Force $out | Out-Null
$env:JAVA_HOME = Join-Path $DevTools "JDK17"
$env:GRADLE_USER_HOME = Join-Path $DevTools "gradle"
$env:ANDROID_HOME = $Sdk
Set-Location $root

$commits = [int](git rev-list --count HEAD)
if ($LASTEXITCODE) { throw "git rev-list failed" }
$last = (Get-ChildItem $out -Filter "PTT-*.apk" | ForEach-Object { [int]($_.BaseName -replace "\D", "") } | Measure-Object -Maximum).Maximum
$code = [Math]::Max(1000 + $commits, [int]$last + 1)
$hosts = (Get-NetIPAddress -AddressFamily IPv4 | Where-Object { $_.AddressState -eq "Preferred" -and $_.IPAddress -notmatch "^(127|169\.254)\." }).IPAddress -join ","
Write-Host "PTT build $code, update addresses: $hosts"

& .\gradlew.bat assembleRelease "-PversionCode=$code" "-PupdateHosts=$hosts" --console=plain -q
if ($LASTEXITCODE) { throw "The build failed" }
$apk = Join-Path $root "app\build\outputs\apk\release\app-release.apk"

$signer = Get-ChildItem (Join-Path $Sdk "build-tools") -Recurse -Filter "apksigner.bat" | Sort-Object FullName -Descending | Select-Object -First 1
$report = & $signer.FullName verify --print-certs $apk
if ($LASTEXITCODE) { throw "The APK is not signed" }
$cert = "$($report | Select-String 'certificate SHA-256 digest' | Select-Object -First 1)".Trim()
$pin = Join-Path $out "signing-cert.txt"
if (-not (Test-Path $pin)) { Set-Content $pin $cert }
if ((Get-Content $pin -Raw).Trim() -ne $cert) { throw "Signed with another key than earlier builds: $pin" }

Copy-Item $apk (Join-Path $out "PTT-$code.apk.part") -Force
Move-Item (Join-Path $out "PTT-$code.apk.part") (Join-Path $out "PTT-$code.apk") -Force
Get-ChildItem $out -Filter "PTT-*.apk" | Where-Object { $_.Name -ne "PTT-$code.apk" } | Remove-Item
Write-Host "Ready: $out\PTT-$code.apk"
